package io.github.wizard302.wise4chess.core.analysis

import io.github.wizard302.wise4chess.core.chess.GameNode
import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.PieceType
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.engine.Score

/**
 * The reason behind a verdict, found from the engine's lines and simple patterns on the
 * board. The app turns it into a sentence.
 */
sealed interface Explanation {
    /** The only legal move. */
    data object Forced : Explanation

    /** The move gives mate. */
    data object Checkmate : Explanation

    /** After the move the mover mates by force in [moves]. */
    data class MateAhead(val moves: Int) : Explanation

    /** The opponent can now mate by force in [moves]. */
    data class AllowsMate(val moves: Int) : Explanation

    /** The best move led to mate in [moves]; the move played lets it go. */
    data class MissedMate(val moves: Int) : Explanation

    /** The opponent can now win material, starting by taking a [piece]. */
    data class Hangs(val piece: PieceType) : Explanation

    /** The opponent's best reply attacks two targets at once with a [piece]. */
    data class AllowsFork(val piece: PieceType) : Explanation

    /** The best move was a fork with a [piece]. */
    data class MissedFork(val piece: PieceType) : Explanation

    /** The best move won material, starting by taking a [piece]. */
    data class MissedCapture(val piece: PieceType) : Explanation

    /** The move attacks two targets at once with a [piece]. */
    data class Fork(val piece: PieceType) : Explanation

    /** The move wins material: it takes a [piece] that cannot be won back. */
    data class WinsMaterial(val piece: PieceType) : Explanation

    /** The move gives up material for a stronger position. */
    data object Sacrifice : Explanation

    /** Every other move would have been clearly worse. */
    data object OnlyMove : Explanation
}

/** Mate in how many moves for [side], or null if [score] is not a mate for it. */
internal fun mateFor(score: Score, side: Side): Int? {
    if (score !is Score.Mate) return null
    val forSide = if (side == Side.WHITE) score.moves else -score.moves
    return forSide.takeIf { it > 0 }
}

/** Material that counts as a real gain or loss: a minor piece, roughly. */
private const val REAL_MATERIAL = 200

internal fun explain(node: GameNode, moveClass: MoveClass, before: PositionEval, after: PositionEval): Explanation? {
    val parent = node.parent!!
    val position = parent.position
    val move = node.move!!
    val mover = position.sideToMove
    val opponent = mover.opposite
    if (node.position.isCheckmate) return Explanation.Checkmate
    if (position.legalMoves.size == 1) return Explanation.Forced

    val mateBefore = mateFor(before.best, mover)
    val mateAfter = mateFor(after.best, mover)
    val opponentMate = mateFor(after.best, opponent)

    return when (moveClass) {
        MoveClass.BOOK -> null
        MoveClass.INACCURACY, MoveClass.MISTAKE, MoveClass.MISS, MoveClass.BLUNDER -> {
            val best = before.pv.firstOrNull()
            val reply = after.pv.firstOrNull()
            when {
                opponentMate != null && mateFor(before.best, opponent) == null -> Explanation.AllowsMate(opponentMate)
                mateBefore != null && mateAfter == null -> Explanation.MissedMate(mateBefore)
                reply != null && hangs(node.position, reply) != null -> Explanation.Hangs(hangs(node.position, reply)!!)
                reply != null && forkBy(node.position, reply) != null -> Explanation.AllowsFork(forkBy(node.position, reply)!!)
                best != null && forkBy(position, best) != null -> Explanation.MissedFork(forkBy(position, best)!!)
                best != null && wonMaterial(position, best) != null &&
                    (wonMaterial(position, move) == null || isCapture(position, best) && !isCapture(position, move)) ->
                    Explanation.MissedCapture(wonMaterial(position, best)!!)
                else -> null
            }
        }
        else -> when {
            mateAfter != null -> Explanation.MateAhead(mateAfter)
            moveClass == MoveClass.BRILLIANT -> Explanation.Sacrifice
            forkBy(position, move) != null -> Explanation.Fork(forkBy(position, move)!!)
            wonMaterial(position, move) != null -> Explanation.WinsMaterial(wonMaterial(position, move)!!)
            moveClass == MoveClass.GREAT -> Explanation.OnlyMove
            else -> null
        }
    }
}

/**
 * If [capture] in [position] starts winning material for the side to move, the piece it takes.
 * Material counts once the captures that follow have settled.
 */
internal fun wonMaterial(position: Position, capture: Move): PieceType? {
    if (!isCapture(position, capture)) return null
    val side = position.sideToMove
    val now = materialBalance(position, side)
    val afterCapture = position.play(capture)
    val settled = -quiescence(afterCapture, -1_000_000, 1_000_000, intArrayOf(20_000))
    if (settled - now < REAL_MATERIAL) return null
    return if (capture.isEnPassant) PieceType.PAWN else position.pieceAt(capture.to)?.type
}

/** The piece the opponent's [reply] wins, if the side that just moved left material hanging. */
private fun hangs(position: Position, reply: Move): PieceType? = wonMaterial(position, reply)

/**
 * If [move] in [position] attacks two worthwhile targets at once with the moved piece, that
 * piece. Targets are the king, pieces worth more than the attacker, and undefended pieces
 * worth at least a minor piece. The attacker must not simply be taken back.
 */
internal fun forkBy(position: Position, move: Move): PieceType? {
    if (move.isCastling) return null
    val side = position.sideToMove
    val after = position.play(move)
    val square = move.to
    val attacker = after.pieceAt(square) ?: return null
    val attackerValue = if (attacker.type == PieceType.KING) Int.MAX_VALUE else pieceValue(attacker.type)

    // A forking piece that the opponent takes for less, or for free, forks nothing.
    val enemyAttackers = after.attackersOf(square, side.opposite)
    if (enemyAttackers.isNotEmpty()) {
        val cheapest = enemyAttackers.minOf { after.pieceAt(it)!!.type.let { type -> if (type == PieceType.KING) Int.MAX_VALUE else pieceValue(type) } }
        if (cheapest < attackerValue || after.attackersOf(square, side).isEmpty()) return null
    }

    val targets = after.attacksFrom(square).count { target ->
        val piece = after.pieceAt(target) ?: return@count false
        if (piece.side == side) return@count false
        when {
            piece.type == PieceType.KING -> true
            pieceValue(piece.type) > attackerValue -> true
            else -> pieceValue(piece.type) >= pieceValue(PieceType.KNIGHT) && after.attackersOf(target, side.opposite).isEmpty()
        }
    }
    return if (targets >= 2) attacker.type else null
}
