package com.naryzach.skilog.ui.settings

import android.content.Intent
import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.CloudDone
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Dns
import androidx.compose.material.icons.filled.Folder
import androidx.compose.material.icons.filled.Remove
import androidx.compose.material.icons.filled.Restore
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedCard
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.documentfile.provider.DocumentFile
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.naryzach.skilog.data.io.ImportMode
import com.naryzach.skilog.data.settings.AutoBackup
import com.naryzach.skilog.data.settings.BackupTarget
import com.naryzach.skilog.ui.components.Fmt
import com.naryzach.skilog.ui.components.OptionRow
import com.naryzach.skilog.ui.components.SectionTitle
import com.naryzach.skilog.ui.components.SwitchRow
import com.naryzach.skilog.ui.components.appViewModel
import java.text.DateFormat
import java.util.Date
import com.naryzach.skilog.ui.components.AppCard

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BackupScreen(onBack: () -> Unit) {
    val vm = appViewModel { BackupViewModel(it) }
    val s by vm.settings.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val view = LocalView.current
    DisposableEffect(vm.needsScreen) {
        view.keepScreenOn = vm.needsScreen
        onDispose { view.keepScreenOn = false }
    }
    var editing by remember(s.target) { mutableStateOf(if (s.target == BackupTarget.WEBDAV) BackupTarget.WEBDAV else BackupTarget.FOLDER) }
    var autoMenu by remember { mutableStateOf(false) }

    val treePicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri: Uri? ->
        if (uri != null) {
            runCatching {
                context.contentResolver.takePersistableUriPermission(uri, Intent.FLAG_GRANT_READ_URI_PERMISSION or Intent.FLAG_GRANT_WRITE_URI_PERMISSION)
            }
            vm.useFolder(uri, DocumentFile.fromTreeUri(context, uri)?.name ?: "Selected folder")
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Backup") },
                navigationIcon = { IconButton(onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        Column(Modifier.padding(padding).verticalScroll(rememberScrollState()).padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            vm.busy?.let { Text(it, style = MaterialTheme.typography.labelLarge); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            vm.notice?.let { n ->
                AppCard(
                    color = if (n.isError) MaterialTheme.colorScheme.errorContainer else MaterialTheme.colorScheme.secondaryContainer,
                    modifier = Modifier.fillMaxWidth().clickable { vm.notice = null },
                ) {
                    Text(
                        n.text, Modifier.padding(14.dp),
                        color = if (n.isError) MaterialTheme.colorScheme.onErrorContainer else MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                }
            }

            // ---- status -------------------------------------------------------------------
            AppCard(shape = RoundedCornerShape(20.dp)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                        Icon(
                            if (s.isConfigured) Icons.Filled.CloudDone else Icons.Filled.CloudOff, null,
                            tint = if (s.isConfigured) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                        )
                        Column(Modifier.weight(1f)) {
                            Text(if (s.isConfigured) "Backing up to: ${s.target.label}" else "Backups are off", fontWeight = FontWeight.SemiBold)
                            Text(
                                when {
                                    !s.isConfigured -> "Choose a destination below."
                                    s.lastBackupAt == 0L -> "No backup has run yet."
                                    else -> "Last: ${DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(s.lastBackupAt))}\n${s.lastBackupMessage}"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = if (s.isConfigured && !s.lastBackupOk) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button({ vm.backupNow() }, enabled = s.isConfigured && vm.busy == null) { Text("Back up now") }
                        if (s.isConfigured) OutlinedButton({ vm.disable() }) { Text("Turn off") }
                    }
                }
            }

            // ---- destination ----------------------------------------------------------------
            SectionTitle("Where to back up", Modifier.padding(top = 4.dp))
            DestinationCard(
                selected = editing == BackupTarget.FOLDER, active = s.target == BackupTarget.FOLDER,
                icon = Icons.Filled.Folder, title = "Cloud service or folder",
                body = "Google Drive, Dropbox, OneDrive, Nextcloud, or any folder on your phone. Pick the folder with the system file picker - SkiLog never sees your cloud password.",
                onClick = { editing = BackupTarget.FOLDER },
            )
            if (editing == BackupTarget.FOLDER) {
                Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (s.target == BackupTarget.FOLDER) Text("Current folder: ${s.folderLabel.ifBlank { "Selected folder" }}", fontWeight = FontWeight.Medium)
                    OutlinedButton({ treePicker.launch(null) }) {
                        Icon(Icons.Filled.Folder, null); Text(if (s.target == BackupTarget.FOLDER) "Choose a different folder" else "Choose folder", Modifier.padding(start = 8.dp))
                    }
                    Text(
                        "Tip: in the picker, tap the menu (≡) to switch between Drive, Downloads and other apps. File-manager apps that mount SMB shares (e.g. Solid Explorer, CX File Explorer) also appear there, which lets you back up straight to a NAS share.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            DestinationCard(
                selected = editing == BackupTarget.WEBDAV, active = s.target == BackupTarget.WEBDAV,
                icon = Icons.Filled.Dns, title = "NAS / WebDAV server",
                body = "Synology, QNAP, TrueNAS, Unraid, OpenMediaVault, Nextcloud/ownCloud - anything that speaks WebDAV.",
                onClick = { editing = BackupTarget.WEBDAV },
            )
            if (editing == BackupTarget.WEBDAV) {
                Column(Modifier.padding(start = 8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedTextField(
                        vm.url, { vm.url = it }, label = { Text("Server address") }, placeholder = { Text("https://nas.local:5006/backups") },
                        singleLine = true, modifier = Modifier.fillMaxWidth(), keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri),
                    )
                    OutlinedTextField(vm.user, { vm.user = it }, label = { Text("Username") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                    OutlinedTextField(
                        vm.password, { vm.password = it }, label = { Text("Password") }, singleLine = true,
                        visualTransformation = PasswordVisualTransformation(), modifier = Modifier.fillMaxWidth(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                    )
                    OutlinedTextField(
                        vm.folder, { vm.folder = it }, label = { Text("Folder on the server") }, singleLine = true, modifier = Modifier.fillMaxWidth(),
                        supportingText = { Text("Created automatically if it doesn't exist.") },
                    )
                    if (vm.url.trim().startsWith("http://", ignoreCase = true)) Text(
                        "This address isn't encrypted (http). That's fine on your home network, but your password and ski days travel unprotected - prefer https if your NAS supports it.",
                        style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.error,
                    )
                    if (s.trustedCertSha256.isNotBlank()) Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Trusting a self-signed certificate", Modifier.weight(1f), style = MaterialTheme.typography.bodySmall)
                        TextButton({ vm.forgetCertificate() }) { Text("Forget") }
                    }
                    Button({ vm.saveWebDav() }, enabled = vm.url.isNotBlank() && vm.busy == null, modifier = Modifier.fillMaxWidth()) { Text("Test connection & save") }
                }
            }

            // ---- automatic ------------------------------------------------------------------
            SectionTitle("Automatic backups", Modifier.padding(top = 4.dp))
            Column {
                Row(Modifier.fillMaxWidth().clickable(enabled = s.isConfigured) { autoMenu = true }.padding(vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text("When", Modifier.weight(1f))
                    Text(s.auto.label, fontWeight = FontWeight.SemiBold, color = MaterialTheme.colorScheme.primary)
                    DropdownMenu(autoMenu, { autoMenu = false }) {
                        AutoBackup.entries.forEach { a -> DropdownMenuItem(text = { Text(a.label) }, onClick = { vm.setAuto(a); autoMenu = false }) }
                    }
                }
                SwitchRow("Only on Wi-Fi", s.wifiOnly) { vm.setWifiOnly(it) }
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(vertical = 4.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text("Keep the latest")
                        Text("Older backups are deleted automatically", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    IconButton({ vm.setKeepLast(s.keepLast - 1) }) { Icon(Icons.Filled.Remove, "Keep fewer") }
                    Text("${s.keepLast}", fontWeight = FontWeight.Bold)
                    IconButton({ vm.setKeepLast(s.keepLast + 1) }) { Icon(Icons.Filled.Add, "Keep more") }
                }
            }

            // ---- restore --------------------------------------------------------------------
            SectionTitle("Restore", Modifier.padding(top = 4.dp))
            OutlinedButton({ vm.loadRemote() }, enabled = s.isConfigured && vm.busy == null, modifier = Modifier.fillMaxWidth()) {
                Icon(Icons.Filled.Restore, null); Text("Restore from a backup", Modifier.padding(start = 8.dp))
            }
            Text(
                "Setting up a new phone? Choose the same destination here, then restore. You can also import a downloaded backup .zip from Import & export.",
                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }

    // ---- dialogs ----------------------------------------------------------------------------
    vm.certPrompt?.let { fingerprint ->
        AlertDialog(
            onDismissRequest = { vm.certPrompt = null },
            title = { Text("Trust this server?") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("The server's certificate isn't signed by a trusted authority - normal for a home NAS. If you recognize the fingerprint below (compare it with your NAS's certificate settings), you can trust exactly this certificate.")
                    Text(fingerprint, style = MaterialTheme.typography.bodySmall, fontFamily = androidx.compose.ui.text.font.FontFamily.Monospace)
                }
            },
            confirmButton = { TextButton({ vm.trustCertificate() }) { Text("Trust this certificate") } },
            dismissButton = { TextButton({ vm.certPrompt = null }) { Text("Don't trust") } },
        )
    }
    vm.remote?.takeIf { it.isNotEmpty() && vm.restoreTarget == null }?.let { list ->
        AlertDialog(
            onDismissRequest = { vm.remote = null },
            title = { Text("Choose a backup") },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    list.forEach { b ->
                        Column(Modifier.fillMaxWidth().clickable { vm.restoreTarget = b }.padding(vertical = 10.dp)) {
                            Text(b.name.removePrefix("skilog-backup-").removeSuffix(".zip"), fontWeight = FontWeight.SemiBold)
                            Text(
                                (if (b.modifiedAt > 0) "${Fmt.date(b.modifiedAt)} ${Fmt.time(b.modifiedAt)} · " else "") + "%.1f MB".format(b.sizeBytes / 1_048_576.0),
                                style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        HorizontalDivider()
                    }
                }
            },
            confirmButton = {},
            dismissButton = { TextButton({ vm.remote = null }) { Text("Cancel") } },
        )
    }
    vm.restoreTarget?.let { target ->
        var mode by remember { mutableStateOf(ImportMode.MERGE) }
        AlertDialog(
            onDismissRequest = { vm.restoreTarget = null },
            title = { Text("Restore ${target.name.removePrefix("skilog-backup-").removeSuffix(".zip")}") },
            text = {
                Column {
                    OptionRow(mode == ImportMode.MERGE, "Merge into what's on this phone") { mode = ImportMode.MERGE }
                    OptionRow(mode == ImportMode.REPLACE, "Replace everything on this phone") { mode = ImportMode.REPLACE }
                    if (mode == ImportMode.REPLACE) Text(
                        "Every ski day on this phone is deleted first.",
                        color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 8.dp),
                    )
                }
            },
            confirmButton = { TextButton({ vm.restore(target, mode) }) { Text("Restore") } },
            dismissButton = { TextButton({ vm.restoreTarget = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun DestinationCard(selected: Boolean, active: Boolean, icon: androidx.compose.ui.graphics.vector.ImageVector, title: String, body: String, onClick: () -> Unit) {
    OutlinedCard(
        onClick = onClick, shape = RoundedCornerShape(16.dp),
        border = BorderStroke(if (selected) 2.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
    ) {
        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.Top, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(icon, null, tint = MaterialTheme.colorScheme.primary)
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(title, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f, fill = false))
                    if (active) Text("  · in use", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
                Text(body, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
    }
}
