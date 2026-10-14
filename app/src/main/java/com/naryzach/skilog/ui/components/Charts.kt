package com.naryzach.skilog.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.naryzach.skilog.ui.theme.extra
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

data class BarPoint(val label: String, val value: Double, val detail: String = "")
data class LinePoint(val x: Double, val y: Double, val label: String)

/**
 * An axis maximum that is three round steps (1, 2, 2.5, 5 or 10 times a power of ten), so gridlines at a third, two thirds
 * and the top all land on round numbers. For 51,600 that is 60,000 (steps of 20,000), not 100,000.
 */
internal fun niceCeil(value: Double): Double {
    if (value <= 0) return 3.0
    val exp = floor(log10(value / 3))
    val base = 10.0.pow(exp)
    for (m in listOf(1.0, 2.0, 2.5, 5.0, 10.0)) {
        if (m * base * 3 >= value - 1e-9) return m * base * 3
    }
    return 10 * base * 3
}

private fun compact(v: Double): String = when {
    v == 0.0 -> "0"
    v >= 1_000_000 -> "%.1fM".format(v / 1_000_000)
    v >= 10_000 -> "${(v / 1000).toInt()}k"
    v >= 1_000 -> "%.1fk".format(v / 1000)
    v >= 100 -> "${v.toInt()}"
    v >= 10 -> "%.0f".format(v)
    else -> "%.1f".format(v)
}

private fun DrawScope.tooltip(measurer: TextMeasurer, text: String, anchorX: Float, topY: Float, bg: Color, fg: Color) {
    val tip = measurer.measure(text, TextStyle(fontSize = 11.sp, color = fg))
    val pad = 6.dp.toPx()
    val tx = (anchorX - tip.size.width / 2f - pad).coerceIn(0f, max(0f, size.width - tip.size.width - pad * 2))
    drawRoundRect(bg, Offset(tx, topY), Size(tip.size.width + pad * 2, tip.size.height + 6.dp.toPx()), CornerRadius(7.dp.toPx()))
    drawText(tip, topLeft = Offset(tx + pad, topY + 3.dp.toPx()))
}

