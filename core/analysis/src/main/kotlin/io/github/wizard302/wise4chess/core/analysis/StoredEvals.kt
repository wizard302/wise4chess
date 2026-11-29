package io.github.wizard302.wise4chess.core.analysis

import io.github.wizard302.wise4chess.core.chess.CommentCommands
import io.github.wizard302.wise4chess.core.chess.GameNode
import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.parseUci
import io.github.wizard302.wise4chess.core.engine.Score
import java.util.Locale

/**
 * Review data kept in a game's own comments, so it travels with the PGN. The evaluation of
 * the position after a move goes after that move, as Lichess writes it: `[%eval 0.32]` or
 * `[%eval #-3]`, from White's side. Two commands of this app's own hold what classifying
 * the next move needs: `[%eval2 …]`, the second best move's score, and `[%bestline …]`, the
 * best line in UCI notation. The start position's data goes in the comment on the game.
 */
object StoredEvals {
    private const val EVAL = "eval"
    private const val SECOND = "eval2"
    private const val LINE = "bestline"

    /** How many moves of the best line are kept: enough to explain the move, short enough to stay tidy. */
    const val LINE_PLIES = 8

    fun read(node: GameNode): PositionEval? {
        val best = CommentCommands.get(node.comment, EVAL)?.let(::parseScore) ?: return null
        val line = CommentCommands.get(node.comment, LINE) ?: return null
        val second = CommentCommands.get(node.comment, SECOND)?.let(::parseScore)
        val moves = ArrayList<Move>()
        var position = node.position
        for (text in line.split(' ')) {
            if (text.isEmpty()) continue
            val move = position.parseUci(text) ?: break
            moves.add(move)
            position = position.play(move)
        }
        return PositionEval(best, second, moves)
    }

    fun write(node: GameNode, eval: PositionEval) {
        var comment = node.comment
        comment = CommentCommands.set(comment, EVAL, formatScore(eval.best))
        comment = CommentCommands.set(comment, SECOND, eval.second?.let(::formatScore))
        comment = CommentCommands.set(comment, LINE, eval.pv.take(LINE_PLIES).joinToString(" ") { it.toUci() })
        node.comment = comment
    }

    /** "0.32" pawns or "#-3", from White's side, as in Lichess exports. */
    fun formatScore(score: Score): String = when (score) {
        is Score.Centipawns -> String.format(Locale.ROOT, "%.2f", score.value / 100.0)
        is Score.Mate -> "#${score.moves}"
    }

    fun parseScore(text: String): Score? {
        val value = text.substringBefore(',').trim()
        if (value.startsWith("#")) return value.drop(1).toIntOrNull()?.let { Score.Mate(it) }
        return value.toDoubleOrNull()?.let { Score.Centipawns(Math.round(it * 100).toInt()) }
    }
}
