package com.naryzach.skilog.data.backup

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.Uri
import android.os.Build
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import androidx.work.await
import androidx.work.workDataOf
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
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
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
        } catch (e: CancellationException) {
            throw e // Android has stopped the job and starts it again later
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
        runCatching { dest.removeUnfinished() }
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

    // ---- asked for by hand -------------------------------------------------------------------

    /** What came of the last backup started by hand, for the page that waits for it. */
    @Volatile internal var byHand: BackupOutcome? = null

    /**
     * Backs up and returns when that is done. It is a job of its own and not part of the page that asks for it: a few seconds after an app has left
     * the screen, or the screen has gone off, Android closes its connections, and an upload would break off. A job like this one keeps them, and
     * unlike a foreground service it needs no permission and no declaration on Google Play.
     */
    suspend fun backUpNow(): BackupOutcome? {
        val request = OneTimeWorkRequestBuilder<BackupWorker>()
            .setInputData(workDataOf(BackupWorker.BY_HAND to true))
            // older versions of Android have no such jobs, but they close the connections only with the battery saver on
            .apply { if (Build.VERSION.SDK_INT >= 31) setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).setConstraints(networkForByHand()) }
            .build()
        WorkManager.getInstance(appContext).enqueueUniqueWork(BY_HAND_WORK, ExistingWorkPolicy.KEEP, request).await()
        return awaitByHand()
    }

    /**
     * With the battery saver on, a job keeps its connections only if it has asked for a network. It is asked for when the phone is online: a phone that
     * isn't would wait for the internet although the server may be in the same house, or not say that there is no connection.
     */
    private suspend fun networkForByHand(): Constraints {
        val connections = appContext.getSystemService(ConnectivityManager::class.java)
        val online = connections.getNetworkCapabilities(connections.activeNetwork)
            ?.let { it.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET) && it.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED) } == true
        val needed = online && settings.currentBackup().target == BackupTarget.WEBDAV
        return Constraints.Builder().setRequiredNetworkType(if (needed) NetworkType.CONNECTED else NetworkType.NOT_REQUIRED).build()
    }

    /** Waits until the backup started by hand is done. Null if there is none, or if Android has restarted the app in between. */
    suspend fun awaitByHand(): BackupOutcome? {
        byHandWork().first { work -> work.all { it.state.isFinished } }
        return byHand.also { byHand = null }
    }

    internal suspend fun giveUp(): BackupOutcome =
        record(BackupOutcome.Failure("The backup was interrupted several times. Try again on a good connection and keep the app open."))

    suspend fun isRunningByHand(): Boolean = byHandWork().first().any { !it.state.isFinished }

    private fun byHandWork() = WorkManager.getInstance(appContext).getWorkInfosForUniqueWorkFlow(BY_HAND_WORK)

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
        const val BY_HAND_WORK = "skilog-backup-by-hand"
        const val AFTER_DAY_WORK = "skilog-backup-after-day"
    }
}

class BackupWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val backups = (applicationContext as SkiLogApp).container.backups
        if (inputData.getBoolean(BY_HAND, false)) {
            backups.byHand = null
            // when Android stops the job, because the network is gone or it takes too long, it starts it again from the beginning: not for ever
            backups.byHand = if (runAttemptCount < 3) backups.runBackup() else backups.giveUp()
            return Result.success() // what went wrong is on the page, and the person decides when to try again
        }
        return when (backups.runBackup(onlyIfChanged = true)) {
            is BackupOutcome.Success, BackupOutcome.NotConfigured, BackupOutcome.Unchanged -> Result.success()
            is BackupOutcome.Failure -> if (runAttemptCount < 3) Result.retry() else Result.failure()
        }
    }

    companion object {
        /** Set for a backup the person has asked for. */
        const val BY_HAND = "by_hand"
    }
}
