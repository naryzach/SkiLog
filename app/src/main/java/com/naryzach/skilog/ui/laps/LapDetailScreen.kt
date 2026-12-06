package com.naryzach.skilog.ui.laps

import android.content.Context
import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.AppContainer
import com.naryzach.skilog.core.Laps
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.db.LapEntity
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.ConfirmDialog
import com.naryzach.skilog.ui.components.Fmt
import com.naryzach.skilog.ui.components.MapLine
import com.naryzach.skilog.ui.components.MapMarker
import com.naryzach.skilog.ui.components.Pill
import com.naryzach.skilog.ui.components.SectionTitle
import com.naryzach.skilog.ui.components.TextInputDialog
import com.naryzach.skilog.ui.components.TrackMap
import com.naryzach.skilog.ui.components.appViewModel
import com.naryzach.skilog.ui.components.container
import com.naryzach.skilog.ui.theme.extra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import kotlin.math.max

private enum class Compare(val label: String) { SPEED("Speed"), GAP("Time gap"), G("G-force"), ALT("Altitude") }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LapDetailScreen(lapId: Long, onBack: () -> Unit, onOpenLap: (Long) -> Unit, onOpenDay: (String) -> Unit) {
    val vm = appViewModel(key = "lap-$lapId") { LapViewModel(it, lapId) }
    val c = container()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val lap by vm.lap.collectAsStateWithLifecycle()
    val settings by vm.settings.collectAsStateWithLifecycle()
    val data by vm.data.collectAsStateWithLifecycle()
    val library by c.library.collectAsStateWithLifecycle()
    val snackbar = remember { SnackbarHostState() }
    var menu by remember { mutableStateOf(false) }
    var renaming by remember { mutableStateOf(false) }
    var confirmDelete by remember { mutableStateOf(false) }
    var compare by remember { mutableStateOf(Compare.SPEED) }
    var pickingReference by remember { mutableStateOf(false) }
    val u = settings.units

