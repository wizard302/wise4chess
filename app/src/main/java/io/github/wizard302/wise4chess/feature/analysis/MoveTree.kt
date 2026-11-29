package io.github.wizard302.wise4chess.feature.analysis

import io.github.wizard302.wise4chess.core.chess.CommentCommands
import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.GameNode
import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.chess.toSan

/** One piece of the written-out game: a move or a comment. */
sealed interface MoveListItem {
    /**
     * @param number "12." before a White move, "12…" before a Black move that needs one; null otherwise.
     * @param text the move with its annotation glyph, e.g. "Nf3!?".
     */
    data class MoveItem(val node: GameNode, val number: String?, val text: String) : MoveListItem

    data class Comment(val text: String) : MoveListItem
}

/**
 * A paragraph of the move list. The main line has [depth] 0; each variation opens a paragraph
 * one level deeper, right after the move it replaces, and the main line resumes after it.
 */
data class MoveListRow(val depth: Int, val items: List<MoveListItem>)

/** The move assessment glyphs, by NAG: 1 "!", 2 "?", 3 "!!", 4 "??", 5 "!?", 6 "?!". */
internal val MOVE_GLYPHS = mapOf(1 to "!", 2 to "?", 3 to "!!", 4 to "??", 5 to "!?", 6 to "?!")

/** Lays the whole tree of [game] out as paragraphs, the way a book prints a game with variations. */
fun moveListRows(game: Game): List<MoveListRow> {
    val builder = RowBuilder()
    val gameComment = CommentCommands.text(game.root.comment)
    if (gameComment.isNotEmpty()) builder.items.add(MoveListItem.Comment(gameComment))
    builder.continueFrom(game.root, depth = 0, forceNumber = true)
    builder.flush()
    return builder.rows
}

private class RowBuilder {
    val rows = ArrayList<MoveListRow>()
    var items = ArrayList<MoveListItem>()
    private var depth = 0

    fun flush() {
        if (items.isNotEmpty()) rows.add(MoveListRow(depth, items))
        items = ArrayList()
    }

    fun startRow(newDepth: Int) {
        flush()
        depth = newDepth
    }

    /** Writes the main continuation from [parent]; its variations go into deeper rows. */
    fun continueFrom(parent: GameNode, depth: Int, forceNumber: Boolean) {
        var node = parent
        var force = forceNumber
        while (true) {
            val main = node.mainChild ?: return
            add(main, force)
            force = CommentCommands.text(main.comment).isNotEmpty()
            if (node.children.size > 1) {
                for (variation in node.children.drop(1)) {
                    startRow(depth + 1)
                    add(variation, forceNumber = true)
                    continueFrom(variation, depth + 1, CommentCommands.text(variation.comment).isNotEmpty())
                }
                startRow(depth)
                force = true
            }
            node = main
        }
    }

    private fun add(node: GameNode, forceNumber: Boolean) {
        if (node.startingComment.isNotEmpty()) items.add(MoveListItem.Comment(node.startingComment))
        val before = node.parent!!.position
        val number = when {
            before.sideToMove == Side.WHITE -> "${before.fullmoveNumber}."
            forceNumber || node.startingComment.isNotEmpty() -> "${before.fullmoveNumber}…"
            else -> null
        }
        val glyphs = node.nags.mapNotNull { MOVE_GLYPHS[it] }.joinToString("")
        items.add(MoveListItem.MoveItem(node, number, node.san + glyphs))
        // Commands such as [%eval …] are data for programs, not part of the comment.
        val comment = CommentCommands.text(node.comment)
        if (comment.isNotEmpty()) items.add(MoveListItem.Comment(comment))
    }
}

/** [moves] from [start] in numbered algebraic notation: "12… Nf6 13. Bxf6 gxf6". */
fun numberedLine(start: Position, moves: List<Move>): String {
    val sb = StringBuilder()
    var position = start
    for ((index, move) in moves.withIndex()) {
        if (!position.isLegal(move)) break
        if (index > 0) sb.append(' ')
        if (position.sideToMove == Side.WHITE) {
            sb.append(position.fullmoveNumber).append(". ")
        } else if (index == 0) {
            sb.append(position.fullmoveNumber).append("… ")
        }
        sb.append(position.toSan(move))
        position = position.play(move)
    }
    return sb.toString()
}
