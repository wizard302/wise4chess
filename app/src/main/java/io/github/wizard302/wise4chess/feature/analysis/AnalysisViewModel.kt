package io.github.wizard302.wise4chess.feature.analysis

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.wizard302.wise4chess.audio.Sound
import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.GameNode
import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.Opening
import io.github.wizard302.wise4chess.core.chess.Openings
import io.github.wizard302.wise4chess.core.chess.Outcome
import io.github.wizard302.wise4chess.core.chess.Pgn
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.Side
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
    /** The evaluation from White's point of view, once there is one. */
    val evaluation: Score? = null,
    /** The move on the board is in a variation inside another variation. */
    val nestedVariation: Boolean = false,
) {
    val inVariation: Boolean get() = !current.isMainLine

    val canGoBack: Boolean get() = !current.isRoot
    val canGoForward: Boolean get() = current.mainChild != null
    val engineOn: Boolean get() = engineStatus != EngineStatus.OFF && engineStatus != EngineStatus.FAILED
}

/**
 * The analysis board: a game tree to explore and annotate, with an engine looking at the
 * position on the board.
 *
 * @param launchEngine starts the engine; called on first use, off the main thread.
 * @param openings the opening names, which take a moment to load.
 * @param store where the analysis is kept so it survives the app being closed.
 * @param restored the analysis to continue; a fresh board if null.
 * @param threads how many threads the engine may use.
 */
class AnalysisViewModel(
    private val launchEngine: () -> UciEngine = { error("No engine available") },
    private val openings: suspend () -> Openings = { Openings.EMPTY },
    private val store: SavedAnalysisStore? = null,
    restored: SavedAnalysis? = null,
    private val threads: Int = 1,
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
        if (node === current) return
        moveTo(node, withSound = false)
        persist()
        publish()
    }

    fun back() {
        current.parent?.let { select(it) }
    }

    fun forward() {
        val next = current.mainChild ?: return
        moveTo(next, withSound = true)
        persist()
        publish()
    }

    fun toStart() = select(game.root)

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
        current.comment = text.trim().replace(Regex("\\s+"), " ")
        treeChanged()
        persist()
        publish()
    }

    private fun treeChanged() {
        rows = moveListRows(game)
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
        stopSearch(keepLines = false)
        if (!engineActive() || paused) return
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
        stopSearch(keepLines = false)
        engine?.close()
        engine = null
    }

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
            evaluation = best?.score?.forWhite(position.sideToMove),
            nestedVariation = branchOf(current)?.parent?.isMainLine == false,
        )
    }

    companion object {
        const val DEFAULT_LINES = 3
        const val MAX_LINES = 5

        /** Without "go on" the engine stops here: deep enough for a phone, and it saves the battery. */
        const val MAX_DEPTH = 30
        const val MAX_SEARCH_MILLIS = 60_000L

        private const val DEBOUNCE_MILLIS = 150L
        private const val PUBLISH_INTERVAL_MILLIS = 150L
        private const val LINE_PLIES = 12
        private const val HASH_MB = 64
    }
}
