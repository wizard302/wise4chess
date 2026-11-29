package io.github.wizard302.wise4chess.core.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AttacksTest {
    private fun squares(vararg names: String) = names.map { Square.parse(it)!! }.toSet()

    @Test
    fun eachPieceAttacksWhatItCovers() {
        // A knight fork on c7 and a pinned bishop on d7.
        val position = Position.fromFen("r3k2r/ppNb1ppp/8/1B6/8/8/PPP2PPP/R3K2R b KQkq - 0 1")
        assertEquals(squares("a8", "e8", "a6", "b5", "d5", "e6"), position.attacksFrom(Square.parse("c7")!!).toSet())
        assertEquals(squares("b5", "c6", "e6", "f5", "g4", "h3", "c8", "e8"), position.attacksFrom(Square.parse("d7")!!).toSet())
        assertEquals(squares("a6", "c6"), position.attacksFrom(Square.parse("b7")!!).toSet())
        assertTrue(position.attacksFrom(Square.parse("d4")!!).isEmpty())
    }

    @Test
    fun attackersOfASquareBySide() {
        val position = Position.fromFen("r3k2r/ppNb1ppp/8/1B6/8/8/PPP2PPP/R3K2R b KQkq - 0 1")
        assertEquals(squares("c7"), position.attackersOf(Square.parse("e8")!!, Side.WHITE).toSet())
        assertEquals(squares("d7"), position.attackersOf(Square.parse("b5")!!, Side.BLACK).toSet())
    }
}
