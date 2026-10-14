package com.naryzach.skilog.ui.laps

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.Library
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.EmptyState
import com.naryzach.skilog.ui.components.Fmt
import com.naryzach.skilog.ui.components.StatGrid
import com.naryzach.skilog.ui.components.StatTile
import com.naryzach.skilog.ui.components.container
import com.naryzach.skilog.ui.theme.extra

/** Every course you have timed, with your best on each and your recent laps. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LapsScreen(onBack: () -> Unit, onOpenLap: (Long) -> Unit) {
    val c = container()
    val library by c.library.collectAsStateWithLifecycle()
    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Fast laps") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
        },
    ) { padding ->
        val lib = library
        Box(Modifier.padding(padding).fillMaxSize()) {
            when {
                lib == null -> Unit
                lib.laps.isEmpty() -> EmptyState(
                    Icons.Filled.Timer, "No fast laps yet",
                    "While you're recording, tap Fast lap on the Ski screen, then ski a run. SkiLog times it to the hundredth, saves a much more detailed track, and compares it with your other laps on the same course.",
                )
                else -> CourseList(lib, onOpenLap)
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun CourseList(lib: Library, onOpenLap: (Long) -> Unit) {
    val u = lib.settings.units
    LazyColumn(Modifier.fillMaxSize(), contentPadding = PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item {
            val fastest = lib.laps.maxByOrNull { it.topSpeed }
            StatGrid(
                listOf(
                    { m -> StatTile("Laps timed", "${lib.laps.size}", m) },
                    { m -> StatTile("Courses", "${lib.courses.size}", m) },
                    { m -> StatTile("Top speed", fastest?.let { Units.speed(it.topSpeed, u) } ?: "–", m) },
                    { m -> StatTile("Peak G-force", lib.laps.mapNotNull { it.maxG }.maxOrNull()?.let { "${Units.num(it, 1)} g" } ?: "–", m) },
                ),
            )
        }
        items(lib.courses, key = { "course-${it.best.id}" }) { course ->
            val newest = course.laps.maxByOrNull { it.startTime }!!
            AppCard(onClick = { onOpenLap(course.best.id) }, shape = RoundedCornerShape(18.dp)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f)) {
                            Text(course.name, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 2)
                            Text(
                                "${Fmt.count(course.laps.size, "lap")} · ${Units.distanceShort(course.best.distanceM, u)} · ${Units.height(course.best.verticalM, u)} down",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text(Units.lapTime(course.best.durationMs) + " s", style = MaterialTheme.typography.titleLarge.copy(fontFeatureSettings = "tnum"), fontWeight = FontWeight.Black, color = MaterialTheme.extra.good)
                            Text("best", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        }
                    }
                    if (course.laps.size > 1) {
                        val ago = Fmt.relativeDay(lib.session(newest.sessionId)?.date ?: java.time.LocalDate.now())
                        Text(
                            "Latest ($ago): ${Units.lapTime(newest.durationMs)} s" + if (newest.id == course.best.id) " · your best" else " · ${Units.lapDelta(newest.durationMs - course.best.durationMs)} off the best",
                            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            course.laps.take(6).forEachIndexed { i, lap ->
                                Box(
                                    Modifier.clip(CircleShape).clickable { onOpenLap(lap.id) }
                                        .background(if (i == 0) MaterialTheme.extra.good.copy(alpha = 0.16f) else MaterialTheme.colorScheme.surfaceContainerHighest)
                                        .padding(horizontal = 10.dp, vertical = 4.dp),
                                ) {
                                    Text(Units.lapTime(lap.durationMs), style = MaterialTheme.typography.labelMedium.copy(fontFeatureSettings = "tnum"), fontWeight = if (i == 0) FontWeight.Bold else FontWeight.Normal)
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
