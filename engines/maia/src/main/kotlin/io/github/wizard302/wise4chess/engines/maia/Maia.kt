package io.github.wizard302.wise4chess.engines.maia

import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.chess.parseUci
import io.github.wizard302.wise4chess.core.engine.UciEngine
import io.github.wizard302.wise4chess.core.engine.UciTransport
import java.io.Closeable
import java.io.File
import java.io.IOException
import java.util.concurrent.LinkedBlockingQueue
import kotlin.math.exp
import kotlin.math.roundToInt
import kotlin.random.Random

/** A move and how likely a player of the given rating is to choose it. */
data class MaiaMove(val move: Move, val probability: Double)

/**
 * What Maia expects of a player in a position: their moves, most likely first, and how the
 * game tends to end from here, all from the side to move's point of view.
 */
data class MaiaPrediction(val moves: List<MaiaMove>, val win: Double, val draw: Double, val loss: Double)

/** Maia-3, a network that plays like a human of a given rating (CSSLab, University of Toronto). */
class Maia(private val network: MaiaNetwork) : Closeable {
    /**
     * Predicts the move after [positions], the game so far with the position to move in last.
     * Earlier positions matter: the network looks at the last few to see how play has gone.
     */
    fun predict(positions: List<Position>, selfElo: Int, oppoElo: Int): MaiaPrediction {
        val position = positions.last()
        val legal = position.legalMoves
        if (legal.isEmpty()) return MaiaPrediction(emptyList(), 0.0, 1.0, 0.0)
        val output = network.evaluate(MaiaInput.features(positions, network.config.history), selfElo, oppoElo)
        val logits = legal.map { output.policy[MaiaMoves.indexOf(position, it)].toDouble() }
        val probabilities = softmax(logits)
        val moves = legal.indices.map { MaiaMove(legal[it], probabilities[it]) }.sortedByDescending { it.probability }
        val (loss, draw, win) = softmax(output.value.map { it.toDouble() })
        return MaiaPrediction(moves, win, draw, loss)
    }

    override fun close() = network.close()

    companion object {
        /** Ratings the app offers; the network itself takes anything from 0 to 5000. */
        val ELO_RANGE = 600..2600
        const val DEFAULT_ELO = 1500

        /** Loads the network in [file]. Throws [IOException] if it is not a Maia-3 checkpoint. */
        fun load(file: File, threads: Int = 1): Maia = Maia(MaiaNetwork(file, threads))

        /**
         * Starts Maia behind a UCI connection, so that it can stand in for any engine. The
         * network is loaded on the first command; if that fails, the engine simply stops.
         */
        fun launch(file: File, threads: Int = 1): UciEngine = UciEngine(MaiaTransport { load(file, threads) })

        /** The positions of a game from [start] through [moves]. */
        fun positions(start: Position, moves: List<Move>): List<Position> {
            val result = ArrayList<Position>(moves.size + 1)
            var position = start
            result.add(position)
            for (move in moves) {
                position = position.play(move)
                result.add(position)
            }
            return result
        }

        private fun softmax(values: List<Double>): List<Double> {
            val top = values.max()
            val e = values.map { exp(it - top) }
            val total = e.sum()
            return e.map { it / total }
        }
    }
}

/**
 * Speaks UCI for Maia without a process in between. "go" answers at once with Maia's most
 * likely moves as MultiPV lines and the most likely one as the best move. In the opening it
 * picks among the moves players often choose, so that games do not all go the same way.
 */
