package com.naryzach.skilog.tracking

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssStatus
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.VibrationEffect
import android.os.Vibrator
import android.os.VibratorManager
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.naryzach.skilog.AppContainer
import com.naryzach.skilog.MainActivity
import com.naryzach.skilog.R
import com.naryzach.skilog.SkiLogApp
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.data.settings.AppSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.util.concurrent.Executor

/**
 * The foreground service that keeps recording with the screen off and the phone in a pocket. It owns the GPS and
 * barometer listeners and the persistent notification; the [TrackingEngine] owns the data.
 */
class TrackingService : Service() {
    private lateinit var container: AppContainer
    private lateinit var engine: TrackingEngine
    private var scope: CoroutineScope? = null
    private var watcher: Job? = null

    private var sensors: SensorManager? = null
    private var location: LocationManager? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var listening = false
    private var units: UnitSystem = UnitSystem.localeDefault()
    private var started = false

    // fast laps: faster GPS plus the motion sensor and satellite count while a lap is armed or being timed
    private var appSettings = AppSettings()
    private var baseIntervalSec = 1
    private var highRate = false
    private var lastLapPhase = LapPhase.NONE
    private var gnssCallback: GnssStatus.Callback? = null
    private var vibrator: Vibrator? = null

    private val accelListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) { if (event.values.size >= 3) engine.onAccel(event.values[0], event.values[1], event.values[2]) }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(l: Location) { engine.onLocation(l) }
        override fun onProviderDisabled(provider: String) { if (provider == LocationManager.GPS_PROVIDER) engine.reportMessage("Location is turned off. Turn it on to keep tracking.") }
        override fun onProviderEnabled(provider: String) { engine.reportMessage(null) }
        @Deprecated("Deprecated in Java") override fun onStatusChanged(provider: String?, status: Int, extras: Bundle?) {}
    }

    private val pressureListener = object : SensorEventListener {
        override fun onSensorChanged(event: SensorEvent) { if (event.values.isNotEmpty()) engine.onPressure(event.values[0]) }
        override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) {}
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        container = (application as SkiLogApp).container
        engine = container.tracking
        sensors = getSystemService(SensorManager::class.java)
        location = getSystemService(LocationManager::class.java)
        vibrator = if (Build.VERSION.SDK_INT >= 31) getSystemService(VibratorManager::class.java)?.defaultVibrator else @Suppress("DEPRECATION") getSystemService(Vibrator::class.java)
        TrackingNotification.ensureChannels(this)
        scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_START, ACTION_RESUME_INTERRUPTED -> begin(intent.action == ACTION_RESUME_INTERRUPTED)
            ACTION_PAUSE -> { engine.pause(); stopListening() }
            ACTION_RESUME -> { engine.resume(); startListening() }
            ACTION_STOP -> {
                // from the notification: the first tap arms, the second ends the day
                if (engine.state.value.stopArmedUntil > System.currentTimeMillis()) finishDay() else engine.armStop()
            }
            ACTION_STOP_NOW -> finishDay()
            ACTION_LAP_ARM -> engine.armLap()
            ACTION_LAP_START -> engine.startLapNow()
            ACTION_LAP_END -> engine.endLap()
            ACTION_LAP_CANCEL -> engine.cancelLap()
            ACTION_SAVE_INTERRUPTED -> { startForegroundNow(); finishDay() }
            else -> if (!started) stopSelf()
        }
        return START_NOT_STICKY
    }

    // ---- start / stop ------------------------------------------------------------------------------

    private fun begin(resumeInterrupted: Boolean) {
        if (started) return
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) != PackageManager.PERMISSION_GRANTED) {
            // can't track without it; the screen asks before starting, so this is a safety net
            startForegroundNow()
            stopForeground(STOP_FOREGROUND_REMOVE)
            stopSelf()
            return
        }
        started = true
        startForegroundNow()
        val hasBaro = sensors?.getDefaultSensor(Sensor.TYPE_PRESSURE) != null
        scope?.launch {
            val s = container.settings.current()
            units = s.units
            appSettings = s
            baseIntervalSec = s.gpsIntervalSec
            if (resumeInterrupted) engine.resumeInterrupted(s, hasBaro) else engine.begin(s.sport, s, batteryPercent(), hasBaro)
            startListening()
            watchState()
        }
    }

    private fun startForegroundNow() {
        val n = TrackingNotification.build(this, engine.state.value, units)
        try {
            if (Build.VERSION.SDK_INT >= 29) ServiceCompat.startForeground(this, TrackingNotification.ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
            else startForeground(TrackingNotification.ID, n)
        } catch (e: Exception) {
            // Android refuses a location service that isn't started from a visible app; nothing is recording yet, so just stop
            started = false
            stopSelf()
        }
    }

    /**
     * Ordinary tracking asks for a fix every [baseIntervalSec]; a fast lap asks for them as fast as the phone can give them.
     * Both callers catch the SecurityException that a revoked location permission throws.
     */
    @SuppressLint("MissingPermission")
    private fun requestLocation() {
        runCatching { location?.removeUpdates(locationListener) }
        val interval = if (highRate) FAST_INTERVAL_MS else baseIntervalSec * 1000L
        location?.requestLocationUpdates(LocationManager.GPS_PROVIDER, interval, 0f, locationListener, engine.looper)
    }

    private fun registerPressure() {
        sensors?.getDefaultSensor(Sensor.TYPE_PRESSURE)?.let {
            sensors?.registerListener(pressureListener, it, if (highRate) SensorManager.SENSOR_DELAY_GAME else SensorManager.SENSOR_DELAY_NORMAL, Handler(engine.looper))
        }
    }

    private fun startListening() {
        if (listening) return
        try {
            requestLocation()
            registerPressure()
            if (wakeLock == null) {
                wakeLock = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "SkiLog:tracking").apply { setReferenceCounted(false) }
            }
            wakeLock?.acquire(16 * 3_600_000L)
            listening = true
            if (highRate) registerFastSensors()
            if (location?.isProviderEnabled(LocationManager.GPS_PROVIDER) == false) engine.reportMessage("Location is turned off. Turn it on to keep tracking.")
        } catch (e: SecurityException) {
            engine.reportMessage("SkiLog needs location permission to track.")
        }
    }

    private fun stopListening() {
        if (!listening) return
        runCatching { location?.removeUpdates(locationListener) }
        runCatching { sensors?.unregisterListener(pressureListener) }
        unregisterFastSensors()
        runCatching { wakeLock?.takeIf { it.isHeld }?.release() }
        listening = false
    }

    // ---- fast laps -----------------------------------------------------------------------------------------

    /** Full-detail mode on or off: faster GPS and barometer, and (if allowed) the motion sensor and satellite count. */
    private fun setHighRate(on: Boolean) {
        if (on == highRate) return
        highRate = on
        if (!listening) return
        try {
            requestLocation()
            runCatching { sensors?.unregisterListener(pressureListener) }
            registerPressure()
            if (on) registerFastSensors() else unregisterFastSensors()
        } catch (e: SecurityException) {
            engine.reportMessage("SkiLog needs location permission to track.")
        }
    }

    private fun registerFastSensors() {
        if (!appSettings.lapSensors) return
        sensors?.getDefaultSensor(Sensor.TYPE_ACCELEROMETER)?.let {
            sensors?.registerListener(accelListener, it, 20_000, Handler(engine.looper)) // 50 readings a second
        }
        if (gnssCallback == null) {
            val cb = object : GnssStatus.Callback() {
                override fun onSatelliteStatusChanged(status: GnssStatus) {
                    var used = 0
                    for (i in 0 until status.satelliteCount) if (status.usedInFix(i)) used++
                    engine.onSatellites(used)
                }
            }
            try {
                val handler = Handler(engine.looper)
                if (Build.VERSION.SDK_INT >= 30) location?.registerGnssStatusCallback(Executor { handler.post(it) }, cb)
                else @Suppress("DEPRECATION") location?.registerGnssStatusCallback(cb, handler)
                gnssCallback = cb
            } catch (_: SecurityException) { }
        }
    }

    private fun unregisterFastSensors() {
        runCatching { sensors?.unregisterListener(accelListener) }
        gnssCallback?.let { cb -> runCatching { location?.unregisterGnssStatusCallback(cb) } }
        gnssCallback = null
    }

    /** A buzz you can feel through a pocket: on, off, on ... in milliseconds. */
    private fun buzz(vararg pattern: Long) {
        if (!appSettings.lapVibrate) return
        val v = vibrator ?: return
        val timings = longArrayOf(0, *pattern)
        runCatching { v.vibrate(VibrationEffect.createWaveform(timings, -1)) }
    }

    private fun onLapPhase(phase: LapPhase) {
        val before = lastLapPhase
        lastLapPhase = phase
        setHighRate(phase != LapPhase.NONE)
        if (phase != before) {
            when {
                // a start taken back: three short taps, unlike anything else
                before == LapPhase.ACTIVE && phase == LapPhase.ARMED -> buzz(60, 60, 60, 60, 60)
                phase == LapPhase.ARMED -> buzz(80)
                phase == LapPhase.ACTIVE && before != LapPhase.ACTIVE -> buzz(350)
                before == LapPhase.ACTIVE && phase == LapPhase.NONE -> buzz(120, 100, 120)
                before == LapPhase.ARMED && phase == LapPhase.NONE -> buzz(60)
            }
        }
        val st = engine.state.value
        if (st.status != TrackStatus.IDLE && st.status != TrackStatus.FINISHING) {
            getSystemService(NotificationManager::class.java).notify(TrackingNotification.ID, TrackingNotification.build(this, st, units))
        }
    }

    private fun finishDay() {
        scope?.launch {
            watcher?.cancel()
            stopListening()
            engine.finish(batteryPercent = batteryPercent()) { result ->
                scope?.launch { onFinished(result, null) }
            }
        }
    }

    private suspend fun onFinished(result: FinishResult, reason: String?) {
        if (result is FinishResult.Saved) {
            getSystemService(NotificationManager::class.java).notify(TrackingNotification.ID_SAVED, TrackingNotification.buildSaved(this, result, units, reason))
            container.backups.onDayFinished()
        }
        stopForeground(STOP_FOREGROUND_REMOVE)
        started = false
        stopSelf()
    }

    // ---- notification upkeep ---------------------------------------------------------------------------

    private fun watchState() {
        watcher?.cancel()
        watcher = scope?.launch {
            launch {
                engine.events.collect { e ->
                    if (e is EngineEvent.AutoStop) {
                        stopListening()
                        engine.finish(trimAfter = e.trimAfter, batteryPercent = batteryPercent()) { r -> scope?.launch { onFinished(r, e.reason) } }
                    }
                }
            }
            // fast-lap switches flipped in the middle of a day take effect at once
            launch {
                container.settings.settings.collect { s ->
                    appSettings = s
                    units = s.units
                    engine.setLapOptions(s)
                }
            }
            // laps change in a blink and need an instant buzz and notification, so they don't wait behind the throttle below
            launch { engine.state.map { it.lap.phase to it.lap.waitingForLift }.distinctUntilChanged().collect { (phase, _) -> onLapPhase(phase) } }
            var armedJob: Job? = null
            engine.state.collect { st ->
                if (st.status == TrackStatus.IDLE || st.status == TrackStatus.FINISHING) return@collect
                val nm = getSystemService(NotificationManager::class.java)
                nm.notify(TrackingNotification.ID, TrackingNotification.build(this@TrackingService, st, units))
                if (st.stopArmedUntil > System.currentTimeMillis() && armedJob?.isActive != true) {
                    armedJob = launch {
                        delay((st.stopArmedUntil - System.currentTimeMillis()).coerceAtLeast(0))
                        engine.disarmStop()
                    }
                }
                delay(1_500) // a notification that changes more often than this only costs battery
            }
        }
    }

    private fun batteryPercent(): Int =
        getSystemService(BatteryManager::class.java)?.getIntProperty(BatteryManager.BATTERY_PROPERTY_CAPACITY) ?: -1

    override fun onDestroy() {
        stopListening()
        watcher?.cancel()
        scope?.cancel()
        scope = null
        started = false
        super.onDestroy()
    }

    companion object {
        const val ACTION_START = "com.naryzach.skilog.action.START"
        const val ACTION_PAUSE = "com.naryzach.skilog.action.PAUSE"
        const val ACTION_RESUME = "com.naryzach.skilog.action.RESUME"
        const val ACTION_STOP = "com.naryzach.skilog.action.STOP"
        const val ACTION_STOP_NOW = "com.naryzach.skilog.action.STOP_NOW"
        const val ACTION_RESUME_INTERRUPTED = "com.naryzach.skilog.action.RESUME_INTERRUPTED"
        const val ACTION_SAVE_INTERRUPTED = "com.naryzach.skilog.action.SAVE_INTERRUPTED"
        const val ACTION_LAP_ARM = "com.naryzach.skilog.action.LAP_ARM"
        const val ACTION_LAP_START = "com.naryzach.skilog.action.LAP_START"
        const val ACTION_LAP_END = "com.naryzach.skilog.action.LAP_END"
        const val ACTION_LAP_CANCEL = "com.naryzach.skilog.action.LAP_CANCEL"

        /** The fastest GPS rate asked for during a fast lap (a phone that can't do 10 a second just gives what it can). */
        private const val FAST_INTERVAL_MS = 100L
    }
}

