package com.naryzach.skilog

import android.app.Application
import android.content.Context
import com.naryzach.skilog.data.Library
import com.naryzach.skilog.data.backup.BackupManager
import com.naryzach.skilog.data.db.AppDatabase
import com.naryzach.skilog.data.io.DataManager
import com.naryzach.skilog.data.media.PhotoPinner
import com.naryzach.skilog.data.media.PhotoStore
import com.naryzach.skilog.data.net.OverpassClient
import com.naryzach.skilog.data.repo.MountainRepository
import com.naryzach.skilog.data.repo.TerrainRepository
import com.naryzach.skilog.data.repo.SessionRepository
import com.naryzach.skilog.data.settings.SecretStore
import com.naryzach.skilog.data.settings.SettingsRepository
import com.naryzach.skilog.tracking.TrackingEngine
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Hand-rolled dependency container: one instance of everything, created with the process. */
class AppContainer(context: Context) {
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    val db: AppDatabase = AppDatabase.build(context)
    val settings = SettingsRepository(context)
    val secrets = SecretStore(context)
    val sessions = SessionRepository(db)
    val mountains = MountainRepository(context, db.mountainDao())
    val terrain = TerrainRepository(context)
    val overpass = OverpassClient()
    val tracking = TrackingEngine(sessions, mountains, overpass, appScope, settingsSource = { settings.current() })
    val photos = PhotoPinner(sessions, tracking)
    val dataManager = DataManager(
        context, db, settings, sessions, mountains,
        appVersion = runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull().orEmpty(),
    )
    val backups = BackupManager(context, db, dataManager, settings, secrets)

    /** Null until the first read finishes, so a screen can tell "still loading" from "no days yet". */
    val library: StateFlow<Library?> = combine(sessions.finished, sessions.allRuns, sessions.laps, settings.settings) { s, r, l, cfg -> Library(s, r, cfg, l) }
        .stateIn(appScope, SharingStarted.Eagerly, null)
}

class SkiLogApp : Application() {
    lateinit var container: AppContainer
        private set

    override fun onCreate() {
        super.onCreate()
        container = AppContainer(this)
        container.appScope.launch { PhotoStore.removeEmptyLeftovers(this@SkiLogApp) }
        container.appScope.launch {
            // a day that was being recorded when the app died is offered back to the person
            container.tracking.recoverInterrupted()
            container.backups.applySchedule(container.settings.currentBackup())
        }
    }
}
