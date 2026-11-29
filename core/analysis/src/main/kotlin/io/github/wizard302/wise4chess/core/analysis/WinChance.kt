package io.github.wizard302.wise4chess.core.analysis

import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.engine.Score
import kotlin.math.exp
import kotlin.math.sqrt

/** Evaluations beyond this many centipawns, and mates, count as this much. As on Lichess. */
internal const val CP_CEILING = 1000

/** [score], given from White's side, as centipawns for [side], within ±[CP_CEILING]. */
fun centipawnsFor(score: Score, side: Side): Int {
    val white = when (score) {
        is Score.Centipawns -> score.value.coerceIn(-CP_CEILING, CP_CEILING)
        is Score.Mate -> if (score.moves > 0) CP_CEILING else -CP_CEILING
    }
    return if (side == Side.WHITE) white else -white
}

/** Chance of winning in percent for a centipawn evaluation, by the curve Lichess fitted to its games. */
fun winPercent(centipawns: Int): Double = 50 + 50 * (2 / (1 + exp(-0.00368208 * centipawns)) - 1)

/** Chance of winning for [side] in percent, given an evaluation from White's side. */
fun winPercent(score: Score, side: Side): Double = winPercent(centipawnsFor(score, side))

/**
 * How well a move kept the mover's chances, 0 to 100, from the chances before and after it.
 * Lichess's formula, including its point of allowance for the engine's own imprecision.
 */
fun moveAccuracy(winBefore: Double, winAfter: Double): Double {
    if (winAfter >= winBefore) return 100.0
    val raw = 103.1668100711649 * exp(-0.04354415386753951 * (winBefore - winAfter)) - 3.166924740191411
    return (raw + 1).coerceIn(0.0, 100.0)
}

/**
 * Accuracy of each side over a game, as Lichess computes it: the mean of a volatility-weighted
 * mean and the harmonic mean of the move accuracies. Calm stretches weigh less than sharp ones.
 *
 * @param whiteWinPercents White's chances at each position, the start included.
 * @param whiteMovesFirst whether the first move is White's.
 * @return White's and Black's accuracy; null for a side without moves.
 */
fun gameAccuracy(whiteWinPercents: List<Double>, whiteMovesFirst: Boolean): Pair<Double?, Double?> {
    if (whiteWinPercents.size < 2) return null to null
    val windowSize = ((whiteWinPercents.size - 1) / 10).coerceIn(2, 8).coerceAtMost(whiteWinPercents.size)
    val windows = List((windowSize - 2).coerceAtLeast(0)) { whiteWinPercents.take(windowSize) } +
        whiteWinPercents.windowed(windowSize)
    val weights = windows.map { standardDeviation(it).coerceIn(0.5, 12.0) }

    val white = ArrayList<Pair<Double, Double>>()
    val black = ArrayList<Pair<Double, Double>>()
    for (i in 0 until whiteWinPercents.size - 1) {
        val weight = weights.getOrNull(i) ?: break
        val before = whiteWinPercents[i]
        val after = whiteWinPercents[i + 1]
        val whiteMoved = (i % 2 == 0) == whiteMovesFirst
        if (whiteMoved) {
            white.add(moveAccuracy(before, after) to weight)
        } else {
            black.add(moveAccuracy(100 - before, 100 - after) to weight)
        }
    }
    return combine(white) to combine(black)
}

private fun combine(moves: List<Pair<Double, Double>>): Double? {
    if (moves.isEmpty()) return null
    val weighted = moves.sumOf { it.first * it.second } / moves.sumOf { it.second }
    // A single perfect-zero move would make the harmonic mean zero; Lichess guards the same way.
    val harmonic = moves.size / moves.sumOf { 1 / it.first.coerceAtLeast(0.001) }
    return (weighted + harmonic) / 2
}

private fun standardDeviation(values: List<Double>): Double {
    val mean = values.average()
    return sqrt(values.sumOf { (it - mean) * (it - mean) } / values.size)
}

