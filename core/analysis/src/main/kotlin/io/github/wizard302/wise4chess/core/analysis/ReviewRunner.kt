package io.github.wizard302.wise4chess.core.analysis

import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.chess.Position
import io.github.wizard302.wise4chess.core.engine.Bound
import io.github.wizard302.wise4chess.core.engine.EngineLine
import io.github.wizard302.wise4chess.core.engine.EnginePosition
import io.github.wizard302.wise4chess.core.engine.SearchLimits
import io.github.wizard302.wise4chess.core.engine.SearchUpdate
import io.github.wizard302.wise4chess.core.engine.UciEngine
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow

/**
 * Evaluates the positions of a game with an engine, one after the other, at full strength
 * and with the two best lines: the second tells whether the best move was the only one.
 */
class ReviewRunner(private val engine: UciEngine, private val millisPerPosition: Long) {
    /**
     * Searches the positions reached after `plies[i]` moves of [moves] from [start] and
     * emits each one's result as it is found. Positions where the engine says nothing are skipped.
     */
    fun evaluate(start: Position, moves: List<Move>, plies: List<Int>): Flow<Pair<Int, PositionEval>> = flow {
        engine.setStrength(null)
        for (ply in plies) {
            val position = EnginePosition(start, moves.take(ply))
            val lines = HashMap<Int, EngineLine>()
            engine.search(position, SearchLimits(moveTimeMillis = millisPerPosition), multiPv = 2).collect { update ->
                if (update is SearchUpdate.Info && update.line.pv.isNotEmpty()) {
                    val known = lines[update.line.multiPv]
                    // A bound from a search that failed high or low only replaces another bound.
                    if (known == null || update.line.bound == Bound.EXACT || known.bound != Bound.EXACT) {
                        lines[update.line.multiPv] = update.line
                    }
                }
            }
            val best = lines[1] ?: continue
            val side = position.current.sideToMove
            emit(
                ply to PositionEval(
                    best = best.score.forWhite(side),
                    second = lines[2]?.score?.forWhite(side),
                    pv = best.pv.take(StoredEvals.LINE_PLIES),
                ),
            )
        }
    }
}
