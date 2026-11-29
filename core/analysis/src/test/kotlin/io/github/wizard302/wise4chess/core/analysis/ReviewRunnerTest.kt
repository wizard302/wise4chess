package io.github.wizard302.wise4chess.core.analysis

import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.parseSan
import io.github.wizard302.wise4chess.core.chess.parseUci
import io.github.wizard302.wise4chess.core.engine.Score
import io.github.wizard302.wise4chess.core.engine.UciEngine
import io.github.wizard302.wise4chess.core.engine.UciTransport
import java.util.concurrent.LinkedBlockingQueue
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class ReviewRunnerTest {
    /** Reports the two alphabetically first moves, scored 40 and 10 for the side to move. */
    private class TwoLines : UciTransport {
        private val output = LinkedBlockingQueue<String>()
        private var position = Position.START
        val received = java.util.Collections.synchronizedList(ArrayList<String>())

        override fun writeLine(line: String) {
            received.add(line)
            when {
                line == "uci" -> {
                    output.put("option name MultiPV type spin default 1 min 1 max 256")
                    output.put("uciok")
                }
                line == "isready" -> output.put("readyok")
                line.startsWith("position startpos") -> {
                    position = Position.START
                    line.substringAfter(" moves ", "").split(' ').filter { it.isNotEmpty() }.forEach {
                        position = position.play(position.parseUci(it)!!)
                    }
                }
                line.startsWith("go") -> {
                    val moves = position.legalMoves.map { it.toUci() }.sorted()
                    output.put("info depth 3 multipv 1 score cp 40 upperbound pv ${moves[1]}")
                    output.put("info depth 4 multipv 1 score cp 40 pv ${moves[0]}")
                    output.put("info depth 4 multipv 2 score cp 10 pv ${moves[1]}")
                    output.put("bestmove ${moves[0]}")
                }
                line == "quit" -> output.put(END)
            }
        }

        override fun readLine(): String? = output.take().takeIf { it !== END }

        override fun close() {
            output.put(END)
        }

        companion object {
            val END = String(charArrayOf('-'))
        }
    }

    @Test
    fun eachPositionGetsItsTwoBestLinesFromWhitesSide() = runBlocking {
        val transport = TwoLines()
        val engine = UciEngine(transport)
        engine.start()
        val e4 = Position.START.parseSan("e4")!!
        val results = ReviewRunner(engine, 100).evaluate(Position.START, listOf(e4), listOf(0, 1)).toList()
        engine.close()

        assertEquals(listOf(0, 1), results.map { it.first })
        val (_, start) = results[0]
        assertEquals(Score.Centipawns(40), start.best)
        assertEquals(Score.Centipawns(10), start.second)
        assertEquals("a2a3", start.pv.single().toUci()) // the exact line, not the earlier bound
        // After 1. e4 Black is to move: its +0.40 is -0.40 for White.
        assertEquals(Score.Centipawns(-40), results[1].second.best)
        assertTrue(transport.received.any { it == "go movetime 100" })
    }
}
