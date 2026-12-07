package com.naryzach.skilog.ui.settings

import android.content.Intent
import android.net.Uri
import android.os.PowerManager
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LifecycleEventEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.core.Season
import com.naryzach.skilog.core.Sensitivity
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.settings.AppSettings
import com.naryzach.skilog.data.settings.AutoBackup
import com.naryzach.skilog.data.settings.BackupSettings
import com.naryzach.skilog.data.settings.BackupTarget
import com.naryzach.skilog.data.settings.Sport
import com.naryzach.skilog.data.settings.ThemeMode
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.OptionRow
import com.naryzach.skilog.ui.components.SectionTitle
import com.naryzach.skilog.ui.components.SettingRow
import com.naryzach.skilog.ui.components.SwitchRow
import com.naryzach.skilog.ui.components.container
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SettingsScreen(onBack: () -> Unit, onOpenBackup: () -> Unit, onOpenData: () -> Unit) {
    val c = container()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val s by c.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    val backup by c.settings.backup.collectAsStateWithLifecycle(initialValue = BackupSettings())
    val mine by c.mountains.userMountains.collectAsStateWithLifecycle(initialValue = emptyList())
    var dialog by remember { mutableStateOf<String?>(null) }
    var refresh by remember { mutableIntStateOf(0) }
    LifecycleEventEffect(Lifecycle.Event.ON_RESUME) { refresh++ }

    val batteryOk = remember(refresh) { context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true }
    val notificationsOk = remember(refresh) { NotificationManagerCompat.from(context).areNotificationsEnabled() }
    val u = s.units

    Scaffold(
        topBar = {
            TopAppBar(title = { Text("Settings") }, navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } })
        },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 4.dp)) {

            // ---- tracking ----------------------------------------------------------------------------------
            SectionTitle("Tracking")
            AppCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SettingRow("Sport", s.sport.label, onClick = { dialog = "sport" })
                    HorizontalDivider()
                    SettingRow("GPS updates", if (s.gpsIntervalSec == 1) "Every second (most accurate)" else "Every ${s.gpsIntervalSec} seconds (saves battery)", onClick = { dialog = "gps" })
                    HorizontalDivider()
                    SettingRow("Run & lift detection", "${s.sensitivity.label}: ${s.sensitivity.blurb}", onClick = { dialog = "sensitivity" })
                    HorizontalDivider()
                    SwitchRow("Stop automatically", s.autoStop, "Finishes and saves the day if you've been idle for a long while, or are clearly driving home") { scope.launch { c.settings.setAutoStop(it) } }
                    if (s.autoStop) SettingRow("Idle for", "${s.autoStopMinutes} minutes without a run or lift", onClick = { dialog = "idle" })
                    HorizontalDivider()
                    SwitchRow("Keep screen on while tracking", s.keepScreenOn, "Only while SkiLog is open on the tracking screen. Uses battery.") { scope.launch { c.settings.setKeepScreenOn(it) } }
                }
            }

            // ---- fast laps ----------------------------------------------------------------------------------------------
            SectionTitle("Fast laps")
            AppCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SwitchRow("Start timing when I move", s.lapAutoStart, "After you tap Fast lap, the clock starts when you set off. After a lift ride, or at the bottom of a run, it waits until you're heading downhill. Off: it starts as soon as you tap.") { scope.launch { c.settings.setLapAutoStart(it) } }
                    HorizontalDivider()
                    SwitchRow("Stop timing when I stop", s.lapAutoEnd, "The lap ends when you come to a stop. Off: end it yourself from the screen or the notification.") { scope.launch { c.settings.setLapAutoEnd(it) } }
                    HorizontalDivider()
                    SwitchRow("Vibrate for start and finish", s.lapVibrate, "Handy with the phone in a pocket: a buzz when you're ready, when timing starts and when it ends.") { scope.launch { c.settings.setLapVibrate(it) } }
                    HorizontalDivider()
                    SwitchRow("Record G-force and satellites", s.lapSensors, "Uses the motion sensor and GPS satellite count during a fast lap, so each lap shows its peak G-force and signal quality. Uses a little more battery.") { scope.launch { c.settings.setLapSensors(it) } }
                }
            }

            // ---- keep tracking reliable ----------------------------------------------------------------------
            SectionTitle("Keep tracking reliable")
            AppCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        "Phones from some makers (OnePlus, Xiaomi, Samsung ...) close apps that run for hours with the screen off. Letting SkiLog run in the background keeps your day from being cut short.",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    StatusLine(batteryOk, "Not restricted by battery optimisation", "Battery optimisation may close SkiLog while you ski")
                    StatusLine(notificationsOk, "Notifications are allowed", "Notifications are off: you won't see your runs in the shade")
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton({ runCatching { context.startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text("Battery settings") }
                        OutlinedButton({ runCatching { context.startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.parse("package:${context.packageName}")).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) } }) { Text("App info") }
                    }
                    Text(
                        "On OnePlus: App info > Battery usage > Allow background activity. Also pull SkiLog down in the recent apps list to lock it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            // ---- mountains ----------------------------------------------------------------------------------------
            SectionTitle("Mountains")
            AppCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SwitchRow(
                        "Look up unknown mountains online", s.onlineMountainLookup,
                        "SkiLog knows about ${c.mountains.bundledCount} ski areas. For one that isn't listed it can ask OpenStreetMap, sending only the rounded position of where you skied.",
                    ) { scope.launch { c.settings.setOnlineLookup(it) } }
                    if (mine.isNotEmpty()) {
                        HorizontalDivider()
                        Text("Added or found online", Modifier.padding(top = 10.dp), style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        mine.forEach { m ->
                            Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                                Column(Modifier.weight(1f).padding(vertical = 6.dp)) {
                                    Text(m.name)
                                    Text(if (m.source == "OSM") "found on OpenStreetMap" else "added by you", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                                }
                                IconButton({ scope.launch { c.mountains.remove(m.key) } }) { Icon(Icons.Filled.Delete, "Remove ${m.name}") }
                            }
                        }
                    }
                }
            }

            // ---- units & seasons -------------------------------------------------------------------------------------
            SectionTitle("Units & seasons")
            AppCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SettingRow("Units", "${u.label} (${u.blurb})", onClick = { dialog = "units" })
                    HorizontalDivider()
                    SettingRow("A season starts in", Season.monthName(s.seasonStartMonth), onClick = { dialog = "month" })
                    HorizontalDivider()
                    SettingRow("Vertical goal", if (s.goalVerticalM > 0) Units.height(s.goalVerticalM, u) + " a season" else "None", onClick = { dialog = "goalVertical" })
                    HorizontalDivider()
                    SettingRow("Days goal", if (s.goalDays > 0) "${s.goalDays} days a season" else "None", onClick = { dialog = "goalDays" })
                }
            }

            SectionTitle("Appearance")
            AppCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SettingRow("Theme", s.theme.label, onClick = { dialog = "theme" })
                }
            }

            // ---- data ----------------------------------------------------------------------------------------------------
            SectionTitle("Your data")
            AppCard {
                Column(Modifier.padding(horizontal = 16.dp, vertical = 6.dp)) {
                    SettingRow(
                        "Backup",
                        when {
                            !backup.isConfigured -> "Not set up. Back up to a cloud folder or your NAS."
                            else -> "${backup.target.label}${if (backup.auto != AutoBackup.OFF) ", ${backup.auto.label.lowercase()}" else ""}"
                        },
                        onClick = onOpenBackup, trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) },
                    )
                    HorizontalDivider()
                    SettingRow("Import & export", "GPX, CSV and full backups", onClick = onOpenData, trailing = { Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, null) })
                }
            }

            SectionTitle("About")
            Text(
                "SkiLog keeps everything on your phone. The built-in list of ski areas comes from Wikidata (public domain). " +
                    "Mountains looked up online use OpenStreetMap data © OpenStreetMap contributors.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(bottom = 32.dp),
            )
        }
    }

    // ---- dialogs -----------------------------------------------------------------------------------------------------
    when (dialog) {
        "sport" -> ChoiceDialog("Sport", Sport.entries, s.sport, { it.label }, { scope.launch { c.settings.setSport(it) } }) { dialog = null }
        "gps" -> ChoiceDialog("GPS updates", listOf(1, 2, 3, 5), s.gpsIntervalSec, { if (it == 1) "Every second (most accurate)" else "Every $it seconds (saves battery)" }, { scope.launch { c.settings.setGpsInterval(it) } }) { dialog = null }
        "sensitivity" -> ChoiceDialog("Run & lift detection", Sensitivity.entries, s.sensitivity, { "${it.label}: ${it.blurb}" }, { scope.launch { c.settings.setSensitivity(it) } }) { dialog = null }
        "idle" -> ChoiceDialog("Stop after being idle for", listOf(60, 120, 180, 240), s.autoStopMinutes, { "$it minutes" }, { scope.launch { c.settings.setAutoStopMinutes(it) } }) { dialog = null }
        "units" -> ChoiceDialog("Units", UnitSystem.entries, s.units, { "${it.label} (${it.blurb})" }, { scope.launch { c.settings.setUnits(it) } }) { dialog = null }
        "month" -> ChoiceDialog("A season starts in", (1..12).toList(), s.seasonStartMonth, { Season.monthName(it) }, { scope.launch { c.settings.setSeasonStartMonth(it) } }) { dialog = null }
        "theme" -> ChoiceDialog("Theme", ThemeMode.entries, s.theme, { it.label }, { scope.launch { c.settings.setTheme(it) } }) { dialog = null }
        "goalVertical" -> NumberDialog(
            "Vertical goal (${Units.heightLabel(u)} per season)", if (s.goalVerticalM > 0) Units.heightValue(s.goalVerticalM, u).roundToInt() else null,
            { v -> scope.launch { c.settings.setGoalVerticalM(if (u == UnitSystem.IMPERIAL) v * Units.METRES_PER_FOOT else v.toDouble()) } },
        ) { dialog = null }
        "goalDays" -> NumberDialog("Days goal (per season)", s.goalDays.takeIf { it > 0 }, { v -> scope.launch { c.settings.setGoalDays(v) } }) { dialog = null }
    }
}

