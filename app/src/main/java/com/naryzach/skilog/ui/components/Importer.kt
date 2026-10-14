package com.naryzach.skilog.ui.components

import android.content.Context
import android.net.Uri
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import com.naryzach.skilog.AppContainer
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.data.io.DataManager
import com.naryzach.skilog.data.io.ImportException
import com.naryzach.skilog.data.io.ImportMode
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * Brings files in: any number of GPX files, Ski Tracks `.skiz` files, zips of those and SkiLog backups, picked one by one or as a
 * whole folder. Shows progress while it works and a summary after.
 */
class Importer internal constructor(
    private val scope: CoroutineScope,
    private val context: Context,
    private val c: AppContainer,
) {
    class Progress(val done: Int, val total: Int, val current: String)

    var progress by mutableStateOf<Progress?>(null)
        private set
    var result by mutableStateOf<Pair<String, String>?>(null)

    val busy: Boolean get() = progress != null

    fun importFiles(uris: List<Uri>, mode: ImportMode = ImportMode.MERGE) {
        if (uris.isEmpty() || busy) return
        start(mode) {
            uris.map { uri ->
                DataManager.ImportSource(nameOf(uri)) { context.contentResolver.openInputStream(uri) ?: throw ImportException("Couldn't open that file.") }
            }
        }
    }

    /** Every `.skiz`, `.gpx` and `.zip` in the folder and the folders inside it. */
    fun importFolder(tree: Uri) {
        if (busy) return
        start(ImportMode.MERGE) {
            val root = DocumentFile.fromTreeUri(context, tree) ?: throw ImportException("Couldn't open that folder.")
            val found = ArrayList<DocumentFile>()
            fun walk(dir: DocumentFile, depth: Int) {
                if (depth > MAX_DEPTH || found.size >= MAX_FILES) return
                for (f in dir.listFiles()) {
                    if (found.size >= MAX_FILES) return
                    if (f.isDirectory) walk(f, depth + 1)
                    else if (f.name?.let { n -> EXTENSIONS.any { n.endsWith(it, ignoreCase = true) } } == true) found += f
                }
            }
            walk(root, 0)
            if (found.isEmpty()) throw ImportException("There are no Ski Tracks (.skiz), GPX or zip files in that folder.")
            found.sortedBy { it.name }.map { f ->
                DataManager.ImportSource(f.name.orEmpty()) { context.contentResolver.openInputStream(f.uri) ?: throw ImportException("Couldn't open that file.") }
            }
        }
    }

    private fun start(mode: ImportMode, sources: suspend () -> List<DataManager.ImportSource>) {
        scope.launch {
            progress = Progress(0, 1, "Looking for files…")
            try {
                val list = withContext(Dispatchers.IO) { sources() }
                val cfg = SegmenterConfig.forSensitivity(c.settings.current().sensitivity)
                val report = c.dataManager.importBatch(list, mode, cfg) { done, total, current -> progress = Progress(done, total, current) }
                val title = if (report.added > 0) "Import complete" else if (report.failed > 0) "Couldn't import" else "Nothing new to import"
                val shown = report.notes.take(MAX_NOTES)
                val more = report.notes.size - shown.size
                result = title to (
                    (if (report.files > 1) "${report.files} files: " else "") + report.summary +
                        shown.joinToString("") { "\n\n$it" } + (if (more > 0) "\n\n…and $more more." else "")
                    )
                if (report.added > 0) c.backups.onDayFinished()
            } catch (e: ImportException) {
                result = "Couldn't import" to (e.message ?: "Unknown problem")
            } catch (e: Exception) {
                result = "Couldn't import" to "Something went wrong: ${e.message ?: e.javaClass.simpleName}"
            } finally {
                progress = null
            }
        }
    }

    private fun nameOf(uri: Uri): String =
        runCatching { DocumentFile.fromSingleUri(context, uri)?.name }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    companion object {
        private val EXTENSIONS = listOf(".skiz", ".gpx", ".zip")
        private const val MAX_DEPTH = 6
        private const val MAX_FILES = 5_000
        private const val MAX_NOTES = 8
    }
}

@Composable
fun rememberImporter(): Importer {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val c = container()
    return remember { Importer(scope, context, c) }
}

/** The progress bar while importing, and the summary dialog afterwards. Put it where a bar fits at the top of the screen. */
@Composable
fun ImportStatus(importer: Importer) {
    importer.progress?.let { p ->
        Column(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
            if (p.total > 1 && p.done > 0) LinearProgressIndicator(progress = { p.done.toFloat() / p.total }, modifier = Modifier.fillMaxWidth())
            else LinearProgressIndicator(Modifier.fillMaxWidth())
            Text(
                if (p.total > 1) "Importing ${(p.done + 1).coerceAtMost(p.total)} of ${p.total}  ${p.current}" else p.current.ifBlank { "Importing…" },
                style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(top = 4.dp), maxLines = 1,
            )
        }
    }
    importer.result?.let { (title, body) ->
        AlertDialog(
            onDismissRequest = { importer.result = null },
            title = { Text(title) },
            text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text(body) } },
            confirmButton = { TextButton({ importer.result = null }) { Text("OK") } },
        )
    }
}
