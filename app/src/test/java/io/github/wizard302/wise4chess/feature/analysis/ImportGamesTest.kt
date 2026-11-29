package io.github.wizard302.wise4chess.feature.analysis

import io.github.wizard302.wise4chess.core.chess.Position
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class ImportGamesTest {
    private fun games(text: String) = (importGames(text) as ImportResult.Games).games

    @Test
    fun aFenOpensAsAPosition() {
        val fen = "r1bqkbnr/pppp1ppp/2n5/4p3/4P3/5N2/PPPP1PPP/RNBQKB1R w KQkq - 2 3"
        val game = games("  $fen\n").single()
        assertEquals(Position.fromFen(fen), game.game.startPosition)
        assertTrue(game.game.root.children.isEmpty())
        assertFalse(game.game.chess960)
    }

    @Test
    fun aChess960FenIsRecognised() {
        val game = games("bbqnnrkr/pppppppp/8/8/8/8/PPPPPPPP/BBQNNRKR w HFhf - 0 1").single().game
        assertTrue(game.chess960)
    }

    @Test
    fun everyGameOfAFileIsRead() {
        val text = """
            [White "A"]
            [Black "B"]
            [Result "1-0"]

            1. e4 e5 2. Qh5 Nc6 3. Bc4 Nf6 4. Qxf7# 1-0

            [White "C"]
            [Black "D"]

            1. d4 d5 *
        """.trimIndent()
        val read = games(text)
        assertEquals(listOf("A", "C"), read.map { it.game.tags["White"] })
        assertEquals(7, read[0].game.mainLine().size)
    }

    @Test
    fun onlyTheFirstGamesOfALargeFileAreRead() {
        val text = (1..5).joinToString("\n\n") { "[Round \"$it\"]\n\n1. e4 *" }
        val result = importGames(java.io.StringReader(text), limit = 3) as ImportResult.Games
        assertEquals(3, result.games.size)
        assertTrue(result.truncated)
    }

    @Test
    fun aGameWithAnUnreadableMoveIsReadUpToIt() {
        val game = games("1. e4 e5 2. Nf9 Nc6 *").single()
        assertNotNull(game.error)
        assertEquals(2, game.game.mainLine().size)
    }

    @Test
    fun otherTextIsNotAGame() {
        assertEquals(ImportResult.NothingFound, importGames("https://example.com/some/page"))
        assertEquals(ImportResult.NothingFound, importGames(""))
    }
}
