package com.naryzach.skilog.ui.days

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.CallMerge
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.core.Analytics
import com.naryzach.skilog.core.Season
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.io.ImportException
import com.naryzach.skilog.data.io.ImportMode
import com.naryzach.skilog.data.settings.AppSettings
import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.repo.MergeRules
import com.naryzach.skilog.data.repo.SessionRepository.MergeResult
import com.naryzach.skilog.ui.components.AppCard
import com.naryzach.skilog.ui.components.ConfirmDialog
import com.naryzach.skilog.ui.components.EmptyState
import com.naryzach.skilog.ui.components.Fmt
import com.naryzach.skilog.ui.components.ImportStatus
import com.naryzach.skilog.ui.components.rememberImporter
import com.naryzach.skilog.ui.components.container
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DaysScreen(onOpenDay: (String) -> Unit) {
    val c = container()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val library by c.library.collectAsStateWithLifecycle()
    var mountain by remember { mutableStateOf<String?>(null) }
    val importer = rememberImporter()
    var importMenu by remember { mutableStateOf(false) }
    var mergeMode by remember { mutableStateOf(false) }
    var selectedForMerge by remember { mutableStateOf(emptySet<String>()) }
    var confirmMerge by remember { mutableStateOf(false) }
    var merging by remember { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }

    val filePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> -> importer.importFiles(uris) }
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? -> if (uri != null) importer.importFolder(uri) }

    Scaffold(
        topBar = {
            if (mergeMode) {
                TopAppBar(
                    title = { Text(if (selectedForMerge.isEmpty()) "Select days to merge" else "${selectedForMerge.size} selected") },
                    navigationIcon = {
                        IconButton({ mergeMode = false; selectedForMerge = emptySet() }) {
                            Icon(Icons.Filled.Close, "Cancel merge")
                        }
                    },
                    actions = {
                        TextButton(
                            onClick = { confirmMerge = true },
                            enabled = selectedForMerge.size >= 2 && !merging,
                        ) { Text("Merge") }
                    },
                )
            } else {
                TopAppBar(
                    title = { Text("Days") },
                    actions = {
                        if ((library?.sessions?.size ?: 0) >= 2) {
                            IconButton({ mergeMode = true; selectedForMerge = emptySet() }) {
                                Icon(Icons.AutoMirrored.Filled.CallMerge, "Merge days")
                            }
                        }
                        Box {
                            IconButton({ importMenu = true }) { Icon(Icons.Filled.FileUpload, "Import days") }
                            DropdownMenu(importMenu, { importMenu = false }) {
                                DropdownMenuItem({ Text("Choose files…") }, { importMenu = false; filePicker.launch(arrayOf("*/*")) })
                                DropdownMenuItem({ Text("Import a whole folder…") }, { importMenu = false; folderPicker.launch(null) })
                            }
                        }
                    },
                )
            }
        },
        snackbarHost = { SnackbarHost(snackbar) },
    ) { padding ->
        val lib = library
        Column(Modifier.padding(padding).fillMaxSize()) {
            ImportStatus(importer)
            if (merging) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (lib == null) return@Column
            if (lib.sessions.isEmpty()) {
                EmptyState(
                    Icons.Filled.CalendarMonth, "No ski days yet",
                    "Days you record appear here. You can also import days from another app (Ski Tracks .skiz files, or GPX files), singly, several at once or a whole folder, using the import button above.",
                )
                return@Column
            }
            val mountains = Analytics.byMountain(lib.days)
            if (mountains.size > 1) {
                LazyRow(contentPadding = androidx.compose.foundation.layout.PaddingValues(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    item { FilterChip(mountain == null, { mountain = null }, { Text("All mountains") }) }
                    items(mountains) { m -> FilterChip(mountain == m.key, { mountain = if (mountain == m.key) null else m.key }, { Text(m.name) }) }
                }
            }
            val shown = lib.sessions.filter { mountain == null || it.mountainKey.ifBlank { Analytics.UNKNOWN_KEY } == mountain }
            val bySeason = shown.groupBy { Season.of(it.date, lib.settings.seasonStartMonth) }.toSortedMap(compareByDescending { it })
            LazyColumn(contentPadding = androidx.compose.foundation.layout.PaddingValues(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                bySeason.forEach { (season, list) ->
                    item(key = "h-${season.startYear}") {
                        val t = Analytics.totals(list.map { it.toDayStat() })
                        Column(Modifier.padding(top = 8.dp, bottom = 2.dp)) {
                            Text("${season.label} season", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                            Text(
                                "${Fmt.count(t.days, "day")} · ${Fmt.count(t.runs, "run")} · ${Units.height(t.verticalM, lib.settings.units)}",
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    items(list, key = { it.id }) { s ->
                        val isSelected = s.id in selectedForMerge
                        DayRow(
                            s = s,
                            settings = lib.settings,
                            selected = mergeMode && isSelected,
                            showTimeRange = mergeMode,
                            onClick = {
                                if (mergeMode) {
                                    selectedForMerge = if (isSelected) selectedForMerge - s.id else selectedForMerge + s.id
                                } else {
                                    onOpenDay(s.id)
                                }
                            },
                        )
                    }
                }
            }
        }
    }

    if (confirmMerge) {
        val picked = library?.sessions?.filter { it.id in selectedForMerge }?.sortedBy { it.startTime }.orEmpty()
        val refusal = MergeRules.refusal(picked)
        if (refusal != null) {
            AlertDialog(
                onDismissRequest = { confirmMerge = false },
                title = { Text("Can't merge these") },
                text = { Text(refusal) },
                confirmButton = { TextButton({ confirmMerge = false }) { Text("OK") } },
            )
        } else {
            ConfirmDialog(
                title = "Merge ${picked.size} recordings?",
                message = mergeConfirmation(picked),
                confirmLabel = "Merge",
                onConfirm = {
                    confirmMerge = false
                    if (picked.size >= 2) {
                        scope.launch {
                            snackbar.currentSnackbarData?.dismiss()
                            merging = true
                            val cfg = SegmenterConfig.forSensitivity(c.settings.current().sensitivity)
                            val result = c.sessions.merge(picked.first().id, picked.drop(1).map { it.id }, cfg)
                            merging = false
                            mergeMode = false
                            selectedForMerge = emptySet()
                            when (result) {
                                is MergeResult.Refused -> snackbar.showSnackbar(result.reason)
                                is MergeResult.Merged -> {
                                    val choice = snackbar.showSnackbar(mergedMessage(result), "Undo", withDismissAction = true, duration = SnackbarDuration.Indefinite)
                                    if (choice == SnackbarResult.ActionPerformed) c.sessions.undoMerge(result.undo)
                                }
                            }
                        }
                    }
                },
                onDismiss = { confirmMerge = false },
            )
        }
    }
}

/** One day in a list: a date badge, where, and the headline numbers. */
@Composable
fun DayRow(
    s: SessionEntity,
    settings: AppSettings,
    selected: Boolean = false,
    showTimeRange: Boolean = false,
    onClick: () -> Unit,
) {
    val u = settings.units
    AppCard(
        onClick = onClick,
        shape = RoundedCornerShape(16.dp),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Row(Modifier.padding(12.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(
                Modifier.size(54.dp).clip(RoundedCornerShape(14.dp)).background(
                    if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer,
                ),
                horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center,
            ) {
                if (selected) {
                    Icon(Icons.Filled.Check, "Selected", tint = MaterialTheme.colorScheme.onPrimary)
                } else {
                    Text("${s.date.dayOfMonth}", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.Bold, color = MaterialTheme.colorScheme.onPrimaryContainer)
                    Text(Fmt.month(s.date), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            Column(Modifier.weight(1f)) {
                Text(s.displayTitle, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    "${Fmt.count(s.runCount, "run")} · ${Units.height(s.verticalM, u)} · ${Units.distance(s.distanceM, u)}",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                val subtitle = if (showTimeRange) {
                    val z = s.zone
                    "${Fmt.time(s.startTime, z)} – ${s.endTime?.let { Fmt.time(it, z) } ?: "…"} · ${Units.duration(s.elapsedMs)}"
                } else {
                    "${Fmt.relativeDay(s.date)} · ${Units.duration(s.elapsedMs)}"
                }
                Text(subtitle, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
            }
            Column(horizontalAlignment = Alignment.End) {
                Text(Units.num(Units.speedValue(s.topSpeed, u), 0), style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
                Text("top ${Units.speedLabel(u)}", style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
