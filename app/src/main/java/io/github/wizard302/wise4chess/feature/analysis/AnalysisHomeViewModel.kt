package io.github.wizard302.wise4chess.feature.analysis

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.Pgn
import io.github.wizard302.wise4chess.core.chess.PgnGame
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.chess.Square
import io.github.wizard302.wise4chess.data.SavedAnalysis
import io.github.wizard302.wise4chess.data.SavedAnalysisStore
import java.io.Reader
import java.io.StringReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What was found in text given to the analysis board. */
sealed interface ImportResult {
    /** One or more games; [truncated] if the source held more than were read. */
    data class Games(val games: List<PgnGame>, val truncated: Boolean) : ImportResult

    data object NothingFound : ImportResult
}

/** Most games read from one file. A whole database waits for the game library. */
const val MAX_IMPORTED_GAMES = 1000

/** Reads [reader] as a FEN or as PGN with any number of games. */
fun importGames(reader: Reader, limit: Int = MAX_IMPORTED_GAMES): ImportResult {
    val buffered = reader.buffered()
    // A FEN is one short line; peek at the start without consuming the stream.
    buffered.mark(PEEK_CHARS)
    val start = CharArray(PEEK_CHARS)
    val read = buffered.read(start).coerceAtLeast(0)
    val head = String(start, 0, read).trim()
    if ('\n' !in head && read < PEEK_CHARS) {
        Position.fromFenOrNull(head)?.let { position ->
            return ImportResult.Games(listOf(PgnGame(Game(position, isChess960(position)), null)), truncated = false)
        }
    }
    buffered.reset()
    val games = ArrayList<PgnGame>()
    var truncated = false
    for (game in Pgn.games(buffered)) {
        if (games.size == limit) {
            truncated = true
            break
        }
        // Random text reads as a "game" with an error and nothing else in it.
        if (game.error != null && game.game.tags.isEmpty() && game.game.root.children.isEmpty()) continue
        games.add(game)
    }
    return if (games.isEmpty()) ImportResult.NothingFound else ImportResult.Games(games, truncated)
}

fun importGames(text: String): ImportResult = importGames(StringReader(text))

private const val PEEK_CHARS = 256

/** A position that can castle with a king or rook off its usual square is a Chess960 one. */
internal fun isChess960(position: Position): Boolean = Side.entries.any { side ->
    val rooks = position.castlingRookSquares(side)
    val rank = if (side == Side.WHITE) 0 else 7
    rooks.isNotEmpty() &&
        (position.kingSquare(side) != Square(rank * 8 + 4) || rooks.any { it.index != rank * 8 && it.index != rank * 8 + 7 })
}

/** A game offered for opening when a file holds several. */
data class GameChoice(val index: Int, val white: String, val black: String, val result: String, val details: String, val damaged: Boolean)

enum class ImportProblem {
    /** Neither a position nor a game. */
    NOT_RECOGNISED,
    UNREADABLE,
    TOO_LARGE,
}

data class AnalysisHomeUiState(
    val saved: SavedAnalysis? = null,
    val busy: Boolean = false,
    /** Games to choose from, when a file held more than one. */
    val choices: List<GameChoice>? = null,
    val truncated: Boolean = false,
    val problem: ImportProblem? = null,
    /** A game that could be read only up to an error, waiting for the user to open it anyway. */
    val damagedGame: Boolean = false,
    /** Something was put in the store and the board should be shown. */
    val openBoard: Boolean = false,
)

/** Thrown by a document reader when a file is over the size the app reads. */
class DocumentTooLargeException : java.io.IOException("The document is too large")

/**
 * The Analysis section: picks what the analysis board opens, and puts it in [store], which
 * is where the board reads it from.
 *
 * @param openDocument opens a document chosen by the user for reading; null if it cannot be read.
 */
