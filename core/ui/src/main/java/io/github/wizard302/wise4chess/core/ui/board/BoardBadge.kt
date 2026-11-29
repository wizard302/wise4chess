package io.github.wizard302.wise4chess.core.ui.board

import androidx.compose.runtime.Immutable
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.graphics.painter.Painter
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import io.github.wizard302.wise4chess.core.chess.Square

/**
 * A round mark in the corner of a square, such as the verdict on the move that landed there.
 * It shows [text] or, if given, [icon], in white on [color].
 */
@Immutable
class BoardBadge(val square: Square, val color: Color, val text: String = "", val icon: Painter? = null)

internal fun DrawScope.drawBadge(badge: BoardBadge, geometry: BoardGeometry, textMeasurer: TextMeasurer) {
    val sq = geometry.square
    val radius = sq * 0.21f
    val corner = geometry.topLeft(badge.square.index) + Offset(sq * 0.88f, sq * 0.12f)
    // Kept on the board at its edges.
    val center = Offset(corner.x.coerceAtMost(size.width - radius), corner.y.coerceAtLeast(radius))
    drawCircle(Color.Black.copy(alpha = 0.25f), radius * 1.08f, center + Offset(0f, radius * 0.08f))
    drawCircle(badge.color, radius, center)
    val icon = badge.icon
    if (icon != null) {
        val side = radius * 1.3f
        translate(center.x - side / 2, center.y - side / 2) {
            with(icon) { draw(Size(side, side), colorFilter = ColorFilter.tint(Color.White)) }
        }
    } else if (badge.text.isNotEmpty()) {
        val style = TextStyle(fontSize = (radius * (if (badge.text.length > 1) 0.95f else 1.15f)).toSp(), fontWeight = FontWeight.Bold)
        val measured = textMeasurer.measure(badge.text, style)
        drawText(measured, Color.White, center - Offset(measured.size.width / 2f, measured.size.height / 2f))
    }
}
