package io.github.wizard302.wise4chess.core.analysis

import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.GameNode
import io.github.wizard302.wise4chess.core.chess.Openings
import io.github.wizard302.wise4chess.core.chess.PieceType
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.chess.parseSan
import io.github.wizard302.wise4chess.core.chess.parseUci
import io.github.wizard302.wise4chess.core.engine.Score
import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewTest {
    private val openings = Openings.read(
        StringReader(
            """
            B00	King's Pawn	1. e4
            C20	King's Pawn Game	1. e4 e5
            """.trimIndent(),
        ),
    )

    /** A game from SAN moves, with an evaluation per position: (cp or "#n", second, best line in UCI). */
    private class Scripted(sans: List<String>, evals: List<Triple<String, String?, String>>) {
        val game = Game()
        val stored = HashMap<GameNode, PositionEval>()

        init {
            var node = game.root
            val nodes = mutableListOf(node)
            for (san in sans) {
                node = node.addMove(node.position.parseSan(san) ?: error("illegal $san"))
                nodes.add(node)
            }
            evals.forEachIndexed { index, (best, second, line) ->
                val at = nodes[index]
                var position = at.position
                val pv = line.split(' ').filter { it.isNotEmpty() }.map { text ->
                    position.parseUci(text)!!.also { position = position.play(it) }
                }
                stored[at] = PositionEval(score(best), second?.let(::score), pv)
            }
        }

        private fun score(text: String): Score =
            if (text.startsWith("#")) Score.Mate(text.drop(1).toInt()) else Score.Centipawns(text.toInt())
    }

    private fun review(script: Scripted) = reviewGame(script.game, openings) { script.stored[it] }

    @Test
    fun aBlunderIntoMateAndTheMateItself() {
        val script = Scripted(
            listOf("e4", "e5", "Qh5", "Nc6", "Bc4", "Nf6", "Qxf7#"),
            listOf(
                Triple("20", "15", "e2e4"),
                Triple("20", "25", "e7e5"),
                Triple("25", "30", "g1f3"),
                Triple("0", "10", "b8c6"),
                Triple("10", "0", "f1c4"),
                Triple("20", "250", "g7g6 h5f3"),
                Triple("#1", null, "h5f7"),
            ),
        )
        val review = review(script)
        assertTrue(review.complete)
        val classes = review.moves.map { it.moveClass }
        assertEquals(MoveClass.BOOK, classes[0])
        assertEquals(MoveClass.BOOK, classes[1])
        assertEquals(MoveClass.BLUNDER, classes[5])
        assertEquals(Explanation.AllowsMate(1), review.moves[5].explanation)
        assertEquals("g7g6", review.moves[5].bestMove!!.toUci())
        assertEquals(MoveClass.BEST, classes[6])
        assertEquals(Explanation.Checkmate, review.moves[6].explanation)
        assertEquals(8, review.whiteWinPercents.size)
        assertTrue(review.whiteAccuracy!! > review.blackAccuracy!!)
        assertEquals(1, review.count(Side.BLACK, MoveClass.BLUNDER))
    }

    @Test
    fun notTakingAHangingQueenIsAMiss() {
        val script = Scripted(
            listOf("e4", "e5", "Nf3", "Qg5", "d3"),
            listOf(
                Triple("20", "15", "e2e4"),
                Triple("20", "25", "e7e5"),
                Triple("25", "30", "g1f3"),
                Triple("20", "10", "b8c6"),
                Triple("900", "60", "f3g5"),
                Triple("50", "40", "g5g6"),
            ),
        )
        val move = review(script).moves[4]
        assertEquals(MoveClass.MISS, move.moveClass)
        assertEquals(Explanation.MissedCapture(PieceType.QUEEN), move.explanation)
        assertEquals(MoveClass.BLUNDER, review(script).moves[3].moveClass)
        assertEquals(Explanation.Hangs(PieceType.QUEEN), review(script).moves[3].explanation)
    }

    @Test
    fun legalsSacrificeIsBrilliant() {
        val sans = listOf("e4", "e5", "Nf3", "d6", "Bc4", "Bg4", "Nc3", "g6", "Nxe5")
        // Positions 0 to 7 are quiet; 8 is after 4... g6, with 5. Nxe5 far ahead of anything else.
        val evals = List(8) { Triple("30", "20", "") } +
            Triple("250", "30", "f3e5") +
            Triple("250", "100", "d6e5")
        val script = Scripted(sans, evals)
        val move = review(script).moves[8]
        assertTrue(move.playedBest)
        assertEquals(MoveClass.BRILLIANT, move.moveClass)
        assertEquals(Explanation.Sacrifice, move.explanation)
    }

    @Test
    fun theReviewStopsWhereEvaluationsEnd() {
        val script = Scripted(listOf("d4", "d5", "c4"), listOf(Triple("20", "15", "d2d4"), Triple("20", "25", "d7d5")))
        val review = review(script)
        assertEquals(1, review.moves.size)
        assertFalse(review.complete)
        assertEquals(3, review.mainLineMoves)
    }

    @Test
    fun sacrificesAndForksAreRecognised() {
        // 5. Nxe5 in Légal's trap gives up the queen.
        var position = Position.START
        for (san in listOf("e4", "e5", "Nf3", "d6", "Bc4", "Bg4", "Nc3", "g6")) position = position.play(position.parseSan(san)!!)
        assertTrue(isSacrifice(position, position.parseSan("Nxe5")!!))
        assertFalse(isSacrifice(position, position.parseSan("h3")!!))
        assertFalse(isSacrifice(Position.START, Position.START.parseSan("e4")!!))

        val fork = Position.fromFen("r3k3/ppp2ppp/8/3N4/8/8/PPP2PPP/4K3 w - - 0 1")
        assertEquals(PieceType.KNIGHT, forkBy(fork, fork.parseSan("Nc7+")!!))
        assertNull(forkBy(fork, fork.parseSan("Nf6+")!!)) // the pawn takes it
    }

    @Test
    fun accuracyIsPerfectWhenNothingChanges() {
        val (white, black) = gameAccuracy(List(21) { 55.0 }, whiteMovesFirst = true)
        assertEquals(100.0, white!!, 1e-9)
        assertEquals(100.0, black!!, 1e-9)
        assertEquals(50.0, winPercent(0), 1e-9)
        assertTrue(winPercent(Score.Mate(3), Side.BLACK) < 3)
        assertEquals(100.0, moveAccuracy(40.0, 45.0), 0.0)
        assertTrue(moveAccuracy(60.0, 20.0) < 20)
    }
}
