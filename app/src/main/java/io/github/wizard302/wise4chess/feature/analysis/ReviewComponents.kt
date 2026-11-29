package io.github.wizard302.wise4chess.feature.analysis

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import io.github.wizard302.wise4chess.R
import io.github.wizard302.wise4chess.core.analysis.Explanation
import io.github.wizard302.wise4chess.core.analysis.GameReview
import io.github.wizard302.wise4chess.core.analysis.MoveClass
import io.github.wizard302.wise4chess.core.analysis.MoveReview
import io.github.wizard302.wise4chess.core.chess.GameNode
import io.github.wizard302.wise4chess.core.chess.PieceType
import io.github.wizard302.wise4chess.core.chess.Side
import io.github.wizard302.wise4chess.core.chess.toSan
import io.github.wizard302.wise4chess.core.ui.R as UiR
import java.util.Locale

/** How a verdict looks: its colour, and a short mark or an icon. Our own palette and set. */
class MoveClassStyle(val color: Color, val label: Int, val text: String = "", val icon: Int? = null)

fun styleOf(moveClass: MoveClass): MoveClassStyle = when (moveClass) {
    MoveClass.BRILLIANT -> MoveClassStyle(Color(0xFF9466D6), R.string.class_brilliant, text = "!!")
    MoveClass.GREAT -> MoveClassStyle(Color(0xFF4C8BD9), R.string.class_great, text = "!")
    MoveClass.BEST -> MoveClassStyle(Color(0xFF4E9F4B), R.string.class_best, icon = UiR.drawable.ic_star)
    MoveClass.EXCELLENT -> MoveClassStyle(Color(0xFF6FAE52), R.string.class_excellent, icon = UiR.drawable.ic_thumb_up)
    MoveClass.GOOD -> MoveClassStyle(Color(0xFF889B80), R.string.class_good, icon = UiR.drawable.ic_check)
    MoveClass.BOOK -> MoveClassStyle(Color(0xFF9C8466), R.string.class_book, icon = UiR.drawable.ic_menu_book)
    MoveClass.INACCURACY -> MoveClassStyle(Color(0xFFD9AE38), R.string.class_inaccuracy, text = "?!")
    MoveClass.MISTAKE -> MoveClassStyle(Color(0xFFE0823A), R.string.class_mistake, text = "?")
    MoveClass.MISS -> MoveClassStyle(Color(0xFFD4607A), R.string.class_miss, icon = UiR.drawable.ic_close)
    MoveClass.BLUNDER -> MoveClassStyle(Color(0xFFD2443A), R.string.class_blunder, text = "??")
}

/** The verdict as a small round mark, for the move list and the summary. */
@Composable
fun ClassBadge(moveClass: MoveClass, size: Int = 16) {
    val style = styleOf(moveClass)
    Box(
        Modifier.size(size.dp).clip(CircleShape).background(style.color),
        contentAlignment = Alignment.Center,
    ) {
        if (style.icon != null) {
            Icon(painterResource(style.icon), contentDescription = null, tint = Color.White, modifier = Modifier.size((size * 0.68f).dp))
        } else {
            Text(
                style.text,
                color = Color.White,
                fontWeight = FontWeight.Bold,
                fontSize = (size * if (style.text.length > 1) 0.5f else 0.62f).sp,
                lineHeight = (size * 0.7f).sp,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun formatAccuracy(value: Double?): String =
    value?.let { String.format(Locale.getDefault(), "%.1f", it) } ?: "–"

/** Accuracy of both sides, the evaluation graph and what to do with the review. */
@Composable
fun ReviewSummary(
    review: GameReview,
    current: GameNode,
    onSelectPly: (Int) -> Unit,
    onDetails: () -> Unit,
    onPractice: () -> Unit,
    onFinish: () -> Unit,
) {
    Column(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                stringResource(R.string.review_accuracy),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            AccuracyChip(Side.WHITE, formatAccuracy(review.whiteAccuracy))
            Spacer(Modifier.width(8.dp))
            AccuracyChip(Side.BLACK, formatAccuracy(review.blackAccuracy))
        }
        Spacer(Modifier.height(6.dp))
        EvalGraph(review, current, onSelectPly, Modifier.fillMaxWidth().height(56.dp))
        if (!review.complete) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    stringResource(R.string.review_incomplete, review.moves.size, review.mainLineMoves),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.weight(1f),
                )
                TextButton(onClick = onFinish) { Text(stringResource(R.string.review_continue)) }
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 6.dp)) {
            OutlinedButton(onClick = onDetails, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.review_details), maxLines = 1)
            }
            OutlinedButton(onClick = onPractice, modifier = Modifier.weight(1f)) {
                Text(stringResource(R.string.review_practice), maxLines = 1)
            }
        }
    }
}

@Composable
private fun AccuracyChip(side: Side, text: String) {
    val white = side == Side.WHITE
    Text(
        text,
        modifier = Modifier
            .clip(RoundedCornerShape(6.dp))
            .background(if (white) Color(0xFFF1F1EE) else Color(0xFF3A3D3A))
            .padding(horizontal = 10.dp, vertical = 3.dp),
        color = if (white) Color(0xFF1B1E1B) else Color(0xFFF1F1EE),
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.Bold,
    )
}

