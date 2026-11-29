package io.github.wizard302.wise4chess.feature.analysis

import android.os.Looper
import io.github.wizard302.wise4chess.core.chess.parseSan
import io.github.wizard302.wise4chess.core.engine.UciEngine
import io.github.wizard302.wise4chess.feature.play.ScriptedEngine
import io.github.wizard302.wise4chess.feature.play.formatScore
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** The engine on the analysis board, with a scripted engine in place of Stockfish. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class AnalysisEngineTest {
    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(5)
        }
    }

    private fun AnalysisViewModel.play(san: String) = onMove(state.value.position.parseSan(san)!!)

    @Test
    fun theEngineShowsItsBestLinesAndOneCanBePlayed() {
        val transport = ScriptedEngine()
        val vm = AnalysisViewModel(launchEngine = { UciEngine(transport) }, threads = 2)
        vm.setEngineEnabled(true)
        assertEquals(EngineStatus.STARTING, vm.state.value.engineStatus)
        await { vm.state.value.engineStatus == EngineStatus.FINISHED }

        var state = vm.state.value
        // The scripted engine reports the alphabetically first moves.
        assertEquals(listOf("1. a3", "1. a4", "1. Na3"), state.lines.map { it.text })
        assertEquals(listOf("+0.3", "+0.2", "+0.1"), state.lines.map { formatScore(it.score) })
        assertEquals("+0.3", formatScore(state.evaluation!!))
        assertTrue("setoption name MultiPV value 3" in transport.received)
        assertTrue(transport.received.any { it == "go depth ${AnalysisViewModel.MAX_DEPTH} movetime ${AnalysisViewModel.MAX_SEARCH_MILLIS}" })

        vm.playLine(1)
        assertEquals("a4", vm.state.value.current.san)
        await { vm.state.value.engineStatus == EngineStatus.FINISHED }
        state = vm.state.value
        // From Black's side the scores still read from White's point of view.
        assertEquals("1… a5", state.lines.first().text)
        assertEquals("-0.3", formatScore(state.lines.first().score))
    }

    @Test
    fun goingDeeperSearchesWithoutALimit() {
        val transport = ScriptedEngine()
        val vm = AnalysisViewModel(launchEngine = { UciEngine(transport) })
        vm.setEngineEnabled(true)
        await { vm.state.value.engineStatus == EngineStatus.FINISHED }
        vm.continueAnalysis()
        await { "go infinite" in transport.received }
    }

    @Test
    fun fewerLinesAndSwitchingOffStopTheEngine() {
        val transport = ScriptedEngine()
        val vm = AnalysisViewModel(launchEngine = { UciEngine(transport) })
        vm.setEngineEnabled(true)
        vm.setLineCount(1)
        await { vm.state.value.engineStatus == EngineStatus.FINISHED }
        assertEquals(1, vm.state.value.lines.size)

        vm.setEngineEnabled(false)
        assertEquals(EngineStatus.OFF, vm.state.value.engineStatus)
        assertTrue(vm.state.value.lines.isEmpty())
        val searches = transport.received.count { it.startsWith("go") }
        vm.play("e4")
        shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(500))
        assertEquals(searches, transport.received.count { it.startsWith("go") })
    }

    @Test
    fun anEngineThatDiesIsReported() {
        val vm = AnalysisViewModel(launchEngine = { UciEngine(ScriptedEngine(failAfterMoves = 0)) })
        vm.setEngineEnabled(true)
        await { vm.state.value.engineStatus == EngineStatus.FAILED }
        assertTrue(vm.state.value.lines.isEmpty())
        // Switching it off and on again tries anew.
        vm.setEngineEnabled(false)
        vm.setEngineEnabled(true)
        assertEquals(EngineStatus.STARTING, vm.state.value.engineStatus)
    }
}
