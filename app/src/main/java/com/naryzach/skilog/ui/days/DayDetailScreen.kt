package com.naryzach.skilog.ui.days

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Place
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Checkbox
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.naryzach.skilog.data.repo.MergeRules
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.db.SegmentEntity
import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.media.PhotoGeo
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.ConfirmDialog
import com.naryzach.skilog.ui.components.Fmt
import com.naryzach.skilog.ui.components.MapLine
import com.naryzach.skilog.ui.components.MapMarker
import com.naryzach.skilog.ui.components.PhotoStrip
import com.naryzach.skilog.ui.components.PhotoViewerDialog
import com.naryzach.skilog.ui.components.SegmentDetailSheet
import com.naryzach.skilog.ui.components.rememberPhotoPins
import com.naryzach.skilog.ui.components.Profiles
import com.naryzach.skilog.ui.components.ProfileBand
import com.naryzach.skilog.ui.components.ProfileChart
import com.naryzach.skilog.ui.components.RatingStars
import com.naryzach.skilog.ui.components.SectionTitle
import com.naryzach.skilog.ui.components.StatGrid
import com.naryzach.skilog.ui.components.StatTile
import com.naryzach.skilog.ui.components.TrackMap
import com.naryzach.skilog.ui.components.appViewModel
import com.naryzach.skilog.ui.laps.LapRow
import com.naryzach.skilog.ui.components.container
import com.naryzach.skilog.ui.mountains.MountainPickerDialog
import com.naryzach.skilog.ui.theme.ExtraColors
import com.naryzach.skilog.ui.theme.extra
import com.naryzach.skilog.ui.theme.forType
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

