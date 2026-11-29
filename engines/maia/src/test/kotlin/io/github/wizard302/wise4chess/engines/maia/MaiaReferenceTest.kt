package io.github.wizard302.wise4chess.engines.maia

import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.parseUci
import java.io.File
import kotlin.math.abs
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.float
import kotlinx.serialization.json.int
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assume.assumeTrue
import org.junit.Test

/**
 * Checks our C++ network against Maia-3's own PyTorch code. The reference files come from
 * tools/maia3/reference.py: two tiny networks with random weights (one for each way the
 * attention bias is generated) always, the real ones when WISE4CHESS_MAIA_DIR has them.
 */
class MaiaReferenceTest {
    private val resources = File("src/test/resources/maia")

    @Test
    fun tinyNetworkWithMeanBias() = check(File(resources, "tiny-mean.pt"), File(resources, "tiny-mean.json"))

    @Test
    fun tinyNetworkWithPerSquareBias() = check(File(resources, "tiny-squares.pt"), File(resources, "tiny-squares.json"))

    @Test
    fun maia5m() = real("maia3-5m")

    @Test
    fun maia23m() = real("maia3-23m")

    @Test
    fun maia79m() = real("maia3-79m")

    private fun real(name: String) {
        val dir = System.getenv("WISE4CHESS_MAIA_DIR")
        val weights = dir?.let { File(it, "$name.pt") }
        assumeTrue("WISE4CHESS_MAIA_DIR has no $name.pt", weights != null && weights.isFile)
        check(weights!!, File(resources, "$name.json"))
    }

    private fun check(weights: File, reference: File) {
        val cases = Json.parseToJsonElement(reference.readText()).jsonObject.getValue("cases").jsonArray
        MaiaNetwork(weights, threads = 2).use { network ->
            for (element in cases) {
                val case = element.jsonObject
                val label = "${weights.name} ${case["start"]} ${case["moves"]}"
                val positions = positions(case)
                val position = positions.last()

                val features = MaiaInput.features(positions, network.config.history)
                val expectedFeatures = case.getValue("features").jsonArray.map { it.jsonPrimitive.int }
                assertEquals(label, expectedFeatures, features.indices.filter { features[it] != 0f })

                val output = network.evaluate(features, case.int("selfElo"), case.int("oppoElo"))
                val wdl = case.getValue("wdl").jsonArray.map { it.jsonPrimitive.float }
                for (i in 0 until 3) assertClose("$label value $i", wdl[i], output.value[i])

                val legal = case.getValue("legal").jsonObject
                assertEquals(label, legal.keys, position.legalMoves.map { it.toUci() }.toSet())
                for ((uci, logit) in legal) {
                    val move = position.parseUci(uci)!!
                    assertClose("$label $uci", logit.jsonPrimitive.float, output.policy[MaiaMoves.indexOf(position, move)])
                }
            }
        }
    }

    private fun positions(case: JsonObject): List<Position> {
        val start = case.getValue("start").jsonPrimitive.content
        val list = arrayListOf(if (start == "startpos") Position.START else Position.fromFen(start))
        for (uci in case.getValue("moves").jsonArray) list.add(list.last().play(list.last().parseUci(uci.jsonPrimitive.content)!!))
        return list
    }

    private fun JsonObject.int(key: String) = getValue(key).jsonPrimitive.int

    private fun assertClose(label: String, expected: Float, actual: Float) {
        assertTrue("$label: expected $expected, got $actual", abs(expected - actual) <= 2e-3f + 1e-3f * abs(expected))
    }
}
