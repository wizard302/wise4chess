package io.github.wizard302.wise4chess.core.chess

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class CommentCommandsTest {
    @Test
    fun commandsAreReadAndHidden() {
        val comment = "[%eval 0.32] A good move. [%clk 0:03:12]"
        assertEquals("A good move.", CommentCommands.text(comment))
        assertEquals("0.32", CommentCommands.get(comment, "eval"))
        assertEquals("0:03:12", CommentCommands.get(comment, "clk"))
        assertNull(CommentCommands.get(comment, "pv"))
    }

    @Test
    fun commandsAreSetReplacedAndRemoved() {
        var comment = "Nice."
        comment = CommentCommands.set(comment, "eval", "#-3")
        assertEquals("[%eval #-3] Nice.", comment)
        comment = CommentCommands.set(comment, "eval", "1.5")
        assertEquals("[%eval 1.5] Nice.", comment)
        comment = CommentCommands.replaceText(comment, "  Even  better. ")
        assertEquals("[%eval 1.5] Even better.", comment)
        assertEquals("Even better.", CommentCommands.set(comment, "eval", null))
    }

    @Test
    fun theySurviveAPgnRoundTrip() {
        val pgn = "1. e4 {[%eval 0.3] [%pv e7e5 g1f3]} e5 *"
        val game = Pgn.parse(pgn).single().game
        val again = Pgn.parse(Pgn.write(game)).single().game
        assertEquals("e7e5 g1f3", CommentCommands.get(again.mainLine()[0].comment, "pv"))
    }
}
