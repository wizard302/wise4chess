package io.github.wizard302.wise4chess.data

import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.GameNode
import io.github.wizard302.wise4chess.core.chess.Pgn
import io.github.wizard302.wise4chess.core.chess.Position
import java.io.File
import kotlinx.coroutines.CoroutineScope
import kotlinx.serialization.Serializable

/** The analysis board's game with all its variations and comments, and where it was left. */
@Serializable
data class SavedAnalysis(
    val pgn: String,
    /** The node on the board, as the child index taken at each step from the root. */
    val path: List<Int> = emptyList(),
    val whiteAtBottom: Boolean = true,
    /** Moves in the main line, for describing the analysis without reading it. */
    val mainLinePlies: Int = 0,
    /** "White – Black" when the game names its players. */
    val players: String? = null,
    /** The game starts from a position of its own. */
    val customStart: Boolean = false,
) {
    /** Worth offering to come back to: an empty board from the usual start is not. */
    val worthContinuing: Boolean get() = mainLinePlies > 0 || customStart

    /** The stored game, or null if it no longer reads. */
    fun restore(): Pair<Game, GameNode>? {
        val game = Pgn.parse(pgn).firstOrNull()?.game ?: return null
        var node = game.root
        for (index in path) node = node.children.getOrNull(index) ?: break
        return game to node
    }

    companion object {
        fun of(game: Game, node: GameNode = game.root, whiteAtBottom: Boolean = true): SavedAnalysis {
            val path = node.pathFromRoot().map { it.parent!!.children.indexOf(it) }
            fun player(tag: String) = game.tags[tag]?.takeIf { it.isNotBlank() && it != "?" }
            val white = player("White")
            val black = player("Black")
            return SavedAnalysis(
                pgn = Pgn.write(game),
                path = path,
                whiteAtBottom = whiteAtBottom,
                mainLinePlies = game.mainLine().size,
                players = if (white != null || black != null) "${white ?: "?"} – ${black ?: "?"}" else null,
                customStart = game.startPosition != Position.START,
            )
        }
    }
}

/** The analysis in progress. There is one slot: opening something else replaces it. */
class SavedAnalysisStore(file: File, scope: CoroutineScope) :
    JsonFileSlot<SavedAnalysis>(file, SavedAnalysis.serializer(), scope)
