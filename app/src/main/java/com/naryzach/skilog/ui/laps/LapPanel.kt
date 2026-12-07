package com.naryzach.skilog.ui.laps

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.Library
import com.naryzach.skilog.data.settings.AppSettings
import com.naryzach.skilog.tracking.LapDetector
import com.naryzach.skilog.tracking.NotificationText
import com.naryzach.skilog.tracking.LapPhase
import com.naryzach.skilog.tracking.LiveState
import com.naryzach.skilog.tracking.TrackStatus
import com.naryzach.skilog.tracking.TrackingController
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.StatGrid
import com.naryzach.skilog.ui.components.StatTile
import com.naryzach.skilog.ui.components.container
import com.naryzach.skilog.ui.theme.extra
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The fast-lap part of the live screen: the button, the ready and timing states, and how the last lap went. */
@Composable
fun LapPanel(live: LiveState, settings: AppSettings, library: Library?, onOpenLap: (Long) -> Unit) {
    val context = LocalContext.current
    val lap = live.lap
    var dismissed by remember { mutableLongStateOf(0L) }
    val c = container()
    val scope = rememberCoroutineScope()
    fun setAutoStart(on: Boolean) { scope.launch { c.settings.setLapAutoStart(on) } }

    when (lap.phase) {
        LapPhase.ARMED -> AppCard(color = MaterialTheme.colorScheme.tertiaryContainer, shape = RoundedCornerShape(22.dp)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Icon(Icons.Filled.Timer, null, tint = MaterialTheme.colorScheme.onTertiaryContainer)
                    Text(
                        when {
                            lap.waitingForLift -> "Fast lap · on the lift"
                            lap.trigger == LapDetector.Trigger.CONFIRMING -> "Fast lap · starting"
                            lap.trigger == LapDetector.Trigger.MANUAL -> "Fast lap · manual start"
                            else -> "Fast lap · ready"
                        },
                        style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onTertiaryContainer,
                    )
                }
                lap.message?.let { Text(it, color = MaterialTheme.colorScheme.onTertiaryContainer, fontWeight = FontWeight.SemiBold) }
                // when it is going to fire
                Text(
                    NotificationText.lapTrigger(lap, settings.units),
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onTertiaryContainer,
                )
                if (!lap.waitingForLift && lap.trigger == LapDetector.Trigger.SPEED) {
                    Text("Now ${Units.speed(lap.speedMps, settings.units)}", color = MaterialTheme.colorScheme.onTertiaryContainer)
                }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Text("Start automatically", Modifier.weight(1f), color = MaterialTheme.colorScheme.onTertiaryContainer)
                    Switch(settings.lapAutoStart, ::setAutoStart)
                }
                RateLine(lap.fixHz, lap.satellites)
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    Button({ TrackingController.startLapNow(context) }, Modifier.weight(1f)) { Icon(Icons.Filled.PlayArrow, null); Text("Start now", Modifier.padding(start = 6.dp)) }
                    OutlinedButton({ TrackingController.cancelLap(context) }, Modifier.weight(1f)) { Text("Cancel") }
                }
            }
        }

        LapPhase.ACTIVE -> {
            val now by produceState(System.currentTimeMillis()) { while (true) { value = System.currentTimeMillis(); delay(50) } }
            val u = settings.units
            AppCard(color = MaterialTheme.colorScheme.primaryContainer, shape = RoundedCornerShape(22.dp)) {
                Column(Modifier.fillMaxWidth().padding(18.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("FAST LAP", style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onPrimaryContainer, fontWeight = FontWeight.Bold)
                    Text(
                        Units.lapTime((now - lap.startTime).coerceAtLeast(0)),
                        style = MaterialTheme.typography.displayLarge.copy(fontSize = 72.sp, lineHeight = 76.sp, fontFeatureSettings = "tnum"),
                        fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    Text(
                        "${Units.speed(lap.speedMps, u)}   ·   top ${Units.speed(lap.topSpeedMps, u)}   ·   ${Units.distance(lap.distanceM, u)}" +
                            if (!lap.maxG.isNaN()) "   ·   ${Units.num(lap.maxG, 1)} g" else "",
                        style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                    RateLine(lap.fixHz, lap.satellites, onPrimaryContainer = true)
                    Button(
                        onClick = { TrackingController.endLap(context) }, modifier = Modifier.fillMaxWidth().padding(top = 6.dp).height(52.dp), shape = RoundedCornerShape(16.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error, contentColor = MaterialTheme.colorScheme.onError),
                    ) { Icon(Icons.Filled.Stop, null); Text("End lap", Modifier.padding(start = 6.dp)) }
                }
            }
        }

        LapPhase.NONE -> {
            val showResult = lap.lastLapId != 0L && lap.lastLapId != dismissed && System.currentTimeMillis() - lap.lastLapAt < 5 * 60_000L
            if (showResult) LapResultCard(lap.lastLapId, settings, library, onOpen = { onOpenLap(lap.lastLapId) }, onDismiss = { dismissed = lap.lastLapId })
            lap.message?.let { AppCard(color = MaterialTheme.colorScheme.errorContainer) { Text(it, Modifier.padding(14.dp), color = MaterialTheme.colorScheme.onErrorContainer) } }
            if (live.status == TrackStatus.RECORDING) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
                    FilledTonalButton(
                        onClick = { TrackingController.armLap(context) },
                        modifier = Modifier.weight(1f).height(42.dp),
                        shape = RoundedCornerShape(14.dp),
                    ) {
                        Icon(Icons.Filled.Timer, null, Modifier.size(18.dp))
                        Text("Fast lap", fontWeight = FontWeight.SemiBold, maxLines = 1, modifier = Modifier.padding(start = 8.dp))
                        Text(
                            if (settings.lapAutoStart) " · next run" else " · start now",
                            style = MaterialTheme.typography.labelSmall, maxLines = 1,
                            color = MaterialTheme.colorScheme.onSecondaryContainer.copy(alpha = 0.8f),
                        )
                    }
                    FilterChip(settings.lapAutoStart, { setAutoStart(!settings.lapAutoStart) }, { Text("Auto", maxLines = 1) })
                }
            }
        }
    }
}

