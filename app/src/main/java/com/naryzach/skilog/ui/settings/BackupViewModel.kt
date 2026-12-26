package com.naryzach.skilog.ui.settings

import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.naryzach.skilog.AppContainer
import com.naryzach.skilog.data.backup.BackupException
import com.naryzach.skilog.data.backup.BackupOutcome
import com.naryzach.skilog.data.backup.PinnedTls
import com.naryzach.skilog.data.backup.RemoteBackup
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.data.io.ImportException
import com.naryzach.skilog.data.io.ImportMode
import com.naryzach.skilog.data.settings.AutoBackup
import com.naryzach.skilog.data.settings.BackupSettings
import com.naryzach.skilog.data.settings.BackupTarget
import com.naryzach.skilog.data.settings.SecretStore
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class Notice(val text: String, val isError: Boolean)

class BackupViewModel(private val c: AppContainer) : ViewModel() {
    val settings: StateFlow<BackupSettings> = c.settings.backup.stateIn(viewModelScope, SharingStarted.Eagerly, BackupSettings())

    // WebDAV form
    var url by mutableStateOf("")
    var user by mutableStateOf("")
    var password by mutableStateOf("")
    var folder by mutableStateOf("SkiLog")

    var busy by mutableStateOf<String?>(null)
    /** Android closes the connections when the screen goes off. A backup is prepared for that, the rest is not. */
    val needsScreen get() = busy != null && busy != BACKING_UP
    var notice by mutableStateOf<Notice?>(null)
    /** Fingerprint of a self-signed certificate waiting for the user's yes/no. */
    var certPrompt by mutableStateOf<String?>(null)
    var remote by mutableStateOf<List<RemoteBackup>?>(null)
    var restoreTarget by mutableStateOf<RemoteBackup?>(null)

    init {
        viewModelScope.launch {
            val s = c.settings.currentBackup()
            url = s.webDavUrl; user = s.webDavUser; folder = s.webDavFolder
            password = c.secrets.get(SecretStore.WEBDAV_PASSWORD).orEmpty()
        }
        // one started before this page was opened goes on without it
        viewModelScope.launch { if (c.backups.isRunningByHand()) follow { c.backups.awaitByHand() } }
    }

    private suspend fun update(transform: (BackupSettings) -> BackupSettings) {
        c.settings.updateBackup(transform)
        c.backups.applySchedule(c.settings.currentBackup())
    }

    fun useFolder(uri: Uri, label: String) = viewModelScope.launch {
        busy = "Checking the folder..."
        update { it.copy(target = BackupTarget.FOLDER, folderUri = uri.toString(), folderLabel = label) }
        notice = try {
            Notice(c.backups.destination()!!.test(), false)
        } catch (e: BackupException) {
            Notice(e.message ?: "That folder can't be used.", true)
        }
        busy = null
    }

    /** Saves the WebDAV details, tests them, and only makes WebDAV the active destination if the test passes. */
    fun saveWebDav() = viewModelScope.launch {
        busy = "Connecting to your server..."
        c.secrets.put(SecretStore.WEBDAV_PASSWORD, password)
        c.settings.updateBackup {
            it.copy(webDavUrl = url.trim(), webDavUser = user.trim(), webDavFolder = folder.trim().ifBlank { "SkiLog" })
        }
        val cfg = c.settings.currentBackup().copy(target = BackupTarget.WEBDAV)
        try {
            val detail = c.backups.destinationFor(cfg, password)!!.test()
            update { it.copy(target = BackupTarget.WEBDAV) }
            notice = Notice(detail, false)
        } catch (e: BackupException) {
            notice = Notice(e.message ?: "Couldn't connect.", true)
            if (e.kind == BackupException.Kind.CERTIFICATE) {
                runCatching { PinnedTls.fetchFingerprint(url.trim().let { u -> if (u.contains("://")) u else "https://$u" }) }
                    .onSuccess { certPrompt = it }
            }
        }
        busy = null
    }

    fun trustCertificate() = viewModelScope.launch {
        val fp = certPrompt ?: return@launch
        certPrompt = null
        c.settings.updateBackup { it.copy(trustedCertSha256 = fp) }
        saveWebDav()
    }

    fun forgetCertificate() = viewModelScope.launch { update { it.copy(trustedCertSha256 = "") } }

    fun disable() = viewModelScope.launch {
        update { it.copy(target = BackupTarget.NONE) }
        notice = Notice("Backups are switched off. Existing backups were left where they are.", false)
    }

    fun backupNow() = viewModelScope.launch { follow { c.backups.backUpNow() } }

    private suspend fun follow(backup: suspend () -> BackupOutcome?) {
        busy = BACKING_UP; notice = null
        notice = when (val r = backup()) {
            is BackupOutcome.Success -> Notice("Saved ${r.name}" + if (r.pruned > 0) " and removed ${r.pruned} old backup${if (r.pruned == 1) "" else "s"}." else ".", false)
            is BackupOutcome.Failure -> Notice(r.message, true)
            BackupOutcome.NotConfigured -> Notice("Choose where to back up first.", true)
            null -> null // the card at the top says how it went
            BackupOutcome.Unchanged -> Notice("Nothing has changed since the last backup.", false)
        }
        busy = null
    }

    fun setAuto(auto: AutoBackup) = viewModelScope.launch { update { it.copy(auto = auto) } }
    fun setWifiOnly(on: Boolean) = viewModelScope.launch { update { it.copy(wifiOnly = on) } }
    fun setKeepLast(n: Int) = viewModelScope.launch { update { it.copy(keepLast = n.coerceIn(1, 100)) } }

    fun loadRemote() = viewModelScope.launch {
        busy = "Looking for backups..."
        try {
            remote = c.backups.listRemote()
            if (remote.isNullOrEmpty()) notice = Notice("No SkiLog backups were found at that destination yet.", true)
        } catch (e: BackupException) {
            notice = Notice(e.message ?: "Couldn't list backups.", true)
        }
        busy = null
    }

    fun restore(backup: RemoteBackup, mode: ImportMode) = viewModelScope.launch {
        busy = "Restoring ${backup.name}... Keep the app open until it is done."
        remote = null; restoreTarget = null
        notice = try {
            val report = c.backups.restore(backup, mode, SegmenterConfig.forSensitivity(c.settings.current().sensitivity))
            Notice("Restored. ${report.summary}" + report.warnings.joinToString("") { "\n$it" }, false)
        } catch (e: BackupException) {
            Notice(e.message ?: "Restore failed.", true)
        } catch (e: ImportException) {
            Notice(e.message ?: "That backup couldn't be read.", true)
        } catch (e: Exception) {
            Notice("Restore failed: ${e.message ?: e.javaClass.simpleName}", true)
        }
        busy = null
    }

    private companion object {
        const val BACKING_UP = "Backing up... You can leave the app, it goes on."
    }
}
