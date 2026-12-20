package com.naryzach.skilog.ui.components

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculateCentroid
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.isSpecified
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChanged
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.core.Geo
import com.naryzach.skilog.core.TerrainBounds
import com.naryzach.skilog.core.TerrainImage
import com.naryzach.skilog.core.TerrainStyle
import com.naryzach.skilog.core.TileMath
import com.naryzach.skilog.data.repo.TerrainRepository
import com.naryzach.skilog.ui.theme.extra
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.roundToInt

/** A path on the map. [speeds] (m/s, one per point) lets the line be colored by how fast it was skied. */
class MapLine(
    val lat: DoubleArray,
    val lon: DoubleArray,
    val color: Color,
    val id: Int = -1,
    val dashed: Boolean = false,
    val widthDp: Float = 3f,
    val speeds: DoubleArray? = null,
    /** False for a line that is only context (a rest), so a tap near it opens nothing. */
    val tappable: Boolean = true,
)

/** Squared distance from point (px, py) to the segment (ax, ay)-(bx, by), all in screen pixels. */
internal fun distanceToSegmentSq(px: Float, py: Float, ax: Float, ay: Float, bx: Float, by: Float): Float {
    val dx = bx - ax
    val dy = by - ay
    val len2 = dx * dx + dy * dy
    val t = if (len2 <= 0f) 0f else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0f, 1f)
    val ex = ax + t * dx - px
    val ey = ay + t * dy - py
    return ex * ex + ey * ey
}

class MapMarker(val lat: Double, val lon: Double, val color: Color)

class MapPhotoPin(val id: Long, val lat: Double, val lon: Double, val thumbnail: ImageBitmap? = null)

private const val SPEED_BUCKETS = 24

/** More tiles than this on screen and the next coarser zoom is used. A 1440 x 3168 phone needs about 140 at the usual zoom. */
private const val MAX_VISIBLE_TILES = 160
private const val MIN_TILE_ZOOM = 10

/**
 * The track drawn onto a canvas with dynamic high-resolution terrain tiles underneath.
 * Pinch to zoom, drag to move, double-tap to reset.
 */
