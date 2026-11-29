package io.github.wizard302.wise4chess.ui

import androidx.compose.ui.graphics.Color
import io.github.wizard302.wise4chess.core.chess.Move
import io.github.wizard302.wise4chess.core.ui.board.BoardArrow

/** Best suggestion in green, the alternatives quieter and thinner. */
private val ARROW_COLORS = listOf(Color(0xD92E9E48), Color(0xB33D7FC4), Color(0x8C3D7FC4))
private val ARROW_WIDTHS = listOf(0.18f, 0.13f, 0.1f)

/** Arrows for the engine's suggested [moves], best first; the best one is drawn on top. */
fun engineArrows(moves: List<Move>): List<BoardArrow> =
    moves.mapIndexed { index, move ->
        val style = index.coerceAtMost(ARROW_COLORS.lastIndex)
        BoardArrow(move.from, move.to, ARROW_COLORS[style], ARROW_WIDTHS[style])
    }.asReversed()
