package com.naryzach.skilog.ui.mountains

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Terrain
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.naryzach.skilog.AppContainer
import com.naryzach.skilog.core.Analytics
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.EmptyState
import com.naryzach.skilog.ui.components.Fmt
import com.naryzach.skilog.ui.components.MapLine
import com.naryzach.skilog.ui.components.SectionTitle
import com.naryzach.skilog.ui.components.StatGrid
import com.naryzach.skilog.ui.components.StatTile
import com.naryzach.skilog.ui.components.TrackMap
import com.naryzach.skilog.ui.components.appViewModel
import com.naryzach.skilog.ui.components.container
import com.naryzach.skilog.ui.days.DayRow
import com.naryzach.skilog.ui.theme.extra
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlin.math.max

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MountainsScreen(onOpenMountain: (String) -> Unit) {
    val c = container()
    val library by c.library.collectAsStateWithLifecycle()
    Scaffold(topBar = { TopAppBar(title = { Text("Mountains") }) }) { padding ->
        val lib = library
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (lib == null) return@Box
            val mountains = Analytics.byMountain(lib.days)
            if (mountains.isEmpty()) {
                EmptyState(Icons.Filled.Terrain, "No mountains yet", "SkiLog recognises the mountain from where you ski. The ones you've visited are collected here, with totals for each.")
                return@Box
            }
            val u = lib.settings.units
            LazyColumn(contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                item {
                    Text(
                        "${mountains.count { it.key != Analytics.UNKNOWN_KEY }} mountain${if (mountains.count { it.key != Analytics.UNKNOWN_KEY } == 1) "" else "s"} skied",
                        style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                items(mountains, key = { it.key }) { m ->
                    val region = lib.sessions.firstOrNull { it.mountainKey.ifBlank { Analytics.UNKNOWN_KEY } == m.key }?.mountainRegion.orEmpty()
                    AppCard(onClick = { if (m.key != Analytics.UNKNOWN_KEY) onOpenMountain(m.key) }, shape = RoundedCornerShape(18.dp)) {
                        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(m.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            if (region.isNotBlank()) Text(region, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            Row(Modifier.padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(18.dp)) {
                                Figure("${m.totals.days}", if (m.totals.days == 1) "day" else "days")
                                Figure("${m.totals.runs}", "runs")
                                Figure(Units.height(m.totals.verticalM, u), "vertical")
                                Figure(Units.speed(m.totals.topSpeed, u), "top speed")
                            }
                            Text("Last here ${Fmt.shortDay(m.lastDay)} ${m.lastDay.year}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Figure(value: String, label: String) {
    Column {
        Text(value, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold, maxLines = 1)
        Text(label, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

class MountainViewModel(private val c: AppContainer, val key: String) : ViewModel() {
    val lines = MutableStateFlow<List<MapLine>>(emptyList())
    val loading = MutableStateFlow(true)
    val loadedDays = MutableStateFlow(0)

    init {
        viewModelScope.launch(Dispatchers.Default) {
            val lib = c.library.filterNotNull().first()
            val sessions = lib.sessions.filter { it.mountainKey.ifBlank { Analytics.UNKNOWN_KEY } == key }.take(MAX_DAYS)
            val out = ArrayList<MapLine>()
            val runColor = androidx.compose.ui.graphics.Color(0xFF2F7DE1).copy(alpha = 0.35f)
            for ((n, s) in sessions.withIndex()) {
                val track = c.sessions.loadTrack(s.id) ?: continue
                for (seg in c.sessions.segmentsOf(s.id)) {
                    if (seg.segmentType != SegmentType.RUN) continue
                    val a = seg.startIdx.coerceIn(0, track.size - 1)
                    val b = seg.endIdx.coerceIn(a, track.size - 1)
                    val stride = max(1, (b - a + 1) / 120)
                    val idx = (a..b step stride).toMutableList().also { if (it.last() != b) it.add(b) }
                    out += MapLine(DoubleArray(idx.size) { track.lat[idx[it]] }, DoubleArray(idx.size) { track.lon[idx[it]] }, runColor, widthDp = 2.5f)
                }
                loadedDays.value = n + 1
                if (n % 4 == 3) lines.value = out.toList()
            }
            lines.value = out
            loading.value = false
        }
    }

    companion object { const val MAX_DAYS = 40 }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun MountainDetailScreen(key: String, onBack: () -> Unit, onOpenDay: (String) -> Unit) {
    val c = container()
    val vm = appViewModel(key = "mountain-$key") { MountainViewModel(it, key) }
    val library by c.library.collectAsStateWithLifecycle()
    val lines by vm.lines.collectAsStateWithLifecycle()
    val loading by vm.loading.collectAsStateWithLifecycle()
    val lib = library
    val sessions = lib?.sessions?.filter { it.mountainKey.ifBlank { Analytics.UNKNOWN_KEY } == key }.orEmpty()
    val first = sessions.firstOrNull()
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(first?.mountainName ?: "Mountain", maxLines = 1) },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        if (lib == null || first == null) { Box(Modifier.padding(padding).fillMaxSize()); return@Scaffold }
        val u = lib.settings.units
        val days = sessions.map { it.toDayStat() }
        val totals = Analytics.totals(days)
        val seasons = Analytics.bySeason(days, lib.settings.seasonStartMonth)
        LazyColumn(Modifier.padding(padding).fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (first.mountainRegion.isNotBlank()) item { Text(first.mountainRegion, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            item {
                StatGrid(
                    listOf(
                        { m -> StatTile("Days", "${totals.days}", m, sub = "${seasons.size} season${if (seasons.size == 1) "" else "s"}") },
                        { m -> StatTile("Runs", "${totals.runs}", m, sub = "${Units.num(totals.avgRunsPerDay, 1)} a day", accent = MaterialTheme.extra.run) },
                        { m -> StatTile("Vertical", Units.height(totals.verticalM, u), m, sub = "best day ${Units.height(totals.bestDayVerticalM, u)}") },
                        { m -> StatTile("Distance", Units.distance(totals.distanceM, u), m) },
                        { m -> StatTile("Top speed", Units.speed(totals.topSpeed, u), m) },
                        { m -> StatTile("Highest point", Units.height(totals.maxAlt, u), m) },
                    ),
                )
            }
            item {
                SectionTitle("Everywhere you've skied")
                TrackMap(lines, height = 300.dp, scaleLabel = { m -> scaleText(m, u) })
                if (loading) {
                    LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 6.dp))
                    Text("Drawing your runs…", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                } else Text(
                    "Every run you've done here" + (if (sessions.size > MountainViewModel.MAX_DAYS) " (the latest ${MountainViewModel.MAX_DAYS} days)" else "") + ". Brighter lines are the runs you ski most.",
                    style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp),
                )
            }
            if (seasons.size > 1 || seasons.isNotEmpty()) item {
                SectionTitle("Season by season")
                AppCard {
                    Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Row { listOf("Season" to 1.2f, "Days" to 0.7f, "Runs" to 0.8f, "Vertical" to 1.3f).forEach { (h, w) -> Text(h, Modifier.weight(w), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) } }
                        seasons.forEach { (s, t) ->
                            Row {
                                Text(s.label, Modifier.weight(1.2f), fontWeight = FontWeight.Medium)
                                Text("${t.days}", Modifier.weight(0.7f))
                                Text("${t.runs}", Modifier.weight(0.8f))
                                Text(Units.height(t.verticalM, u), Modifier.weight(1.3f))
                            }
                        }
                    }
                }
            }
            item { SectionTitle("Days here") }
            items(sessions, key = { it.id }) { s -> DayRow(s, lib.settings) { onOpenDay(s.id) } }
            item { androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp)) }
        }
    }
}

internal fun scaleText(m: Double, u: UnitSystem): String =
    if (u == UnitSystem.IMPERIAL) { if (m >= 1609) "${Units.num(m / 1609.344, 1)} mi" else "${Units.num(m / 0.3048, 0)} ft" }
    else { if (m >= 1000) "${Units.num(m / 1000, 1)} km" else "${Units.num(m, 0)} m" }