private val CONDITIONS = listOf("Powder", "Packed powder", "Groomed", "Corduroy", "Spring snow", "Slush", "Icy", "Crud", "Wind", "Fog", "Bluebird", "Snowing", "Crowded", "Empty")

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun DayDetailScreen(id: String, onBack: () -> Unit, onOpenMountain: (String) -> Unit, onOpenLap: (Long) -> Unit) {
    val vm = appViewModel(key = "day-$id") { DayViewModel(it, id) }
    val c = container()
    val context = LocalContext.current
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    val session by vm.session.collectAsStateWithLifecycle()
    val segments by vm.segments.collectAsStateWithLifecycle()
    val laps by vm.laps.collectAsStateWithLifecycle()
    val library by c.library.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val track by vm.track.collectAsStateWithLifecycle()
    val missing by vm.trackMissing.collectAsStateWithLifecycle()
    val busy by vm.busy.collectAsStateWithLifecycle()
    val message by vm.message.collectAsStateWithLifecycle()
    val terrainBounds by vm.terrainBounds.collectAsStateWithLifecycle()
    val terrainStyle by vm.terrainStyle.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var pickingMountain by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    var confirmReanalyze by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var showRests by remember { mutableStateOf(false) }
    var profileSpeed by remember { mutableStateOf(false) }
    var mapBySpeed by remember { mutableStateOf(true) }
    val u = settings.units

    // the run or lift whose map and details are open (its index in the day), and the photo being looked at
    var detail by remember { mutableStateOf<Int?>(null) }
    var viewingPhoto by remember { mutableStateOf<Long?>(null) }
    val photos by vm.photos.collectAsStateWithLifecycle()
    val photoPins = rememberPhotoPins(photos)
    // the moment under the finger while scrubbing "Through the day"; the map shows a dot where you were
    var scrubTime by remember { mutableStateOf<Long?>(null) }
    LaunchedEffect(message) { message?.let { snackbar.showSnackbar(it); vm.message.value = null } }
    val merged by vm.merged.collectAsStateWithLifecycle()
    LaunchedEffect(merged) {
        val result = merged ?: return@LaunchedEffect
        val choice = snackbar.showSnackbar(mergedMessage(result), "Undo", withDismissAction = true, duration = SnackbarDuration.Indefinite)
        vm.merged.value = null
        if (choice == SnackbarResult.ActionPerformed) { detail = null; vm.undoMerge(result) }
    }

    val exportGpx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        if (uri != null) scope.launch {
            try {
                context.contentResolver.openOutputStream(uri, "wt")?.use { c.dataManager.writeSessionGpx(id, it) }
                snackbar.showSnackbar("GPX file saved")
            } catch (e: Exception) { snackbar.showSnackbar("Couldn't save: ${e.message}") }
        }
    }

    val s = session
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(s?.displayTitle ?: "Ski day", maxLines = 1) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (s != null) IconButton({ shareText(context, summaryText(s, u)) }) { Icon(Icons.Filled.Share, "Share summary") }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Edit notes & rating") }, { menu = false; editing = true })
                            DropdownMenuItem({ Text("Change mountain") }, { menu = false; pickingMountain = true })
                            DropdownMenuItem({ Text("Share GPX file") }, {
                                menu = false
                                scope.launch { shareGpx(context, c, id, s?.let { "${it.displayTitle} ${it.date}" } ?: "ski-day") }
                            })
                            DropdownMenuItem({ Text("Save GPX file…") }, { menu = false; exportGpx.launch("${s?.date ?: "ski-day"}-${(s?.mountainName?.ifBlank { null } ?: "ski-day").replace(' ', '-')}.gpx") })
                            val current = s
                            if (current != null && library?.sessions.orEmpty().any { it.id != current.id && MergeRules.refusal(listOf(current, it)) == null }) {
                                DropdownMenuItem({ Text("Merge with another recording…") }, { menu = false; merging = true })
                            }
                            DropdownMenuItem({ Text("Re-analyze runs & lifts") }, { menu = false; confirmReanalyze = true })
                            DropdownMenuItem({ Text("Delete this day") }, { menu = false; confirmDelete = true })
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (s == null) { Box(Modifier.padding(padding).fillMaxSize()); return@Scaffold }
        val zone = s.zone
        val timeLabel: (Long) -> String = { Fmt.time(it, zone) }
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (busy) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            // ---- header -----------------------------------------------------------------------------------------
            item {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(Fmt.fullDate(s.date), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(
                        "${timeLabel(s.startTime)} – ${s.endTime?.let(timeLabel) ?: "…"} · ${Units.duration(s.elapsedMs)}" + if (s.source == "IMPORTED") " · imported" else "",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        Icon(Icons.Filled.Place, null, Modifier.size(18.dp), tint = MaterialTheme.colorScheme.primary)
                        if (s.mountainName.isNotBlank()) {
                            Text(
                                s.mountainName + if (s.mountainRegion.isNotBlank()) " · ${s.mountainRegion}" else "",
                                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.primary, fontWeight = FontWeight.Medium,
                                modifier = Modifier.clip(RoundedCornerShape(6.dp)).let { m -> if (s.mountainKey.isNotBlank()) m.clickable { onOpenMountain(s.mountainKey) } else m },
                            )
                        } else Text("Unknown mountain", style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.clickable { pickingMountain = true })
                    }
                    if (s.rating > 0) RatingStars(s.rating, Modifier.padding(top = 2.dp))
                    if (s.conditions.isNotBlank()) FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        s.conditions.split(',').filter { it.isNotBlank() }.forEach { com.naryzach.skilog.ui.components.Pill(it, MaterialTheme.colorScheme.secondary) }
                    }
                }
            }
            // ---- numbers ----------------------------------------------------------------------------------------
            item {
                StatGrid(
                    listOf(
                        { m -> StatTile("Runs", "${s.runCount}", m, accent = MaterialTheme.extra.run) },
                        { m -> StatTile("Vertical", Units.height(s.verticalM, u), m) },
                        { m -> StatTile("Distance", Units.distance(s.distanceM, u), m) },
                        { m -> StatTile("Top speed", Units.speed(s.topSpeed, u), m) },
                        { m -> StatTile("Average speed", Units.speed(s.avgSpeed, u), m, sub = "on runs") },
                        { m -> StatTile("Lifts", "${s.liftCount}", m, sub = Units.height(s.liftVerticalM, u) + " up", accent = MaterialTheme.extra.lift) },
                        { m -> StatTile("Longest run", Units.distanceShort(s.longestRunM, u), m) },
                        { m -> StatTile("Biggest drop", Units.height(s.biggestDropM, u), m) },
                        { m -> StatTile("Steepest pitch", Units.slope(s.steepestDeg), m) },
                        { m -> StatTile("Highest point", Units.height(s.maxAlt, u), m, sub = "lowest ${Units.height(s.minAlt, u)}") },
                    ),
                )
            }
            item { TimeSplit(s) }
            if (s.batteryStart >= 0 && s.batteryEnd >= 0 && s.elapsedMs > 0) item {
                Text("Battery: ${s.batteryStart}% → ${s.batteryEnd}%", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            // ---- map & profile -------------------------------------------------------------------------------------
            val t = track
            if (missing) item { AppCard { Text("The GPS points for this day aren't available, so the map and charts can't be drawn.", Modifier.padding(16.dp)) } }
            else if (t == null) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
            else {
                item {
                    val colors = MaterialTheme.extra
                    val lines = remember(t, segments, colors) { mapLines(t, segments, colors) }
                    val markers = remember(t) { listOf(MapMarker(t.lat.first(), t.lon.first(), Color(0xFF2E9E5B)), MapMarker(t.lat.last(), t.lon.last(), Color(0xFFE5484D))) }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        SectionTitle("Map")
                        TrackMap(
                            lines, markers = markers, colorBySpeed = mapBySpeed, topSpeed = max(s.topSpeed, 8.0),
                            photoPins = photoPins, onPhotoClick = { viewingPhoto = it },
                            cursorLocation = scrubTime?.let { at -> PhotoGeo.interpolateAt(t, at)?.let { it.lat to it.lon } },
                            onLineClick = { idx -> if (segments.any { it.idx == idx && it.segmentType != SegmentType.REST }) detail = idx },
                            terrainBounds = terrainBounds, terrainStyle = terrainStyle, onStyleChange = vm::setTerrainStyle,
                            scaleLabel = { m -> if (u == UnitSystem.IMPERIAL) { if (m >= 1609) "${Units.num(m / 1609.344, 1)} mi" else "${Units.num(m / 0.3048, 0)} ft" } else { if (m >= 1000) "${Units.num(m / 1000, 1)} km" else "${Units.num(m, 0)} m" } },
                        )
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("Color runs by speed", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Switch(mapBySpeed, { mapBySpeed = it })
                        }
                        Legend()
                        Text("Tap a run or lift on the map, or in the list below, to see it up close.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                item {
                    val series = remember(t, profileSpeed, u) {
                        if (profileSpeed) Profiles.speed(t) { Units.speedValue(it, u) } else Profiles.altitude(t) { Units.heightValue(it, u) }
                    }
                    val colors = MaterialTheme.extra
                    val bands = remember(segments, colors) { segments.filter { it.segmentType != SegmentType.REST }.map { ProfileBand(it.startTime, it.endTime, colors.forType(it.segmentType), it.idx) } }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Text("Through the day", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                            FilterChip(!profileSpeed, { profileSpeed = false }, { Text("Altitude") })
                            androidx.compose.foundation.layout.Spacer(Modifier.size(6.dp))
                            FilterChip(profileSpeed, { profileSpeed = true }, { Text("Speed") })
                        }
                        ProfileChart(
                            series, bands, unit = if (profileSpeed) Units.speedLabel(u) else Units.heightLabel(u), timeLabel = timeLabel,
                            lineColor = if (profileSpeed) MaterialTheme.colorScheme.tertiary else MaterialTheme.colorScheme.onSurface,
                            onCursor = { scrubTime = it },
                        )
                        Text("Drag along the chart to see where you were on the map.", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                // after the chart, so the map and the chart can be on screen together
                if (photos.isNotEmpty()) item {
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Photos · ${photos.size}", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                        PhotoStrip(photos, zone) { viewingPhoto = it.id }
                    }
                }
            }
            // ---- runs --------------------------------------------------------------------------------------------------
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                    Text("Runs & lifts", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text("Show rests", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Switch(showRests, { showRests = it }, Modifier.padding(start = 8.dp))
                }
            }
            val rows = segments.filter { showRests || it.segmentType != SegmentType.REST }
            if (rows.isEmpty()) item { Text("No runs or lifts were found on this day.", color = MaterialTheme.colorScheme.onSurfaceVariant) }
            val counters = HashMap<SegmentType, Int>()
            val numbered = rows.map { r -> val n = (counters[r.segmentType] ?: 0) + 1; counters[r.segmentType] = n; r to n }
            items(numbered, key = { it.first.id }) { (seg, n) ->
                SegmentRow(seg, n, u, timeLabel, onClick = { if (seg.segmentType != SegmentType.REST) detail = seg.idx }, onChangeType = { vm.changeType(seg.id, it) })
            }
            // ---- fast laps -------------------------------------------------------------------------------------------------
            if (laps.isNotEmpty()) {
                item { SectionTitle("Fast laps") }
                itemsIndexed(laps, key = { _, lap -> "lap-${lap.id}" }) { i, lap ->
                    val course = library?.courseOf(lap.id)
                    val rank = course?.laps?.indexOfFirst { it.id == lap.id }?.plus(1)
                    LapRow(
                        rank = rank?.takeIf { (course?.laps?.size ?: 0) > 1 },
                        title = "Lap ${i + 1} · ${timeLabel(lap.startTime)}",
                        subtitle = (course?.name ?: "Fast lap") + " · top ${Units.speed(lap.topSpeed, u)} · ${Units.distanceShort(lap.distanceM, u)}",
                        timeMs = lap.durationMs, deltaMs = course?.takeIf { it.laps.size > 1 }?.let { lap.durationMs - it.best.durationMs },
                        onClick = { onOpenLap(lap.id) },
                    )
                }
            }
            // ---- notes ---------------------------------------------------------------------------------------------------
            if (s.notes.isNotBlank()) item {
                SectionTitle("Notes")
                AppCard { Text(s.notes, Modifier.padding(14.dp)) }
            }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp)) }
        }
    }

    // ---- dialogs ------------------------------------------------------------------------------------------------------
    val openSegment = detail?.let { idx -> segments.firstOrNull { it.idx == idx } }
    if (openSegment != null && s != null) SegmentDetailSheet(
        segment = openSegment.toSegment(),
        number = segments.count { it.segmentType == openSegment.segmentType && it.idx <= openSegment.idx },
        track = track, photos = photos, u = u, zone = s.zone,
        onPhotoClick = { viewingPhoto = it.id }, onDismiss = { detail = null },
    )
    val viewing = viewingPhoto?.let { id -> photos.firstOrNull { it.id == id } }
    if (viewing != null && s != null) PhotoViewerDialog(
        photo = viewing, u = u, zone = s.zone,
        onUpdateCaption = { vm.setPhotoCaption(viewing.id, it) }, onRemove = { vm.removePhoto(viewing.id) }, onDismiss = { viewingPhoto = null },
    )
    if (editing && s != null) EditDetailsDialog(s, { title, notes, rating, cond -> vm.saveDetails(title, notes, rating, cond) }, { editing = false })
    if (pickingMountain) {
        val t = track
        val mid = t?.let { it.size / 2 }
        MountainPickerDialog(
            nearLat = mid?.let { t.lat[it] }, nearLon = mid?.let { t.lon[it] },
            onPick = { vm.setMountain(it); pickingMountain = false }, onDismiss = { pickingMountain = false },
        )
    }
    if (merging && s != null) {
        val candidates = remember(library, s) { library?.sessions?.filter { it.id != s.id && MergeRules.refusal(listOf(s, it)) == null }.orEmpty() }
        MergeDaysDialog(
            current = s,
            candidates = candidates,
            u = u,
            onMerge = { ids -> merging = false; detail = null; vm.mergeWith(ids) },
            onDismiss = { merging = false },
        )
    }
    if (confirmReanalyze) ConfirmDialog(
        "Re-analyze this day?", "SkiLog will work out the runs and lifts again from the GPS points, using your current detection setting. Runs or lifts you changed by hand are reset.",
        "Re-analyze", { vm.reanalyze() }, { confirmReanalyze = false },
    )
    if (confirmDelete) ConfirmDialog(
        "Delete this day?",
        "The day and its GPS track are deleted from this phone. Backups already made are not touched." +
            if (photos.isNotEmpty()) " Its ${if (photos.size == 1) "photo stays" else "${photos.size} photos stay"} in your Photos app." else "",
        "Delete", { vm.delete(onBack) }, { confirmDelete = false }, destructive = true,
    )
}

