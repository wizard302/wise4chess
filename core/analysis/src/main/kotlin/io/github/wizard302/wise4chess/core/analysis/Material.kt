package io.github.wizard302.wise4chess.core.analysis

import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.PieceType
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.chess.Square

/** Rough piece values in centipawns, as En Croissant uses them to spot sacrifices. */
fun pieceValue(type: PieceType): Int = when (type) {
    PieceType.PAWN -> 90
    PieceType.KNIGHT, PieceType.BISHOP -> 300
    PieceType.ROOK -> 500
    PieceType.QUEEN -> 1000
    PieceType.KING -> 0
}

/** Material of [side] minus its opponent's, in centipawns. */
fun materialBalance(position: Position, side: Side): Int {
    var balance = 0
    for (index in 0 until 64) {
        val piece = position.pieceAt(Square(index)) ?: continue
        val value = pieceValue(piece.type)
        balance += if (piece.side == side) value else -value
    }
    return balance
}

internal fun isCapture(position: Position, move: Move): Boolean =
    !move.isCastling && (move.isEnPassant || position.pieceAt(move.to) != null)

/**
 * Material the side to move can count on once the captures settle: a quiescence search over
 * captures only, with standing pat allowed. Nodes are capped so that a crowded position
 * cannot stall a review.
 */
internal fun quiescence(position: Position, alphaStart: Int, beta: Int, budget: IntArray): Int {
    val standPat = materialBalance(position, position.sideToMove)
    if (standPat >= beta) return beta
    var alpha = maxOf(alphaStart, standPat)
    if (budget[0]-- <= 0) return alpha
    // Most valuable victims first: better cut-offs, fewer nodes.
    val captures = position.legalMoves.filter { isCapture(position, it) }
        .sortedByDescending { position.pieceAt(it.to)?.type?.let(::pieceValue) ?: pieceValue(PieceType.PAWN) }
    for (move in captures) {
        val score = -quiescence(position.play(move), -beta, -alpha, budget)
        if (score >= beta) return beta
        if (score > alpha) alpha = score
    }
    return alpha
}

private const val QUIESCENCE_NODES = 20_000

/**
 * The material the side to move can secure with its best move and the captures that follow,
 * in centipawns from its side. En Croissant's "naive evaluation".
 */
fun materialOutlook(position: Position): Int {
    val budget = intArrayOf(QUIESCENCE_NODES)
    var best = Int.MIN_VALUE
    for (move in position.legalMoves) {
        best = maxOf(best, -quiescence(position.play(move), -BIG, BIG, budget))
    }
    return if (best == Int.MIN_VALUE) materialBalance(position, position.sideToMove) else best
}

private const val BIG = 1_000_000

/**
 * True if [move] gives up material for something else: the mover's material outlook drops by
 * more than a pawn. The same test En Croissant uses for brilliant moves.
 */
fun isSacrifice(before: Position, move: Move): Boolean {
    val after = before.play(move)
    if (after.legalMoves.isEmpty()) return false
    val outlookBefore = materialOutlook(before)
    val outlookAfter = -materialOutlook(after)
    return outlookBefore > outlookAfter + 100
}
