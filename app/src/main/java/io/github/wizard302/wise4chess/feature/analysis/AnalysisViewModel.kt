package io.github.wizard302.wise4chess.feature.analysis

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.wizard302.wise4chess.audio.Sound
import io.github.wizard302.wise4chess.core.analysis.GameReview
import io.github.wizard302.wise4chess.core.analysis.MoveClass
import io.github.wizard302.wise4chess.core.analysis.MoveReview
import io.github.wizard302.wise4chess.core.analysis.ReviewRunner
import io.github.wizard302.wise4chess.core.analysis.StoredEvals
import io.github.wizard302.wise4chess.core.analysis.reviewGame
import io.github.wizard302.wise4chess.core.analysis.winPercent
import io.github.wizard302.wise4chess.core.chess.CommentCommands
import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.GameNode
import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.Opening
import io.github.wizard302.wise4chess.core.chess.Openings
import io.github.wizard302.wise4chess.core.chess.Outcome
import io.github.wizard302.wise4chess.core.chess.Pgn
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.chess.toSan
import io.github.wizard302.wise4chess.engines.maia.Maia
import java.io.File
import java.io.IOException
import io.github.wizard302.wise4chess.core.engine.EngineException
import io.github.wizard302.wise4chess.core.engine.EngineLine
import io.github.wizard302.wise4chess.core.engine.EnginePosition
import io.github.wizard302.wise4chess.core.engine.Score
import io.github.wizard302.wise4chess.core.engine.SearchLimits
import io.github.wizard302.wise4chess.core.engine.SearchUpdate
import io.github.wizard302.wise4chess.core.engine.UciEngine
import io.github.wizard302.wise4chess.data.SavedAnalysis
import io.github.wizard302.wise4chess.data.SavedAnalysisStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** One line of the engine's analysis, ready to show. */
data class AnalysisLine(
    /** From White's point of view. */
    val score: Score,
    /** The first move of the line, to play it or draw it as an arrow. */
    val move: Move,
    /** The line in numbered algebraic notation. */
    val text: String,
)

enum class EngineStatus {
    OFF,

    /** Switched on, no output yet. */
    STARTING,
    RUNNING,

    /** The search reached its limit; the user may let it go on. */
    FINISHED,

    /** The engine could not be started or stopped answering. */
    FAILED,
}

/** A move Maia expects of a human player, with how often players of the rating choose it. */
data class HumanMove(val move: Move, val san: String, val probability: Double)

/** What a player of [elo] would likely play in the position on the board, likeliest first. */
data class HumanMoves(val elo: Int, val moves: List<HumanMove>)

data class AnalysisUiState(
    val position: Position,
    val lastMove: Move?,
    val orientation: Side,
    /** The whole game written out, variations included. */
    val rows: List<MoveListRow>,
    /** The node on the board. */
    val current: GameNode,
    val opening: Opening?,
    /** The game ended in the position on the board, by the rules. */
    val outcome: Outcome?,
    val engineStatus: EngineStatus = EngineStatus.OFF,
    val engineName: String = "",
    val depth: Int? = null,
    val nodesPerSecond: Long? = null,
    /** Best first. */
    val lines: List<AnalysisLine> = emptyList(),
    /** Lines the engine is asked for; the panel keeps room for this many. */
    val lineCount: Int = 1,
    /** The evaluation from White's point of view, once there is one. */
    val evaluation: Score? = null,
    /** The move on the board is in a variation inside another variation. */
    val nestedVariation: Boolean = false,
    /** The review of the main line, as far as it has been evaluated; null if it has none. */
    val review: GameReview? = null,
    /** Positions evaluated so far and in all while a review runs. */
    val reviewProgress: Pair<Int, Int>? = null,
    /** "Retry the mistakes", while it runs. */
    val practice: PracticeUi? = null,
    /** Maia is on: the panel keeps a line for its moves. */
    val humanShown: Boolean = false,
    /** Maia's moves for the position on the board, once computed. */
    val human: HumanMoves? = null,
) {
    val inVariation: Boolean get() = !current.isMainLine

    /** The verdict on the move on the board, once it has been reviewed. */
    val currentReview: MoveReview? get() = review?.of(current)

    val canGoBack: Boolean get() = !current.isRoot
    val canGoForward: Boolean get() = current.mainChild != null
    val engineOn: Boolean get() = engineStatus != EngineStatus.OFF && engineStatus != EngineStatus.FAILED
}