@Composable
private fun Legend() {
    val e = MaterialTheme.extra
    Row(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalAlignment = Alignment.CenterVertically) {
        for ((label, color) in listOf("Run" to e.run, "Lift" to e.lift, "Climb" to e.climb)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(color))
                Text(" $label", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

@Composable
private fun TimeSplit(s: SessionEntity) {
    val total = max(1L, s.runMs + s.liftMs + s.restMs).toFloat()
    val e = MaterialTheme.extra
    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.fillMaxWidth().height(12.dp).clip(RoundedCornerShape(6.dp))) {
            if (s.runMs > 0) Box(Modifier.weight(s.runMs / total).fillMaxSize().background(e.run))
            if (s.liftMs > 0) Box(Modifier.weight(s.liftMs / total).fillMaxSize().background(e.lift))
            if (s.restMs > 0) Box(Modifier.weight(s.restMs / total).fillMaxSize().background(e.rest.copy(alpha = 0.5f)))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(14.dp)) {
            TimeLegend("Skiing", s.runMs, e.run, s.elapsedMs)
            TimeLegend("Lifts", s.liftMs, e.lift, s.elapsedMs)
            TimeLegend("Resting", s.restMs, e.rest, s.elapsedMs)
        }
    }
}

@Composable
private fun TimeLegend(label: String, ms: Long, color: Color, total: Long) {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.size(10.dp).clip(CircleShape).background(color))
        Text(" $label ${Units.duration(ms)}" + if (total > 0) " (${(ms * 100 / total)}%)" else "", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

@Composable
private fun SegmentRow(seg: SegmentEntity, number: Int, u: UnitSystem, timeLabel: (Long) -> String, onClick: () -> Unit, onChangeType: (SegmentType) -> Unit) {
    val e = MaterialTheme.extra
    val color = e.forType(seg.segmentType)
    var menu by remember { mutableStateOf(false) }
    // a gondola ridden back down is a lift that goes down
    val rideDown = seg.segmentType == SegmentType.LIFT && seg.endAlt < seg.startAlt - 20
    AppCard(onClick = onClick, shape = RoundedCornerShape(14.dp)) {
        Row(Modifier.padding(start = 12.dp, top = 8.dp, bottom = 8.dp, end = 2.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Box(Modifier.size(34.dp).clip(CircleShape).background(color.copy(alpha = 0.18f)), contentAlignment = Alignment.Center) {
                Text(if (seg.segmentType == SegmentType.REST) "·" else "$number", color = color, fontWeight = FontWeight.Bold)
            }
            Column(Modifier.weight(1f)) {
                Text(
                    "${seg.segmentType.label}${if (seg.segmentType == SegmentType.REST) "" else " $number"}${if (rideDown) " (ride down)" else ""}${if (seg.edited) " (edited)" else ""}",
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold,
                )
                Text(
                    "${timeLabel(seg.startTime)} · ${Units.duration(seg.durationMs)}" +
                        if (seg.segmentType != SegmentType.REST) " · ${Units.distanceShort(seg.distanceM, u)}" else "",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (seg.segmentType != SegmentType.REST) Column(horizontalAlignment = Alignment.End) {
                Text(
                    (if (seg.segmentType == SegmentType.RUN || rideDown) "↓ " else "↑ ") + Units.height(if (rideDown) seg.startAlt - seg.endAlt else seg.verticalM, u),
                    style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold,
                )
                Text(
                    if (seg.segmentType == SegmentType.RUN) "max ${Units.speed(seg.maxSpeed, u)} · ${Units.slope(seg.avgSlopeDeg)}" else "avg ${Units.speed(seg.avgSpeed, u)}",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Box {
                IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "Change type", Modifier.size(20.dp)) }
                DropdownMenu(menu, { menu = false }) {
                    Text("Mark as…", Modifier.padding(horizontal = 16.dp, vertical = 6.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    for (type in SegmentType.entries) if (type != seg.segmentType) DropdownMenuItem({ Text(type.label) }, { menu = false; onChangeType(type) })
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EditDetailsDialog(s: SessionEntity, onSave: (String, String, Int, String) -> Unit, onDismiss: () -> Unit) {
    var title by remember { mutableStateOf(s.title) }
    var notes by remember { mutableStateOf(s.notes) }
    var rating by remember { mutableIntStateOf(s.rating) }
    var conditions by remember { mutableStateOf(s.conditions.split(',').filter { it.isNotBlank() }.toSet()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Day details") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.then(Modifier)) {
                OutlinedTextField(title, { title = it }, label = { Text("Title (optional)") }, placeholder = { Text(s.mountainName.ifBlank { "Ski day" }) }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Text("How was it?", style = MaterialTheme.typography.labelLarge)
                RatingStars(rating, size = 32.dp, onChange = { rating = it })
                Text("Conditions", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    CONDITIONS.forEach { cnd ->
                        FilterChip(cnd in conditions, { conditions = if (cnd in conditions) conditions - cnd else conditions + cnd }, { Text(cnd) })
                    }
                }
                OutlinedTextField(notes, { notes = it }, label = { Text("Notes") }, minLines = 3, modifier = Modifier.fillMaxWidth())
            }
        },
        confirmButton = { TextButton({ onSave(title, notes, rating, CONDITIONS.filter { it in conditions }.joinToString(",")); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun MergeDaysDialog(
    current: SessionEntity,
    candidates: List<SessionEntity>,
    u: UnitSystem,
    onMerge: (List<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var picked by remember { mutableStateOf(emptySet<String>()) }
    val chosen = listOf(current) + candidates.filter { it.id in picked }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Merge with another recording") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    "Only recordings from this ski day are listed. The ones you tick are combined into this one and removed. " + mergeNotes(chosen),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                LazyColumn(
                    modifier = Modifier.fillMaxWidth().heightIn(max = 280.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    items(candidates, key = { it.id }) { other ->
                        MergeCandidateRow(other, u, checked = other.id in picked) {
                            picked = if (other.id in picked) picked - other.id else picked + other.id
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = { onMerge(picked.toList()) }, enabled = picked.isNotEmpty() && MergeRules.refusal(chosen) == null) {
                Text(if (picked.size > 1) "Merge (${picked.size + 1})" else "Merge")
            }
        },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun MergeCandidateRow(s: SessionEntity, u: UnitSystem, checked: Boolean, onToggle: () -> Unit) {
    val zone = s.zone
    val range = "${Fmt.time(s.startTime, zone)} – ${s.endTime?.let { Fmt.time(it, zone) } ?: "…"}"
    AppCard(
        onClick = onToggle,
        shape = RoundedCornerShape(12.dp),
        color = if (checked) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Checkbox(checked = checked, onCheckedChange = { onToggle() })
            Column(Modifier.weight(1f)) {
                Text(s.displayTitle, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${Fmt.shortDay(s.date)} · $range", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text("${Fmt.count(s.runCount, "run")} · ${Units.height(s.verticalM, u)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}

/** Runs, lifts and rests as lines for the map (each thinned to at most ~300 points). */
internal fun mapLines(track: Track, segments: List<SegmentEntity>, colors: ExtraColors): List<MapLine> {
    if (track.isEmpty) return emptyList()
    val speeds = Profiles.rawSpeeds(track)
    return segments.map { s ->
        val a = s.startIdx.coerceIn(0, track.size - 1)
        val b = s.endIdx.coerceIn(a, track.size - 1)
        val stride = max(1, (b - a + 1) / 300)
        val idx = (a..b step stride).toMutableList().also { if (it.last() != b) it.add(b) }
        val type = s.segmentType
        MapLine(
            lat = DoubleArray(idx.size) { track.lat[idx[it]] }, lon = DoubleArray(idx.size) { track.lon[idx[it]] },
            color = colors.forType(type), id = s.idx, dashed = type == SegmentType.LIFT || type == SegmentType.CLIMB,
            widthDp = if (type == SegmentType.REST) 1.5f else 3.5f, tappable = type != SegmentType.REST,
            speeds = if (type == SegmentType.RUN) DoubleArray(idx.size) { speeds[idx[it]].let { v -> if (v.isNaN()) 0.0 else v } } else null,
        )
    }
}

internal fun summaryText(s: SessionEntity, u: UnitSystem): String = buildString {
    appendLine("${s.displayTitle} · ${Fmt.fullDate(s.date)}")
    appendLine("${Fmt.count(s.runCount, "run")} · ${Units.height(s.verticalM, u)} vertical · ${Units.distance(s.distanceM, u)}")
    appendLine("Top speed ${Units.speed(s.topSpeed, u)} · average ${Units.speed(s.avgSpeed, u)}")
    appendLine("${Fmt.count(s.liftCount, "lift")} · ${Units.duration(s.elapsedMs)} out")
    if (s.notes.isNotBlank()) appendLine(s.notes)
    append("Tracked with SkiLog")
}

private fun shareText(context: android.content.Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share your day"))
}

private suspend fun shareGpx(context: android.content.Context, c: com.naryzach.skilog.AppContainer, id: String, name: String) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").also { it.mkdirs() }
        File(dir, name.replace(Regex("[^A-Za-z0-9._ -]"), "").trim().replace(' ', '-').ifBlank { "ski-day" } + ".gpx").also { f ->
            f.outputStream().use { c.dataManager.writeSessionGpx(id, it) }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType("application/gpx+xml").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share GPX").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
