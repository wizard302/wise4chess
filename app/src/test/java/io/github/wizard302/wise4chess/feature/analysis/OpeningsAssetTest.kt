package io.github.wizard302.wise4chess.feature.analysis

import io.github.wizard302.wise4chess.core.chess.Game
import io.github.wizard302.wise4chess.core.chess.Openings
import io.github.wizard302.wise4chess.core.chess.parseSan
import java.io.File
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** The opening names shipped in the app (tools/openings/fetch.py). */
class OpeningsAssetTest {
    private val openings = File("src/main/assets/openings.tsv").reader().use(Openings::read)

    @Test
    fun everyLineOfTheDataSetIsPlayable() {
        assertEquals(0, openings.skippedLines)
        assertTrue("named positions: ${openings.size}", openings.size > 3000)
    }

    @Test
    fun aWellKnownOpeningIsFound() {
        var node = Game().root
        for (san in listOf("e4", "c5", "Nf3", "d6", "d4", "cxd4", "Nxd4", "Nf6", "Nc3", "a6")) {
            node = node.addMove(node.position.parseSan(san)!!)
        }
        val opening = openings.classify(node)!!
        assertEquals("B90", opening.eco)
        assertEquals("Sicilian Defense: Najdorf Variation", opening.name)
    }
}
