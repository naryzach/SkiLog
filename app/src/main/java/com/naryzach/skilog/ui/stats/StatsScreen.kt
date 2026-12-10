package com.naryzach.skilog.ui.stats

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDropDown
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.core.Analytics
import com.naryzach.skilog.core.DayStat
import com.naryzach.skilog.core.Season
import com.naryzach.skilog.core.Totals
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.Library
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.BarChart
import com.naryzach.skilog.ui.components.BarPoint
import com.naryzach.skilog.ui.components.EmptyState
import com.naryzach.skilog.ui.components.Fmt
import com.naryzach.skilog.ui.components.LinePoint
import com.naryzach.skilog.ui.components.LineChart
import com.naryzach.skilog.ui.components.SectionTitle
import com.naryzach.skilog.ui.components.StatGrid
import com.naryzach.skilog.ui.components.StatTile
import com.naryzach.skilog.ui.components.container
import com.naryzach.skilog.ui.theme.extra

/** Which season / mountain the numbers are for. A null season means all time. */
private data class Filter(val season: Season?, val mountain: String?)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun StatsScreen(onOpenDay: (String) -> Unit, onOpenMountain: (String) -> Unit, onOpenLaps: () -> Unit) {
    val c = container()
    val library by c.library.collectAsStateWithLifecycle()
    Scaffold(topBar = { TopAppBar(title = { Text("Stats") }) }) { padding ->
        val lib = library
        Box(Modifier.padding(padding).fillMaxSize()) {
            if (lib == null) return@Box
            if (lib.days.isEmpty()) {
                EmptyState(Icons.Filled.BarChart, "Nothing to analyze yet", "Once you've recorded or imported a ski day, your seasons, mountains and records show up here.")
                return@Box
            }
            StatsContent(lib, onOpenDay, onOpenMountain, onOpenLaps)
        }
    }
}