@Composable
private fun RateLine(hz: Double, sats: Int, onPrimaryContainer: Boolean = false) {
    val color = if (onPrimaryContainer) MaterialTheme.colorScheme.onPrimaryContainer.copy(alpha = 0.8f) else MaterialTheme.colorScheme.onTertiaryContainer.copy(alpha = 0.85f)
    val rate = if (hz >= 0.5) "GPS ${Units.num(hz, 1)} fixes a second" else "waiting for GPS"
    Text(rate + if (sats > 0) " · $sats satellites" else "", style = MaterialTheme.typography.labelMedium, color = color)
}

/** How the lap that just finished went, against the best on the same course. */
@Composable
private fun LapResultCard(lapId: Long, settings: AppSettings, library: Library?, onOpen: () -> Unit, onDismiss: () -> Unit) {
    val lap = library?.laps?.firstOrNull { it.id == lapId }
    val u = settings.units
    AppCard(color = MaterialTheme.colorScheme.secondaryContainer, shape = RoundedCornerShape(22.dp)) {
        Column(Modifier.padding(start = 18.dp, end = 6.dp, top = 12.dp, bottom = 12.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("Lap saved", Modifier.weight(1f), style = MaterialTheme.typography.labelLarge, color = MaterialTheme.colorScheme.onSecondaryContainer)
                IconButton(onDismiss) { Icon(Icons.Filled.Close, "Dismiss", tint = MaterialTheme.colorScheme.onSecondaryContainer) }
            }
            if (lap == null) {
                Text("Working out your lap…", color = MaterialTheme.colorScheme.onSecondaryContainer)
            } else {
                val course = library.courseOf(lap.id)
                val rank = course?.laps?.indexOfFirst { it.id == lap.id }?.plus(1) ?: 1
                val size = course?.laps?.size ?: 1
                Text(Units.lapTime(lap.durationMs) + " s", style = MaterialTheme.typography.displaySmall, fontWeight = FontWeight.Black, color = MaterialTheme.colorScheme.onSecondaryContainer)
                Text(
                    when {
                        size <= 1 -> "First lap on this course"
                        rank == 1 -> "New best on this course! ${Units.lapDelta(lap.durationMs - course!!.laps[1].durationMs).removePrefix("-")} quicker than before"
                        else -> "#$rank of $size on this course · ${Units.lapDelta(lap.durationMs - course!!.best.durationMs)} to the best"
                    },
                    style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.onSecondaryContainer,
                )
                Text(
                    "Top ${Units.speed(lap.topSpeed, u)} · ${Units.distance(lap.distanceM, u)} · ${Units.height(lap.verticalM, u)} down" +
                        (lap.maxG?.let { " · peak ${Units.num(it, 1)} g" } ?: ""),
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSecondaryContainer, modifier = Modifier.padding(top = 2.dp),
                )
                TextButton(onOpen) { Text("See splits and compare") }
            }
        }
    }
}

/** A small stat grid used by the lap screens. */
@Composable
fun LapStatGrid(tiles: List<Pair<String, String>>, modifier: Modifier = Modifier, perRow: Int = 2) {
    val cells: List<@Composable (Modifier) -> Unit> = tiles.map { (label, value) -> @Composable { m: Modifier -> StatTile(label, value, m) } }
    StatGrid(cells, modifier, perRow)
}
