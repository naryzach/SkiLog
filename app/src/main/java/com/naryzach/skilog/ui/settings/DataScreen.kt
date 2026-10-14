package com.naryzach.skilog.ui.settings

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.DeleteForever
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Upload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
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
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.data.io.ImportException
import com.naryzach.skilog.data.io.ImportMode
import com.naryzach.skilog.data.settings.AppSettings
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.ConfirmDialog
import com.naryzach.skilog.ui.components.OptionRow
import com.naryzach.skilog.ui.components.SectionTitle
import com.naryzach.skilog.ui.components.ImportStatus
import com.naryzach.skilog.ui.components.rememberImporter
import com.naryzach.skilog.ui.components.container
import kotlinx.coroutines.launch
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DataScreen(onBack: () -> Unit) {
    val c = container()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val settings by c.settings.settings.collectAsStateWithLifecycle(initialValue = AppSettings())
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<Pair<String, String>?>(null) }
    var pendingImport by remember { mutableStateOf<List<Uri>>(emptyList()) }
    val importer = rememberImporter()
    var confirmErase by remember { mutableStateOf(false) }
    val today = LocalDate.now().toString()

    fun export(uri: Uri?, what: String, write: suspend (java.io.OutputStream) -> Unit) {
        if (uri == null) return
        scope.launch {
            busy = true
            try {
                val out = context.contentResolver.openOutputStream(uri, "wt") ?: error("Couldn't open the file for writing")
                out.use { write(it) }
                message = "Export complete" to "Saved your $what."
            } catch (e: Exception) {
                message = "Export failed" to (e.message ?: e.javaClass.simpleName)
            }
            busy = false
        }
    }

    val exportZip = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { export(it, "full backup") { out -> c.dataManager.writeBackupZip(out) } }
    val exportGpx = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) { export(it, "GPX files") { out -> c.dataManager.writeAllGpxZip(out) } }
    val exportDays = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { export(it, "days as CSV") { out -> c.dataManager.writeDaysCsv(out, settings.units) } }
    val exportRuns = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { export(it, "runs as CSV") { out -> c.dataManager.writeRunsCsv(out, settings.units) } }
    val exportLaps = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/csv")) { export(it, "fast laps as CSV") { out -> c.dataManager.writeLapsCsv(out, settings.units) } }
    val importPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { pendingImport = it }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? -> if (uri != null) importer.importFolder(uri) }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Import & export") },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            ImportStatus(importer)

            Text("Export", style = MaterialTheme.typography.titleMedium)
            ExportCard("Full backup (.zip)", "Every ski day with its GPS track, your mountains and settings. Best for moving to a new phone. You can also set this up to run automatically under Backup.") {
                exportZip.launch("skilog-backup-$today.zip")
            }
            ExportCard("All days as GPX files (.zip)", "One standard GPX track per day. Opens in Google Earth, Strava, Garmin Connect, Slopes and most other apps.") {
                exportGpx.launch("skilog-gpx-$today.zip")
            }
            ExportCard("Days as CSV", "One row per ski day, in ${settings.units.label.lowercase()} units. Opens in Excel or Google Sheets.") {
                exportDays.launch("skilog-days-$today.csv")
            }
            ExportCard("Runs and lifts as CSV", "One row per run or lift: time, distance, vertical, speeds and slope. For your own analysis.") {
                exportRuns.launch("skilog-runs-$today.csv")
            }
            ExportCard("Fast laps as CSV", "One row per fast lap: time, splits, speeds, slope, peak G and the GPS rate the phone delivered.") {
                exportLaps.launch("skilog-laps-$today.csv")
            }
            Text("To export a single day as GPX, open it and use the ⋮ menu.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

            SectionTitle("Import")
            Text(
                "Bring in days from another app, singly or in bulk: Ski Tracks (.skiz) files, GPX files from Strava, Garmin, Slopes, Google Earth and others, zips of those, or a SkiLog backup. " +
                    "SkiLog works out the runs, lifts and mountain for every day itself, and skips days you already have. GPX files need timestamps and elevation.",
                style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Button(onClick = { importPicker.launch(arrayOf("*/*")) }, Modifier.fillMaxWidth(), enabled = !importer.busy) {
                Icon(Icons.Filled.Upload, null); Text("Choose files to import", Modifier.padding(start = 8.dp))
            }
            OutlinedButton(onClick = { folderPicker.launch(null) }, Modifier.fillMaxWidth(), enabled = !importer.busy) {
                Icon(Icons.Filled.Folder, null); Text("Import a whole folder", Modifier.padding(start = 8.dp))
            }
            Text(
                "A folder import looks inside the folder and everything in it for .skiz, .gpx and .zip files.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )

            SectionTitle("Danger zone")
            OutlinedButton(onClick = { confirmErase = true }, Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.DeleteForever, null, tint = MaterialTheme.colorScheme.error)
                Text("Erase all data", Modifier.padding(start = 8.dp), color = MaterialTheme.colorScheme.error)
            }
        }
    }

    if (pendingImport.isNotEmpty()) {
        val uris = pendingImport
        var mode by remember { mutableStateOf(ImportMode.MERGE) }
        AlertDialog(
            onDismissRequest = { pendingImport = emptyList() },
            title = { Text("Import ${uris.size} file${if (uris.size == 1) "" else "s"}") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("If this is a SkiLog backup:", style = MaterialTheme.typography.labelLarge)
                    OptionRow(mode == ImportMode.MERGE, "Add to what's here (safe)") { mode = ImportMode.MERGE }
                    OptionRow(mode == ImportMode.REPLACE, "Replace everything (restore)") { mode = ImportMode.REPLACE }
                    if (mode == ImportMode.REPLACE) Text("Replace deletes the ski days on this phone first.", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 4.dp))
                    Text("Other files (Ski Tracks, GPX) are always added.", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp))
                }
            },
            confirmButton = { TextButton({ pendingImport = emptyList(); importer.importFiles(uris, mode) }) { Text("Import") } },
            dismissButton = { TextButton({ pendingImport = emptyList() }) { Text("Cancel") } },
        )
    }
    message?.let { (title, body) ->
        AlertDialog(onDismissRequest = { message = null }, title = { Text(title) }, text = { Text(body) }, confirmButton = { TextButton({ message = null }) { Text("OK") } })
    }
    if (confirmErase) {
        ConfirmDialog(
            "Erase all data?",
            "This permanently deletes every ski day, track and mountain you added from this phone. Cloud and NAS backups are not touched. Export a backup first if you might want this back.",
            "Erase everything", { scope.launch { c.dataManager.eraseAll(); message = "Done" to "All data was erased." } }, { confirmErase = false },
            destructive = true,
        )
    }
}

@Composable
private fun ExportCard(title: String, body: String, onClick: () -> Unit) {
    AppCard(Modifier.fillMaxWidth().clickable(onClick = onClick)) {
        Row(Modifier.padding(16.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(Icons.Filled.Download, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleSmall)
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