class AnalysisHomeViewModel(
    private val store: SavedAnalysisStore,
    private val openDocument: suspend (uri: String) -> Reader? = { null },
) : ViewModel() {
    private val mutableState = MutableStateFlow(AnalysisHomeUiState(saved = store.current.value))
    val state: StateFlow<AnalysisHomeUiState> = mutableState

    private var games: List<PgnGame> = emptyList()

    init {
        viewModelScope.launch {
            store.current.collect { saved -> mutableState.value = mutableState.value.copy(saved = saved) }
        }
    }

    fun newBoard() = open(Game(), Side.WHITE)

    fun openText(text: String) = load { importGames(text) }

    fun openDocument(uri: String) = load {
        val reader = openDocument.invoke(uri) ?: throw java.io.IOException("Cannot open $uri")
        reader.use { importGames(it) }
    }

    private fun problem(problem: ImportProblem) {
        mutableState.value = mutableState.value.copy(problem = problem, busy = false)
    }

    /** Runs [read] off the main thread and acts on what it found. */
    private fun load(read: suspend () -> ImportResult) {
        mutableState.value = mutableState.value.copy(busy = true, problem = null)
        viewModelScope.launch {
            val result = try {
                withContext(Dispatchers.IO) { read() }
            } catch (_: DocumentTooLargeException) {
                problem(ImportProblem.TOO_LARGE)
                return@launch
            } catch (_: java.io.IOException) {
                problem(ImportProblem.UNREADABLE)
                return@launch
            } catch (_: SecurityException) {
                problem(ImportProblem.UNREADABLE) // the permission to read the document was withdrawn
                return@launch
            }
            when (result) {
                ImportResult.NothingFound -> problem(ImportProblem.NOT_RECOGNISED)
                is ImportResult.Games -> {
                    games = result.games
                    mutableState.value = mutableState.value.copy(busy = false)
                    if (result.games.size == 1) {
                        offer(0)
                    } else {
                        mutableState.value = mutableState.value.copy(
                            choices = result.games.mapIndexed { index, game -> choiceOf(index, game) },
                            truncated = result.truncated,
                        )
                    }
                }
            }
        }
    }

    private fun choiceOf(index: Int, parsed: PgnGame): GameChoice {
        val tags = parsed.game.tags
        fun tag(name: String) = tags[name]?.takeIf { it.isNotBlank() && it != "?" }
        val date = tag("Date")?.takeIf { '?' !in it } ?: tag("Date")?.substringBefore('.')?.takeIf { '?' !in it }
        return GameChoice(
            index = index,
            white = tag("White") ?: "?",
            black = tag("Black") ?: "?",
            result = parsed.game.result.pgn.replace("1/2", "½"),
            details = listOfNotNull(tag("Event"), date).joinToString(" · "),
            damaged = parsed.error != null,
        )
    }

    /** Opens the game at [index], first asking about it if it could not be read whole. */
    private fun offer(index: Int) {
        val parsed = games[index]
        if (parsed.error != null) {
            pendingDamaged = index
            mutableState.value = mutableState.value.copy(damagedGame = true)
        } else {
            openParsed(parsed)
        }
    }

    private var pendingDamaged = -1

    fun choose(index: Int) {
        mutableState.value = mutableState.value.copy(choices = null)
        offer(index)
    }

    fun openDamaged() {
        val index = pendingDamaged
        mutableState.value = mutableState.value.copy(damagedGame = false)
        if (index >= 0) openParsed(games[index])
        pendingDamaged = -1
    }

    fun dismiss() {
        pendingDamaged = -1
        mutableState.value = mutableState.value.copy(choices = null, damagedGame = false, problem = null, busy = false)
    }

    private fun openParsed(parsed: PgnGame) {
        games = emptyList()
        open(parsed.game, Side.WHITE)
    }

    private fun open(game: Game, bottom: Side) {
        store.save(SavedAnalysis.of(game, game.root, bottom == Side.WHITE))
        mutableState.value = mutableState.value.copy(openBoard = true)
    }

    /** The board has been shown for the last [AnalysisHomeUiState.openBoard]. */
    fun onBoardOpened() {
        mutableState.value = mutableState.value.copy(openBoard = false)
    }
}
