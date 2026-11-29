package io.github.wizard302.wise4chess.feature.analysis

import io.github.wizard302.wise4chess.core.chess.Pgn
import io.github.wizard302.wise4chess.data.SavedAnalysis

/**
 * A short game with the engine's findings already stored, as a finished review leaves them:
 * Black leaves the queen hanging and White does not take it.
 */
val REVIEWED_PGN = """
    [White "Tester"]
    [Black "Engine"]

    {[%eval 0.20] [%eval2 0.15] [%bestline e2e4]} 1. e4 {[%eval 0.20] [%eval2 0.25] [%bestline e7e5]}
    e5 {[%eval 0.25] [%eval2 0.30] [%bestline g1f3]} 2. Nf3 {[%eval 0.20] [%eval2 0.10] [%bestline b8c6]}
    Qg5 {[%eval 9.00] [%eval2 0.60] [%bestline f3g5]} 3. d3 {Too careful. [%eval 0.50] [%eval2 0.40] [%bestline g5g6]} *
""".trimIndent()

fun reviewedAnalysis(atPly: Int = 0): SavedAnalysis {
    val game = Pgn.parse(REVIEWED_PGN).single().game
    var node = game.root
    repeat(atPly) { node = node.mainChild!! }
    return SavedAnalysis.of(game, node)
}
