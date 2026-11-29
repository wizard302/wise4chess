package io.github.wizard302.wise4chess.core.chess

import java.io.StringReader
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class OpeningsTest {
    private val openings = Openings.read(
        StringReader(
            """
            C20	King's Pawn Game	1. e4 e5
            C44	King's Pawn Game: Tayler Opening	1. e4 e5 2. Nf3 Nc6 3. Be2
            C60	Ruy Lopez	1. e4 e5 2. Nf3 Nc6 3. Bb5
            C65	Ruy Lopez: Berlin Defense	1. e4 e5 2. Nf3 Nc6 3. Bb5 Nf6
            C65	Ruy Lopez: Berlin Defense, Longer Name	1. Nf3 Nc6 2. e4 e5 3. Bb5 Nf6 4. Nc3 Nf6??
            A00	Broken	1. e4 e4
            not a line
            """.trimIndent(),
        ),
    )

    private fun gameOf(vararg sans: String): GameNode {
        var node = Game().root
        for (san in sans) node = node.addMove(node.position.parseSan(san)!!)
        return node
    }

    @Test
    fun theLastNamedPositionOnTheWayGivesTheName() {
        assertEquals(Opening("C65", "Ruy Lopez: Berlin Defense"), openings.classify(gameOf("e4", "e5", "Nf3", "Nc6", "Bb5", "Nf6", "O-O")))
        assertEquals("Ruy Lopez", openings.classify(gameOf("e4", "e5", "Nf3", "Nc6", "Bb5", "a6"))?.name)
        assertEquals("King's Pawn Game", openings.classify(gameOf("e4", "e5", "Nf3"))?.name)
        assertNull(openings.classify(gameOf("d4")))
        assertNull(openings.classify(Game().root))
    }

    @Test
    fun transpositionsFindTheirName() {
        assertEquals("Ruy Lopez", openings.classify(gameOf("Nf3", "Nc6", "e4", "e5", "Bb5"))?.name)
    }

    @Test
    fun unplayableLinesAreSkipped() {
        // Two broken lines and one that is not tab separated; the line with a bad last move counts as broken too.
        assertEquals(3, openings.skippedLines)
        assertEquals(4, openings.size)
    }
}