@Composable
fun TrackMap(
    lines: List<MapLine>,
    modifier: Modifier = Modifier,
    height: Dp = 280.dp,
    markers: List<MapMarker> = emptyList(),
    photoPins: List<MapPhotoPin> = emptyList(),
    onPhotoClick: ((Long) -> Unit)? = null,
    /** Called with the [MapLine.id] of the run or lift that was tapped. */
    onLineClick: ((Int) -> Unit)? = null,
    /** A dot showing where you were at the moment being scrubbed on a chart (latitude, longitude). */
    cursorLocation: Pair<Double, Double>? = null,
    currentLocation: Pair<Double, Double>? = null,
    currentBearing: Float? = null,
    colorBySpeed: Boolean = false,
    topSpeed: Double = 25.0,
    selectedId: Int? = null,
    terrainRepo: TerrainRepository? = null,
    terrainImage: TerrainImage? = null,
    /** The area the map should show. Known at once, unlike an image, so the map never waits for the network to appear. */
    terrainBounds: TerrainBounds? = null,
    terrainStyle: TerrainStyle = TerrainStyle.NONE,
    onStyleChange: ((TerrainStyle) -> Unit)? = null,
    recenterTrigger: Long = 0L,
    scaleLabel: (Double) -> String = { "${it.toInt()} m" },
) {
    val repo = terrainRepo ?: runCatching { container().terrain }.getOrNull()
    val tileVersion by (repo?.tileVersion?.collectAsStateWithLifecycle() ?: remember { mutableStateOf(0L) })

    var size by remember { mutableStateOf(IntSize.Zero) }
    var zoom by remember { mutableFloatStateOf(1f) }
    var pan by remember { mutableStateOf(Offset.Zero) }
    val measurer = rememberTextMeasurer()
    val extra = MaterialTheme.extra
    val bg = MaterialTheme.colorScheme.surfaceContainerHigh
    val gridColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = if (terrainStyle != TerrainStyle.NONE) 0.20f else 0.5f)
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant

    var anchorLocation by remember { mutableStateOf<Pair<Double, Double>?>(null) }
    if (anchorLocation == null && currentLocation != null) anchorLocation = currentLocation
    val shownBounds = terrainBounds ?: terrainImage?.bounds
    val geo = remember(lines, shownBounds, size, anchorLocation) {
        MapGeometry.build(lines, shownBounds, size.width.toFloat(), size.height.toFloat(), 18f, centerLocation = anchorLocation)
    }
    val ramp = remember(extra) { (0 until SPEED_BUCKETS).map { rampColor(extra.speedRamp, it / (SPEED_BUCKETS - 1f)) } }
    val built = remember(geo, lines, colorBySpeed, topSpeed) { lines.map { geo?.paths(it, colorBySpeed, topSpeed) } }

    var lastBounds by remember { mutableStateOf<TerrainBounds?>(null) }
    var lastGeo by remember { mutableStateOf<MapGeometry?>(null) }

    // Reset the view when switching to a different area; otherwise preserve the user's zoom & pan across live updates.
    LaunchedEffect(geo, shownBounds) {
        val g = geo ?: return@LaunchedEffect
        val boundsChanged = shownBounds != null && lastBounds != null && shownBounds != lastBounds
        if (boundsChanged) {
            zoom = 1f
            pan = Offset.Zero
        } else {
            val prev = lastGeo
            if (prev != null && prev != g && zoom > 1.001f) {
                val (newZoom, newPan) = remapViewport(prev, g, size.width.toFloat(), size.height.toFloat(), zoom, pan)
                zoom = newZoom
                pan = newPan
            }
        }
        if (shownBounds != null) lastBounds = shownBounds
        lastGeo = g
    }

    // zoom to a run when one is selected, back out only when the selection is cleared
    var lastSelectedId by remember { mutableStateOf<Int?>(null) }
    LaunchedEffect(selectedId, geo != null) {
        val g = geo ?: return@LaunchedEffect
        if (selectedId == lastSelectedId) return@LaunchedEffect
        lastSelectedId = selectedId
        val sel = lines.firstOrNull { it.id == selectedId }
        if (sel == null) { zoom = 1f; pan = Offset.Zero; return@LaunchedEffect }
        val (z, p) = g.fit(sel, size.width.toFloat(), size.height.toFloat())
        zoom = z; pan = p
    }

    // Recenter on user's current GPS position when triggered
    LaunchedEffect(recenterTrigger) {
        if (recenterTrigger == 0L) return@LaunchedEffect
        val loc = currentLocation ?: return@LaunchedEffect
        val g = geo ?: return@LaunchedEffect
        val p = g.project(loc.first, loc.second)
        val targetZoom = max(zoom, 4f)
        zoom = targetZoom
        pan = Offset(size.width / 2f - p.x * targetZoom, size.height / 2f - p.y * targetZoom)
    }

    // keep the scrubbing dot in view: if the map is zoomed in and the dot would leave the screen, slide the map to it
    LaunchedEffect(cursorLocation) {
        val loc = cursorLocation ?: return@LaunchedEffect
        val g = geo ?: return@LaunchedEffect
        if (zoom <= 1.001f || size.width == 0 || size.height == 0) return@LaunchedEffect
        val p = g.project(loc.first, loc.second)
        val sx = p.x * zoom + pan.x
        val sy = p.y * zoom + pan.y
        val mx = size.width * 0.15f
        val my = size.height * 0.15f
        if (sx < mx || sx > size.width - mx || sy < my || sy > size.height - my) {
            pan = Offset(size.width / 2f - p.x * zoom, size.height / 2f - p.y * zoom)
        }
    }

    val latestGeo by rememberUpdatedState(geo)
    val latestPins by rememberUpdatedState(photoPins)
    val latestOnPhotoClick by rememberUpdatedState(onPhotoClick)
    val latestLines by rememberUpdatedState(lines)
    val latestOnLineClick by rememberUpdatedState(onLineClick)

    val boxModifier = if (height == Dp.Unspecified) modifier.fillMaxSize() else modifier.fillMaxWidth().height(height)
    Box(boxModifier.clip(RoundedCornerShape(18.dp)).background(bg)) {
        Canvas(
            Modifier.fillMaxSize()
                .onSizeChanged { size = it }
                .pointerInput(Unit) {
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
                                    val newZoom = (zoom * zoomChange).coerceIn(1f, 28f)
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
                .pointerInput(Unit) {
                    detectTapGestures(
                        onDoubleTap = { zoom = 1f; pan = Offset.Zero },
                        onTap = { tap ->
                            val g = latestGeo ?: return@detectTapGestures
                            // a photo pin sits on top of the line, so it wins
                            val pinClick = latestOnPhotoClick
                            val pins = latestPins
                            if (pinClick != null && pins.isNotEmpty()) {
                                val hitR = 28.dp.toPx()
                                val pinCenterOffsetY = 19.6f.dp.toPx()
                                var bestId: Long? = null
                                var bestDistSq = hitR * hitR
                                for (pin in pins) {
                                    val p = g.project(pin.lat, pin.lon)
                                    val dx = tap.x - (p.x * zoom + pan.x)
                                    val dy = tap.y - (p.y * zoom + pan.y - pinCenterOffsetY)
                                    val d2 = dx * dx + dy * dy
                                    if (d2 <= bestDistSq) {
                                        bestDistSq = d2
                                        bestId = pin.id
                                    }
                                }
                                if (bestId != null) { pinClick(bestId); return@detectTapGestures }
                            }
                            // otherwise the nearest run or lift within a fingertip
                            val lineClick = latestOnLineClick ?: return@detectTapGestures
                            val reach = 24.dp.toPx()
                            var bestLine = -1
                            var bestSq = reach * reach
                            for (line in latestLines) {
                                if (!line.tappable || line.id < 0 || line.lat.size < 2) continue
                                var prev = g.project(line.lat[0], line.lon[0])
                                for (k in 1 until line.lat.size) {
                                    val cur = g.project(line.lat[k], line.lon[k])
                                    val d2 = distanceToSegmentSq(
                                        tap.x, tap.y,
                                        prev.x * zoom + pan.x, prev.y * zoom + pan.y,
                                        cur.x * zoom + pan.x, cur.y * zoom + pan.y,
                                    )
                                    if (d2 < bestSq) { bestSq = d2; bestLine = line.id }
                                    prev = cur
                                }
                            }
                            if (bestLine >= 0) lineClick(bestLine)
                        },
                    )
                },
        ) {
            val g = geo ?: return@Canvas

            // Read tileVersion so recomposition triggers when new high-res tiles arrive
            @Suppress("UNUSED_VARIABLE")
            val v = tileVersion

            withTransform({ translate(pan.x, pan.y); scale(zoom, zoom, Offset.Zero) }) {
                // 1. Terrain tiles for exactly what is on screen
                if (terrainStyle != TerrainStyle.NONE && repo != null && size.width > 0 && size.height > 0) {
                    val (northLat, westLon) = g.unproject(-pan.x / zoom, -pan.y / zoom)
                    val (southLat, eastLon) = g.unproject((size.width - pan.x) / zoom, (size.height - pan.y) / zoom)

                    val vMinLat = min(northLat, southLat)
                    val vMaxLat = max(northLat, southLat)
                    val vMinLon = min(westLon, eastLon)
                    val vMaxLon = max(westLon, eastLon)

                    // every tile needed to cover the whole canvas, however big or tall the phone's screen is
                    val range = TileMath.rangeCovering(
                        vMinLat, vMaxLat, vMinLon, vMaxLon,
                        zoom = TileMath.zoomForScale(g.metersPerPx / zoom, (vMinLat + vMaxLat) / 2.0),
                        maxTiles = MAX_VISIBLE_TILES, minZoom = MIN_TILE_ZOOM,
                    )
                    val targetZ = range.z
                    val minTileX = range.minX
                    val maxTileX = range.maxX
                    val minTileY = range.minY
                    val maxTileY = range.maxY

                    // the middle of the screen first, so it is what loads first
                    val midX = (minTileX + maxTileX) / 2f
                    val midY = (minTileY + maxTileY) / 2f
                    val wanted = ArrayList<Long>((maxTileX - minTileX + 1) * (maxTileY - minTileY + 1))
                    for (ty in minTileY..maxTileY) for (tx in minTileX..maxTileX) wanted += (tx.toLong() shl 32) or ty.toLong()
                    wanted.sortBy { t -> val dx = (t shr 32).toInt() - midX; val dy = (t and 0xFFFFFFFFL).toInt() - midY; dx * dx + dy * dy }

                    for (t in wanted) {
                        val tx = (t shr 32).toInt()
                        val ty = (t and 0xFFFFFFFFL).toInt()
                        val piece = repo.getTilePiece(terrainStyle, targetZ, tx, ty) ?: continue
                        val pTopLeft = g.project(TileMath.tileYToLat(ty, targetZ), TileMath.tileXToLon(tx, targetZ))
                        val pBottomRight = g.project(TileMath.tileYToLat(ty + 1, targetZ), TileMath.tileXToLon(tx + 1, targetZ))
                        // neighboring tiles share the same rounded edge, so there is no hairline gap between them
                        val left = pTopLeft.x.roundToInt()
                        val top = pTopLeft.y.roundToInt()
                        val dstW = pBottomRight.x.roundToInt() - left
                        val dstH = pBottomRight.y.roundToInt() - top
                        if (dstW > 0 && dstH > 0) {
                            drawImage(
                                image = piece.image,
                                srcOffset = IntOffset(piece.srcX, piece.srcY),
                                srcSize = IntSize(piece.srcSize, piece.srcSize),
                                dstOffset = IntOffset(left, top),
                                dstSize = IntSize(dstW, dstH),
                                alpha = if (terrainStyle == TerrainStyle.SATELLITE) 0.96f else 0.90f,
                            )
                        }
                    }
                } else if (terrainStyle != TerrainStyle.NONE && terrainImage != null) {
                    // Fallback to overview image if dynamic provider unavailable
                    val pTopLeft = g.project(terrainImage.bounds.maxLat, terrainImage.bounds.minLon)
                    val pBottomRight = g.project(terrainImage.bounds.minLat, terrainImage.bounds.maxLon)
                    val dstW = pBottomRight.x - pTopLeft.x
                    val dstH = pBottomRight.y - pTopLeft.y
                    if (dstW > 0f && dstH > 0f) {
                        drawImage(
                            image = terrainImage.bitmap,
                            dstOffset = IntOffset(pTopLeft.x.roundToInt(), pTopLeft.y.roundToInt()),
                            dstSize = IntSize(dstW.roundToInt(), dstH.roundToInt()),
                            alpha = if (terrainStyle == TerrainStyle.SATELLITE) 0.95f else 0.88f,
                        )
                    }
                }

                // 2. GPS Runs with dynamic scaling as you zoom in
                val zoomScale = zoom.pow(0.42f)
                lines.forEachIndexed { i, line ->
                    val b = built[i] ?: return@forEachIndexed
                    val sel = selectedId == null || line.id == selectedId
                    val alpha = if (sel) 1f else 0.28f
                    val w = (line.widthDp * zoomScale * (if (selectedId != null && line.id == selectedId) 1.5f else 1f)).dp.toPx() / zoom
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

            // faint graticule
            val metersPerPx = g.metersPerPx / zoom
            val gridM = niceDistance(metersPerPx * 90f)
            val gridPx = (gridM / metersPerPx).toFloat()
            if (gridPx > 20f) {
                var x = ((pan.x % gridPx) + gridPx) % gridPx
                while (x < size.width) { drawLine(gridColor, Offset(x, 0f), Offset(x, size.height.toFloat()), 1f); x += gridPx }
                var y = ((pan.y % gridPx) + gridPx) % gridPx
                while (y < size.height) { drawLine(gridColor, Offset(0f, y), Offset(size.width.toFloat(), y), 1f); y += gridPx }
            }

            // Start & Finish Markers
            val markerRadius = 6.dp.toPx()
            for (m in markers) {
                val p = g.project(m.lat, m.lon)
                val c = Offset(p.x * zoom + pan.x, p.y * zoom + pan.y)
                drawCircle(Color.White, markerRadius + 2.dp.toPx(), c)
                drawCircle(m.color, markerRadius, c)
            }

            // Geotagged photo pins (circular thumbnail with crisp white border & pointer)
            if (photoPins.isNotEmpty()) {
                val pinR = 16.dp.toPx()
                val ringW = 2.5.dp.toPx()
                val pointerH = 6.dp.toPx()
                val pinAccent = Color(0xFFFF8F00)
                for (pin in photoPins) {
                    val p = g.project(pin.lat, pin.lon)
                    val tip = Offset(p.x * zoom + pan.x, p.y * zoom + pan.y)
                    val center = Offset(tip.x, tip.y - pinR - pointerH * 0.6f)
                    val tail = Path().apply {
                        moveTo(tip.x, tip.y)
                        lineTo(center.x - pinR * 0.45f, center.y + pinR * 0.65f)
                        lineTo(center.x + pinR * 0.45f, center.y + pinR * 0.65f)
                        close()
                    }
                    drawPath(tail, Color.White)
                    drawCircle(Color.Black.copy(alpha = 0.28f), pinR + ringW + 1.dp.toPx(), Offset(center.x, center.y + 1.dp.toPx()))
                    drawCircle(Color.White, pinR + ringW, center)
                    val bmp = pin.thumbnail
                    if (bmp != null) {
                        val oval = Path().apply { addOval(Rect(center.x - pinR, center.y - pinR, center.x + pinR, center.y + pinR)) }
                        clipPath(oval) {
                            val side = min(bmp.width, bmp.height)
                            val sx = (bmp.width - side) / 2
                            val sy = (bmp.height - side) / 2
                            val dst = (pinR * 2f).roundToInt().coerceAtLeast(1)
                            drawImage(
                                image = bmp,
                                srcOffset = IntOffset(sx, sy),
                                srcSize = IntSize(side, side),
                                dstOffset = IntOffset((center.x - pinR).roundToInt(), (center.y - pinR).roundToInt()),
                                dstSize = IntSize(dst, dst),
                            )
                        }
                    } else {
                        drawCircle(pinAccent, pinR, center)
                        drawCircle(Color.White, pinR * 0.36f, center)
                    }
                    drawCircle(pinAccent, pinR + ringW, center, style = Stroke(width = 1.2.dp.toPx()))
                }
            }

            // where you were at the moment being scrubbed on a chart
            if (cursorLocation != null) {
                val p = g.project(cursorLocation.first, cursorLocation.second)
                val c = Offset(p.x * zoom + pan.x, p.y * zoom + pan.y)
                drawCircle(Color(0x33111827), 16.dp.toPx(), c)
                drawCircle(Color.White, 8.dp.toPx(), c)
                drawCircle(Color(0xFF111827), 5.5f.dp.toPx(), c)
            }

            // Current user location
            if (currentLocation != null) {
                val p = g.project(currentLocation.first, currentLocation.second)
                val c = Offset(p.x * zoom + pan.x, p.y * zoom + pan.y)
                drawCircle(Color(0x332196F3), 18.dp.toPx(), c)
                drawCircle(Color.White, 9.dp.toPx(), c)
                drawCircle(Color(0xFF2196F3), 6.5f.dp.toPx(), c)

                if (currentBearing != null && !currentBearing.isNaN()) {
                    val angleRad = Math.toRadians((currentBearing - 90).toDouble())
                    val tipDist = 14.dp.toPx()
                    val tip = Offset(c.x + tipDist * cos(angleRad).toFloat(), c.y + tipDist * Math.sin(angleRad).toFloat())
                    val base1Rad = angleRad + Math.toRadians(140.0)
                    val base2Rad = angleRad - Math.toRadians(140.0)
                    val bDist = 8.dp.toPx()
                    val b1 = Offset(c.x + bDist * cos(base1Rad).toFloat(), c.y + bDist * Math.sin(base1Rad).toFloat())
                    val b2 = Offset(c.x + bDist * cos(base2Rad).toFloat(), c.y + bDist * Math.sin(base2Rad).toFloat())
                    val headingPath = Path().apply {
                        moveTo(tip.x, tip.y)
                        lineTo(b1.x, b1.y)
                        lineTo(b2.x, b2.y)
                        close()
                    }
                    drawPath(headingPath, Color(0xFF2196F3))
                }
            }

            // Credit for the map data
            if (terrainStyle != TerrainStyle.NONE) {
                val credit = measurer.measure(
                    when (terrainStyle) {
                        TerrainStyle.TRAILS -> "© Esri · OpenStreetMap contributors · OpenSnowMap"
                        TerrainStyle.TOPO -> "© Esri · OpenStreetMap contributors"
                        else -> "© Esri · Maxar · Earthstar Geographics"
                    },
                    TextStyle(fontSize = 9.sp, color = labelColor),
                )
                drawText(credit, topLeft = Offset(size.width - credit.size.width - 8.dp.toPx(), size.height - credit.size.height - 4.dp.toPx()))
            }

            // Scale bar
            val barM = niceDistance(metersPerPx * 70f)
            val barPx = (barM / metersPerPx).toFloat()
            val y = size.height - 14.dp.toPx()
            val x0 = 12.dp.toPx()
            drawLine(labelColor, Offset(x0, y), Offset(x0 + barPx, y), 2.dp.toPx(), StrokeCap.Round)
            drawLine(labelColor, Offset(x0, y - 4.dp.toPx()), Offset(x0, y + 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            drawLine(labelColor, Offset(x0 + barPx, y - 4.dp.toPx()), Offset(x0 + barPx, y + 4.dp.toPx()), 2.dp.toPx(), StrokeCap.Round)
            drawText(measurer.measure(scaleLabel(barM), TextStyle(fontSize = 10.sp, color = labelColor)), topLeft = Offset(x0, y - 20.dp.toPx()))
        }

        // Floating layer toggle pill
        if (onStyleChange != null) {
            Row(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.90f))
                    .padding(2.dp),
                horizontalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                listOf(TerrainStyle.NONE, TerrainStyle.TRAILS, TerrainStyle.TOPO, TerrainStyle.SATELLITE).forEach { style ->
                    val active = terrainStyle == style
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (active) MaterialTheme.colorScheme.primary else Color.Transparent)
                            .clickable { onStyleChange(style) }
                            .padding(horizontal = 7.dp, vertical = 3.dp),
                    ) {
                        Text(
                            text = style.label,
                            style = MaterialTheme.typography.labelSmall,
                            fontWeight = if (active) FontWeight.Bold else FontWeight.Medium,
                            color = if (active) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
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

/** Keeps the same geographic center and ground scale when [MapGeometry] changes under a zoomed-in view. */
internal fun remapViewport(
    prev: MapGeometry,
    next: MapGeometry,
    w: Float,
    h: Float,
    zoom: Float,
    pan: Offset,
): Pair<Float, Offset> {
    if (zoom <= 1.001f || w <= 0f || h <= 0f) return 1f to Offset.Zero
    val (centerLat, centerLon) = prev.unproject((w / 2f - pan.x) / zoom, (h / 2f - pan.y) / zoom)
    val oldMetersPerPx = prev.metersPerPx / zoom
    val newZoom = (next.metersPerPx / oldMetersPerPx).toFloat().coerceIn(1f, 28f)
    if (newZoom <= 1.001f) return 1f to Offset.Zero
    val newCenter = next.project(centerLat, centerLon)
    return newZoom to Offset(w / 2f - newCenter.x * newZoom, h / 2f - newCenter.y * newZoom)
}

/** Projects latitude / longitude to pixels at zoom 1, fitting every line into the box with a margin. */
internal data class MapGeometry(
    private val lat0: Double,
    private val lon0: Double,
    private val metersPerDegLon: Double,
    private val scale: Float,
    private val offsetX: Float,
    private val offsetY: Float,
) {
    val metersPerPx: Double get() = (1.0 / scale)

    fun project(lat: Double, lon: Double): Offset = Offset(
        ((lon - lon0) * metersPerDegLon).toFloat() * scale + offsetX,
        ((lat0 - lat) * Geo.METERS_PER_DEGREE_LAT).toFloat() * scale + offsetY,
    )

    fun unproject(x: Float, y: Float): Pair<Double, Double> {
        val lon = lon0 + (x - offsetX) / (metersPerDegLon * scale)
        val lat = lat0 - (y - offsetY) / (Geo.METERS_PER_DEGREE_LAT * scale)
        return lat to lon
    }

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
        fun build(
            lines: List<MapLine>,
            terrainBounds: TerrainBounds? = null,
            w: Float,
            h: Float,
            margin: Float,
            centerLocation: Pair<Double, Double>? = null,
        ): MapGeometry? {
            if (w <= 0f || h <= 0f) return null
            var minLat = 90.0; var maxLat = -90.0; var minLon = 180.0; var maxLon = -180.0
            var any = false
            for (l in lines) for (i in l.lat.indices) {
                any = true
                minLat = min(minLat, l.lat[i]); maxLat = max(maxLat, l.lat[i]); minLon = min(minLon, l.lon[i]); maxLon = max(maxLon, l.lon[i])
            }
            if (terrainBounds != null) {
                any = true
                minLat = min(minLat, terrainBounds.minLat)
                maxLat = max(maxLat, terrainBounds.maxLat)
                minLon = min(minLon, terrainBounds.minLon)
                maxLon = max(maxLon, terrainBounds.maxLon)
            }
            if (!any && centerLocation != null) {
                any = true
                val dLat = 1500.0 / Geo.METERS_PER_DEGREE_LAT
                val dLon = 1500.0 / Geo.metersPerDegreeLon(centerLocation.first).coerceAtLeast(1000.0)
                minLat = centerLocation.first - dLat
                maxLat = centerLocation.first + dLat
                minLon = centerLocation.second - dLon
                maxLon = centerLocation.second + dLon
            }
            if (!any) return null
            val centerLat = (minLat + maxLat) / 2
            val perLon = Geo.METERS_PER_DEGREE_LAT * cos(Math.toRadians(centerLat))
            val widthM = max((maxLon - minLon) * perLon, 120.0)
            val heightM = max((maxLat - minLat) * Geo.METERS_PER_DEGREE_LAT, 120.0)
            val usableW = w - 2 * margin * 2
            val usableH = h - 2 * margin * 2
            val s = min(usableW / widthM, usableH / heightM).toFloat()
            val offX = (w - (maxLon - minLon).toFloat() * perLon.toFloat() * s) / 2f
            val offY = (h - (maxLat - minLat).toFloat() * Geo.METERS_PER_DEGREE_LAT.toFloat() * s) / 2f
            return MapGeometry(maxLat, minLon, perLon, s, offX, offY)
        }
    }
}
