package com.naryzach.skilog.data.settings

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.doublePreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.naryzach.skilog.core.Sensitivity
import com.naryzach.skilog.core.UnitSystem
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

private val Context.dataStore: DataStore<Preferences> by preferencesDataStore(name = "settings")

class SettingsRepository(private val context: Context) {
    private val store get() = context.dataStore

    private object K {
        val units = stringPreferencesKey("units")
        val theme = stringPreferencesKey("theme")
        val sport = stringPreferencesKey("sport")
        val seasonStart = intPreferencesKey("season_start_month")
        val goalVert = doublePreferencesKey("goal_vertical_m")
        val goalDays = intPreferencesKey("goal_days")
        val sensitivity = stringPreferencesKey("sensitivity")
        val gps = intPreferencesKey("gps_interval_sec")
        val lookup = booleanPreferencesKey("online_mountain_lookup")
        val autoStop = booleanPreferencesKey("auto_stop")
        val autoStopMin = intPreferencesKey("auto_stop_minutes")
        val keepOn = booleanPreferencesKey("keep_screen_on")
        val lapAutoStart = booleanPreferencesKey("lap_auto_start")
        val lapAutoEnd = booleanPreferencesKey("lap_auto_end")
        val lapVibrate = booleanPreferencesKey("lap_vibrate")
        val lapSensors = booleanPreferencesKey("lap_sensors")

        val bTarget = stringPreferencesKey("bk_target")
        val bFolderUri = stringPreferencesKey("bk_folder_uri")
        val bFolderLabel = stringPreferencesKey("bk_folder_label")
        val bUrl = stringPreferencesKey("bk_webdav_url")
        val bUser = stringPreferencesKey("bk_webdav_user")
        val bFolder = stringPreferencesKey("bk_webdav_folder")
        val bCert = stringPreferencesKey("bk_cert_sha256")
        val bAuto = stringPreferencesKey("bk_auto")
        val bWifi = booleanPreferencesKey("bk_wifi_only")
        val bKeep = intPreferencesKey("bk_keep_last")
        val bLastAt = longPreferencesKey("bk_last_at")
        val bLastOk = booleanPreferencesKey("bk_last_ok")
        val bLastMsg = stringPreferencesKey("bk_last_msg")
    }

    val settings: Flow<AppSettings> = store.data.map { it.toSettings() }
    val backup: Flow<BackupSettings> = store.data.map { it.toBackup() }

    suspend fun current(): AppSettings = settings.first()
    suspend fun currentBackup(): BackupSettings = backup.first()

    private fun Preferences.toSettings() = AppSettings(
        units = this[K.units]?.let { n -> UnitSystem.entries.firstOrNull { it.name == n } } ?: UnitSystem.localeDefault(),
        theme = this[K.theme]?.let { n -> ThemeMode.entries.firstOrNull { it.name == n } } ?: ThemeMode.SYSTEM,
        sport = this[K.sport]?.let { n -> Sport.entries.firstOrNull { it.name == n } } ?: Sport.SKI,
        seasonStartMonth = (this[K.seasonStart] ?: 7).coerceIn(1, 12),
        goalVerticalM = this[K.goalVert] ?: 0.0,
        goalDays = this[K.goalDays] ?: 0,
        sensitivity = this[K.sensitivity]?.let { n -> Sensitivity.entries.firstOrNull { it.name == n } } ?: Sensitivity.NORMAL,
        gpsIntervalSec = (this[K.gps] ?: 1).coerceIn(1, 10),
        onlineMountainLookup = this[K.lookup] ?: true,
        autoStop = this[K.autoStop] ?: true,
        autoStopMinutes = (this[K.autoStopMin] ?: 120).coerceIn(15, 600),
        keepScreenOn = this[K.keepOn] ?: false,
        lapAutoStart = this[K.lapAutoStart] ?: true,
        lapAutoEnd = this[K.lapAutoEnd] ?: true,
        lapVibrate = this[K.lapVibrate] ?: true,
        lapSensors = this[K.lapSensors] ?: true,
    )

    private fun Preferences.toBackup() = BackupSettings(
        target = this[K.bTarget]?.let { n -> BackupTarget.entries.firstOrNull { it.name == n } } ?: BackupTarget.NONE,
        folderUri = this[K.bFolderUri] ?: "",
        folderLabel = this[K.bFolderLabel] ?: "",
        webDavUrl = this[K.bUrl] ?: "",
        webDavUser = this[K.bUser] ?: "",
        webDavFolder = this[K.bFolder] ?: "SkiLog",
        trustedCertSha256 = this[K.bCert] ?: "",
        auto = this[K.bAuto]?.let { n -> AutoBackup.entries.firstOrNull { it.name == n } } ?: AutoBackup.OFF,
        wifiOnly = this[K.bWifi] ?: true,
        keepLast = this[K.bKeep] ?: 10,
        lastBackupAt = this[K.bLastAt] ?: 0L,
        lastBackupOk = this[K.bLastOk] ?: true,
        lastBackupMessage = this[K.bLastMsg] ?: "",
    )

