package io.github.wizard302.wise4chess.feature.analysis

import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.Openings
import io.github.wizard302.wise4chess.core.chess.Pgn
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.chess.parseSan
import io.github.wizard302.wise4chess.data.SavedAnalysis
import java.io.StringReader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

/** Exploring and editing the tree, with the engine off. */
@OptIn(ExperimentalCoroutinesApi::class)
class AnalysisViewModelTest {
    @Before
    fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun AnalysisViewModel.play(vararg sans: String) {
        for (san in sans) onMove(checkNotNull(state.value.position.parseSan(san)) { "illegal $san" })
    }

    private val AnalysisViewModel.mainLine: List<String> get() = Pgn.parse(pgn).single().game.mainLine().map { it.san!! }

    private fun AnalysisViewModel.text(): String =
        state.value.rows.joinToString(" | ") { row ->
            row.items.filterIsInstance<MoveListItem.MoveItem>().joinToString(" ") { it.text }
        }

    @Test
    fun movesGrowTheTreeAndAKnownMoveIsFollowed() {
        val vm = AnalysisViewModel()
        vm.play("e4", "e5", "Nf3")
        vm.back()
        vm.back()
        vm.play("c5")
        // The variation follows the move it replaces; the main line resumes after it.
        assertEquals("e4 e5 | c5 | Nf3", vm.text())
        assertFalse(vm.state.value.canGoForward)

        vm.back()
        vm.play("e5") // already in the tree: no new variation
        assertEquals("e4 e5 | c5 | Nf3", vm.text())
        assertTrue(vm.state.value.canGoForward)
        vm.toEnd()
        assertEquals("Nf3", vm.state.value.current.san)
        vm.toStart()
        assertTrue(vm.state.value.current.isRoot)
        assertFalse(vm.state.value.canGoBack)
    }

    @Test
    fun deletingCanBeUndone() {
        val vm = AnalysisViewModel()
        vm.play("d4", "d5", "c4", "e6")
        vm.back()
        vm.back()
        vm.deleteFromHere() // 2. c4 and what follows
        assertEquals(listOf("d4"), vm.mainLine)
        assertEquals("d4", vm.state.value.current.san)

        vm.undoDeletion()
        assertEquals(listOf("d4", "d5", "c4", "e6"), vm.mainLine)
        assertEquals("d5", vm.state.value.current.san)

        vm.deleteContinuation()
        assertEquals(listOf("d4", "d5"), vm.mainLine)
    }

    @Test
    fun variationsCanBePromoted() {
        val vm = AnalysisViewModel()
        vm.play("e4", "e5", "Nf3")
        vm.toStart()
        vm.play("d4", "d5")
        vm.back()
        vm.play("Nf6", "c4")
        // 1. e4 e5 2. Nf3 (1. d4 d5 (1... Nf6 2. c4))
        var state = vm.state.value
        assertTrue(state.inVariation)
        assertTrue(state.nestedVariation)

        vm.promoteVariation() // 1... Nf6 ahead of 1... d5, still inside 1. d4
        assertEquals(listOf("e4", "e5", "Nf3"), vm.mainLine)
        assertFalse(vm.state.value.nestedVariation)
        assertTrue(vm.state.value.inVariation)

        vm.makeMainLine()
        assertEquals(listOf("d4", "Nf6", "c4"), vm.mainLine)
        state = vm.state.value
        assertFalse(state.inVariation)
        assertEquals("c4", state.current.san)
    }

    @Test
    fun glyphsAndCommentsAreWrittenToThePgn() {
        val vm = AnalysisViewModel()
        vm.play("f3", "e5", "g4")
        vm.setMoveGlyph(4)
        vm.setMoveGlyph(2) // replaces "??"
        vm.setComment("  Opens   the diagonal. ")
        vm.toStart()
        vm.setComment("A famous miniature.")
        assertTrue(vm.pgn, "{A famous miniature.} 1. f3 e5 2. g4? {Opens the diagonal.}" in vm.pgn.replace('\n', ' '))
        assertEquals("f3 e5 g4?", vm.text())
        val restoredRoot = Pgn.parse(vm.pgn).single().game.root
        assertEquals("A famous miniature.", restoredRoot.comment)
    }

    @Test
    fun theAnalysisIsRestoredWhereItWasLeft() {
        val first = AnalysisViewModel()
        first.play("e4", "c5", "Nf3")
        first.back()
        first.play("d4")
        first.back()
        first.flip()
        val saved = SavedAnalysis.of(first.gameForExport, first.state.value.current, whiteAtBottom = false)

        val second = AnalysisViewModel(restored = saved)
        val state = second.state.value
        assertEquals(Side.BLACK, state.orientation)
        assertEquals("c5", state.current.san)
        assertEquals("e4 c5 Nf3 | d4", second.text())
        assertEquals(3, saved.mainLinePlies)
        assertNull(saved.players)
    }

    @Test
    fun theOpeningIsNamedOnceTheNamesHaveLoaded() {
        val names = Openings.read(StringReader("C60\tRuy Lopez\t1. e4 e5 2. Nf3 Nc6 3. Bb5"))
        val vm = AnalysisViewModel(openings = { names })
        vm.play("e4", "e5", "Nf3", "Nc6", "Bb5", "a6")
        assertEquals("Ruy Lopez", vm.state.value.opening?.name)
        vm.toStart()
        assertNull(vm.state.value.opening)
    }

    @Test
    fun aMateOnTheBoardIsReported() {
        val vm = AnalysisViewModel()
        vm.play("f3", "e5", "g4", "Qh4#")
        assertEquals(io.github.wizard302.wise4chess.core.chess.Termination.CHECKMATE, vm.state.value.outcome?.termination)
        assertSame(vm.state.value.current, vm.state.value.rows.last().items.last().let { (it as MoveListItem.MoveItem).node })
    }

    @Test
    fun aGameStartsFromItsOwnPosition() {
        val game = Game(io.github.wizard302.wise4chess.core.chess.Position.fromFen("8/8/8/4k3/8/8/4P3/4K3 w - - 0 1"))
        val vm = AnalysisViewModel(restored = SavedAnalysis.of(game))
        vm.play("e4")
        assertEquals("e4", vm.state.value.current.san)
        assertTrue(SavedAnalysis.of(vm.gameForExport).customStart)
    }
}