/** A bar chart; tap a bar for its details. [valueFormat] writes the number on top of the bars. */
@Composable
fun BarChart(
    points: List<BarPoint>,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
    barColor: Color = MaterialTheme.colorScheme.primary,
    valueFormat: (Double) -> String = ::compact,
    labelEvery: Int = 1,
) {
    if (points.isEmpty()) {
        Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) { Text("No data yet", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val measurer = rememberTextMeasurer()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tipBg = MaterialTheme.colorScheme.inverseSurface
    val tipFg = MaterialTheme.colorScheme.inverseOnSurface
    var selected by remember(points) { mutableIntStateOf(-1) }
    val maxVal = niceCeil(points.maxOf { it.value })
    Canvas(
        modifier.fillMaxWidth().height(height).pointerInput(points) {
            detectTapGestures { offset ->
                val slot = size.width / points.size
                val i = (offset.x / slot).toInt().coerceIn(0, points.lastIndex)
                selected = if (selected == i) -1 else i
            }
        },
    ) {
        val labelH = 16.dp.toPx()
        val topPad = 22.dp.toPx()
        val chartH = size.height - labelH - topPad
        val style = TextStyle(fontSize = 10.sp, color = textColor)
        drawLine(grid, Offset(0f, topPad + chartH), Offset(size.width, topPad + chartH), 1.dp.toPx())
        drawLine(grid.copy(alpha = 0.5f), Offset(0f, topPad), Offset(size.width, topPad), 1.dp.toPx())
        val slot = size.width / points.size
        val barW = slot * 0.62f
        points.forEachIndexed { i, p ->
            val h = (p.value / maxVal * chartH).toFloat()
            val x = i * slot + (slot - barW) / 2
            val on = i == selected || (selected < 0 && i == points.lastIndex)
            drawRoundRect(if (on) barColor else barColor.copy(alpha = 0.5f), Offset(x, topPad + chartH - h), Size(barW, max(h, if (p.value > 0) 2f else 0f)), CornerRadius(3.dp.toPx()))
            if (i % labelEvery == 0 || i == points.lastIndex) {
                val l = measurer.measure(p.label, style)
                drawText(l, topLeft = Offset(i * slot + slot / 2 - l.size.width / 2f, topPad + chartH + 3.dp.toPx()))
            }
        }
        val maxLabel = measurer.measure(valueFormat(maxVal), style)
        drawText(maxLabel, topLeft = Offset(0f, topPad - maxLabel.size.height - 2.dp.toPx()))
        val sel = if (selected >= 0) selected else -1
        if (sel >= 0) {
            val p = points[sel]
            tooltip(measurer, p.detail.ifBlank { "${p.label}  ${valueFormat(p.value)}" }, sel * slot + slot / 2, 0f, tipBg, tipFg)
        }
    }
}

/** A filled line chart, e.g. vertical piling up over a season. Tap or drag to read values. */
@Composable
fun LineChart(
    points: List<LinePoint>,
    modifier: Modifier = Modifier,
    height: Dp = 170.dp,
    lineColor: Color = MaterialTheme.colorScheme.primary,
    valueFormat: (Double) -> String = ::compact,
) {
    if (points.size < 2) {
        Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) { Text("Needs a couple of days", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val measurer = rememberTextMeasurer()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tipBg = MaterialTheme.colorScheme.inverseSurface
    val tipFg = MaterialTheme.colorScheme.inverseOnSurface
    var selected by remember(points) { mutableIntStateOf(points.lastIndex) }
    val minX = points.first().x
    val maxX = points.last().x
    val top = niceCeil(points.maxOf { it.y })
    val left = 38.dp
    fun nearest(xPx: Float, widthPx: Float, leftPx: Float, rightPx: Float): Int {
        val w = widthPx - leftPx - rightPx
        val x = minX + (xPx - leftPx) / w * (maxX - minX)
        return points.indices.minByOrNull { abs(points[it].x - x) } ?: 0
    }
    Canvas(
        modifier.fillMaxWidth().height(height)
            .pointerInput(points) { detectTapGestures { selected = nearest(it.x, size.width.toFloat(), left.toPx(), 8.dp.toPx()) } }
            .pointerInput(points) { detectHorizontalDragGestures { change, _ -> selected = nearest(change.position.x, size.width.toFloat(), left.toPx(), 8.dp.toPx()) } },
    ) {
        val l = left.toPx(); val r = 8.dp.toPx(); val t = 26.dp.toPx(); val b = 18.dp.toPx()
        val w = size.width - l - r
        val h = size.height - t - b
        val style = TextStyle(fontSize = 10.sp, color = textColor)
        fun px(p: LinePoint) = l + ((p.x - minX) / (maxX - minX).coerceAtLeast(1e-9) * w).toFloat()
        fun py(v: Double) = t + h * (1 - (v / top).toFloat())
        for (g in 0..3) {
            val v = top * g / 3
            drawLine(grid.copy(alpha = if (g == 0) 1f else 0.5f), Offset(l, py(v)), Offset(size.width - r, py(v)), 1.dp.toPx())
            val m = measurer.measure(compact(v), style)
            drawText(m, topLeft = Offset(l - m.size.width - 4.dp.toPx(), py(v) - m.size.height / 2f))
        }
        val first = measurer.measure(points.first().label, style)
        drawText(first, topLeft = Offset(l, size.height - first.size.height))
        val last = measurer.measure(points.last().label, style)
        drawText(last, topLeft = Offset(size.width - r - last.size.width, size.height - last.size.height))
        val line = Path()
        points.forEachIndexed { i, p -> if (i == 0) line.moveTo(px(p), py(p.y)) else line.lineTo(px(p), py(p.y)) }
        val area = Path().apply { addPath(line); lineTo(px(points.last()), py(0.0)); lineTo(px(points.first()), py(0.0)); close() }
        drawPath(area, Brush.verticalGradient(listOf(lineColor.copy(alpha = 0.28f), lineColor.copy(alpha = 0.02f)), startY = t, endY = t + h))
        drawPath(line, lineColor, style = Stroke(2.5.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        val sel = points[selected.coerceIn(0, points.lastIndex)]
        drawLine(lineColor.copy(alpha = 0.35f), Offset(px(sel), t), Offset(px(sel), t + h), 1.dp.toPx())
        drawCircle(lineColor, 4.5.dp.toPx(), Offset(px(sel), py(sel.y)))
        tooltip(measurer, "${sel.label}  ${valueFormat(sel.y)}", px(sel), 0f, tipBg, tipFg)
    }
}

/** A band of the day to shade behind the profile (a run, a lift). */
data class ProfileBand(val startTime: Long, val endTime: Long, val color: Color, val id: Int)

/**
 * Altitude or speed through the day, with each run and lift shaded behind it. Drag across it to read the values;
 * [onCursor] reports the time under the finger (null when let go) so the list below can follow.
 */
@Composable
fun ProfileChart(
    series: ProfileSeries,
    bands: List<ProfileBand>,
    modifier: Modifier = Modifier,
    height: Dp = 190.dp,
    unit: String,
    lineColor: Color = MaterialTheme.colorScheme.onSurface,
    timeLabel: (Long) -> String,
    selectedBand: Int? = null,
    onCursor: (Long?) -> Unit = {},
) {
    if (series.size < 2) {
        Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) { Text("No data", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val measurer = rememberTextMeasurer()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tipBg = MaterialTheme.colorScheme.inverseSurface
    val tipFg = MaterialTheme.colorScheme.inverseOnSurface
    var cursor by remember(series) { mutableIntStateOf(-1) }
    val minV = series.values.min()
    val maxV = series.values.max()
    val span = max(maxV - minV, 1.0)
    val step = niceCeil(span) / 3
    val lo = floor((minV - span * 0.05) / step) * step
    val hi = max(ceil((maxV + span * 0.05) / step) * step, lo + step)
    val t0 = series.times.first()
    val t1 = series.times.last()
    val left = 44.dp

    fun indexAt(xPx: Float, widthPx: Float, leftPx: Float, rightPx: Float): Int {
        val w = widthPx - leftPx - rightPx
        val time = t0 + ((xPx - leftPx) / w * (t1 - t0)).toLong()
        var best = 0; var bestD = Long.MAX_VALUE
        for (i in 0 until series.size) { val d = abs(series.times[i] - time); if (d < bestD) { bestD = d; best = i } }
        return best
    }

    Canvas(
        modifier.fillMaxWidth().height(height)
            .pointerInput(series) {
                detectHorizontalDragGestures(
                    onDragStart = { o -> cursor = indexAt(o.x, size.width.toFloat(), left.toPx(), 8.dp.toPx()); onCursor(series.times[cursor]) },
                    onDragEnd = { cursor = -1; onCursor(null) },
                    onDragCancel = { cursor = -1; onCursor(null) },
                ) { change, _ -> cursor = indexAt(change.position.x, size.width.toFloat(), left.toPx(), 8.dp.toPx()); onCursor(series.times[cursor]) }
            }
            .pointerInput(series) {
                detectTapGestures { o ->
                    val i = indexAt(o.x, size.width.toFloat(), left.toPx(), 8.dp.toPx())
                    cursor = if (cursor == i) -1 else i
                    onCursor(if (cursor >= 0) series.times[cursor] else null)
                }
            },
    ) {
        val l = left.toPx(); val r = 8.dp.toPx(); val t = 26.dp.toPx(); val b = 18.dp.toPx()
        val w = size.width - l - r
        val h = size.height - t - b
        val style = TextStyle(fontSize = 10.sp, color = textColor)
        fun px(time: Long) = l + (time - t0).toFloat() / (t1 - t0).coerceAtLeast(1) * w
        fun py(v: Double) = t + h * (1 - ((v - lo) / (hi - lo)).toFloat())

        for (bnd in bands) {
            val x0 = px(max(bnd.startTime, t0)); val x1 = px(min(bnd.endTime, t1))
            if (x1 > x0) drawRect(bnd.color.copy(alpha = if (bnd.id == selectedBand) 0.38f else 0.16f), Offset(x0, t), Size(x1 - x0, h))
        }
        var v = lo
        var guard = 0
        while (v <= hi + 1e-6 && guard++ < 8) {
            drawLine(grid.copy(alpha = 0.6f), Offset(l, py(v)), Offset(size.width - r, py(v)), 1.dp.toPx())
            val m = measurer.measure(compact(v), style)
            drawText(m, topLeft = Offset(l - m.size.width - 4.dp.toPx(), py(v) - m.size.height / 2f))
            v += step
        }
        val unitLabel = measurer.measure(unit, style)
        drawText(unitLabel, topLeft = Offset(0f, 2.dp.toPx()))
        val a = measurer.measure(timeLabel(t0), style)
        drawText(a, topLeft = Offset(l, size.height - a.size.height))
        val z = measurer.measure(timeLabel(t1), style)
        drawText(z, topLeft = Offset(size.width - r - z.size.width, size.height - z.size.height))

        val path = Path()
        for (i in 0 until series.size) {
            val x = px(series.times[i]); val y = py(series.values[i])
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, lineColor, style = Stroke(1.8.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        if (cursor in 0 until series.size) {
            val x = px(series.times[cursor]); val y = py(series.values[cursor])
            drawLine(lineColor.copy(alpha = 0.4f), Offset(x, t), Offset(x, t + h), 1.dp.toPx())
            drawCircle(lineColor, 4.dp.toPx(), Offset(x, y))
            tooltip(measurer, "${timeLabel(series.times[cursor])}  ${compactValue(series.values[cursor])} $unit", x, 0f, tipBg, tipFg)
        }
    }
}

private fun compactValue(v: Double) = if (abs(v) >= 100) "%.0f".format(v) else "%.1f".format(v)

/** Legend swatches for a profile. */
@Composable
fun legendColors() = listOf(
    "Run" to MaterialTheme.extra.run,
    "Lift" to MaterialTheme.extra.lift,
    "Climb" to MaterialTheme.extra.climb,
)