/**
 * White's chances over the game: the light area grows as White gets better. Mistakes are
 * marked with their colour; a tap goes to that move.
 */
@Composable
fun EvalGraph(review: GameReview, current: GameNode, onSelectPly: (Int) -> Unit, modifier: Modifier) {
    val points = review.whiteWinPercents
    val total = review.mainLineMoves
    val currentPly = if (current.isMainLine) current.ply else -1
    val marker = MaterialTheme.colorScheme.primary
    Canvas(
        modifier
            .clip(RoundedCornerShape(6.dp))
            .background(Color(0xFF2C2F2C))
            .pointerInput(total) {
                detectTapGestures { offset ->
                    if (total > 0) onSelectPly(((offset.x / size.width) * total).let { Math.round(it) }.coerceIn(0, total))
                }
            },
    ) {
        if (points.isEmpty() || total == 0) return@Canvas
        val step = size.width / total
        fun y(percent: Double) = (size.height * (1 - percent / 100)).toFloat()
        val area = Path().apply {
            moveTo(0f, size.height)
            points.forEachIndexed { index, percent -> lineTo(index * step, y(percent)) }
            lineTo((points.size - 1) * step, size.height)
            close()
        }
        drawPath(area, Color(0xFFE9E9E4))
        drawLine(Color(0x66888888), Offset(0f, size.height / 2), Offset(size.width, size.height / 2), strokeWidth = 1.dp.toPx())
        review.moves.forEachIndexed { index, move ->
            if (move.moveClass == MoveClass.MISTAKE || move.moveClass == MoveClass.BLUNDER || move.moveClass == MoveClass.MISS) {
                drawCircle(styleOf(move.moveClass).color, 3.dp.toPx(), Offset((index + 1) * step, y(points[index + 1])))
            }
        }
        if (currentPly in 0..total) {
            val x = currentPly * step
            drawRect(marker, Offset(x - 1.dp.toPx(), 0f), Size(2.dp.toPx(), size.height))
        }
    }
}

/** What there is to say about the move on the board. */
@Composable
fun ExplanationCard(reviewed: MoveReview, openingName: String?, onBest: () -> Unit) {
    val style = styleOf(reviewed.moveClass)
    val node = reviewed.node
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            ClassBadge(reviewed.moveClass, size = 22)
            Spacer(Modifier.width(8.dp))
            Text(
                stringResource(R.string.review_verdict, node.san ?: "", stringResource(style.label)),
                style = MaterialTheme.typography.titleSmall,
                color = style.color,
                fontWeight = FontWeight.Bold,
            )
        }
        Text(
            explanationText(reviewed, openingName),
            modifier = Modifier.padding(top = 2.dp),
            style = MaterialTheme.typography.bodyMedium,
        )
        val best = reviewed.bestMove
        val worse = reviewed.moveClass in BAD_CLASSES || reviewed.moveClass == MoveClass.GOOD || reviewed.moveClass == MoveClass.EXCELLENT
        if (best != null && !reviewed.playedBest && worse) {
            val san = node.parent!!.position.toSan(best)
            Text(
                stringResource(R.string.review_better, san),
                modifier = Modifier
                    .padding(top = 4.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable(onClick = onBest)
                    .padding(vertical = 4.dp),
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.primary,
            )
        }
    }
}

private val BAD_CLASSES = setOf(MoveClass.INACCURACY, MoveClass.MISTAKE, MoveClass.MISS, MoveClass.BLUNDER)

@Composable
private fun pieceName(type: PieceType): String = stringResource(
    when (type) {
        PieceType.PAWN -> R.string.piece_pawn
        PieceType.KNIGHT -> R.string.piece_knight
        PieceType.BISHOP -> R.string.piece_bishop
        PieceType.ROOK -> R.string.piece_rook
        PieceType.QUEEN -> R.string.piece_queen
        PieceType.KING -> R.string.piece_king
    },
)

