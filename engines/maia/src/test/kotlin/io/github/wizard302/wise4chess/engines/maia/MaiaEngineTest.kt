package io.github.wizard302.wise4chess.engines.maia

import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.parseUci
import io.github.wizard302.wise4chess.core.engine.EngineException
import io.github.wizard302.wise4chess.core.engine.EnginePosition
import io.github.wizard302.wise4chess.core.engine.SearchLimits
import io.github.wizard302.wise4chess.core.engine.SearchUpdate
import io.github.wizard302.wise4chess.core.engine.UciEngine
import java.io.File
import java.io.IOException
import kotlin.random.Random
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

/** Maia behind UCI, as the game screen uses it, on a tiny network with random weights. */
class MaiaEngineTest {
    private val weights = File("src/test/resources/maia/tiny-mean.pt")

    @Test
    fun playsTheLikeliestMoveAfterTheOpeningAndListsCandidates() = runBlocking {
        val engine = Maia.launch(weights)
        try {
            engine.start()
            assertEquals("Maia-3", engine.name)
            assertEquals(Maia.ELO_RANGE, engine.eloRange)
            engine.setStrength(1200)
            val start = Position.fromFen("r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 10")
            val updates = engine.search(EnginePosition(start), SearchLimits(moveTimeMillis = 500), multiPv = 3).toList()
            val lines = updates.filterIsInstance<SearchUpdate.Info>().map { it.line }
            assertEquals(listOf(1, 2, 3), lines.map { it.multiPv })
            val best = (updates.last() as SearchUpdate.BestMove).move
            Maia.load(weights).use { maia ->
                val expected = maia.predict(listOf(start), 1200, 1200).moves.first().move
                assertEquals(expected, best)
                assertEquals(expected, lines.first().pv.first())
            }
        } finally {
            engine.close()
        }
    }

    @Test
    fun variesItsOpeningMovesAmongCommonOnes() {
        val chosen = HashSet<Move>()
        Maia.load(weights).use { maia ->
            val likely = maia.predict(listOf(Position.START), 1500, 1500).moves.filter { it.probability >= 0.1 }.map { it.move }
            for (seed in 0 until 40) {
                val transport = MaiaTransport(Random(seed)) { Maia.load(weights) }
                transport.writeLine("isready")
                transport.writeLine("position startpos")
                transport.writeLine("go movetime 100")
                var line = transport.readLine()
                while (!line!!.startsWith("bestmove")) line = transport.readLine()
                chosen.add(Position.START.parseUci(line.substringAfter(' '))!!)
                transport.close()
            }
            assertTrue(chosen.all { it in likely })
            assertEquals(likely.size.coerceAtMost(2), chosen.size.coerceAtMost(2))
        }
    }

    @Test
    fun predictsFromTheGameSoFar() {
        Maia.load(weights).use { maia ->
            val game = Maia.positions(Position.START, listOf("e2e4", "e7e5", "g1f3").fold(emptyList()) { moves, uci ->
                moves + Maia.positions(Position.START, moves).last().parseUci(uci)!!
            })
            val prediction = maia.predict(game, 1500, 1500)
            assertEquals(game.last().legalMoves.toSet(), prediction.moves.map { it.move }.toSet())
            assertEquals(1.0, prediction.moves.sumOf { it.probability }, 1e-6)
            assertEquals(1.0, prediction.win + prediction.draw + prediction.loss, 1e-6)
            // A different history is a different input.
            val alone = maia.predict(listOf(game.last()), 1500, 1500)
            assertTrue(alone.moves.first().probability != prediction.moves.first().probability)
        }
    }

    @Test
    fun aFileThatIsNotACheckpointStopsTheEngine() = runBlocking {
        val junk = File.createTempFile("junk", ".pt").apply { writeText("not a checkpoint") }
        try {
            try {
                Maia.load(junk)
                fail("loaded junk")
            } catch (_: IOException) {
            }
            val engine = Maia.launch(junk)
            try {
                engine.start()
                fail("started on junk")
            } catch (e: EngineException) {
                assertNotNull(e.message)
            } finally {
                engine.close()
            }
        } finally {
            junk.delete()
        }
    }
}
