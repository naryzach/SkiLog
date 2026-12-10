package com.naryzach.skilog.data.settings

import com.naryzach.skilog.core.Season
import com.naryzach.skilog.core.Sensitivity
import com.naryzach.skilog.core.UnitSystem

enum class ThemeMode(val label: String) { SYSTEM("System"), LIGHT("Light"), DARK("Dark") }

enum class Sport(val label: String, val verb: String, val noun: String) {
    SKI("Skiing", "Skiing", "ski"),
    SNOWBOARD("Snowboarding", "Riding", "snowboard"),
}

enum class BackupTarget(val label: String) {
    NONE("Not set up"),
    FOLDER("Cloud / device folder"),
    WEBDAV("NAS / WebDAV server")
}

enum class AutoBackup(val label: String) {
    OFF("Off"),
    AFTER_DAY("After every ski day"),
    DAILY("Daily"),
    WEEKLY("Weekly")
}

data class AppSettings(
    val units: UnitSystem = UnitSystem.localeDefault(),
    val theme: ThemeMode = ThemeMode.SYSTEM,
    val sport: Sport = Sport.SKI,
    /** 1..12: the month a new season begins (July by default). */
    val seasonStartMonth: Int = Season.DEFAULT_START_MONTH,
    /** Season goals; 0 means no goal. The vertical goal is kept in meters. */
    val goalVerticalM: Double = 0.0,
    val goalDays: Int = 0,
    val sensitivity: Sensitivity = Sensitivity.NORMAL,
    /** Seconds between GPS fixes while recording: 1 is the most accurate, larger saves battery. */
    val gpsIntervalSec: Int = 1,
    /** Ask OpenStreetMap what mountain this is when it isn't in the built-in list (needs a connection). */
    val onlineMountainLookup: Boolean = true,
    /** Stop on its own when you have been idle for a long while or are clearly driving home. */
    val autoStop: Boolean = true,
    val autoStopMinutes: Int = 120,
    /** Keep the screen on while the live tracking screen is showing. */
    val keepScreenOn: Boolean = false,
    /** Fast laps: start timing by itself when you set off (otherwise it starts the moment you tap). */
    val lapAutoStart: Boolean = true,
    /** Fast laps: stop timing by itself when you stop (otherwise tap End lap). */
    val lapAutoEnd: Boolean = true,
    /** Fast laps: a buzz when the lap is armed, starts and ends, for when the phone is in a pocket. */
    val lapVibrate: Boolean = true,
    /** Fast laps: also record G-force (accelerometer) and satellites with every point. */
    val lapSensors: Boolean = true,
)

data class BackupSettings(
    val target: BackupTarget = BackupTarget.NONE,
    val folderUri: String = "",
    val folderLabel: String = "",
    val webDavUrl: String = "",
    val webDavUser: String = "",
    /** Sub-folder created on the server to hold the backups. */
    val webDavFolder: String = "SkiLog",
    /** SHA-256 of a self-signed server certificate the user explicitly chose to trust ("" = normal validation). */
    val trustedCertSha256: String = "",
    val auto: AutoBackup = AutoBackup.OFF,
    val wifiOnly: Boolean = true,
    val keepLast: Int = 10,
    val lastBackupAt: Long = 0L,
    val lastBackupOk: Boolean = true,
    val lastBackupMessage: String = "",
) {
    val isConfigured: Boolean
        get() = when (target) {
            BackupTarget.NONE -> false
            BackupTarget.FOLDER -> folderUri.isNotBlank()
            BackupTarget.WEBDAV -> webDavUrl.isNotBlank()
        }
}
