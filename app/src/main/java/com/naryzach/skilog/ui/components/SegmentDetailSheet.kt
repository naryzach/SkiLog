package com.naryzach.skilog.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.naryzach.skilog.core.Segment
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.TerrainStyle
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.db.PhotoEntity
import com.naryzach.skilog.data.media.PhotoGeo
import com.naryzach.skilog.ui.theme.extra
import com.naryzach.skilog.ui.theme.forType
import java.time.ZoneId
import kotlin.math.max

/**
 * Interactive map, speed/altitude profile, detailed stats, and geotagged photos for a single run, lift, or climb.
 * Works identically for both saved days and the currently recording live day.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SegmentDetailSheet(
    segment: Segment,
    number: Int,
    track: Track?,
    photos: List<PhotoEntity> = emptyList(),
    u: UnitSystem,
    zone: ZoneId = ZoneId.systemDefault(),
    onPhotoClick: ((PhotoEntity) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    val c = container()
    val extraColors = MaterialTheme.extra
    val segColor = extraColors.forType(segment.type)
    val rideDown = segment.type == SegmentType.LIFT && segment.endAlt < segment.startAlt - 20
    val isRun = segment.type == SegmentType.RUN
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    var terrainStyle by remember { mutableStateOf(TerrainStyle.TRAILS) }
    var showSpeedProfile by remember(segment.type) { mutableStateOf(isRun) }
    // the moment under the finger while scrubbing the profile; the map shows a dot where you were
    var scrubTime by remember { mutableStateOf<Long?>(null) }

    // cut out by time rather than by index, so it is right for a day still being recorded, a merged day and a trimmed one alike
    val segTrack = remember(track, segment.startTime, segment.endTime) {
        if (track == null || track.isEmpty) null else track.trimmedTo(segment.startTime, segment.endTime).takeIf { it.size >= 2 }
    }

    val segPhotos = remember(photos, segment) { PhotoGeo.forSegment(photos, segment) }
    val photoPins = rememberPhotoPins(segPhotos)

    val mapLines = remember(segTrack, segment, segColor) {
        val t = segTrack ?: return@remember emptyList<MapLine>()
        val speeds = if (isRun) Profiles.rawSpeeds(t) else null
        val stride = max(1, t.size / 300)
        val idx = (0 until t.size step stride).toMutableList().also { if (it.last() != t.size - 1) it.add(t.size - 1) }
        listOf(
            MapLine(
                lat = DoubleArray(idx.size) { t.lat[idx[it]] },
                lon = DoubleArray(idx.size) { t.lon[idx[it]] },
                color = segColor,
                id = 0,
                dashed = segment.type == SegmentType.LIFT || segment.type == SegmentType.CLIMB,
                widthDp = 4f,
                speeds = speeds?.let { sp -> DoubleArray(idx.size) { sp[idx[it]].let { v -> if (v.isNaN()) 0.0 else v } } },
            ),
        )
    }

    val mapMarkers = remember(segTrack) {
        val t = segTrack ?: return@remember emptyList<MapMarker>()
        listOf(
            MapMarker(t.lat.first(), t.lon.first(), Color(0xFF2E9E5B)),
            MapMarker(t.lat.last(), t.lon.last(), Color(0xFFE5484D)),
        )
    }

    val terrainBounds = remember(segTrack) {
        val t = segTrack ?: return@remember null
        var minLat = 90.0; var maxLat = -90.0; var minLon = 180.0; var maxLon = -180.0
        for (i in 0 until t.size) {
            minLat = minOf(minLat, t.lat[i])
            maxLat = maxOf(maxLat, t.lat[i])
            minLon = minOf(minLon, t.lon[i])
            maxLon = maxOf(maxLon, t.lon[i])
        }
        c.terrain.overviewBounds(minLat, maxLat, minLon, maxLon)
    }

    ModalBottomSheet(onDismissRequest = onDismiss, sheetState = sheetState) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                // always the full height: a sheet that is measured while the points are still loading would stay short when they arrive
                .fillMaxHeight()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp)
                .padding(bottom = 24.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            // ---- header ----------------------------------------------------------------------------------
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Pill(segment.type.label, segColor)
                        Text(
                            "${segment.type.label} $number${if (rideDown) " (ride down)" else ""}",
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    Text(
                        "${Fmt.time(segment.startTime, zone)} – ${Fmt.time(segment.endTime, zone)} · ${Units.duration(segment.durationMs)}",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onDismiss) { Icon(Icons.Filled.Close, "Close") }
            }

            // ---- map -------------------------------------------------------------------------------------
            if (mapLines.isEmpty()) {
                Text(
                    if (track == null) "Loading the GPS points…" else "The GPS points for this stretch aren't available, so there is no map or chart.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else {
                TrackMap(
                    lines = mapLines,
                    height = 240.dp,
                    markers = mapMarkers,
                    photoPins = photoPins,
                    cursorLocation = scrubTime?.let { at -> segTrack?.let { PhotoGeo.interpolateAt(it, at) }?.let { it.lat to it.lon } },
                    onPhotoClick = { pid -> segPhotos.firstOrNull { it.id == pid }?.let { onPhotoClick?.invoke(it) } },
                    colorBySpeed = isRun,
                    topSpeed = max(segment.maxSpeed, 8.0),
                    terrainRepo = c.terrain,
                    terrainBounds = terrainBounds,
                    terrainStyle = terrainStyle,
                    onStyleChange = { terrainStyle = it },
                    scaleLabel = { m ->
                        if (u == UnitSystem.IMPERIAL) {
                            if (m >= 1609) "${Units.num(m / 1609.344, 1)} mi" else "${Units.num(m / 0.3048, 0)} ft"
                        } else {
                            if (m >= 1000) "${Units.num(m / 1000, 1)} km" else "${Units.num(m, 0)} m"
                        }
                    },
                )
            }

            // ---- stats -----------------------------------------------------------------------------------
            val vertValue = Units.height(if (rideDown) segment.startAlt - segment.endAlt else segment.verticalM, u)
            val vertLabel = if (isRun || rideDown) "Vertical drop" else "Vertical climb"
            if (isRun) {
                StatGrid(
                    listOf(
                        { m -> StatTile(vertLabel, vertValue, m, accent = segColor, compact = true) },
                        { m -> StatTile("Distance", Units.distanceShort(segment.distanceM, u), m, compact = true) },
                        { m -> StatTile("Duration", Units.duration(segment.durationMs), m, compact = true) },
                        { m -> StatTile("Top speed", Units.speed(segment.maxSpeed, u), m, compact = true) },
                        { m -> StatTile("Avg speed", Units.speed(segment.avgSpeed, u), m, compact = true) },
                        { m -> StatTile("Pitch", Units.slope(segment.avgSlopeDeg), m, sub = "max ${Units.slope(segment.maxSlopeDeg)}", compact = true) },
                    ),
                    perRow = 3,
                    spacing = 8.dp,
                )
            } else {
                StatGrid(
                    listOf(
                        { m -> StatTile(vertLabel, vertValue, m, accent = segColor, compact = true) },
                        { m -> StatTile("Distance", Units.distanceShort(segment.distanceM, u), m, compact = true) },
                        { m -> StatTile("Duration", Units.duration(segment.durationMs), m, compact = true) },
                        { m -> StatTile("Avg speed", Units.speed(segment.avgSpeed, u), m, compact = true) },
                    ),
                    perRow = 2,
                    spacing = 8.dp,
                )
            }
            Text(
                "Elevation ${Units.height(segment.startAlt, u)} → ${Units.height(segment.endAlt, u)}",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            // ---- speed / altitude profile ----------------------------------------------------------------
            if (segTrack != null && segTrack.size >= 3) {
                val series = remember(segTrack, showSpeedProfile, u) {
                    if (showSpeedProfile) Profiles.speed(segTrack) { Units.speedValue(it, u) }
                    else Profiles.altitude(segTrack) { Units.heightValue(it, u) }
                }
                val timeLabel: (Long) -> String = { Fmt.time(it, zone) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Profile", Modifier.weight(1f), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                    FilterChip(showSpeedProfile, { showSpeedProfile = true }, { Text("Speed") })
                    Spacer(Modifier.padding(start = 6.dp))
                    FilterChip(!showSpeedProfile, { showSpeedProfile = false }, { Text("Altitude") })
                }
                ProfileChart(
                    series = series,
                    bands = emptyList(),
                    unit = if (showSpeedProfile) Units.speedLabel(u) else Units.heightLabel(u),
                    timeLabel = timeLabel,
                    lineColor = if (showSpeedProfile) MaterialTheme.colorScheme.tertiary else segColor,
                    onCursor = { scrubTime = it },
                )
            }

            // ---- photos taken on this run/lift -----------------------------------------------------------
            if (segPhotos.isNotEmpty()) {
                Text("Photos", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
                PhotoStrip(segPhotos, zone) { p -> onPhotoClick?.invoke(p) }
            }

            Spacer(Modifier.height(8.dp))
        }
    }
}
