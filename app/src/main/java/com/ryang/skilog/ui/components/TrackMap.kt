package com.ryang.skilog.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ryang.skilog.core.Geo
import com.ryang.skilog.ui.theme.extra
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow

/** A path on the map. [speeds] (m/s, one per point) lets the line be coloured by how fast it was skied. */
class MapLine(
    val lat: DoubleArray,
    val lon: DoubleArray,
    val color: Color,
    val id: Int = -1,
    val dashed: Boolean = false,
    val widthDp: Float = 3f,
    val speeds: DoubleArray? = null,
)

class MapMarker(val lat: Double, val lon: Double, val color: Color)

private const val SPEED_BUCKETS = 24

/**
 * The track drawn straight onto a canvas: no map tiles, so it works on the mountain with no signal and shows only
 * your own tracks. Pinch to zoom, drag to move, double-tap to reset.
 */
@Composable
fun TrackMap(
    lines: List<MapLine>,
    modifier: Modifier = Modifier,
    height: Dp = 280.dp,
    markers: List<MapMarker> = emptyList(),
    colorBySpeed: Boolean = false,
    topSpeed: Double = 25.0,
    selectedId: Int? = null,
    scaleLabel: (Double) -> String = { "${it.toInt()} m" },
) {
    var size by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val measurer = rememberTextMeasurer()
    val extra = MaterialTheme.extra
    val bg = MaterialTheme.colorScheme.surfaceContainerHigh
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    val geo = remember(lines, size) { MapGeometry.build(lines, size.width.toFloat(), size.height.toFloat(), 18f) }
    val ramp = remember(extra) { (0 until SPEED_BUCKETS).map { rampColor(extra.speedRamp, it / (SPEED_BUCKETS - 1f)) } }
    val built = remember(geo, colorBySpeed, topSpeed) { lines.map { geo?.paths(it, colorBySpeed, topSpeed) } }

    // zoom to a run when one is selected, back out when it is not
    LaunchedEffect(selectedId, geo) {
        val g = geo ?: return@LaunchedEffect
        val sel = lines.firstOrNull { it.id == selectedId && selectedId != null }
        if (sel == null) { zoom = 1f; pan = Offset.Zero; return@LaunchedEffect }
        val (z, p) = g.fit(sel, size.width.toFloat(), size.height.toFloat())
        zoom = z; pan = p
    }

    Canvas(
        modifier.fillMaxWidth().height(height).clip(RoundedCornerShape(18.dp)).background(bg)
            .onSizeChanged { size = it }
            .pointerInput(Unit) {
                // One finger on an un-zoomed map belongs to the page (so it still scrolls); two fingers, or any drag once
                // zoomed in, move the map.
                awaitEachGesture {
                    awaitFirstDown(requireUnconsumed = false)
                    do {
                        val event = awaitPointerEvent()
                        val fingers = event.changes.count { it.pressed }
                        if (fingers >= 2 || zoom > 1.001f) {
                            val zoomChange = event.calculateZoom()
                            val panChange = event.calculatePan()
                            val centroid = event.calculateCentroid(useCurrent = false)
                            if (fingers >= 2 || panChange != Offset.Zero) {
                                val newZoom = (zoom * zoomChange).coerceIn(1f, 24f)
                                val factor = newZoom / zoom
                                pan = if (centroid.isSpecified) centroid - (centroid - pan) * factor + panChange else pan + panChange
                                zoom = newZoom
                                if (zoom <= 1.001f) pan = Offset.Zero
                                event.changes.forEach { if (it.positionChanged()) it.consume() }
                            }
                        }
                    } while (event.changes.any { it.pressed })
                }
            }
            .pointerInput(Unit) { detectTapGestures(onDoubleTap = { zoom = 1f; pan = Offset.Zero }) },
    ) {
        val g = geo ?: return@Canvas
        // faint graticule so zoom and distance are readable
        val metresPerPx = g.metresPerPx / zoom
        val gridM = niceDistance(metresPerPx * 90f)
        val gridPx = (gridM / metresPerPx).toFloat()
        if (gridPx > 20f) {
            var x = ((pan.x % gridPx) + gridPx) % gridPx
            while (x < size.width) { drawLine(gridColor, Offset(x, 0f), Offset(x, size.height.toFloat()), 1f); x += gridPx }
            var y = ((pan.y % gridPx) + gridPx) % gridPx
            while (y < size.height) { drawLine(gridColor, Offset(0f, y), Offset(size.width.toFloat(), y), 1f); y += gridPx }
        }
        withTransform({ translate(pan.x, pan.y); scale(zoom, zoom, Offset.Zero) }) {
            lines.forEachIndexed { i, line ->
                val b = built[i] ?: return@forEachIndexed
                val sel = selectedId == null || line.id == selectedId
                val alpha = if (sel) 1f else 0.28f
                val w = (line.widthDp * (if (selectedId != null && line.id == selectedId) 1.5f else 1f)).dp.toPx() / zoom
                val effect = if (line.dashed) PathEffect.dashPathEffect(floatArrayOf(9.dp.toPx() / zoom, 7.dp.toPx() / zoom)) else null
                if (b.colorBuckets != null) {
                    b.colorBuckets.forEachIndexed { k, path ->
                        if (!path.isEmpty) drawPath(path, ramp[k].copy(alpha = alpha), style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round))
                    }
                } else {
                    drawPath(b.path, line.color.copy(alpha = alpha), style = Stroke(w, cap = StrokeCap.Round, join = StrokeJoin.Round, pathEffect = effect))
                }
            }
        }
        for (m in markers) {
            val p = g.project(m.lat, m.lon)
            val c = Offset(p.x * zoom + pan.x, p.y * zoom + pan.y)
            drawCircle(Color.White, 7.dp.toPx(), c)
            drawCircle(m.color, 5.dp.toPx(), c)
        }
        // scale bar
        val barM = niceDistance(metresPerPx * 70f)
        val barPx = (barM / metresPerPx).toFloat()
        val y = size.height - 14.dp.toPx()
        val x0 = 12.dp.toPx()
        drawLine(labelColor, Offset(x0, y), Offset(x0 + barPx, y), 2.dp.toPx(), StrokeCap.Round)
        drawLine(labelColor, Offset(x0, y - 4.dp.toPx()), Offset(x0, y + 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        drawLine(labelColor, Offset(x0 + barPx, y - 4.dp.toPx()), Offset(x0 + barPx, y + 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
        drawText(measurer.measure(scaleLabel(barM), TextStyle(fontSize = 10.sp, color = labelColor)), topLeft = Offset(x0, y - 20.dp.toPx()))
    }
}

private fun niceDistance(m: Double): Double {
    if (m <= 0) return 1.0
    val exp = Math.floor(Math.log10(m))
    val base = 10.0.pow(exp)
    val f = m / base
    return (if (f < 1.5) 1.0 else if (f < 3.5) 2.0 else if (f < 7.5) 5.0 else 10.0) * base
}

private fun rampColor(ramp: List<Color>, t: Float): Color {
    val pos = t.coerceIn(0f, 1f) * (ramp.size - 1)
    val i = min(pos.toInt(), ramp.size - 2)
    return lerp(ramp[i], ramp[i + 1], pos - i)
}

/** Projects latitude / longitude to pixels at zoom 1, fitting every line into the box with a margin. */
internal class MapGeometry(
    private val lat0: Double,
    private val lon0: Double,
    private val metresPerDegLon: Double,
    private val scale: Float,
    private val offsetX: Float,
    private val offsetY: Float,
) {
    val metresPerPx: Double get() = (1.0 / scale)

    fun project(lat: Double, lon: Double): Offset = Offset(
        ((lon - lon0) * metresPerDegLon).toFloat() * scale + offsetX,
        ((lat0 - lat) * Geo.METRES_PER_DEGREE_LAT).toFloat() * scale + offsetY,
    )

    class Built(val path: Path, val colorBuckets: List<Path>?)

    fun paths(line: MapLine, bySpeed: Boolean, topSpeed: Double): Built {
        val n = line.lat.size
        val speeds = line.speeds
        if (bySpeed && speeds != null && n > 1) {
            val buckets = List(SPEED_BUCKETS) { Path() }
            var prev = project(line.lat[0], line.lon[0])
            for (i in 1 until n) {
                val p = project(line.lat[i], line.lon[i])
                val v = ((speeds[i] + speeds[i - 1]) / 2 / topSpeed).coerceIn(0.0, 1.0)
                val b = buckets[(v * (SPEED_BUCKETS - 1)).toInt()]
                b.moveTo(prev.x, prev.y); b.lineTo(p.x, p.y)
                prev = p
            }
            return Built(Path(), buckets)
        }
        val path = Path()
        for (i in 0 until n) {
            val p = project(line.lat[i], line.lon[i])
            if (i == 0) path.moveTo(p.x, p.y) else path.lineTo(p.x, p.y)
        }
        return Built(path, null)
    }

    /** Zoom and pan that frame [line] in the box. */
    fun fit(line: MapLine, w: Float, h: Float): Pair<Float, Offset> {
        if (line.lat.isEmpty()) return 1f to Offset.Zero
        var minX = Float.MAX_VALUE; var maxX = -Float.MAX_VALUE; var minY = Float.MAX_VALUE; var maxY = -Float.MAX_VALUE
        for (i in line.lat.indices) {
            val p = project(line.lat[i], line.lon[i])
            minX = min(minX, p.x); maxX = max(maxX, p.x); minY = min(minY, p.y); maxY = max(maxY, p.y)
        }
        val margin = 28f
        val z = min((w - 2 * margin) / max(maxX - minX, 40f), (h - 2 * margin) / max(maxY - minY, 40f)).coerceIn(1f, 24f)
        val cx = (minX + maxX) / 2; val cy = (minY + maxY) / 2
        return z to Offset(w / 2 - cx * z, h / 2 - cy * z)
    }

    companion object {
        fun build(lines: List<MapLine>, w: Float, h: Float, margin: Float): MapGeometry? {
            if (w <= 0f || h <= 0f) return null
            var minLat = 90.0; var maxLat = -90.0; var minLon = 180.0; var maxLon = -180.0
            var any = false
            for (l in lines) for (i in l.lat.indices) {
                any = true
                minLat = min(minLat, l.lat[i]); maxLat = max(maxLat, l.lat[i]); minLon = min(minLon, l.lon[i]); maxLon = max(maxLon, l.lon[i])
            }
            if (!any) return null
            val centreLat = (minLat + maxLat) / 2
            val perLon = Geo.METRES_PER_DEGREE_LAT * cos(Math.toRadians(centreLat))
            val widthM = max((maxLon - minLon) * perLon, 120.0)
            val heightM = max((maxLat - minLat) * Geo.METRES_PER_DEGREE_LAT, 120.0)
            val usableW = w - 2 * margin * 2
            val usableH = h - 2 * margin * 2
            val s = min(usableW / widthM, usableH / heightM).toFloat()
            val offX = (w - (maxLon - minLon).toFloat() * perLon.toFloat() * s) / 2f
            val offY = (h - (maxLat - minLat).toFloat() * Geo.METRES_PER_DEGREE_LAT.toFloat() * s) / 2f
            return MapGeometry(maxLat, minLon, perLon, s, offX, offY)
        }
    }
}