internal class MaiaTransport(
    private val random: Random = Random.Default,
    private val loader: () -> Maia,
) : UciTransport {
    private val output = LinkedBlockingQueue<String>()
    private var maia: Maia? = null
    private var positions: List<Position> = listOf(Position.START)
    private var elo = Maia.DEFAULT_ELO
    private var multiPv = 1
    private var variety = true
    private var waitingForStop: String? = null
    private var closed = false

    constructor(loader: () -> Maia) : this(Random.Default, loader)

    @Synchronized
    override fun writeLine(line: String) {
        if (closed) throw IOException("The engine has been closed")
        val tokens = line.trim().split(WHITESPACE)
        when (tokens.firstOrNull()) {
            "uci" -> {
                output.put("id name Maia-3")
                output.put("id author CSSLab, University of Toronto")
                output.put("option name UCI_LimitStrength type check default true")
                output.put("option name UCI_Elo type spin default ${Maia.DEFAULT_ELO} min ${Maia.ELO_RANGE.first} max ${Maia.ELO_RANGE.last}")
                output.put("option name MultiPV type spin default 1 min 1 max 20")
                output.put("option name UCI_Chess960 type check default false")
                output.put("option name OpeningVariety type check default true")
                output.put("uciok")
            }
            "isready" -> if (ensureLoaded()) output.put("readyok")
            "setoption" -> setOption(tokens)
            "ucinewgame" -> positions = listOf(Position.START)
            "position" -> setPosition(tokens)
            "go" -> if (ensureLoaded()) go(tokens)
            "stop" -> waitingForStop?.let {
                output.put(it)
                waitingForStop = null
            }
            "quit" -> close()
        }
    }

    override fun readLine(): String? {
        val line = output.take()
        return if (line === END) null else line
    }

    @Synchronized
    override fun close() {
        if (closed) return
        closed = true
        maia?.close()
        maia = null
        output.put(END)
    }

    private fun ensureLoaded(): Boolean {
        if (maia != null) return true
        return try {
            maia = loader()
            true
        } catch (_: IOException) {
            close()
            false
        } catch (_: UnsatisfiedLinkError) {
            close()
            false
        }
    }

    private fun setOption(tokens: List<String>) {
        val nameAt = tokens.indexOf("name")
        val valueAt = tokens.indexOf("value")
        if (nameAt < 0 || valueAt < nameAt) return
        val name = tokens.subList(nameAt + 1, valueAt).joinToString(" ").lowercase()
        val value = tokens.drop(valueAt + 1).joinToString(" ")
        when (name) {
            "uci_elo" -> value.toIntOrNull()?.let { elo = it.coerceIn(Maia.ELO_RANGE) }
            "multipv" -> value.toIntOrNull()?.let { multiPv = it.coerceIn(1, 20) }
            "openingvariety" -> variety = value.equals("true", ignoreCase = true)
        }
    }

    private fun setPosition(tokens: List<String>) {
        var index = 1
        val start = when (tokens.getOrNull(index)) {
            "startpos" -> {
                index++
                Position.START
            }
            "fen" -> {
                index++
                val from = index
                while (index < tokens.size && tokens[index] != "moves") index++
                Position.fromFenOrNull(tokens.subList(from, index).joinToString(" ")) ?: return
            }
            else -> return
        }
        val list = arrayListOf(start)
        if (tokens.getOrNull(index) == "moves") {
            for (text in tokens.drop(index + 1)) {
                val move = list.last().parseUci(text) ?: return
                list.add(list.last().play(move))
            }
        }
        positions = list
    }

    private fun go(tokens: List<String>) {
        val position = positions.last()
        val prediction = maia!!.predict(positions, elo, elo)
        // Maia has no search; its own expectation of the result stands in for a score.
        val score = ((prediction.win - prediction.loss) * 1000).roundToInt()
        prediction.moves.take(multiPv).forEachIndexed { rank, candidate ->
            output.put("info depth 1 multipv ${rank + 1} score cp $score nodes 1 pv ${candidate.move.toUci(chess960 = true)}")
        }
        val chosen = choose(position, prediction)
        val best = "bestmove " + (chosen?.toUci(chess960 = true) ?: "0000")
        if ("infinite" in tokens) waitingForStop = best else output.put(best)
    }

    private fun choose(position: Position, prediction: MaiaPrediction): Move? {
        val likely = prediction.moves.firstOrNull() ?: return null
        if (!variety || position.fullmoveNumber > VARIETY_MOVES) return likely.move
        val candidates = prediction.moves.filter { it.probability >= VARIETY_SHARE }
        var pick = random.nextDouble() * candidates.sumOf { it.probability }
        for (candidate in candidates) {
            pick -= candidate.probability
            if (pick <= 0) return candidate.move
        }
        return likely.move
    }

    private companion object {
        val WHITESPACE = Regex("\\s+")
        val END = String(charArrayOf('\u0000'))

        /** Moves of the opening in which Maia varies its choice … */
        const val VARIETY_MOVES = 6

        /** … among the moves at least this share of players would make. */
        const val VARIETY_SHARE = 0.1
    }
}