@Composable
private fun StatusLine(ok: Boolean, good: String, bad: String) {
    Row(verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
        Text(if (ok) "✓ " else "! ", color = if (ok) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.error, style = MaterialTheme.typography.titleSmall)
        Text(if (ok) good else bad, style = MaterialTheme.typography.bodyMedium, color = if (ok) MaterialTheme.colorScheme.onSurface else MaterialTheme.colorScheme.error)
    }
}

@Composable
private fun <T> ChoiceDialog(title: String, options: List<T>, selected: T, label: (T) -> String, onPick: (T) -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { options.forEach { o -> OptionRow(o == selected, label(o)) { onPick(o); onDismiss() } } } },
        confirmButton = { TextButton(onDismiss) { Text("Close") } },
    )
}

/** Asks for a whole number; blank clears the value (0). */
@Composable
private fun NumberDialog(title: String, initial: Int?, onSave: (Int) -> Unit, onDismiss: () -> Unit) {
    var text by remember { mutableStateOf(initial?.toString().orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss, title = { Text(title) },
        text = { OutlinedTextField(text, { text = it.filter(Char::isDigit).take(7) }, singleLine = true, keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number), placeholder = { Text("No goal") }, modifier = Modifier.fillMaxWidth()) },
        confirmButton = { TextButton({ onSave(text.toIntOrNull() ?: 0); onDismiss() }) { Text("Save") } },
        dismissButton = { TextButton(onDismiss) { Text("Cancel") } },
    )
}
