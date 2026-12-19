package ca.pkay.rcloneexplorer.ui

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

internal enum class LogRowPosition {
    SINGLE,
    FIRST,
    MIDDLE,
    LAST,
}

internal fun logRowPosition(
    index: Int,
    count: Int,
): LogRowPosition =
    when {
        count <= 1 -> LogRowPosition.SINGLE
        index == 0 -> LogRowPosition.FIRST
        index == count - 1 -> LogRowPosition.LAST
        else -> LogRowPosition.MIDDLE
    }

private val LogCardCornerRadius = 10.dp

@Composable
internal fun logRowShape(position: LogRowPosition): Shape =
    when (position) {
        LogRowPosition.SINGLE -> {
            MaterialTheme.shapes.medium
        }

        LogRowPosition.FIRST -> {
            RoundedCornerShape(
                topStart = LogCardCornerRadius,
                topEnd = LogCardCornerRadius,
            )
        }

        LogRowPosition.MIDDLE -> {
            RoundedCornerShape(0.dp)
        }

        LogRowPosition.LAST -> {
            RoundedCornerShape(
                bottomStart = LogCardCornerRadius,
                bottomEnd = LogCardCornerRadius,
            )
        }
    }

/**
 * Draws the outer card border for rows inside a grouped list so adjacent rows share a continuous
 * 1dp outline instead of stacking independent card borders.
 */
internal fun Modifier.logGroupBorder(
    position: LogRowPosition,
    color: Color,
    cornerRadius: Dp = LogCardCornerRadius,
): Modifier =
    drawWithContent {
        drawContent()
        val strokeWidth = 1.dp.toPx()
        val inset = strokeWidth / 2f
        if (size.width <= strokeWidth || size.height <= strokeWidth) return@drawWithContent
        val radius = (cornerRadius.toPx() - inset).coerceAtLeast(0f)
        val path = buildBorderPath(position, size.width, size.height, inset, radius)
        drawPath(
            path = path,
            color = color,
            style =
                Stroke(
                    width = strokeWidth,
                    cap = StrokeCap.Butt,
                    join = StrokeJoin.Round,
                ),
        )
    }

@Suppress("LongParameterList")
private fun buildBorderPath(
    position: LogRowPosition,
    width: Float,
    height: Float,
    inset: Float,
    radius: Float,
): Path {
    val left = inset
    val top = inset
    val right = width - inset
    val bottom = height - inset
    val path = Path()
    when (position) {
        LogRowPosition.SINGLE -> {
            path.addRoundRect(
                RoundRect(
                    rect = Rect(left, top, right, bottom),
                    cornerRadius = CornerRadius(radius, radius),
                ),
            )
        }

        LogRowPosition.FIRST -> {
            appendFirstRow(path, left, top, right, bottom, radius)
        }

        LogRowPosition.MIDDLE -> {
            appendMiddleRow(path, left, right, height)
        }

        LogRowPosition.LAST -> {
            appendLastRow(path, left, top, right, bottom, radius)
        }
    }
    return path
}

@Suppress("LongParameterList")
private fun appendFirstRow(
    path: Path,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    radius: Float,
) {
    path.moveTo(left, bottom)
    path.lineTo(left, top + radius)
    path.arcTo(
        rect = Rect(left, top, left + 2 * radius, top + 2 * radius),
        startAngleDegrees = 180f,
        sweepAngleDegrees = 90f,
        forceMoveTo = false,
    )
    path.lineTo(right - radius, top)
    path.arcTo(
        rect = Rect(right - 2 * radius, top, right, top + 2 * radius),
        startAngleDegrees = 270f,
        sweepAngleDegrees = 90f,
        forceMoveTo = false,
    )
    path.lineTo(right, bottom)
}

private fun appendMiddleRow(
    path: Path,
    left: Float,
    right: Float,
    height: Float,
) {
    path.moveTo(left, 0f)
    path.lineTo(left, height)
    path.moveTo(right, 0f)
    path.lineTo(right, height)
}

@Suppress("LongParameterList")
private fun appendLastRow(
    path: Path,
    left: Float,
    top: Float,
    right: Float,
    bottom: Float,
    radius: Float,
) {
    path.moveTo(left, top)
    path.lineTo(left, bottom - radius)
    path.arcTo(
        rect = Rect(left, bottom - 2 * radius, left + 2 * radius, bottom),
        startAngleDegrees = 180f,
        sweepAngleDegrees = -90f,
        forceMoveTo = false,
    )
    path.lineTo(right - radius, bottom)
    path.arcTo(
        rect = Rect(right - 2 * radius, bottom - 2 * radius, right, bottom),
        startAngleDegrees = 90f,
        sweepAngleDegrees = -90f,
        forceMoveTo = false,
    )
    path.lineTo(right, top)
}
