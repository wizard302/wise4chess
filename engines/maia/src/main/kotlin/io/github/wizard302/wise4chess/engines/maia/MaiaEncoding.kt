package io.github.wizard302.wise4chess.engines.maia

import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.PieceType
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.chess.Square

/**
 * Maia's move indexing. Moves are seen by the side to move, with the board turned over when
 * Black is to move: index `from * 64 + to` for ordinary moves, then 256 promotions, a pawn
 * from the seventh to the eighth rank by files and piece (queen, rook, bishop, knight).
 */
object MaiaMoves {
    const val SIZE = 64 * 64 + 8 * 8 * 4

    private val PROMOTIONS = listOf(PieceType.QUEEN, PieceType.ROOK, PieceType.BISHOP, PieceType.KNIGHT)

    /** The index of [move], played in [position]. */
    fun indexOf(position: Position, move: Move): Int {
        val flip = position.sideToMove == Side.BLACK
        val from = view(move.from, flip)
        // Castling is the king's own step to the g- or c-file. In Chess960 the king may
        // already stand there; then it is read as the king taking its rook.
        var to = view(move.to, flip)
        if (move.isCastling && move.from == move.to) to = view(move.castlingRookFrom!!, flip)
        val promotion = move.promotion ?: return from * 64 + to
        return 4096 + ((from and 7) * 8 + (to and 7)) * 4 + PROMOTIONS.indexOf(promotion)
    }

    private fun view(square: Square, flip: Boolean): Int = if (flip) square.index xor 56 else square.index
}

/**
 * The network's input: for each square, the pieces in the last [history] positions, oldest
 * first, each position seen by its own side to move (turned over when Black is to move; the
 * mover's pieces in planes 0–5, pawn to king, the opponent's in 6–11). A short history is
 * padded at the front with its oldest position.
 */
object MaiaInput {
    fun features(positions: List<Position>, history: Int): FloatArray {
        require(positions.isNotEmpty()) { "No position" }
        val perSquare = 12 * history
        val out = FloatArray(64 * perSquare)
        val recent = positions.takeLast(history)
        val padding = history - recent.size
        for (slot in 0 until history) {
            val position = recent[(slot - padding).coerceAtLeast(0)]
            val flip = position.sideToMove == Side.BLACK
            for (index in 0 until 64) {
                val piece = position.pieceAt(Square(index)) ?: continue
                val plane = piece.type.ordinal + if (piece.side == position.sideToMove) 0 else 6
                val square = if (flip) index xor 56 else index
                out[square * perSquare + slot * 12 + plane] = 1f
            }
        }
        return out
    }
}