    val saveGpx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/gpx+xml")) { uri ->
        if (uri != null) scope.launch {
            try {
                context.contentResolver.openOutputStream(uri, "wt")?.use { c.dataManager.writeLapGpx(lapId, it) }
                snackbar.showSnackbar("GPX file saved")
            } catch (e: Exception) { snackbar.showSnackbar("Couldn't save: ${e.message}") }
        }
    }

    val l = lap
    val course = library?.courseOf(lapId)
    val day = l?.let { library?.session(it.sessionId) }
    val title = course?.name ?: l?.name?.ifBlank { null } ?: "Fast lap"

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
                actions = {
                    if (l != null) IconButton({ shareText(context, summary(l, course?.laps?.indexOfFirst { it.id == l.id }?.plus(1), course?.laps?.size, u)) }) { Icon(Icons.Filled.Share, "Share the time") }
                    Box {
                        IconButton({ menu = true }) { Icon(Icons.Filled.MoreVert, "More") }
                        DropdownMenu(menu, { menu = false }) {
                            DropdownMenuItem({ Text("Name this course") }, { menu = false; renaming = true })
                            DropdownMenuItem({ Text("Share GPX of this lap") }, { menu = false; scope.launch { shareLapGpx(context, c, lapId, "$title ${day?.date ?: ""}") } })
                            DropdownMenuItem({ Text("Save GPX file…") }, { menu = false; saveGpx.launch("fast-lap-${day?.date ?: lapId}.gpx") })
                            if (day != null) DropdownMenuItem({ Text("Open the day") }, { menu = false; onOpenDay(day.id) })
                            DropdownMenuItem({ Text("Delete this lap") }, { menu = false; confirmDelete = true })
                        }
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        if (l == null) { Box(Modifier.padding(padding).fillMaxSize()); return@Scaffold }
        val rank = course?.laps?.indexOfFirst { it.id == l.id }?.plus(1)
        val field = course?.laps?.size ?: 1
        val ref = data?.reference
        val zone = day?.zone
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            // ---- the time -------------------------------------------------------------------------------------
            item {
                AppCard(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(24.dp)) {
                    Column(Modifier.fillMaxWidth().padding(20.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            Units.lapTime(l.durationMs),
                            style = MaterialTheme.typography.displayLarge.copy(fontSize = 64.sp, lineHeight = 68.sp, fontFeatureSettings = "tnum"),
                            fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            when {
                                field <= 1 || rank == null -> Pill("First lap on this course", MaterialTheme.colorScheme.onPrimaryContainer)
                                rank == 1 -> Pill("Best on this course", MaterialTheme.extra.good)
                                else -> Pill("#$rank of $field", MaterialTheme.colorScheme.onPrimaryContainer)
                            }
                        }
                        if (ref != null) {
                            val diff = l.durationMs - ref.durationMs
                            Text(
                                "${Units.lapDelta(diff)} ${if (diff <= 0) "faster than" else "behind"} ${if (course?.best?.id == ref.id) "the best" else "the compared lap"} (${Units.lapTime(ref.durationMs)} s)",
                                style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
                            )
                        }
                        Text(
                            (day?.let { Fmt.fullDate(it.date) + " · " } ?: "") + (if (zone != null) Fmt.time(l.startTime, zone) else Fmt.time(l.startTime)) +
                                (day?.mountainName?.ifBlank { null }?.let { " · $it" } ?: ""),
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f),
                        )
                    }
                }
            }

            // ---- the numbers --------------------------------------------------------------------------------------
            item {
                LapStatGrid(
                    buildList {
                        add("Top speed" to Units.speed(l.topSpeed, u))
                        add("Average speed" to Units.speed(l.avgSpeed, u))
                        add("Distance" to Units.distanceShort(l.distanceM, u))
                        add("Vertical" to Units.height(l.verticalM, u))
                        add("Average slope" to Units.slope(l.avgSlopeDeg))
                        add("Steepest pitch" to Units.slope(l.maxSlopeDeg))
                        if (l.maxG != null) add("Peak G-force" to "${Units.num(l.maxG, 1)} g")
                        add("GPS rate" to "${Units.num(l.fixHz, 1)} Hz" + if (l.minSats > 0) " · ${l.minSats}+ sats" else "")
                    },
                )
            }
            if (l.fixHz < 2.5) item {
                Text(
                    "Your phone delivered about ${Units.num(l.fixHz, 1)} GPS fixes a second on this lap. Most phones top out near one a second, " +
                        "so the time is worked out between fixes. Phones with faster GPS give finer splits and charts.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            // ---- splits ---------------------------------------------------------------------------------------------
            item { SectionTitle("Splits") }
            item { Splits(l, ref, byHeight = l.verticalM >= 15.0) }

            // ---- map ----------------------------------------------------------------------------------------------------
            val d = data
            item { SectionTitle("Line") }
            item {
                val path = d?.path
                if (d == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (path == null) AppCard { Text("The GPS points for this lap aren't available.", Modifier.padding(16.dp)) }
                else {
                    val dashed = MaterialTheme.colorScheme.tertiary
                    val lines = remember(d, dashed) {
                        // the compared lap goes on top, thin and dashed, so it shows where the two lines run together
                        listOfNotNull(
                            MapLine(path.lat, path.lon, Color(0xFF1565C0), id = 0, widthDp = 4.5f, speeds = path.speed),
                            d.refPath?.let { MapLine(it.lat, it.lon, dashed, id = 1, dashed = true, widthDp = 2f) },
                        )
                    }
                    val markers = remember(path) { listOf(MapMarker(path.lat.first(), path.lon.first(), Color(0xFF2E9E5B)), MapMarker(path.lat.last(), path.lon.last(), Color(0xFFE5484D))) }
                    Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        TrackMap(
                            lines, markers = markers, colorBySpeed = true, topSpeed = max(l.topSpeed, 8.0),
                            scaleLabel = { m -> if (u == UnitSystem.IMPERIAL) "${Units.num(m / 0.3048, 0)} ft" else "${Units.num(m, 0)} m" },
                        )
                        Text(
                            if (d.refPath != null) "Coloured by speed. The dashed line is the lap you are comparing with." else "Coloured by speed, slow to fast.",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }

            // ---- compare ----------------------------------------------------------------------------------------------
            item {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(top = 12.dp)) {
                    Text("Along the course", Modifier.weight(1f), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    if (d != null && d.candidates.isNotEmpty()) Box {
                        TextButton({ pickingReference = true }) {
                            Text("vs ${ref?.let { Units.lapTime(it.durationMs) } ?: "—"} s")
                            Icon(Icons.Filled.ArrowDropDown, null)
                        }
                        DropdownMenu(pickingReference, { pickingReference = false }) {
                            d.candidates.forEach { other ->
                                val n = course?.laps?.indexOfFirst { it.id == other.id }?.plus(1)
                                DropdownMenuItem(
                                    { Text("${Units.lapTime(other.durationMs)} s · ${library?.session(other.sessionId)?.date?.let { Fmt.shortDay(it) } ?: ""}" + if (n == 1) " · best" else "") },
                                    { pickingReference = false; vm.chosenReference.value = other.id },
                                )
                            }
                        }
                    }
                }
            }
            item {
                val modes = Compare.entries.filter { m -> (m != Compare.GAP || d?.refProfile != null) && (m != Compare.G || d?.profile?.g?.any { !it.isNaN() } == true || d?.refProfile?.g?.any { !it.isNaN() } == true) }
                Row(
                    modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    modes.forEach { m -> FilterChip(compare == m, { compare = m }, { Text(m.label, maxLines = 1, softWrap = false) }) }
                }
            }
            item {
                val p = d?.profile
                if (d == null) LinearProgressIndicator(Modifier.fillMaxWidth())
                else if (p == null) Text("This lap is too short to chart.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                else {
                    val mine = MaterialTheme.colorScheme.primary
                    val theirs = MaterialTheme.colorScheme.tertiary
                    val mode = if (compare == Compare.GAP && d.refProfile == null) Compare.SPEED else compare
                    val series = remember(d, mode, u, mine, theirs) { chartSeries(d, mode, u, mine, theirs) }
                    val unit = when (mode) {
                        Compare.SPEED -> Units.speedLabel(u)
                        Compare.GAP -> "s"
                        Compare.G -> "g"
                        Compare.ALT -> Units.heightLabel(u)
                    }
                    AppCard {
                        Column(Modifier.padding(12.dp)) {
                            SeriesChart(series, xUnit = Units.heightLabel(u), yUnit = unit, zeroLine = mode == Compare.GAP)
                            Text(
                                if (mode == Compare.GAP) "Above zero you were behind the other lap at that point; below, ahead." else "Drag along the chart to read both laps at once.",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                }
            }

            // ---- the course ----------------------------------------------------------------------------------------------
            if (course != null && course.laps.size > 1) {
                item { SectionTitle("This course") }
                val best = course.best
                itemsRanked(course.laps.take(10)) { i, other ->
                    val otherDay = library?.session(other.sessionId)
                    LapRow(
                        rank = i + 1, title = otherDay?.let { Fmt.shortDay(it.date) + " · " + Fmt.time(other.startTime, it.zone) } ?: Fmt.dateTime(other.startTime),
                        subtitle = "Top ${Units.speed(other.topSpeed, u)}" + (other.maxG?.let { " · ${Units.num(it, 1)} g" } ?: ""),
                        timeMs = other.durationMs, deltaMs = other.durationMs - best.durationMs, highlight = other.id == l.id,
                        onClick = if (other.id == l.id) null else ({ onOpenLap(other.id) }),
                    )
                }
                if (course.laps.size > 10) item { Text("…and ${course.laps.size - 10} slower laps", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            item { Spacer(Modifier.height(24.dp)) }
        }
    }

    if (renaming) TextInputDialog("Name this course", course?.laps?.firstOrNull { it.name.isNotBlank() }?.name.orEmpty(), "Course name", onConfirm = { vm.renameCourse(it) }, onDismiss = { renaming = false })
    if (confirmDelete) ConfirmDialog(
        "Delete this lap?", "The lap's time and stats are removed. The day's GPS track is kept.",
        "Delete", { vm.delete(onBack) }, { confirmDelete = false }, destructive = true,
    )
}

/** Like `items` for a plain list, with the position. */
private fun androidx.compose.foundation.lazy.LazyListScope.itemsRanked(list: List<LapEntity>, content: @Composable (Int, LapEntity) -> Unit) {
    list.forEachIndexed { i, lap -> item(key = "lap-${lap.id}") { content(i, lap) } }
}

@Composable
private fun Splits(lap: LapEntity, ref: LapEntity?, byHeight: Boolean) {
    val mine = lap.splitsMs
    val theirs = ref?.splitsMs.orEmpty()
    if (mine.size < 4) { Text("No splits for this lap.", color = MaterialTheme.colorScheme.onSurfaceVariant); return }
    AppCard {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row {
                Text(if (byHeight) "Down the vertical" else "Along the distance", Modifier.weight(1.4f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("Reached", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text("This part", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                if (theirs.size >= 4) Text("vs lap", Modifier.weight(1f), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            val names = listOf("25%", "50%", "75%", "Finish")
            for (i in 0 until 4) {
                val part = mine[i] - if (i == 0) 0 else mine[i - 1]
                val refPart = if (theirs.size >= 4) theirs[i] - (if (i == 0) 0 else theirs[i - 1]) else null
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(names[i], Modifier.weight(1.4f), fontWeight = if (i == 3) FontWeight.Bold else FontWeight.Normal)
                    Text(Units.lapTime(mine[i]), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
                    Text(Units.lapTime(part), Modifier.weight(1f), style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"))
                    if (refPart != null) {
                        val diff = part - refPart
                        Text(
                            if (diff == 0L) "–" else Units.lapDelta(diff).removeSuffix(" s"), Modifier.weight(1f),
                            style = MaterialTheme.typography.bodyMedium.copy(fontFeatureSettings = "tnum"),
                            color = when { diff < 0 -> MaterialTheme.extra.good; diff > 0 -> MaterialTheme.colorScheme.error; else -> MaterialTheme.colorScheme.onSurfaceVariant },
                        )
                    }
                }
            }
        }
    }
}

private fun chartSeries(d: LapData, mode: Compare, u: UnitSystem, mine: Color, theirs: Color): List<ChartSeries> {
    val p = d.profile ?: return emptyList()
    val r = d.refProfile
    fun xs(profile: com.naryzach.skilog.core.LapProfile, n: Int = profile.size) = DoubleArray(n) { Units.heightValue(profile.distance[it], u) }
    return when (mode) {
        Compare.SPEED -> listOfNotNull(
            r?.let { ChartSeries("Compared", xs(it), DoubleArray(it.size) { i -> Units.speedValue(it.speed[i], u) }, theirs, dashed = true) },
            ChartSeries("This lap", xs(p), DoubleArray(p.size) { Units.speedValue(p.speed[it], u) }, mine),
        )
        Compare.ALT -> listOfNotNull(
            r?.let { ChartSeries("Compared", xs(it), DoubleArray(it.size) { i -> Units.heightValue(it.alt[i], u) }, theirs, dashed = true) },
            ChartSeries("This lap", xs(p), DoubleArray(p.size) { Units.heightValue(p.alt[it], u) }, mine),
        )
        Compare.G -> listOfNotNull(
            r?.let { ChartSeries("Compared", xs(it), it.g, theirs, dashed = true) },
            ChartSeries("This lap", xs(p), p.g, mine),
        )
        Compare.GAP -> {
            if (r == null) emptyList()
            else {
                val gap = Laps.gap(p, r)
                listOf(ChartSeries("Gap", xs(p, gap.size), gap, mine))
            }
        }
    }
}

private fun summary(l: LapEntity, rank: Int?, field: Int?, u: UnitSystem): String = buildString {
    append("Fast lap: ${Units.lapTime(l.durationMs)} s")
    if (rank != null && field != null && field > 1) append(if (rank == 1) " (best of $field)" else " (#$rank of $field)")
    appendLine()
    appendLine("Top ${Units.speed(l.topSpeed, u)} · ${Units.distanceShort(l.distanceM, u)} · ${Units.height(l.verticalM, u)} down")
    append("Timed with SkiLog")
}

private fun shareText(context: Context, text: String) {
    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, text)
    context.startActivity(Intent.createChooser(send, "Share your lap").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}

private suspend fun shareLapGpx(context: Context, c: AppContainer, lapId: Long, name: String) {
    val file = withContext(Dispatchers.IO) {
        val dir = File(context.cacheDir, "exports").also { it.mkdirs() }
        File(dir, name.replace(Regex("[^A-Za-z0-9._ -]"), "").trim().replace(' ', '-').ifBlank { "fast-lap" } + ".gpx").also { f ->
            f.outputStream().use { c.dataManager.writeLapGpx(lapId, it) }
        }
    }
    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
    val send = Intent(Intent.ACTION_SEND).setType("application/gpx+xml").putExtra(Intent.EXTRA_STREAM, uri).addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    context.startActivity(Intent.createChooser(send, "Share GPX").addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
}