/** The explanation as one or two sentences. */
@Composable
fun explanationText(reviewed: MoveReview, openingName: String?): String {
    val reason = when (val explanation = reviewed.explanation) {
        Explanation.Forced -> stringResource(R.string.explain_forced)
        Explanation.Checkmate -> stringResource(R.string.explain_checkmate)
        is Explanation.MateAhead -> pluralStringResource(R.plurals.explain_mate_ahead, explanation.moves, explanation.moves)
        is Explanation.AllowsMate -> pluralStringResource(R.plurals.explain_allows_mate, explanation.moves, explanation.moves)
        is Explanation.MissedMate -> pluralStringResource(R.plurals.explain_missed_mate, explanation.moves, explanation.moves)
        is Explanation.Hangs -> stringResource(R.string.explain_hangs, pieceName(explanation.piece))
        is Explanation.AllowsFork -> stringResource(R.string.explain_allows_fork)
        is Explanation.MissedFork -> stringResource(R.string.explain_missed_fork)
        is Explanation.MissedCapture -> stringResource(R.string.explain_missed_capture, pieceName(explanation.piece))
        is Explanation.Fork -> stringResource(R.string.explain_fork)
        is Explanation.WinsMaterial -> stringResource(R.string.explain_wins_material, pieceName(explanation.piece))
        Explanation.Sacrifice -> stringResource(R.string.explain_sacrifice)
        Explanation.OnlyMove -> stringResource(R.string.explain_only_move)
        null -> null
    }
    val fallback = when (reviewed.moveClass) {
        MoveClass.BOOK -> openingName?.let { stringResource(R.string.explain_book_named, it) } ?: stringResource(R.string.explain_book)
        MoveClass.BEST, MoveClass.GREAT, MoveClass.BRILLIANT -> stringResource(R.string.explain_best)
        MoveClass.EXCELLENT, MoveClass.GOOD -> stringResource(R.string.explain_good)
        MoveClass.MISS -> stringResource(R.string.explain_advantage_lost)
        else -> null
    }
    // After a bad move, say where the game stands now.
    val standing = if (reviewed.moveClass in BAD_CLASSES && reviewed.moveClass != MoveClass.MISS) {
        stringResource(
            when {
                reviewed.winAfter >= 80 -> R.string.explain_now_winning
                reviewed.winAfter >= 60 -> R.string.explain_now_better
                reviewed.winAfter >= 40 -> R.string.explain_now_equal
                reviewed.winAfter >= 20 -> R.string.explain_now_worse
                else -> R.string.explain_now_losing
            },
        )
    } else {
        null
    }
    return listOfNotNull(reason ?: fallback, standing).joinToString(" ")
}

/** Shown instead of the engine's lines while a review runs. */
@Composable
fun ReviewProgressPanel(done: Int, total: Int, onCancel: () -> Unit) {
    Column(Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainerLow)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 48.dp).padding(start = 12.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.review_progress, done, total),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onCancel) {
                Icon(painterResource(UiR.drawable.ic_close), stringResource(R.string.review_cancel))
            }
        }
        LinearProgressIndicator(
            progress = { if (total == 0) 0f else done.toFloat() / total },
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

/** The task and the outcome while retrying the mistakes. */
@Composable
fun PracticePanel(practice: PracticeUi) {
    Column(
        Modifier
            .fillMaxWidth()
            .background(MaterialTheme.colorScheme.surfaceContainerLow)
            .heightIn(min = 72.dp)
            .padding(horizontal = 16.dp, vertical = 10.dp),
    ) {
        val sideName = stringResource(if (practice.side == Side.WHITE) R.string.side_white else R.string.side_black)
        when {
            practice.total == 0 -> Text(stringResource(R.string.practice_none, sideName), style = MaterialTheme.typography.titleMedium)
            practice.finished -> Text(
                stringResource(R.string.practice_done, practice.solved, practice.total),
                style = MaterialTheme.typography.titleMedium,
            )
            else -> {
                Text(
                    stringResource(R.string.practice_title, practice.index + 1, practice.total),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val answer = practice.answer ?: ""
                val (text, color) = when (practice.status) {
                    PracticeStatus.THINKING -> stringResource(R.string.practice_find, practice.mistake) to MaterialTheme.colorScheme.onSurface
                    PracticeStatus.CHECKING -> stringResource(R.string.practice_checking) to MaterialTheme.colorScheme.onSurfaceVariant
                    PracticeStatus.WRONG -> stringResource(R.string.practice_wrong, answer) to styleOf(MoveClass.MISTAKE).color
                    PracticeStatus.RIGHT -> stringResource(R.string.practice_right, answer) to styleOf(MoveClass.BEST).color
                    PracticeStatus.SHOWN -> stringResource(R.string.practice_shown, answer) to MaterialTheme.colorScheme.onSurface
                }
                Text(text, style = MaterialTheme.typography.titleMedium, color = color)
            }
        }
    }
}

/** How many moves of each kind each side made. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ClassCountsSheet(review: GameReview, onDismiss: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.padding(horizontal = 20.dp).padding(bottom = 24.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.review_details), style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
                AccuracyChip(Side.WHITE, formatAccuracy(review.whiteAccuracy))
                Spacer(Modifier.width(8.dp))
                AccuracyChip(Side.BLACK, formatAccuracy(review.blackAccuracy))
            }
            Spacer(Modifier.height(12.dp))
            for (moveClass in MoveClass.entries) {
                Row(Modifier.fillMaxWidth().padding(vertical = 5.dp), verticalAlignment = Alignment.CenterVertically) {
                    ClassBadge(moveClass, size = 22)
                    Spacer(Modifier.width(12.dp))
                    Text(stringResource(styleOf(moveClass).label), modifier = Modifier.weight(1f), style = MaterialTheme.typography.bodyLarge)
                    CountCell(review.count(Side.WHITE, moveClass), styleOf(moveClass).color)
                    CountCell(review.count(Side.BLACK, moveClass), styleOf(moveClass).color)
                }
            }
        }
    }
}

@Composable
private fun CountCell(count: Int, color: Color) {
    Text(
        count.toString(),
        modifier = Modifier.width(56.dp),
        textAlign = TextAlign.Center,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        color = if (count > 0) color else MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f),
    )
}