/** What the screens call. Starting is a foreground-service start, so it must come from something the person tapped. */
object TrackingController {
    fun start(context: Context) = launch(context, TrackingService.ACTION_START, foreground = true)
    fun resumeInterrupted(context: Context) = launch(context, TrackingService.ACTION_RESUME_INTERRUPTED, foreground = true)
    fun saveInterrupted(context: Context) = launch(context, TrackingService.ACTION_SAVE_INTERRUPTED, foreground = true)
    fun pause(context: Context) = launch(context, TrackingService.ACTION_PAUSE)
    fun resume(context: Context) = launch(context, TrackingService.ACTION_RESUME)
    fun stop(context: Context) = launch(context, TrackingService.ACTION_STOP_NOW)
    fun armLap(context: Context) = launch(context, TrackingService.ACTION_LAP_ARM)
    fun startLapNow(context: Context) = launch(context, TrackingService.ACTION_LAP_START)
    fun endLap(context: Context) = launch(context, TrackingService.ACTION_LAP_END)
    fun cancelLap(context: Context) = launch(context, TrackingService.ACTION_LAP_CANCEL)

    private fun launch(context: Context, action: String, foreground: Boolean = false) {
        val intent = Intent(context, TrackingService::class.java).setAction(action)
        try {
            if (foreground) ContextCompat.startForegroundService(context, intent) else context.startService(intent)
        } catch (_: Exception) {
            // not allowed from the background; the person is looking at the app whenever they can tap these
        }
    }
}