    // ---- general -----------------------------------------------------------------------------

    suspend fun setUnits(u: UnitSystem) = store.edit { it[K.units] = u.name }
    suspend fun setTheme(m: ThemeMode) = store.edit { it[K.theme] = m.name }
    suspend fun setSport(s: Sport) = store.edit { it[K.sport] = s.name }
    suspend fun setSeasonStartMonth(month: Int) = store.edit { it[K.seasonStart] = month.coerceIn(1, 12) }
    suspend fun setGoalVerticalM(m: Double) = store.edit { it[K.goalVert] = m.coerceAtLeast(0.0) }
    suspend fun setGoalDays(d: Int) = store.edit { it[K.goalDays] = d.coerceAtLeast(0) }
    suspend fun setSensitivity(s: Sensitivity) = store.edit { it[K.sensitivity] = s.name }
    suspend fun setGpsInterval(sec: Int) = store.edit { it[K.gps] = sec.coerceIn(1, 10) }
    suspend fun setOnlineLookup(on: Boolean) = store.edit { it[K.lookup] = on }
    suspend fun setAutoStop(on: Boolean) = store.edit { it[K.autoStop] = on }
    suspend fun setAutoStopMinutes(min: Int) = store.edit { it[K.autoStopMin] = min.coerceIn(15, 600) }
    suspend fun setKeepScreenOn(on: Boolean) = store.edit { it[K.keepOn] = on }
    suspend fun setLapAutoStart(on: Boolean) = store.edit { it[K.lapAutoStart] = on }
    suspend fun setLapAutoEnd(on: Boolean) = store.edit { it[K.lapAutoEnd] = on }
    suspend fun setLapVibrate(on: Boolean) = store.edit { it[K.lapVibrate] = on }
    suspend fun setLapSensors(on: Boolean) = store.edit { it[K.lapSensors] = on }

    // ---- portable snapshot (goes into a full backup) ------------------------------------------

    /** Every preference except backup-destination config, as typed strings. */
    suspend fun snapshot(): Map<String, String> =
        store.data.first().asMap().entries
            .filter { !it.key.name.startsWith("bk_") }
            .mapNotNull { (key, value) ->
                val typed = when (value) {
                    is String -> "s:$value"
                    is Int -> "i:$value"
                    is Boolean -> "b:$value"
                    is Double -> "d:$value"
                    is Long -> "l:$value"
                    else -> return@mapNotNull null
                }
                key.name to typed
            }.toMap()

    suspend fun restoreSnapshot(snapshot: Map<String, String>) {
        store.edit { prefs ->
            for ((name, typed) in snapshot) {
                if (name.startsWith("bk_") || typed.length < 2) continue
                val body = typed.substring(2)
                when (typed[0]) {
                    's' -> prefs[stringPreferencesKey(name)] = body
                    'i' -> body.toIntOrNull()?.let { prefs[intPreferencesKey(name)] = it }
                    'b' -> prefs[booleanPreferencesKey(name)] = body.toBoolean()
                    'd' -> body.toDoubleOrNull()?.let { prefs[doublePreferencesKey(name)] = it }
                    'l' -> body.toLongOrNull()?.let { prefs[longPreferencesKey(name)] = it }
                }
            }
        }
    }

    // ---- backup ------------------------------------------------------------------------------

    suspend fun updateBackup(transform: (BackupSettings) -> BackupSettings) {
        store.edit { prefs ->
            val b = transform(prefs.toBackup())
            prefs[K.bTarget] = b.target.name
            prefs[K.bFolderUri] = b.folderUri
            prefs[K.bFolderLabel] = b.folderLabel
            prefs[K.bUrl] = b.webDavUrl
            prefs[K.bUser] = b.webDavUser
            prefs[K.bFolder] = b.webDavFolder
            prefs[K.bCert] = b.trustedCertSha256
            prefs[K.bAuto] = b.auto.name
            prefs[K.bWifi] = b.wifiOnly
            prefs[K.bKeep] = b.keepLast.coerceIn(1, 365)
            prefs[K.bLastAt] = b.lastBackupAt
            prefs[K.bLastOk] = b.lastBackupOk
            prefs[K.bLastMsg] = b.lastBackupMessage
        }
    }
}
