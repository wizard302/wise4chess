package io.github.wizard302.wise4chess.feature.analysis

import android.os.Looper
import io.github.wizard302.wise4chess.core.analysis.Explanation
import io.github.wizard302.wise4chess.core.analysis.MoveClass
import io.github.wizard302.wise4chess.core.analysis.StoredEvals
import io.github.wizard302.wise4chess.core.chess.CommentCommands
import io.github.wizard302.wise4chess.core.chess.PieceType
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.chess.parseSan
import io.github.wizard302.wise4chess.core.engine.UciEngine
import io.github.wizard302.wise4chess.data.SavedAnalysis
import io.github.wizard302.wise4chess.feature.play.ScriptedEngine
import java.time.Duration
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

/** Reviewing the main line and retrying its mistakes. */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ReviewViewModelTest {
    private fun await(condition: () -> Boolean) {
        val deadline = System.currentTimeMillis() + 10_000
        while (!condition()) {
            check(System.currentTimeMillis() < deadline) { "timed out" }
            shadowOf(Looper.getMainLooper()).idleFor(Duration.ofMillis(50))
            Thread.sleep(5)
        }
    }

    private fun AnalysisViewModel.play(vararg sans: String) {
        // In practice the board shows the puzzle, not the game.
        for (san in sans) onMove((state.value.practice?.position ?: state.value.position).parseSan(san)!!)
    }

    @Test
    fun aReviewEvaluatesEveryPositionAndKeepsItInThePgn() {
        val transport = ScriptedEngine()
        val vm = AnalysisViewModel(launchEngine = { UciEngine(transport) })
        // The scripted engine always prefers the alphabetically first move: these are its choices.
        vm.play("a3", "a5", "b3")
        vm.setReviewSpeed(50)
        vm.startReview()
        assertNotNull(vm.state.value.reviewProgress)
        await { vm.state.value.reviewProgress == null && vm.state.value.review?.complete == true }

        val review = vm.state.value.review!!
        assertEquals(3, review.moves.size)
        assertEquals(MoveClass.BEST, review.moves[0].moveClass)
        assertEquals(4, review.whiteWinPercents.size)
        assertTrue(transport.received.count { it == "go movetime 50" } >= 4)
        // Comments stay clean on screen while the data travels with the PGN.
        assertTrue(vm.pgn, "[%eval" in vm.pgn)
        assertTrue(vm.state.value.rows.flatMap { it.items }.none { it is MoveListItem.Comment })

        // Nothing is evaluated twice.
        val searches = transport.received.count { it.startsWith("go movetime") }
        vm.startReview()
        assertEquals(searches, transport.received.count { it.startsWith("go movetime") })
    }

    @Test
    fun aStoredReviewIsReadWithoutTheEngine() {
        val vm = AnalysisViewModel(restored = reviewedAnalysis(atPly = 5))
        await { vm.state.value.review != null }
        val state = vm.state.value
        val review = state.review!!
        assertTrue(review.complete)
        assertEquals(MoveClass.BLUNDER, review.moves[3].moveClass)
        assertEquals(Explanation.Hangs(PieceType.QUEEN), review.moves[3].explanation)
        val current = state.currentReview!!
        assertEquals("d3", current.node.san)
        assertEquals(MoveClass.MISS, current.moveClass)
        assertEquals(Explanation.MissedCapture(PieceType.QUEEN), current.explanation)

        // The best move is played as a variation; the comment's words survive editing.
        vm.setComment("Far too careful.")
        assertEquals("Far too careful.", CommentCommands.text(state.current.comment))
        assertNotNull(StoredEvals.read(state.current))
        vm.playBestInstead()
        assertEquals("Nxg5", vm.state.value.current.san)
        assertTrue(vm.state.value.inVariation)
    }

    @Test
    fun theMistakesCanBeRetried() {
        val vm = AnalysisViewModel(
            launchEngine = { UciEngine(ScriptedEngine()) },
            restored = reviewedAnalysis(),
        )
        await { vm.state.value.review != null }
        vm.startPractice()
        var practice = vm.state.value.practice!!
        assertEquals(1, practice.total) // White's one mistake: 3. d3
        assertEquals(Side.WHITE, practice.side)
        assertEquals("d3", practice.mistake)
        assertEquals(PracticeStatus.THINKING, practice.status)

        vm.play("d3") // the move of the game is never the answer
        assertEquals(PracticeStatus.WRONG, vm.state.value.practice!!.status)
        vm.play("Nxg5")
        practice = vm.state.value.practice!!
        assertEquals(PracticeStatus.RIGHT, practice.status)
        assertEquals(1, practice.solved)
        // The game itself was not touched.
        assertEquals(0, vm.state.value.current.ply)
        assertEquals(5, vm.gameForExport.mainLine().size)
        assertTrue(vm.gameForExport.root.children.size == 1)

        vm.nextPractice()
        assertTrue(vm.state.value.practice!!.finished)
        vm.exitPractice()
        assertNull(vm.state.value.practice)
    }

    @Test
    fun anotherGoodMoveIsCheckedByTheEngine() {
        val vm = AnalysisViewModel(
            launchEngine = { UciEngine(ScriptedEngine()) },
            restored = reviewedAnalysis(),
        )
        await { vm.state.value.review != null }
        vm.startPractice()
        // The scripted engine rates every position +0.30 for the side to move, far below winning the queen.
        vm.play("h3")
        assertEquals(PracticeStatus.CHECKING, vm.state.value.practice!!.status)
        await { vm.state.value.practice!!.status == PracticeStatus.WRONG }
        vm.showPracticeAnswer()
        assertEquals(PracticeStatus.SHOWN, vm.state.value.practice!!.status)
        assertEquals("Nxg5", vm.state.value.practice!!.answer)
    }

    @Test
    fun aSideWithoutMistakesIsToldSo() {
        val vm = AnalysisViewModel(restored = SavedAnalysis.of(reviewedAnalysis().restore()!!.first, whiteAtBottom = false))
        await { vm.state.value.review != null }
        vm.startPractice()
        // Black's blunder is a blunder; the miss of White is not Black's. Black has exactly one.
        assertEquals(1, vm.state.value.practice!!.total)
        assertEquals("Qg5", vm.state.value.practice!!.mistake)
    }
}