object TrackingNotification {
    const val CHANNEL = "tracking"
    const val CHANNEL_SAVED = "saved"
    const val ID = 5101
    const val ID_SAVED = 5102

    fun ensureChannels(context: Context) {
        val nm = context.getSystemService(NotificationManager::class.java)
        if (nm.getNotificationChannel(CHANNEL) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, "Tracking a ski day", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "Stays up while SkiLog records your day: runs, distance, vertical and speed"
                    setShowBadge(false)
                },
            )
        }
        if (nm.getNotificationChannel(CHANNEL_SAVED) == null) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL_SAVED, "Day saved", NotificationManager.IMPORTANCE_LOW).apply {
                    description = "A short summary when a ski day is saved"
                },
            )
        }
    }

    private fun openApp(context: Context, sessionId: String?): PendingIntent {
        val open = Intent(context, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            sessionId?.let { putExtra(MainActivity.EXTRA_OPEN_SESSION, it) }
        }
        return PendingIntent.getActivity(context, if (sessionId == null) 0 else 1, open, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
    }

    private fun action(context: Context, action: String, code: Int): PendingIntent =
        PendingIntent.getService(context, code, Intent(context, TrackingService::class.java).setAction(action), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)

    fun build(context: Context, s: LiveState, units: UnitSystem): Notification {
        val c = NotificationText.compose(s, units)
        val b = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(c.title)
            .setContentText(c.text)
            .setSubText(c.subText.ifBlank { null })
            .setStyle(NotificationCompat.BigTextStyle().bigText(c.bigText))
            .setContentIntent(openApp(context, null))
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setSilent(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
            .setForegroundServiceBehavior(NotificationCompat.FOREGROUND_SERVICE_IMMEDIATE)
            .setColor(0xFF1B6FD1.toInt())
        val stopLabel = if (s.stopArmedUntil > System.currentTimeMillis()) "Tap again to stop" else "Stop"
        when (s.status) {
            TrackStatus.RECORDING, TrackStatus.WAITING_FOR_GPS -> {
                when (s.lap.phase) {
                    LapPhase.ACTIVE -> {
                        // the clock on the notification is the lap's own while it is being timed
                        b.setShowWhen(true).setUsesChronometer(true).setWhen(s.lap.startTime)
                        b.addAction(0, "End lap", action(context, TrackingService.ACTION_LAP_END, 6))
                    }
                    LapPhase.ARMED -> {
                        b.setShowWhen(true).setUsesChronometer(true).setWhen(s.startTime + s.pausedMs)
                        b.addAction(0, "Start now", action(context, TrackingService.ACTION_LAP_START, 5))
                        b.addAction(0, "Cancel", action(context, TrackingService.ACTION_LAP_CANCEL, 7))
                    }
                    LapPhase.NONE -> {
                        b.setShowWhen(true).setUsesChronometer(true).setWhen(s.startTime + s.pausedMs)
                        if (s.status == TrackStatus.RECORDING) b.addAction(0, "Fast lap", action(context, TrackingService.ACTION_LAP_ARM, 4))
                        b.addAction(0, "Pause", action(context, TrackingService.ACTION_PAUSE, 1))
                    }
                }
                b.addAction(0, stopLabel, action(context, TrackingService.ACTION_STOP, 2))
            }
            TrackStatus.PAUSED -> {
                b.setShowWhen(false).setUsesChronometer(false)
                b.addAction(0, "Resume", action(context, TrackingService.ACTION_RESUME, 3))
                b.addAction(0, stopLabel, action(context, TrackingService.ACTION_STOP, 2))
            }
            else -> b.setShowWhen(false)
        }
        // Android 16 can show an ongoing notification like this one as a live chip in the status bar. These are the
        // framework's own extras, so older versions just ignore them.
        b.addExtras(Bundle().apply {
            putBoolean("android.requestPromotedOngoing", true)
            putString("android.shortCriticalText", c.chip)
        })
        return b.build()
    }

    fun buildSaved(context: Context, r: FinishResult.Saved, units: UnitSystem, reason: String?): Notification {
        val st = r.stats
        val text = buildString {
            append("${com.naryzach.skilog.core.Units.distance(st.distanceM, units)} · ${com.naryzach.skilog.core.Units.height(st.verticalM, units)} vertical · top ${com.naryzach.skilog.core.Units.speed(st.topSpeed, units)}")
            if (reason != null) append("\nSkiLog stopped on its own because $reason.")
        }
        return NotificationCompat.Builder(context, CHANNEL_SAVED)
            .setSmallIcon(R.drawable.ic_stat_ski)
            .setContentTitle(NotificationText.savedTitle(st.runCount, r.mountainName))
            .setContentText(text.lines().first())
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(openApp(context, r.sessionId))
            .setAutoCancel(true)
            .setSilent(true)
            .build()
    }
}
