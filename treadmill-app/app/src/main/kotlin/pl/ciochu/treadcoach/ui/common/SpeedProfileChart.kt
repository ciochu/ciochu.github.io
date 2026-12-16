package pl.ciochu.treadcoach.ui.common

import androidx.compose.foundation.Canvas
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import pl.ciochu.treadcoach.domain.model.program.BarMode
import pl.ciochu.treadcoach.domain.model.program.ProfileBar
import pl.ciochu.treadcoach.domain.model.program.SpeedProfile
import pl.ciochu.treadcoach.domain.model.program.TracePoint
import kotlin.math.ceil
import kotlin.math.max

/** Colours of the console-style chart, from slow (cool) to fast (hot). */
object ChartColors {
    val slow = Color(0xFF26C6DA)
    val medium = Color(0xFF3DDC84)
    val fast = Color(0xFFFFB300)
    val sprint = Color(0xFFFF5252)
    val hr = Color(0xFFB388FF)
    val grid = Color(0x22FFFFFF)
    val trace = Color(0xFFFFFFFF)
    val cursor = Color(0xFFFFFFFF)

    /** Colour for a speed: walking is cool, running warm, sprinting red. */
    fun forSpeed(kmh: Double): Color = when {
        kmh < 4.0 -> slow
        kmh < 6.5 -> lerp(slow, medium, ((kmh - 4.0) / 2.5).toFloat())
        kmh < 10.0 -> lerp(medium, fast, ((kmh - 6.5) / 3.5).toFloat())
        else -> lerp(fast, sprint, ((kmh - 10.0) / 4.0).toFloat().coerceAtMost(1f))
    }
}

/**
 * Speed profile drawn like a treadmill console: one column per program step,
 * width proportional to its duration, made of stacked 1 km/h "LED" cells.
 *
 * With [positionSec] it also shows where the workout is (finished steps
 * dimmed, a cursor line) and [trace], the actual belt speed, as a white line.
 */
@Composable
fun SpeedProfileChart(
    bars: List<ProfileBar>,
    modifier: Modifier = Modifier,
    positionSec: Float? = null,
    trace: List<TracePoint> = emptyList(),
    showAxis: Boolean = false,
    compact: Boolean = false,
) {
    val measurer = rememberTextMeasurer()
    val labelStyle = TextStyle(color = Color(0x99FFFFFF), fontSize = 10.sp)
    Canvas(modifier) {
        if (bars.isEmpty()) return@Canvas
        val total = max(SpeedProfile.totalSec(bars).toFloat(), (trace.lastOrNull()?.planSec ?: 0f))
        val top = ceil(max(SpeedProfile.maxKmh(bars, trace), 4.0) + 0.5).toInt()
        // Each cell is 1 km/h, or 2 km/h on fast programs so cells stay readable.
        val perCell = if (top > 16 || compact && top > 8) 2 else 1
        val cells = ceil(top / perCell.toDouble()).toInt()

        val axisW = if (showAxis) 22.dp.toPx() else 0f
        val chartW = size.width - axisW
        val gap = (if (compact) 1.5f else 2f).dp.toPx()
        val cellH = size.height / cells
        fun x(sec: Float) = axisW + sec / total * chartW
        fun y(kmh: Double) = size.height - (kmh / (cells * perCell)).toFloat() * size.height

        // Background grid of unlit cells.
        for (c in 0 until cells) {
            val yy = size.height - (c + 1) * cellH
            drawLine(ChartColors.grid, Offset(axisW, yy), Offset(size.width, yy), strokeWidth = 1f)
        }
        if (showAxis) {
            for (c in 0..cells step if (cells > 8) 2 else 1) {
                if (c == 0) continue
                val label = "${c * perCell}"
                val layout = measurer.measure(label, labelStyle)
                drawText(layout, topLeft = Offset(0f, (size.height - c * cellH - layout.size.height / 2f).coerceAtLeast(0f)))
            }
        }

        var start = 0f
        bars.forEach { bar ->
            val x0 = x(start)
            val x1 = x(start + bar.durationSec)
            val w = (x1 - x0 - if (x1 - x0 > gap * 2) gap else 0f).coerceAtLeast(1f)
            val done = positionSec != null && start + bar.durationSec <= positionSec
            val current = positionSec != null && positionSec >= start && positionSec < start + bar.durationSec
            val alpha = when {
                positionSec == null -> 1f
                done -> 0.35f
                current -> 1f
                else -> 0.75f
            }
            drawBar(bar, x0, w, cells, perCell, cellH, gap, alpha, highlight = current)
            start += bar.durationSec
        }

        if (trace.size >= 2) {
            val path = Path()
            trace.forEachIndexed { i, p ->
                val px = x(p.planSec)
                val py = y(p.kmh.toDouble()).coerceIn(0f, size.height)
                if (i == 0) path.moveTo(px, py) else path.lineTo(px, py)
            }
            drawPath(path, ChartColors.trace, style = Stroke(width = 2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
        positionSec?.let { pos ->
            val px = x(pos.coerceAtMost(total))
            drawLine(
                ChartColors.cursor, Offset(px, 0f), Offset(px, size.height),
                strokeWidth = 1.5.dp.toPx(),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)),
            )
            trace.lastOrNull()?.let { last -> drawCircle(ChartColors.trace, 4.dp.toPx(), Offset(px, y(last.kmh.toDouble()).coerceIn(0f, size.height))) }
        }
    }
}

private fun DrawScope.drawBar(
    bar: ProfileBar,
    x: Float,
    w: Float,
    cells: Int,
    perCell: Int,
    cellH: Float,
    gap: Float,
    alpha: Float,
    highlight: Boolean,
) {
    val radius = CornerRadius(1.5.dp.toPx())
    val innerH = (cellH - gap).coerceAtLeast(1f)
    when (bar.mode) {
        BarMode.FREE -> {
            drawRoundRect(
                ChartColors.grid.copy(alpha = 0.25f * alpha + 0.1f),
                topLeft = Offset(x, 0f),
                size = Size(w, cells * cellH),
                cornerRadius = radius,
            )
        }
        BarMode.SPEED, BarMode.HR -> {
            val level = bar.kmh / perCell
            val full = level.toInt()
            val color = if (bar.mode == BarMode.HR) ChartColors.hr else ChartColors.forSpeed(bar.kmh)
            for (c in 0 until cells) {
                val frac = when {
                    c < full -> 1f
                    c == full -> (level - full).toFloat()
                    else -> 0f
                }
                if (frac <= 0.05f) continue
                val h = innerH * frac
                val yBottom = size.height - c * cellH
                drawRoundRect(
                    color.copy(alpha = alpha * (if (highlight) 1f else 0.9f)),
                    topLeft = Offset(x, yBottom - h),
                    size = Size(w, h),
                    cornerRadius = radius,
                )
            }
            if (bar.mode == BarMode.HR && bar.maxKmh > bar.minKmh) {
                // Allowed speed range of an HR-controlled step.
                val yMin = size.height - (bar.minKmh / perCell).toFloat() * cellH
                val yMax = size.height - (bar.maxKmh / perCell).toFloat() * cellH
                drawRect(ChartColors.hr.copy(alpha = 0.18f * alpha), topLeft = Offset(x, yMax), size = Size(w, yMin - yMax))
            }
            if (highlight) {
                drawRoundRect(
                    Color.White.copy(alpha = 0.5f),
                    topLeft = Offset(x, size.height - (level * cellH).toFloat()),
                    size = Size(w, (level * cellH).toFloat()),
                    cornerRadius = radius,
                    style = Stroke(width = 1.dp.toPx()),
                )
            }
        }
    }
}