@Composable
private fun StatsContent(lib: Library, onOpenDay: (String) -> Unit, onOpenMountain: (String) -> Unit, onOpenLaps: () -> Unit) {
    val u = lib.settings.units
    var seasonKey by remember { mutableStateOf<Int?>(if (lib.seasons.contains(lib.currentSeason)) lib.currentSeason.startYear else lib.seasons.firstOrNull()?.startYear) }
    var mountain by remember { mutableStateOf<String?>(null) }
    val season = seasonKey?.let { Season(it, lib.settings.seasonStartMonth) }
    val filter = Filter(season, mountain)
    val days = remember(lib, filter) { lib.daysIn(filter.season, filter.mountain) }
    val totals = remember(days) { Analytics.totals(days) }
    val mountainsInScope = remember(lib, season) { Analytics.byMountain(lib.daysIn(season)) }

    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 16.dp)) {
        // ---- filters ---------------------------------------------------------------------------------------
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(bottom = 4.dp)) {
            DropdownChip(season?.label ?: "All time") { close ->
                DropdownMenuItem({ Text("All time") }, { seasonKey = null; mountain = null; close() })
                lib.seasons.forEach { s -> DropdownMenuItem({ Text("${s.label} season") }, { seasonKey = s.startYear; mountain = null; close() }) }
            }
            if (mountainsInScope.size > 1 || mountain != null) DropdownChip(mountainsInScope.firstOrNull { it.key == mountain }?.name ?: "All mountains") { close ->
                DropdownMenuItem({ Text("All mountains") }, { mountain = null; close() })
                mountainsInScope.forEach { m -> DropdownMenuItem({ Text("${m.name} (${m.totals.days})") }, { mountain = m.key; close() }) }
            }
        }
        if (days.isEmpty()) {
            Text("No days match.", Modifier.padding(top = 24.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
            return@Column
        }

        // ---- totals ----------------------------------------------------------------------------------------
        SectionTitle(if (season != null) "${season.label} season" else "All time")
        StatGrid(
            listOf(
                { m -> StatTile("Days", "${totals.days}", m) },
                { m -> StatTile("Runs", "${totals.runs}", m, sub = "${Units.num(totals.avgRunsPerDay, 1)} a day", accent = MaterialTheme.extra.run) },
                { m -> StatTile("Vertical", Units.height(totals.verticalM, u), m, sub = "${Units.height(totals.avgVerticalPerDay, u)} a day") },
                { m -> StatTile("Distance", Units.distance(totals.distanceM, u), m) },
                { m -> StatTile("Top speed", Units.speed(totals.topSpeed, u), m) },
                { m -> StatTile("Average speed", Units.speed(totals.avgSpeed, u), m, sub = "on runs") },
                { m -> StatTile("Lifts", "${totals.lifts}", m, sub = Units.height(totals.liftVerticalM, u) + " up", accent = MaterialTheme.extra.lift) },
                { m -> StatTile("Time on snow", Units.duration(totals.elapsedMs), m, sub = "skiing ${Units.duration(totals.runMs)}") },
                { m -> StatTile("Longest run", Units.distanceShort(totals.longestRunM, u), m) },
                { m -> StatTile("Biggest drop", Units.height(totals.biggestDropM, u), m) },
            ),
        )
        GoalSection(lib, totals, season, u)

        // ---- charts ----------------------------------------------------------------------------------------
        if (season != null) {
            val ordered = days.sortedBy { it.startTime }
            SectionTitle("Vertical by day")
            BarChart(
                ordered.map { BarPoint(Fmt.shortDay(it.date), Units.heightValue(it.stats.verticalM, u), "${Fmt.shortDay(it.date)} · ${Units.height(it.stats.verticalM, u)} · ${Fmt.count(it.stats.runCount, "run")}") },
                labelEvery = (ordered.size / 6).coerceAtLeast(1),
            )
            if (ordered.size >= 2) {
                SectionTitle("Season so far")
                val cumulative = Analytics.cumulativeVertical(days)
                LineChart(cumulative.map { (d, v) -> LinePoint(d.toEpochDay().toDouble(), Units.heightValue(v, u), Fmt.shortDay(d)) })
            }
        } else {
            val seasons = Analytics.bySeason(days, lib.settings.seasonStartMonth).reversed()
            if (seasons.size > 1) {
                SectionTitle("Vertical by season")
                BarChart(seasons.map { (s, t) -> BarPoint(s.label, Units.heightValue(t.verticalM, u), "${s.label} · ${Units.height(t.verticalM, u)} · ${Fmt.count(t.days, "day")}") })
            }
        }

        // ---- records ---------------------------------------------------------------------------------------
        val records = remember(days) { Analytics.records(days) }
        SectionTitle("Records")
        AppCard {
            Column {
                RecordRow("Top speed", records.topSpeed, { Units.speed(it.stats.topSpeed, u) }, onOpenDay)
                RecordRow("Most vertical in a day", records.mostVertical, { Units.height(it.stats.verticalM, u) }, onOpenDay)
                RecordRow("Most runs in a day", records.mostRuns, { Fmt.count(it.stats.runCount, "run") }, onOpenDay)
                RecordRow("Longest run", records.longestRun, { Units.distanceShort(it.stats.longestRunM, u) }, onOpenDay)
                RecordRow("Biggest single drop", records.biggestDrop, { Units.height(it.stats.biggestDropM, u) }, onOpenDay)
                RecordRow("Steepest pitch", records.steepest, { Units.slope(it.stats.steepestDeg) }, onOpenDay)
                RecordRow("Longest day", records.longestDay, { Units.duration(it.stats.elapsedMs) }, onOpenDay, last = true)
            }
        }

        // ---- fastest runs ----------------------------------------------------------------------------------
        val fastest = remember(lib, filter) { lib.runsIn(filter.season, filter.mountain).sortedByDescending { it.first.maxSpeed }.take(5) }
        if (fastest.isNotEmpty()) {
            SectionTitle("Fastest runs")
            AppCard {
                Column {
                    fastest.forEachIndexed { i, (run, s) ->
                        Row(Modifier.fillMaxWidth().clickable { onOpenDay(s.id) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text("${i + 1}", Modifier.padding(end = 12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant, fontWeight = FontWeight.Bold)
                            Column(Modifier.weight(1f)) {
                                Text(s.displayTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text("${Fmt.shortDay(s.date)} ${s.date.year} · ${Units.height(run.verticalM, u)} drop", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                            }
                            Text(Units.speed(run.maxSpeed, u), fontWeight = FontWeight.Bold)
                        }
                        if (i < fastest.lastIndex) HorizontalDivider(Modifier.padding(horizontal = 14.dp))
                    }
                }
            }
        }

        // ---- fast laps -------------------------------------------------------------------------------------
        if (lib.laps.isNotEmpty()) {
            SectionTitle("Fast laps")
            AppCard(onClick = onOpenLaps) {
                Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("${Fmt.count(lib.laps.size, "lap")} on ${Fmt.count(lib.courses.size, "course")}", fontWeight = FontWeight.Medium)
                        Text("Best times, splits and how each lap compares", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    Icon(Icons.Filled.Timer, null, tint = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // ---- by mountain -----------------------------------------------------------------------------------
        if (mountain == null && mountainsInScope.size > 1) {
            SectionTitle("By mountain")
            val maxVert = mountainsInScope.maxOf { it.totals.verticalM }.coerceAtLeast(1.0)
            AppCard {
                Column(Modifier.padding(vertical = 4.dp)) {
                    mountainsInScope.forEach { m ->
                        Column(Modifier.fillMaxWidth().clickable { if (m.key != Analytics.UNKNOWN_KEY) onOpenMountain(m.key) }.padding(horizontal = 14.dp, vertical = 10.dp)) {
                            Row {
                                Text(m.name, Modifier.weight(1f), fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                Text(Units.height(m.totals.verticalM, u), fontWeight = FontWeight.Bold)
                            }
                            Box(Modifier.fillMaxWidth().padding(vertical = 4.dp).height(6.dp).clip(RoundedCornerShape(3.dp)).background(MaterialTheme.colorScheme.surfaceVariant)) {
                                Box(Modifier.fillMaxWidth((m.totals.verticalM / maxVert).toFloat().coerceIn(0.02f, 1f)).fillMaxHeight().background(MaterialTheme.colorScheme.primary))
                            }
                            Text("${Fmt.count(m.totals.days, "day")} · ${Fmt.count(m.totals.runs, "run")} · top ${Units.speed(m.totals.topSpeed, u)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                }
            }
        }

        // ---- seasons compared ------------------------------------------------------------------------------
        if (season == null) {
            val seasons = Analytics.bySeason(days, lib.settings.seasonStartMonth)
            if (seasons.size > 1) {
                SectionTitle("Seasons compared")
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
        }
        androidx.compose.foundation.layout.Spacer(Modifier.height(24.dp))
    }
}

@Composable
private fun GoalSection(lib: Library, totals: Totals, season: Season?, u: UnitSystem) {
    val s = lib.settings
    if (season == null || season != lib.currentSeason) return
    if (s.goalVerticalM <= 0 && s.goalDays <= 0) return
    SectionTitle("Goals")
    AppCard {
        Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (s.goalVerticalM > 0) GoalLine("Vertical", totals.verticalM / s.goalVerticalM, "${Units.height(totals.verticalM, u)} of ${Units.height(s.goalVerticalM, u)}")
            if (s.goalDays > 0) GoalLine("Days on snow", totals.days.toDouble() / s.goalDays, "${totals.days} of ${s.goalDays}")
        }
    }
}

@Composable
private fun GoalLine(label: String, fraction: Double, caption: String) {
    Column {
        Row { Text(label, Modifier.weight(1f)); Text(caption, color = MaterialTheme.colorScheme.onSurfaceVariant) }
        androidx.compose.material3.LinearProgressIndicator(
            progress = { fraction.coerceIn(0.0, 1.0).toFloat() }, modifier = Modifier.fillMaxWidth().padding(top = 4.dp).height(8.dp),
            color = if (fraction >= 1.0) MaterialTheme.extra.good else MaterialTheme.colorScheme.primary, strokeCap = androidx.compose.ui.graphics.StrokeCap.Round,
        )
    }
}

@Composable
private fun RecordRow(label: String, day: DayStat?, value: (DayStat) -> String, onOpenDay: (String) -> Unit, last: Boolean = false) {
    if (day == null) return
    Row(Modifier.fillMaxWidth().clickable { onOpenDay(day.id) }.padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(label, style = MaterialTheme.typography.bodyMedium)
            Text("${Fmt.shortDay(day.date)} ${day.date.year}${if (day.mountainName.isNotBlank()) " · ${day.mountainName}" else ""}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Text(value(day), fontWeight = FontWeight.Bold)
    }
    if (!last) HorizontalDivider(Modifier.padding(horizontal = 14.dp))
}

@Composable
private fun DropdownChip(label: String, items: @Composable (close: () -> Unit) -> Unit) {
    var open by remember { mutableStateOf(false) }
    Box {
        FilterChip(selected = true, onClick = { open = true }, label = { Text(label) }, trailingIcon = { Icon(Icons.Filled.ArrowDropDown, null) })
        DropdownMenu(open, { open = false }) { items { open = false } }
    }
}
