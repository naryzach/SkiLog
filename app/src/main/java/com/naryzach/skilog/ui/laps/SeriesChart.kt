package com.naryzach.skilog.ui.laps

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.naryzach.skilog.ui.components.niceCeil
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/** One line on a [SeriesChart]: x and y arrays of equal length (NaN in y leaves a gap). */
class ChartSeries(val name: String, val x: DoubleArray, val y: DoubleArray, val color: Color, val dashed: Boolean = false)

private fun ChartSeries.at(xv: Double): Double {
    if (x.isEmpty() || xv < x.first() || xv > x.last()) return Double.NaN
    var lo = 0
    var hi = x.lastIndex
    while (hi - lo > 1) { val mid = (lo + hi) / 2; if (x[mid] <= xv) lo = mid else hi = mid }
    val a = y[lo]; val b = y[hi]
    if (a.isNaN() || b.isNaN()) return Double.NaN
    val span = x[hi] - x[lo]
    return if (span <= 1e-9) a else a + (b - a) * ((xv - x[lo]) / span)
}

/**
 * Several lines against one horizontal axis (distance down the course), with a cursor you can drag to read every line at
 * once. [zeroLine] draws a heavier line at 0, for charts of "ahead / behind".
 */
@Composable
fun SeriesChart(
    series: List<ChartSeries>,
    modifier: Modifier = Modifier,
    height: Dp = 210.dp,
    xUnit: String,
    yUnit: String,
    zeroLine: Boolean = false,
    valueText: (Double) -> String = { if (abs(it) >= 100) "%.0f".format(it) else "%.1f".format(it) },
) {
    val usable = series.filter { s -> s.x.size >= 2 && s.y.any { !it.isNaN() } }
    if (usable.isEmpty()) {
        Box(modifier.fillMaxWidth().height(height), contentAlignment = Alignment.Center) { Text("Nothing recorded for this", color = MaterialTheme.colorScheme.onSurfaceVariant) }
        return
    }
    val measurer = rememberTextMeasurer()
    val grid = MaterialTheme.colorScheme.outlineVariant
    val textColor = MaterialTheme.colorScheme.onSurfaceVariant
    val tipBg = MaterialTheme.colorScheme.inverseSurface
    val tipFg = MaterialTheme.colorScheme.inverseOnSurface
    var cursor by remember(series) { mutableStateOf(Double.NaN) }

    val maxX = usable.maxOf { it.x.last() }
    var minY = Double.MAX_VALUE
    var maxY = -Double.MAX_VALUE
    for (s in usable) for (v in s.y) if (!v.isNaN()) { minY = min(minY, v); maxY = max(maxY, v) }
    if (zeroLine) { minY = min(minY, 0.0); maxY = max(maxY, 0.0) }
    val span = max(maxY - minY, 1e-6)
    val step = niceCeil(span) / 3
    // a speed or a g-force never goes below nothing, so don't draw the axis there
    val lo = floor((minY - span * 0.04) / step).times(step).let { if (minY >= 0.0 && it < 0.0) 0.0 else it }
    val hi = max(ceil((maxY + span * 0.04) / step) * step, lo + step)
    val left = 44.dp

    fun xAt(px: Float, widthPx: Float, leftPx: Float, rightPx: Float): Double = ((px - leftPx) / (widthPx - leftPx - rightPx)).coerceIn(0f, 1f) * maxX

    Column(modifier) {
        Canvas(
            Modifier.fillMaxWidth().height(height)
                .pointerInput(series) { detectTapGestures { o -> cursor = xAt(o.x, size.width.toFloat(), left.toPx(), 8.dp.toPx()) } }
                .pointerInput(series) { detectHorizontalDragGestures { change, _ -> cursor = xAt(change.position.x, size.width.toFloat(), left.toPx(), 8.dp.toPx()) } },
        ) {
            val l = left.toPx(); val r = 8.dp.toPx(); val t = 26.dp.toPx(); val b = 18.dp.toPx()
            val w = size.width - l - r
            val h = size.height - t - b
            val style = TextStyle(fontSize = 10.sp, color = textColor)
            fun px(xv: Double) = l + (xv / maxX).toFloat() * w
            fun py(v: Double) = t + h * (1 - ((v - lo) / (hi - lo)).toFloat())

            var v = lo
            var guard = 0
            while (v <= hi + 1e-9 && guard++ < 8) {
                drawLine(grid.copy(alpha = 0.6f), Offset(l, py(v)), Offset(size.width - r, py(v)), 1.dp.toPx())
                val m = measurer.measure(if (step >= 1.0) "%.0f".format(v) else if (step >= 0.1) "%.1f".format(v) else "%.2f".format(v), style)
                drawText(m, topLeft = Offset(l - m.size.width - 4.dp.toPx(), py(v) - m.size.height / 2f))
                v += step
            }
            if (zeroLine) drawLine(textColor, Offset(l, py(0.0)), Offset(size.width - r, py(0.0)), 1.5.dp.toPx())
            drawText(measurer.measure(yUnit, style), topLeft = Offset(0f, 2.dp.toPx()))
            val end = measurer.measure("${valueText(maxX)} $xUnit", style)
            drawText(end, topLeft = Offset(size.width - r - end.size.width, size.height - end.size.height))
            drawText(measurer.measure("0", style), topLeft = Offset(l, size.height - end.size.height))

            for (s in usable) {
                val path = Path()
                var pen = false
                for (i in s.x.indices) {
                    val yy = s.y[i]
                    if (yy.isNaN()) { pen = false; continue }
                    if (!pen) { path.moveTo(px(s.x[i]), py(yy)); pen = true } else path.lineTo(px(s.x[i]), py(yy))
                }
                val effect = if (s.dashed) PathEffect.dashPathEffect(floatArrayOf(10.dp.toPx(), 6.dp.toPx())) else null
                drawPath(path, s.color, style = Stroke(if (s.dashed) 1.6.dp.toPx() else 2.4.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect))
            }

            if (!cursor.isNaN()) {
                val cx = px(cursor)
                drawLine(textColor.copy(alpha = 0.5f), Offset(cx, t), Offset(cx, t + h), 1.dp.toPx())
                val lines = usable.mapNotNull { s -> s.at(cursor).takeIf { !it.isNaN() }?.let { v2 -> drawCircle(s.color, 4.dp.toPx(), Offset(cx, py(v2))); "${s.name} ${valueText(v2)}" } }
                val text = valueText(cursor) + " $xUnit" + if (lines.isEmpty()) "" else "   " + lines.joinToString("   ")
                val tip = measurer.measure(text, TextStyle(fontSize = 11.sp, color = tipFg))
                val pad = 6.dp.toPx()
                val tx = (cx - tip.size.width / 2f - pad).coerceIn(0f, max(0f, size.width - tip.size.width - pad * 2))
                drawRoundRect(tipBg, Offset(tx, 0f), Size(tip.size.width + pad * 2, tip.size.height + 6.dp.toPx()), CornerRadius(7.dp.toPx()))
                drawText(tip, topLeft = Offset(tx + pad, 3.dp.toPx()))
            }
        }
        if (usable.size > 1) Row(Modifier.padding(top = 4.dp), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            usable.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(Modifier.size(10.dp).clip(CircleShape).background(s.color))
                    Text(" ${s.name}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
