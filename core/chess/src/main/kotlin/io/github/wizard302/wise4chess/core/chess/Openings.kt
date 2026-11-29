package io.github.wizard302.wise4chess.core.chess

import java.io.BufferedReader
import java.io.Reader

/** A named opening: its ECO code and English name, e.g. "C65", "Ruy Lopez: Berlin Defense". */
data class Opening(val eco: String, val name: String)

/**
 * Opening names by position, from the Lichess opening data set. A game is classified by the
 * last position on its way that has a name, so transpositions find their name too.
 */
class Openings private constructor(
    private val byPosition: Map<Long, Opening>,
    /** Lines of the source that could not be read or played. */
    val skippedLines: Int,
) {
    /** Number of named positions. */
    val size: Int get() = byPosition.size

    /** The name of exactly this position, if it has one. */
    operator fun get(position: Position): Opening? = byPosition[position.hash]

    /** The opening reached at [node]: the name of the nearest named position on the way there. */
    fun classify(node: GameNode): Opening? {
        var current: GameNode? = node
        while (current != null) {
            byPosition[current.position.hash]?.let { return it }
            current = current.parent
        }
        return null
    }

    companion object {
        val EMPTY = Openings(emptyMap(), 0)

        /**
         * Reads lines of "ECO<TAB>name<TAB>moves in SAN". Lines that cannot be played are
         * skipped. When several names share a position the one with the shortest line wins, as
         * each name in the data set has a unique shortest line.
         */
        fun read(reader: Reader): Openings {
            val found = HashMap<Long, Pair<Opening, Int>>()
            var skipped = 0
            (reader as? BufferedReader ?: BufferedReader(reader)).useLines { lines ->
                for (line in lines) {
                    val fields = line.split('\t')
                    if (line.isBlank()) continue
                    if (fields.size != 3) {
                        skipped++
                        continue
                    }
                    var position = Position.START
                    var plies = 0
                    var legal = true
                    for (word in fields[2].split(' ')) {
                        if (word.isEmpty() || word.last() == '.') continue
                        val move = position.parseSan(word)
                        if (move == null) {
                            legal = false
                            break
                        }
                        position = position.play(move)
                        plies++
                    }
                    if (!legal || plies == 0) {
                        skipped++
                        continue
                    }
                    val known = found[position.hash]
                    if (known == null || plies < known.second) found[position.hash] = Opening(fields[0], fields[1]) to plies
                }
            }
            return Openings(found.mapValues { it.value.first }, skipped)
        }
    }
}
