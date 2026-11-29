package io.github.wizard302.wise4chess.core.analysis

import io.github.wizard302.wise4chess.core.chess.CommentCommands
import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.Pgn
import io.github.wizard302.wise4chess.core.chess.parseSan
import io.github.wizard302.wise4chess.core.engine.Score
import org.junit.Assert.assertEquals
import org.junit.Test

class StoredEvalsTest {
    @Test
    fun evaluationsTravelWithThePgnAndLeaveCommentsAlone() {
        val game = Game()
        val node = game.root.addMove(game.root.position.parseSan("e4")!!)
        node.comment = "The usual."
        val e5 = node.position.parseSan("e5")!!
        val nf3 = node.position.play(e5).parseSan("Nf3")!!
        StoredEvals.write(node, PositionEval(Score.Centipawns(32), Score.Mate(-4), listOf(e5, nf3)))
        StoredEvals.write(game.root, PositionEval(Score.Centipawns(15), null, listOf(game.root.position.parseSan("e4")!!)))

        val again = Pgn.parse(Pgn.write(game)).single().game
        val read = StoredEvals.read(again.mainLine()[0])!!
        assertEquals(Score.Centipawns(32), read.best)
        assertEquals(Score.Mate(-4), read.second)
        assertEquals(listOf("e7e5", "g1f3"), read.pv.map { it.toUci() })
        assertEquals("The usual.", CommentCommands.text(again.mainLine()[0].comment))
        assertEquals(null, StoredEvals.read(again.root)!!.second)
        assertEquals("0.32", StoredEvals.formatScore(Score.Centipawns(32)))
        assertEquals(Score.Centipawns(-150), StoredEvals.parseScore("-1.5"))
    }
}