enum class PracticeStatus {
    /** Waiting for the person's move. */
    THINKING,

    /** The engine is judging the person's move. */
    CHECKING,
    WRONG,
    RIGHT,

    /** The person gave up and was shown the move. */
    SHOWN,
}

/** One mistake of the game set as a puzzle: find a better move. */
data class PracticeUi(
    val index: Int,
    val total: Int,
    /** The side whose mistakes are retried. */
    val side: Side,
    /** The position on the board: before the mistake, or after the answer. */
    val position: Position,
    val lastMove: Move?,
    /** The move played in the game, to beat. */
    val mistake: String,
    val status: PracticeStatus,
    /** The last move tried or shown, in SAN. */
    val answer: String? = null,
    val solved: Int = 0,
    val finished: Boolean = false,
)

/**
 * The analysis board: a game tree to explore and annotate, with an engine looking at the
 * position on the board.
 *
 * @param launchEngine starts the engine; called on first use, off the main thread.
 * @param openings the opening names, which take a moment to load.
 * @param store where the analysis is kept so it survives the app being closed.
 * @param restored the analysis to continue; a fresh board if null.
 * @param threads how many threads the engine may use.
 * @param maiaFile the Maia network to use for the human move, if one is on the device.
 */
class AnalysisViewModel(
    private val launchEngine: () -> UciEngine = { error("No engine available") },
    private val openings: suspend () -> Openings = { Openings.EMPTY },
    private val store: SavedAnalysisStore? = null,
    restored: SavedAnalysis? = null,
    private val threads: Int = 1,
    private val maiaFile: () -> File? = { null },
) : ViewModel() {
    private var game: Game
    private var current: GameNode
    private var orientation: Side
    private var rows: List<MoveListRow>
    private var names: Openings = Openings.EMPTY

    private var engineWanted = false
    private var lineCount = DEFAULT_LINES
    private var paused = false
    private var engine: UciEngine? = null
    private var engineStarting: Deferred<UciEngine>? = null
    private var engineFailed = false
    private var search: Job? = null
    private var lines: Map<Int, EngineLine> = emptyMap()
    private var finished = false

    /** Set by "go on": the position on the board is searched without a limit. */
    private var unlimitedNode: GameNode? = null
    private var pendingPublish: Job? = null
    private var lastPublishNanos = 0L

    /** The game as it was before the last deletion, to bring it back. */
    private var beforeDeletion: SavedAnalysis? = null

    private var reviewMillis = 1000L
    private var review: GameReview? = null
    private var reviewRun: Job? = null
    private var reviewRefresh: Job? = null
    private var reviewDone = 0
    private var reviewTotal = 0

    private var humanWanted = false
    private var humanElo = Maia.DEFAULT_ELO
    private var maia: Pair<File, Maia>? = null
    private var humanJob: Job? = null
    private var human: HumanMoves? = null

    private var practiceItems: List<MoveReview> = emptyList()
    private var practice: PracticeUi? = null
    private var practiceCheck: Job? = null

    init {
        val restoredGame = restored?.restore()
        game = restoredGame?.first ?: Game()
        current = restoredGame?.second ?: game.root
        orientation = if (restored?.whiteAtBottom == false) Side.BLACK else Side.WHITE
        rows = moveListRows(game)
    }

    private val mutableState = MutableStateFlow(snapshot())
    val state: StateFlow<AnalysisUiState> = mutableState

    init {
        viewModelScope.launch {
            names = openings()
            refreshReview()
            publish()
        }
    }

    private val mutableSounds = MutableSharedFlow<Sound>(extraBufferCapacity = 8)
    val sounds: SharedFlow<Sound> = mutableSounds

    /** The game on the board, for export. */
    val gameForExport: Game get() = game

    val pgn: String get() = Pgn.write(game)

    // --- Moving around the tree ---

    /** A move made on the board: follows it if the tree already has it, else adds a variation. */
    fun onMove(move: Move) {
        if (practice != null) {
            practiceMove(move)
            return
        }
        if (!current.position.isLegal(move)) return
        val known = current.children.any { it.move == move }
        moveTo(current.addMove(move), withSound = true)
        if (!known) treeChanged()
        persist()
        publish()
    }

    /** Plays the first move of the engine's line [index]. */
    fun playLine(index: Int) {
        val line = state.value.lines.getOrNull(index) ?: return
        onMove(line.move)
    }

    fun select(node: GameNode) {
        if (node === current || practice != null) return
        moveTo(node, withSound = false)
        persist()
        publish()
    }

    fun back() {
        current.parent?.let { select(it) }
    }

    fun forward() {
        if (practice != null) return
        val next = current.mainChild ?: return
        moveTo(next, withSound = true)
        persist()
        publish()
    }

    fun toStart() = select(game.root)

    /** Goes to the position after [ply] moves of the main line, as picked on the evaluation graph. */
    fun selectMainLinePly(ply: Int) {
        var node = game.root
        repeat(ply) { node = node.mainChild ?: return@repeat }
        select(node)
    }

    /** To the end of the line being looked at. */
    fun toEnd() {
        var node = current
        while (true) node = node.mainChild ?: break
        select(node)
    }

    private fun moveTo(node: GameNode, withSound: Boolean) {
        if (withSound) {
            val move = node.move
            val before = node.parent?.position
            if (move != null && before != null) {
                val capture = !move.isCastling && (move.isEnPassant || before.pieceAt(move.to) != null)
                mutableSounds.tryEmit(if (capture) Sound.CAPTURE else Sound.MOVE)
            }
        }
        current = node
        analyse()
    }

    fun flip() {
        orientation = orientation.opposite
        persist()
        publish()
    }

    // --- Editing the tree ---

    /** Removes the move on the board and everything after it. */
    fun deleteFromHere() {
        val parent = current.parent ?: return
        beforeDeletion = SavedAnalysis.of(game, current, orientation == Side.WHITE)
        current.remove()
        current = parent
        treeChanged()
        analyse()
        persist()
        publish()
    }

    /** Removes everything after the move on the board. */
    fun deleteContinuation() {
        if (current.children.isEmpty()) return
        beforeDeletion = SavedAnalysis.of(game, current, orientation == Side.WHITE)
        for (child in current.children.toList()) child.remove()
        treeChanged()
        persist()
        publish()
    }

    /** Puts back what the last deletion removed. */
    fun undoDeletion() {
        val (restoredGame, node) = beforeDeletion?.restore() ?: return
        beforeDeletion = null
        game = restoredGame
        current = node
        treeChanged()
        analyse()
        persist()
        publish()
    }

    /** Moves the variation holding the move on the board one place up, ahead of its main move. */
    fun promoteVariation() {
        val branch = branchOf(current) ?: return
        branch.promoteToMain()
        treeChanged()
        persist()
        publish()
    }

    /** Makes the line through the move on the board the main line of the game. */
    fun makeMainLine() {
        var node: GameNode? = current
        while (node != null && !node.isRoot) {
            node.promoteToMain()
            node = node.parent
        }
        treeChanged()
        persist()
        publish()
    }

    /** The nearest node from [node] up that is not its parent's main move, or null on the main line. */
    private fun branchOf(node: GameNode): GameNode? {
        var at = node
        while (true) {
            val parent = at.parent ?: return null
            if (parent.children.first() !== at) return at
            at = parent
        }
    }

    /** Sets the move's assessment glyph ("!", "?", …), or clears it with null. Other NAGs stay. */
    fun setMoveGlyph(nag: Int?) {
        if (current.isRoot) return
        val others = current.nags.filter { it !in MOVE_GLYPHS }
        current.clearNags()
        nag?.let { current.addNag(it) }
        others.forEach { current.addNag(it) }
        treeChanged()
        persist()
        publish()
    }

    /** The comment after the move on the board (before the first move: on the whole game). */
    fun setComment(text: String) {
        current.comment = CommentCommands.replaceText(current.comment, text)
        treeChanged()
        persist()
        publish()
    }

    private fun treeChanged() {
        rows = moveListRows(game)
        if (review != null || reviewRun != null) refreshReview()
    }

    private fun persist() {
        store?.save(SavedAnalysis.of(game, current, orientation == Side.WHITE))
    }

    // --- Engine ---

    /** Switches the engine on or off, following the user's choice. */
    fun setEngineEnabled(enabled: Boolean) {
        if (engineWanted == enabled) return
        engineWanted = enabled
        if (enabled) engineFailed = false
        analyse()
        publish()
    }

    /** How many lines the engine shows, 1 to [MAX_LINES]. */
    fun setLineCount(count: Int) {
        val clamped = count.coerceIn(1, MAX_LINES)
        if (clamped == lineCount) return
        lineCount = clamped
        analyse()
        publish()
    }

    /** Shows Maia's moves for a player of [elo], or stops showing them. */
    fun setHumanMoves(enabled: Boolean, elo: Int) {
        humanWanted = enabled
        humanElo = elo
        predictHuman(debounce = false)
        publish()
    }

    /** Plays the move Maia finds likeliest. */
    fun playHumanMove() {
        val move = human?.moves?.firstOrNull()?.move ?: return
        onMove(move)
    }

    /** The search stopped at its limit: let it run on, without one, for this position. */
    fun continueAnalysis() {
        if (!finished) return
        unlimitedNode = current
        analyse(debounce = false)
        publish()
    }

    /** The screen is out of sight: the engine stops so as not to drain the battery. */
    fun pause() {
        if (paused) return
        paused = true
        stopSearch(keepLines = true)
        publish()
    }

    fun resume() {
        if (!paused) return
        paused = false
        // A search that had already finished has nothing more to say.
        if (!finished) analyse(debounce = false)
        publish()
    }

    private fun engineActive(): Boolean = engineWanted && !engineFailed

    private fun analyse(debounce: Boolean = true) {
        predictHuman(debounce)
        stopSearch(keepLines = false)
        // The engine is busy with the review, and must not give away the answers in practice.
        if (!engineActive() || paused || reviewRun != null || practice != null) return
        val node = current
        if (node.outcome != null || node.position.legalMoves.isEmpty()) return
        val unlimited = unlimitedNode === node
        search = viewModelScope.launch {
            try {
                // Stepping through a game quickly should not start a search at every move.
                if (debounce) delay(DEBOUNCE_MILLIS)
                val running = engine()
                running.setStrength(null)
                val position = EnginePosition(game.startPosition, node.pathFromRoot().map { it.move!! })
                val limits = if (unlimited) SearchLimits.INFINITE else SearchLimits(depth = MAX_DEPTH, moveTimeMillis = MAX_SEARCH_MILLIS)
                running.search(position, limits, multiPv = lineCount).collect { update ->
                    if (node !== current) return@collect
                    when (update) {
                        is SearchUpdate.Info -> {
                            // Bounds from a search that failed high or low are not worth showing.
                            if (update.line.pv.isNotEmpty()) {
                                lines = lines + (update.line.multiPv to update.line)
                                publishSoon()
                            }
                        }
                        is SearchUpdate.BestMove -> {
                            finished = true
                            publish()
                        }
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: EngineException) {
                onEngineFailure()
            } catch (_: java.io.IOException) {
                onEngineFailure()
            } catch (_: IllegalStateException) {
                onEngineFailure()
            }
        }
    }

    private fun humanActive(): Boolean = humanWanted && practice == null && reviewRun == null && maiaFile() != null

    /** Asks Maia what a human would play in the position on the board. */
    private fun predictHuman(debounce: Boolean) {
        humanJob?.cancel()
        humanJob = null
        human = null
        val node = current
        if (!humanActive() || node.position.legalMoves.isEmpty()) return
        val elo = humanElo
        humanJob = viewModelScope.launch {
            if (debounce) delay(DEBOUNCE_MILLIS)
            val moves = node.pathFromRoot().map { it.move!! }
            val result = withContext(Dispatchers.Default) {
                try {
                    val network = humanNetwork() ?: return@withContext null
                    val positions = Maia.positions(game.startPosition, moves)
                    network.predict(positions, elo, elo).moves.take(HUMAN_MOVES).map {
                        HumanMove(it.move, node.position.toSan(it.move), it.probability)
                    }
                } catch (_: IOException) {
                    null
                } catch (_: UnsatisfiedLinkError) {
                    null
                }
            } ?: return@launch
            if (node !== current) return@launch
            human = HumanMoves(elo, result)
            publishSoon()
        }
    }

    /** The loaded network, reloaded when the chosen file changes. Runs off the main thread. */
    private fun humanNetwork(): Maia? = synchronized(this) {
        val file = maiaFile() ?: return null
        maia?.let { (loaded, network) ->
            if (loaded == file) return network
            network.close()
        }
        Maia.load(file, threads).also { maia = file to it }
    }

    private fun stopSearch(keepLines: Boolean) {
        search?.cancel()
        search = null
        if (!keepLines) {
            lines = emptyMap()
            finished = false
        }
    }

    /** The running engine, started and set up on first use. */
    private suspend fun engine(): UciEngine {
        engine?.let { return it }
        // Starting a process is slow, blocking work: keep it off the main thread.
        val starting = engineStarting ?: viewModelScope.async(Dispatchers.IO) {
            launchEngine().also {
                it.start()
                it.setOption("Threads", threads.toString())
                it.setOption("Hash", HASH_MB.toString())
            }
        }.also { engineStarting = it }
        return starting.await().also { engine = it }
    }

    private fun onEngineFailure() {
        search = null
        engine?.close()
        engine = null
        engineStarting = null
        engineFailed = true
        lines = emptyMap()
        finished = false
        publish()
    }

    override fun onCleared() {
        humanJob?.cancel()
        synchronized(this) {
            maia?.second?.close()
            maia = null
        }
        reviewRun?.cancel()
        practiceCheck?.cancel()
        stopSearch(keepLines = false)
        engine?.close()
        engine = null
    }

    // --- Game review ---

    /** How long the engine looks at each position when reviewing, following the user's setting. */
    fun setReviewSpeed(millisPerPosition: Long) {
        reviewMillis = millisPerPosition
    }

    /**
     * Has the engine evaluate every position of the main line that has no evaluation yet, then
     * judges the moves. What was evaluated before, or came with the PGN, is kept.
     */
    fun startReview() {
        if (reviewRun != null || practice != null) return
        val line = listOf(game.root) + game.mainLine()
        if (line.size < 2) return
        val missing = line.indices.filter { index ->
            val node = line[index]
            node.outcome == null && node.position.legalMoves.isNotEmpty() && StoredEvals.read(node) == null
        }
        if (missing.isEmpty()) {
            refreshReview()
            return
        }
        stopSearch(keepLines = false)
        reviewDone = 0
        reviewTotal = missing.size
        val moves = line.drop(1).map { it.move!! }
        reviewRun = viewModelScope.launch {
            try {
                val running = engine()
                ReviewRunner(running, reviewMillis).evaluate(game.startPosition, moves, missing).collect { (ply, eval) ->
                    StoredEvals.write(line[ply], eval)
                    reviewDone++
                    // Judging takes a moment; show the verdicts in batches as they come in.
                    if (reviewDone % REVIEW_BATCH == 0) {
                        refreshReview()
                        persist() // a review cut short by the app closing keeps what it found
                    }
                    publish()
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: EngineException) {
                onEngineFailure()
            } catch (_: java.io.IOException) {
                onEngineFailure()
            } catch (_: IllegalStateException) {
                onEngineFailure()
            } finally {
                reviewRun = null
                refreshReview()
                persist()
                analyse(debounce = false)
                publish()
            }
        }
        publish()
    }

    /** Stops a review; what has been evaluated is kept, and the review can be finished later. */
    fun cancelReview() {
        reviewRun?.cancel()
    }

    /** Judges the main line again from the evaluations in the tree, off the main thread. */
    private fun refreshReview() {
        if (StoredEvals.read(game.root) == null) {
            if (review != null) {
                review = null
                publish()
            }
            return
        }
        // The tree is not thread-safe: the work runs on a copy and is mapped back by position in the line.
        val text = Pgn.write(game)
        val line = game.mainLine()
        val currentNames = names
        reviewRefresh?.cancel()
        reviewRefresh = viewModelScope.launch {
            val copied = withContext(Dispatchers.Default) {
                val copy = Pgn.parse(text).firstOrNull()?.game ?: return@withContext null
                reviewGame(copy, currentNames) { StoredEvals.read(it) }
            } ?: return@launch
            if (game.mainLine() != line) return@launch
            review = copied.copy(moves = copied.moves.mapIndexed { index, move -> move.copy(node = line[index]) })
            publish()
        }
    }

    /** Plays the engine's preferred move instead of the one under review, as a variation. */
    fun playBestInstead() {
        val reviewed = review?.of(current) ?: return
        val best = reviewed.bestMove ?: return
        val parent = current.parent ?: return
        moveTo(parent, withSound = false)
        onMove(best)
    }

    // --- Retrying the mistakes ---

    /** Sets the mistakes of the side at the bottom of the board as puzzles, one after another. */
    fun startPractice() {
        val reviewed = review ?: return
        if (reviewRun != null) return
        val side = orientation
        practiceItems = reviewed.moves.filter {
            it.mover == side && it.bestMove != null &&
                (it.moveClass == MoveClass.MISTAKE || it.moveClass == MoveClass.MISS || it.moveClass == MoveClass.BLUNDER)
        }
        stopSearch(keepLines = false)
        practice = if (practiceItems.isEmpty()) {
            PracticeUi(0, 0, side, current.position, current.move, "", PracticeStatus.SHOWN, finished = true)
        } else {
            puzzle(0, solved = 0)
        }
        publish()
    }

    private fun puzzle(index: Int, solved: Int): PracticeUi {
        val item = practiceItems[index]
        val before = item.node.parent!!
        return PracticeUi(
            index = index,
            total = practiceItems.size,
            side = item.mover,
            position = before.position,
            lastMove = before.move,
            mistake = item.node.san!!,
            status = PracticeStatus.THINKING,
            solved = solved,
        )
    }

    private fun practiceMove(move: Move) {
        val now = practice ?: return
        if (now.status != PracticeStatus.THINKING && now.status != PracticeStatus.WRONG) return
        if (!now.position.isLegal(move)) return
        val item = practiceItems[now.index]
        val san = now.position.toSan(move)
        when (move) {
            item.bestMove -> answered(move, san, right = true)
            item.node.move -> {
                practice = now.copy(status = PracticeStatus.WRONG, answer = san)
                publish()
            }
            else -> {
                // Other moves may be just as good: the engine has a quick look.
                practice = now.copy(status = PracticeStatus.CHECKING, answer = san)
                publish()
                practiceCheck = viewModelScope.launch {
                    val good = try {
                        val running = engine()
                        val after = EnginePosition(game.startPosition, item.node.parent!!.pathFromRoot().map { it.move!! } + move)
                        var score: Score? = null
                        running.search(after, SearchLimits(moveTimeMillis = PRACTICE_CHECK_MILLIS)).collect { update ->
                            if (update is SearchUpdate.Info) score = update.line.score.forWhite(after.current.sideToMove)
                        }
                        val found = score
                        found != null && item.winBefore - winPercent(found, item.mover) <= GOOD_ENOUGH_LOSS
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    if (practice?.index == now.index) {
                        if (good) {
                            answered(move, san, right = true)
                        } else {
                            practice = practice?.copy(status = PracticeStatus.WRONG, answer = san)
                            publish()
                        }
                    }
                }
            }
        }
    }

    private fun answered(move: Move, san: String, right: Boolean) {
        val now = practice ?: return
        mutableSounds.tryEmit(if (isCaptureOn(now.position, move)) Sound.CAPTURE else Sound.MOVE)
        practice = now.copy(
            position = now.position.play(move),
            lastMove = move,
            status = if (right) PracticeStatus.RIGHT else PracticeStatus.SHOWN,
            answer = san,
            solved = now.solved + if (right) 1 else 0,
        )
        publish()
    }

    /** Gives up on the current mistake and shows the engine's move. */
    fun showPracticeAnswer() {
        val now = practice ?: return
        if (now.finished || now.status == PracticeStatus.RIGHT || now.status == PracticeStatus.SHOWN) return
        practiceCheck?.cancel()
        val best = practiceItems[now.index].bestMove ?: return
        answered(best, now.position.toSan(best), right = false)
    }

    fun nextPractice() {
        val now = practice ?: return
        practice = if (now.index + 1 < now.total) puzzle(now.index + 1, now.solved) else now.copy(finished = true)
        publish()
    }

    fun exitPractice() {
        practiceCheck?.cancel()
        practice = null
        practiceItems = emptyList()
        analyse(debounce = false)
        publish()
    }

    private fun isCaptureOn(position: Position, move: Move): Boolean =
        !move.isCastling && (move.isEnPassant || position.pieceAt(move.to) != null)

    // --- State ---

    /** Engine output comes in bursts; the screen is redrawn at most a few times a second. */
    private fun publishSoon() {
        if (pendingPublish?.isActive == true) return
        val wait = PUBLISH_INTERVAL_MILLIS - (System.nanoTime() - lastPublishNanos) / 1_000_000
        if (wait <= 0) {
            publish()
            return
        }
        pendingPublish = viewModelScope.launch {
            delay(wait)
            publish()
        }
    }

    private fun publish() {
        pendingPublish?.cancel()
        pendingPublish = null
        lastPublishNanos = System.nanoTime()
        mutableState.value = snapshot()
    }

    private fun snapshot(): AnalysisUiState {
        val position = current.position
        val shown = lines.toSortedMap().values.filter { it.multiPv <= lineCount }
        val best = shown.firstOrNull()
        val status = when {
            engineFailed -> EngineStatus.FAILED
            !engineWanted -> EngineStatus.OFF
            finished -> EngineStatus.FINISHED
            best == null -> EngineStatus.STARTING
            else -> EngineStatus.RUNNING
        }
        return AnalysisUiState(
            position = position,
            lastMove = current.move,
            orientation = orientation,
            rows = rows,
            current = current,
            opening = names.classify(current),
            outcome = current.outcome,
            engineStatus = status,
            engineName = engine?.name ?: "",
            depth = best?.depth,
            nodesPerSecond = best?.nodesPerSecond,
            lines = shown.mapNotNull { line ->
                val move = line.pv.firstOrNull() ?: return@mapNotNull null
                AnalysisLine(line.score.forWhite(position.sideToMove), move, numberedLine(position, line.pv.take(LINE_PLIES)))
            }.distinctBy { it.move },
            lineCount = lineCount,
            evaluation = best?.score?.forWhite(position.sideToMove),
            nestedVariation = branchOf(current)?.parent?.isMainLine == false,
            review = review,
            reviewProgress = if (reviewRun != null) reviewDone to reviewTotal else null,
            practice = practice,
            humanShown = humanActive(),
            human = human,
        )
    }

    companion object {
        const val DEFAULT_LINES = 3

        /** Maia's moves shown at most. */
        const val HUMAN_MOVES = 3
        const val MAX_LINES = 5

        /** Without "go on" the engine stops here: deep enough for a phone, and it saves the battery. */
        const val MAX_DEPTH = 30
        const val MAX_SEARCH_MILLIS = 60_000L

        private const val DEBOUNCE_MILLIS = 150L
        private const val PUBLISH_INTERVAL_MILLIS = 150L
        private const val LINE_PLIES = 12
        private const val HASH_MB = 64

        /** Positions evaluated between updates of the verdicts while a review runs. */
        private const val REVIEW_BATCH = 8

        /** How long the engine looks at a move tried in practice. */
        private const val PRACTICE_CHECK_MILLIS = 600L

        /** A move tried in practice counts if it loses no more than this against the best one. */
        private const val GOOD_ENOUGH_LOSS = 5.0
    }
}
