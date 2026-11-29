package io.github.wizard302.wise4chess.core.analysis

import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.GameNode
import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.Openings
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.engine.Score

/**
 * What the engine found in one position, scores from White's side.
 *
 * @param second the second best move's score, when the position has more than one move.
 * @param pv the best line, starting with the best move.
 */
data class PositionEval(val best: Score, val second: Score?, val pv: List<Move>)

/** The verdict on a move, best to worst. */
enum class MoveClass {
    /** The only good move, and it gives up material. */
    BRILLIANT,

    /** The only good move, and it makes the most of the opponent's previous move. */
    GREAT,
    BEST,
    EXCELLENT,
    GOOD,

    /** A known opening move. */
    BOOK,
    INACCURACY,
    MISTAKE,

    /** A big advantage let slip, though the game is not lost by it. */
    MISS,
    BLUNDER,
}

/** One move of the main line, judged. */
data class MoveReview(
    val node: GameNode,
    val moveClass: MoveClass,
    val mover: Side,
    /** The mover's chances with the best move, in percent. */
    val winBefore: Double,
    /** The mover's chances after the move played. */
    val winAfter: Double,
    val accuracy: Double,
    /** The engine's best line from the position before the move. */
    val bestLine: List<Move>,
    /** Why the move is good or bad, when something specific can be said. */
    val explanation: Explanation?,
) {
    val bestMove: Move? get() = bestLine.firstOrNull()
    val playedBest: Boolean get() = bestMove == node.move
}

/** The review of a game's main line, as far as it has been evaluated. */
data class GameReview(
    val moves: List<MoveReview>,
    /** White's chances at each position from the start, for the evaluation graph. */
    val whiteWinPercents: List<Double>,
    val whiteAccuracy: Double?,
    val blackAccuracy: Double?,
    /** Main-line moves in all, including any not evaluated yet. */
    val mainLineMoves: Int,
) {
    val complete: Boolean get() = moves.size == mainLineMoves

    fun count(side: Side, moveClass: MoveClass): Int = moves.count { it.mover == side && it.moveClass == moveClass }

    fun of(node: GameNode): MoveReview? = moves.firstOrNull { it.node === node }
}

/** Thresholds in percentage points of the mover's winning chances lost. */
private const val INACCURACY_LOSS = 5.0
private const val MISTAKE_LOSS = 10.0
private const val BLUNDER_LOSS = 20.0
private const val EXCELLENT_LOSS = 2.0

/** Gap to the second best move that makes the best one the only good move, as in En Croissant. */
private const val ONLY_MOVE_GAP = 10.0

/** A miss: the mover had this good a game … */
private const val MISS_WINNING = 70.0

/** … and still is no worse than this after the move. */
private const val MISS_STILL = 40.0

/**
 * The evaluation of [node]'s position: from [stored] data, or from the rules when the game
 * is over there. Null if it has not been evaluated.
 */
fun evaluationOf(node: GameNode, stored: (GameNode) -> PositionEval?): PositionEval? {
    val position = node.position
    if (position.isCheckmate) {
        // The side to move is mated: the worst score there is for it.
        val score = Score.Mate(if (position.sideToMove == Side.WHITE) -1 else 1)
        return PositionEval(score, null, emptyList())
    }
    if (node.outcome != null) return PositionEval(Score.Centipawns(0), null, emptyList())
    return stored(node)
}

/**
 * Judges the main line of [game] move by move, as far as positions have evaluations.
 *
 * @param stored the engine's findings for a position, or null if it has none yet.
 */
fun reviewGame(game: Game, openings: Openings, stored: (GameNode) -> PositionEval?): GameReview {
    val line = game.mainLine()
    val reviews = ArrayList<MoveReview>(line.size)
    val whiteWins = ArrayList<Double>(line.size + 1)
    var inBook = game.startPosition == Position.START

    val rootEval = evaluationOf(game.root, stored)
    if (rootEval != null) {
        whiteWins.add(winPercent(rootEval.best, Side.WHITE))
        var previousEval: PositionEval? = null
        var parentEval: PositionEval = rootEval
        for (node in line) {
            val eval = evaluationOf(node, stored) ?: break
            inBook = inBook && openings[node.position] != null
            reviews.add(judge(node, parentEval, eval, previousEval, inBook))
            whiteWins.add(winPercent(eval.best, Side.WHITE))
            previousEval = parentEval
            parentEval = eval
        }
    }
    val (white, black) = gameAccuracy(whiteWins, game.startPosition.sideToMove == Side.WHITE)
    return GameReview(reviews, whiteWins, white, black, line.size)
}

private fun judge(node: GameNode, before: PositionEval, after: PositionEval, beforeOpponent: PositionEval?, book: Boolean): MoveReview {
    val parent = node.parent!!
    val move = node.move!!
    val mover = parent.position.sideToMove
    val winBefore = winPercent(before.best, mover)
    val winAfter = winPercent(after.best, mover)
    val loss = (winBefore - winAfter).coerceAtLeast(0.0)
    val best = before.pv.firstOrNull()
    val playedBest = best == move || loss == 0.0 && best == null

    val onlyMove = playedBest && before.second != null &&
        winPercent(before.best, mover) - winPercent(before.second, mover) > ONLY_MOVE_GAP
    val sacrifice = onlyMove && isSacrifice(parent.position, move)

    val moveClass = when {
        book -> MoveClass.BOOK
        loss > MISTAKE_LOSS && winBefore >= MISS_WINNING && winAfter >= MISS_STILL -> MoveClass.MISS
        loss > BLUNDER_LOSS -> MoveClass.BLUNDER
        loss > MISTAKE_LOSS -> MoveClass.MISTAKE
        loss > INACCURACY_LOSS -> MoveClass.INACCURACY
        sacrifice -> MoveClass.BRILLIANT
        // Only the move that punishes the opponent's last one is great; an obvious recapture is not.
        onlyMove && beforeOpponent != null && winBefore - winPercent(beforeOpponent.best, mover) > INACCURACY_LOSS -> MoveClass.GREAT
        playedBest -> MoveClass.BEST
        loss <= EXCELLENT_LOSS -> MoveClass.EXCELLENT
        else -> MoveClass.GOOD
    }
    return MoveReview(
        node = node,
        moveClass = moveClass,
        mover = mover,
        winBefore = winBefore,
        winAfter = winAfter,
        accuracy = moveAccuracy(winBefore, winAfter),
        bestLine = before.pv,
        explanation = explain(node, moveClass, before, after),
    )
}
