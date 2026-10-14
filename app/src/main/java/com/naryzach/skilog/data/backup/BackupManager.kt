package com.naryzach.skilog.data.backup

import android.content.Context
import android.net.Uri
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.naryzach.skilog.SkiLogApp
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.data.db.AppDatabase
import com.naryzach.skilog.data.io.DataManager
import com.naryzach.skilog.data.io.ImportMode
import com.naryzach.skilog.data.io.ImportReport
import com.naryzach.skilog.data.settings.AutoBackup
import com.naryzach.skilog.data.settings.BackupSettings
import com.naryzach.skilog.data.settings.BackupTarget
import com.naryzach.skilog.data.settings.SecretStore
import com.naryzach.skilog.data.settings.SettingsRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.util.concurrent.TimeUnit

sealed interface BackupOutcome {
    data class Success(val name: String, val sizeBytes: Long, val pruned: Int) : BackupOutcome
    data class Failure(val message: String) : BackupOutcome
    data object NotConfigured : BackupOutcome

    /** A scheduled run found nothing new since the last backup. */
    data object Unchanged : BackupOutcome
}

class BackupManager(
    context: Context,
    private val db: AppDatabase,
    private val dataManager: DataManager,
    private val settings: SettingsRepository,
    private val secrets: SecretStore,
) {
    private val appContext = context.applicationContext
    private val mutex = Mutex()
    private val state = appContext.getSharedPreferences("backup_state", Context.MODE_PRIVATE)

    fun destinationFor(cfg: BackupSettings, passwordOverride: String? = null): BackupDestination? = when (cfg.target) {
        BackupTarget.NONE -> null
        BackupTarget.FOLDER ->
            if (cfg.folderUri.isBlank()) null else SafBackupDestination(appContext, Uri.parse(cfg.folderUri), cfg.folderLabel)
        BackupTarget.WEBDAV ->
            if (cfg.webDavUrl.isBlank()) null
            else WebDavBackupDestination(
                cfg.webDavUrl, cfg.webDavUser,
                passwordOverride ?: secrets.get(SecretStore.WEBDAV_PASSWORD).orEmpty(),
                cfg.webDavFolder, cfg.trustedCertSha256,
            )
    }

    suspend fun destination(): BackupDestination? = destinationFor(settings.currentBackup())

    /** A cheap fingerprint of everything a backup would contain, so a scheduled run can tell "nothing changed". */
    private suspend fun fingerprint(): String = withContext(Dispatchers.IO) {
        val sessions = db.sessionDao().all().filter { it.isFinished }
        var h = 17L
        for (s in sessions) {
            h = h * 31 + s.id.hashCode()
            h = h * 31 + (s.endTime ?: 0L)
            h = h * 31 + s.pointCount
            h = h * 31 + s.runCount
            h = h * 31 + s.title.hashCode() + s.notes.hashCode() + s.rating + s.conditions.hashCode() + s.mountainKey.hashCode()
        }
        h = h * 31 + db.mountainDao().all().size
        "${sessions.size}:$h"
    }

    /** Writes a full backup zip to the configured destination, then trims old copies. Never throws. */
    suspend fun runBackup(onlyIfChanged: Boolean = false): BackupOutcome = mutex.withLock {
        val cfg = settings.currentBackup()
        val dest = try { destinationFor(cfg) } catch (e: BackupException) { return@withLock record(BackupOutcome.Failure(e.message ?: "Backup failed")) }
            ?: return@withLock BackupOutcome.NotConfigured
        val print = fingerprint()
        if (onlyIfChanged && cfg.lastBackupOk && cfg.lastBackupAt > 0 && state.getString("fingerprint", null) == print) return@withLock BackupOutcome.Unchanged
        val temp = File.createTempFile("skilog-backup", ".zip", appContext.cacheDir)
        try {
            temp.outputStream().use { dataManager.writeBackupZip(it) }
            val name = BackupNames.forTimestamp(LocalDateTime.now())
            dest.upload(name, temp)
            val pruned = prune(dest, cfg.keepLast, justWritten = name)
            state.edit().putString("fingerprint", print).apply()
            record(BackupOutcome.Success(name, temp.length(), pruned))
        } catch (e: BackupException) {
            record(BackupOutcome.Failure(e.message ?: "Backup failed"))
        } catch (e: Exception) {
            record(BackupOutcome.Failure("Backup failed: ${e.message ?: e.javaClass.simpleName}"))
        } finally {
            temp.delete()
        }
    }

    private suspend fun prune(dest: BackupDestination, keep: Int, justWritten: String): Int {
        val existing = runCatching { dest.list() }.getOrDefault(emptyList())
            .sortedWith(compareByDescending<RemoteBackup> { it.name }) // names embed a sortable timestamp
        var removed = 0
        existing.drop(keep.coerceAtLeast(1)).filter { it.name != justWritten }.forEach {
            runCatching { dest.delete(it); removed++ }
        }
        return removed
    }

    private suspend fun record(outcome: BackupOutcome): BackupOutcome {
        val now = System.currentTimeMillis()
        settings.updateBackup {
            when (outcome) {
                is BackupOutcome.Success -> it.copy(lastBackupAt = now, lastBackupOk = true, lastBackupMessage = "Saved ${outcome.name}")
                is BackupOutcome.Failure -> it.copy(lastBackupAt = now, lastBackupOk = false, lastBackupMessage = outcome.message)
                BackupOutcome.NotConfigured, BackupOutcome.Unchanged -> it
            }
        }
        return outcome
    }

    suspend fun listRemote(): List<RemoteBackup> =
        (destination() ?: throw BackupException("No backup destination is set up.")).list().sortedByDescending { it.name }

    suspend fun restore(backup: RemoteBackup, mode: ImportMode, cfg: SegmenterConfig): ImportReport = mutex.withLock {
        val dest = destination() ?: throw BackupException("No backup destination is set up.")
        val temp = File.createTempFile("skilog-restore", ".zip", appContext.cacheDir)
        try {
            dest.download(backup, temp)
            withContext(Dispatchers.IO) { dataManager.importAny({ temp.inputStream() }, mode, cfg) }
        } finally {
            temp.delete()
        }
    }

    // ---- scheduling --------------------------------------------------------------------------

    private fun constraints(cfg: BackupSettings) = Constraints.Builder()
        .setRequiredNetworkType(if (cfg.wifiOnly) NetworkType.UNMETERED else NetworkType.CONNECTED)
        .setRequiresBatteryNotLow(true)
        .build()

    /** (Re)applies the periodic backup schedule for the given settings. */
    fun applySchedule(cfg: BackupSettings) {
        val wm = WorkManager.getInstance(appContext)
        val days = when {
            !cfg.isConfigured -> null
            cfg.auto == AutoBackup.DAILY -> 1L
            cfg.auto == AutoBackup.WEEKLY -> 7L
            else -> null
        }
        if (days == null) {
            wm.cancelUniqueWork(PERIODIC_WORK)
            return
        }
        val request = PeriodicWorkRequestBuilder<BackupWorker>(days, TimeUnit.DAYS)
            .setConstraints(constraints(cfg))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        wm.enqueueUniquePeriodicWork(PERIODIC_WORK, ExistingPeriodicWorkPolicy.UPDATE, request)
    }

    /** Called after a ski day is saved; queues a backup when "after every ski day" is selected. */
    suspend fun onDayFinished() {
        val cfg = settings.currentBackup()
        if (!cfg.isConfigured || cfg.auto != AutoBackup.AFTER_DAY) return
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setConstraints(constraints(cfg))
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15, TimeUnit.MINUTES)
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(AFTER_DAY_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    companion object {
        const val PERIODIC_WORK = "skilog-auto-backup"
        const val AFTER_DAY_WORK = "skilog-backup-after-day"
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val container = (applicationContext as SkiLogApp).container
        return when (container.backups.runBackup(onlyIfChanged = true)) {
            is BackupOutcome.Success, BackupOutcome.NotConfigured, BackupOutcome.Unchanged -> Result.success()
            is BackupOutcome.Failure -> if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }
}
