package io.github.wizard302.wise4chess.feature.analysis

import io.github.wizard302.wise4chess.core.chess.Pgn
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.parseSan
import org.junit.Assert.assertEquals
import org.junit.Test

class MoveTreeTest {
    /** Rows written as text: indentation by depth, moves with their numbers, comments in braces. */
    private fun render(pgn: String): List<String> =
        moveListRows(Pgn.parse(pgn).single().game).map { row ->
            "  ".repeat(row.depth) + row.items.joinToString(" ") { item ->
                when (item) {
                    is MoveListItem.MoveItem -> listOfNotNull(item.number, item.text).joinToString(" ")
                    is MoveListItem.Comment -> "{${item.text}}"
                }
            }
        }

    @Test
    fun theMainLineIsOneParagraph() {
        assertEquals(listOf("1. e4 e5 2. Nf3 Nc6"), render("1. e4 e5 2. Nf3 Nc6 *"))
    }

    @Test
    fun variationsOpenIndentedParagraphsAndTheMainLineResumesWithANumber() {
        val rows = render("1. e4 e5 (1... c5 2. Nf3 (2. c3) 2... d6) 2. Nf3 Nc6!? {Natural.} 3. Bb5 *")
        assertEquals(
            listOf(
                "1. e4 e5",
                "  1… c5 2. Nf3",
                "    2. c3",
                "  2… d6",
                "2. Nf3 Nc6!? {Natural.} 3. Bb5",
            ),
            rows,
        )
    }

    @Test
    fun commentsBeforeAMoveAndOnTheGameAreKept() {
        val rows = render("{A short game.} 1. e4 e5 ({Or} 1... e6) 2. Qh5 *")
        assertEquals(listOf("{A short game.} 1. e4 e5", "  {Or} 1… e6", "2. Qh5"), rows)
    }

    @Test
    fun aGameFromBlacksMoveStartsWithItsNumber() {
        val rows = render("[FEN \"rnbqkbnr/pppppppp/8/8/4P3/8/PPPP1PPP/RNBQKBNR b KQkq - 0 1\"]\n\n1... e5 2. Nf3 *")
        assertEquals(listOf("1… e5 2. Nf3"), rows)
    }

    @Test
    fun engineLinesAreNumbered() {
        val start = Position.START
        val e4 = start.parseSan("e4")!!
        val afterE4 = start.play(e4)
        val moves = listOf("e5", "Nf3", "Nc6").fold(listOf<io.github.wizard302.wise4chess.core.chess.Move>() to afterE4) { (list, pos), san ->
            val move = pos.parseSan(san)!!
            (list + move) to pos.play(move)
        }.first
        assertEquals("1. e4", numberedLine(start, listOf(e4)))
        assertEquals("1… e5 2. Nf3 Nc6", numberedLine(afterE4, moves))
    }
}
