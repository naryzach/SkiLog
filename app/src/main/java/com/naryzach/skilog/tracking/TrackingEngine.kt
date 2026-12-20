package com.naryzach.skilog.tracking

import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import com.naryzach.skilog.core.Activity
import com.naryzach.skilog.core.Geo
import com.naryzach.skilog.core.Laps
import com.naryzach.skilog.core.Analysis
import com.naryzach.skilog.core.Mountain
import com.naryzach.skilog.core.MountainCatalog
import com.naryzach.skilog.core.Segment
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.Segmenter
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.core.SessionStats
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.core.TrackBuilder
import com.naryzach.skilog.data.db.LapEntity
import com.naryzach.skilog.data.db.LivePointEntity
import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.net.OverpassClient
import com.naryzach.skilog.data.repo.MountainRepository
import com.naryzach.skilog.data.repo.SessionRepository
import com.naryzach.skilog.data.settings.AppSettings
import com.naryzach.skilog.data.settings.Sport
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.ZoneId
import kotlin.math.max
import kotlin.math.sqrt
import java.util.UUID

enum class TrackStatus { IDLE, WAITING_FOR_GPS, RECORDING, PAUSED, INTERRUPTED, FINISHING }

enum class LapPhase { NONE, ARMED, ACTIVE }

/** The fast-lap part of the live state: waiting to go, timing, and the numbers so far. */
data class LapLive(
    val phase: LapPhase = LapPhase.NONE,
    val armedAt: Long = 0L,
    /** When the running lap began (epoch ms). */
    val startTime: Long = 0L,
    val speedMps: Double = 0.0,
    val topSpeedMps: Double = 0.0,
    val distanceM: Double = 0.0,
    /** Peak G so far in this lap, NaN when the motion sensor isn't being recorded. */
    val maxG: Double = Double.NaN,
    /** GPS fixes per second the phone is really delivering. */
    val fixHz: Double = 0.0,
    val satellites: Int = -1,
    /** The newest lap saved this day, so the screen can show how it went (0: none). */
    val lastLapId: Long = 0L,
    val lastLapAt: Long = 0L,
    val lapsThisDay: Int = 0,
    val message: String? = null,
    /** True while armed on a lift, waiting until the person gets off before starting the lap. */
    val waitingForLift: Boolean = false,
    /** What an armed lap is waiting for, and how far down it still has to go while confirming. */
    val trigger: LapDetector.Trigger = LapDetector.Trigger.SPEED,
    val dropLeftM: Double = LapDetector.CONFIRM_DROP_M,
)

/** Everything the live screen and the notification show. */
data class LiveState(
    val status: TrackStatus = TrackStatus.IDLE,
    val sessionId: String? = null,
    val sport: Sport = Sport.SKI,
    val startTime: Long = 0L,
    val mountainName: String = "",
    val mountainKey: String = "",
    val latitude: Double = Double.NaN,
    val longitude: Double = Double.NaN,
    val bearing: Float = Float.NaN,
    val activity: Activity = Activity.RESTING,
    val stats: SessionStats = SessionStats(),
    val segments: List<Segment> = emptyList(),
    val lastRun: Segment? = null,
    val speedMps: Double = 0.0,
    val altM: Double = Double.NaN,
    val accuracyM: Float = Float.NaN,
    val lastFixAt: Long = 0L,
    val fixCount: Int = 0,
    val pausedMs: Long = 0L,
    val pausedAt: Long = 0L,
    /** While set and in the future, a second tap on Stop really stops. */
    val stopArmedUntil: Long = 0L,
    val hasBarometer: Boolean = false,
    val message: String? = null,
    val lap: LapLive = LapLive(),
) {
    /** Fast-lap mode: the GPS and sensors run at full detail while this is true. */
    val isFastMode: Boolean get() = lap.phase != LapPhase.NONE

    val isActive: Boolean get() = status == TrackStatus.WAITING_FOR_GPS || status == TrackStatus.RECORDING || status == TrackStatus.PAUSED

    /** Time spent actually recording (the clock stops while paused). */
    fun elapsedMs(now: Long = System.currentTimeMillis()): Long {
        if (startTime == 0L) return 0L
        val end = if (status == TrackStatus.PAUSED && pausedAt > 0) pausedAt else now
        return (end - startTime - pausedMs).coerceAtLeast(0L)
    }
}

sealed interface EngineEvent {
    /** The engine thinks the day is over; [trimAfter] is the time the saved track should end at. */
    data class AutoStop(val reason: String, val trimAfter: Long) : EngineEvent
}

sealed interface FinishResult {
    data class Saved(val sessionId: String, val stats: SessionStats, val mountainName: String) : FinishResult
    data object Discarded : FinishResult
}

/**
 * Owns the day being recorded. Everything runs on one private thread, so GPS fixes, barometer readings and commands
 * never race. Points are written to the database as they arrive, so a crash or a killed app loses seconds, not the day.
 */
class TrackingEngine(
    private val sessions: SessionRepository,
    private val mountains: MountainRepository,
    private val overpass: OverpassClient,
    private val scope: CoroutineScope,
    private val settingsSource: suspend () -> AppSettings,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val thread = HandlerThread("skilog-tracking").apply { start() }
    private val handler = Handler(thread.looper)
    val looper: Looper get() = thread.looper

    private val _state = MutableStateFlow(LiveState())
    val state: StateFlow<LiveState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<EngineEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<EngineEvent> = _events.asSharedFlow()

    // ---- state owned by the engine thread ------------------------------------------------------------
    private var builder = TrackBuilder()
    private var session: SessionEntity? = null
    private var settings = AppSettings()
    private var cfg = SegmenterConfig()
    private var catalog: MountainCatalog? = null
    private val fuser = AltitudeFuser()
    private var analysis: Analysis = Analysis.EMPTY
    private var pending = ArrayList<LivePointEntity>()
    private var lastFlushAt = 0L
    private var lastAnalysisAt = 0L
    private var lastMountainTryAt = 0L
    private var fastSinceFix = 0L
    private var autoStopSent = false
    private var batteryAtStart = -1

    // fast laps
    private var detector = LapDetector()
    private var lapIndex = 0
    private val recentFixes = ArrayList<Triple<Long, Double, Double>>()
    private val fixTimes = ArrayList<Long>()
    @Volatile private var peakG = 0f
    @Volatile private var satellites = -1

    @Volatile private var pressure = Float.NaN
    @Volatile private var pressureAt = 0L

    /** Database work runs in order on one coroutine, so a point never reaches the DB before its session row. */
    private val dbQueue = Channel<suspend () -> Unit>(Channel.UNLIMITED)

    init {
        scope.launch(Dispatchers.IO) { for (job in dbQueue) runCatching { job() } }
    }

    private fun db(block: suspend () -> Unit) { dbQueue.trySend(block) }

    // ---- commands ------------------------------------------------------------------------------------

    fun begin(sport: Sport, appSettings: AppSettings, batteryPercent: Int, hasBarometer: Boolean) = handler.post {
        if (_state.value.isActive) return@post
        settings = appSettings
        cfg = SegmenterConfig.forSensitivity(appSettings.sensitivity)
        builder = TrackBuilder()
        analysis = Analysis.EMPTY
        pending = ArrayList()
        fuser.reset()
        autoStopSent = false
        fastSinceFix = 0L
        lastAnalysisAt = 0L
        lastMountainTryAt = 0L
        batteryAtStart = batteryPercent
        detector = LapDetector()
        lapIndex = 0
        recentFixes.clear(); fixTimes.clear()
        val now = clock()
        val s = SessionEntity(
            id = UUID.randomUUID().toString(), startTime = now, endTime = null, zoneId = ZoneId.systemDefault().id,
            sport = sport.name, batteryStart = batteryPercent,
        )
        session = s
        db { sessions.saveLive(s) }
        loadCatalog()
        publish(
            LiveState(
                status = TrackStatus.WAITING_FOR_GPS, sessionId = s.id, sport = sport, startTime = now, hasBarometer = hasBarometer,
                mountainName = s.mountainName, mountainKey = s.mountainKey,
            ),
        )
    }

    /** Pick up a day that was interrupted (the app was killed mid-recording) and carry on recording into it. */
    fun resumeInterrupted(appSettings: AppSettings, hasBarometer: Boolean) = handler.post {
        val st = _state.value
        val s = session
        if (st.status != TrackStatus.INTERRUPTED || s == null) return@post
        settings = appSettings
        cfg = SegmenterConfig.forSensitivity(appSettings.sensitivity)
        fuser.reset()
        autoStopSent = false
        // time between the interruption and now is not riding time
        val gap = (clock() - (st.lastFixAt.takeIf { it > 0 } ?: s.startTime)).coerceAtLeast(0)
        publish(st.copy(status = TrackStatus.WAITING_FOR_GPS, pausedMs = st.pausedMs + gap, hasBarometer = hasBarometer, message = null))
    }

    fun pause() = handler.post {
        val st = _state.value
        if (st.status != TrackStatus.RECORDING && st.status != TrackStatus.WAITING_FOR_GPS) return@post
        closeLap()
        flushPending(force = true)
        publish(_state.value.copy(status = TrackStatus.PAUSED, pausedAt = clock(), stopArmedUntil = 0L))
    }

    fun resume() = handler.post {
        val st = _state.value
        if (st.status != TrackStatus.PAUSED) return@post
        val now = clock()
        fastSinceFix = 0L
        publish(st.copy(status = TrackStatus.WAITING_FOR_GPS, pausedMs = st.pausedMs + (now - st.pausedAt).coerceAtLeast(0), pausedAt = 0L))
    }

    /** First tap on Stop arms it for a few seconds so a stray tap in a pocket can't end the day. */
    fun armStop(durationMs: Long = 8_000) = handler.post {
        publish(_state.value.copy(stopArmedUntil = clock() + durationMs))
    }

    fun disarmStop() = handler.post { publish(_state.value.copy(stopArmedUntil = 0L)) }

    /** A problem or hint for the live screen (location switched off, ...). Null clears it. */
    fun reportMessage(text: String?) { handler.post { if (_state.value.status != TrackStatus.IDLE) publish(_state.value.copy(message = text)) } }

    // ---- fast laps -------------------------------------------------------------------------------------

    /** The time to use for something the person just did: the later of the clock and the newest fix (GPS and system time can differ a little). */
    private fun nowForLap(): Long = max(clock(), builder.lastTime.takeIf { it != Long.MIN_VALUE } ?: 0L)

    /** Get ready for a fast lap: with auto-start, timing begins the moment you set off; otherwise it begins now. */
    fun armLap() = handler.post {
        val st = _state.value
        if (st.status != TrackStatus.RECORDING || st.lap.phase != LapPhase.NONE) return@post
        detector = LapDetector(settings.lapAutoStart, settings.lapAutoEnd)
        peakG = 0f
        recentFixes.clear()
        val now = nowForLap()
        val fresh = LapLive(lastLapId = st.lap.lastLapId, lastLapAt = st.lap.lastLapAt, lapsThisDay = lapIndex, satellites = satellites)
        // the analysis goes on saying "lift" for a while after one ends, so ask the altitude as well
        val onLift = st.activity == Activity.LIFT && LapDetector.isClimbing(builder.build())
        if (settings.lapAutoStart) {
            detector.arm(now, onLift = onLift, atBottom = LapDetector.justSkiedDown(st.segments, st.altM))
            publish(st.copy(lap = fresh.copy(phase = LapPhase.ARMED, armedAt = now, waitingForLift = onLift, trigger = detector.trigger)))
        } else {
            detector.startNow(now)
            publish(st.copy(lap = fresh.copy(phase = LapPhase.ACTIVE, startTime = now, waitingForLift = false)))
        }
    }

    /** The fast-lap settings can be changed in the middle of a day, including while a lap is armed. */
    fun setLapOptions(appSettings: AppSettings) = handler.post {
        settings = settings.copy(lapAutoStart = appSettings.lapAutoStart, lapAutoEnd = appSettings.lapAutoEnd, lapSensors = appSettings.lapSensors)
        detector.setAuto(appSettings.lapAutoStart, appSettings.lapAutoEnd)
        val st = _state.value
        if (st.lap.phase == LapPhase.ARMED) publish(st.copy(lap = st.lap.copy(trigger = detector.trigger)))
    }

    /** Start timing right now instead of waiting for movement. */
    fun startLapNow() = handler.post {
        val st = _state.value
        if (st.lap.phase != LapPhase.ARMED) return@post
        val now = nowForLap()
        detector.startNow(now)
        publish(st.copy(lap = st.lap.copy(phase = LapPhase.ACTIVE, startTime = now, waitingForLift = false)))
    }

    /** End the lap that is being timed (or cancel one that is only armed). */
    fun endLap() = handler.post { closeLap() }

    fun cancelLap() = handler.post {
        val st = _state.value
        if (st.lap.phase == LapPhase.NONE) return@post
        detector.cancel()
        publish(st.copy(lap = st.lap.copy(phase = LapPhase.NONE, waitingForLift = false)))
    }

    /** Ends a timed lap (saving it) or drops an armed one. Engine thread only. */
    private fun closeLap() {
        val st = _state.value
        when (st.lap.phase) {
            LapPhase.ACTIVE -> detector.finishNow(nowForLap())?.let { finishLap(it.time) }
            LapPhase.ARMED -> { detector.cancel(); publish(st.copy(lap = st.lap.copy(phase = LapPhase.NONE, waitingForLift = false))) }
            LapPhase.NONE -> {}
        }
    }

    private fun handleLapEvent(e: LapDetector.Event) {
        val st = _state.value
        when (e) {
            is LapDetector.Event.Started -> {
                // the start is confirmed a few seconds after the push-off, so count what has happened since
                val (distance, top, g) = sinceStart(e.time)
                publish(st.copy(lap = st.lap.copy(phase = LapPhase.ACTIVE, startTime = e.time, topSpeedMps = top, distanceM = distance, maxG = g, waitingForLift = false, message = null)))
            }
            LapDetector.Event.Aborted -> publish(
                st.copy(
                    lap = st.lap.copy(
                        phase = LapPhase.ARMED, startTime = 0L, topSpeedMps = 0.0, distanceM = 0.0, maxG = Double.NaN, waitingForLift = true,
                        trigger = LapDetector.Trigger.LIFT, message = "That was a lift, not a run. Still ready for your lap.",
                    ),
                ),
            )
            is LapDetector.Event.Ended -> finishLap(e.time)
            LapDetector.Event.ArmTimedOut -> publish(st.copy(lap = st.lap.copy(phase = LapPhase.NONE, waitingForLift = false, message = "Fast lap canceled: nobody set off.")))
        }
    }

    /** Distance, top speed and peak G from [start] up to (not including) the newest fix, which [lapTick] adds itself. */
    private fun sinceStart(start: Long): Triple<Double, Double, Double> {
        val track = builder.build()
        var distance = 0.0
        var top = 0.0
        var peak = Double.NaN
        for (i in 0 until track.size - 1) {
            if (track.t[i] < start) continue
            val speed = track.speed[i]
            if (!speed.isNaN()) top = max(top, speed.coerceAtMost(JUMP_MPS))
            val g = track.gForce?.get(i)?.toDouble() ?: Double.NaN
            if (!g.isNaN()) peak = if (peak.isNaN()) g else max(peak, g)
            if (i > 0 && track.t[i - 1] >= start) {
                val dt = (track.t[i] - track.t[i - 1]) / 1000.0
                val step = Geo.distance(track.lat[i - 1], track.lon[i - 1], track.lat[i], track.lon[i])
                if (dt in 0.0..5.0 && step <= JUMP_MPS * max(dt, 0.1)) distance += step
            }
        }
        return Triple(distance, top, peak)
    }

    /** Measures the lap from the points recorded so far and saves it with the day. */
    private fun finishLap(endTime: Long) {
        val s = session ?: return
        val st = _state.value
        val stats = Laps.measure(builder.build(), detector.startedAt, endTime, cfg)
        if (stats == null) {
            publish(st.copy(lap = st.lap.copy(phase = LapPhase.NONE, message = "That lap was too short to time.")))
            return
        }
        val entity = LapEntity.from(s.id, lapIndex++, stats)
        publish(st.copy(lap = st.lap.copy(phase = LapPhase.NONE, lapsThisDay = lapIndex, lastLapAt = clock(), message = null)))
        // the lap screen reads the day's points back from the database, so they must be there before the lap is
        flushPending(force = true)
        db {
            val id = sessions.addLap(entity)
            handler.post { publish(_state.value.copy(lap = _state.value.lap.copy(lastLapId = id))) }
        }
    }

    /** Called with every motion-sensor reading while a lap is armed or running (on the engine thread). */
    fun onAccel(x: Float, y: Float, z: Float) {
        val g = sqrt(x * x + y * y + z * z) / 9.80665f
        if (g > peakG) peakG = g
    }

    fun onSatellites(usedInFix: Int) { satellites = usedInFix }

    /** True once the GPS chip has reported a speed above walking pace: from then on its speed is trusted, zero included. */
    private var chipReportsSpeed = false

    /** Speed from the position change over the last two seconds: a stand-in when the GPS chip reports no (or a bogus) speed. */
    private fun displacementSpeed(t: Long, lat: Double, lon: Double): Double {
        // a position that leaps (the first fix after a gap, say) is not a speed: start measuring afresh from it
        recentFixes.lastOrNull()?.let { last ->
            val dt = max(0.1, (t - last.first) / 1000.0)
            if (Geo.distance(last.second, last.third, lat, lon) / dt > JUMP_MPS) recentFixes.clear()
        }
        recentFixes += Triple(t, lat, lon)
        while (recentFixes.size > 1 && t - recentFixes.first().first > 4_000) recentFixes.removeAt(0)
        val ref = recentFixes.lastOrNull { t - it.first >= 2_000 } ?: return 0.0
        return Geo.distance(ref.second, ref.third, lat, lon) / ((t - ref.first) / 1000.0)
    }

    private fun fixRate(t: Long): Double {
        fixTimes += t
        while (fixTimes.size > 12) fixTimes.removeAt(0)
        return if (fixTimes.size < 3) 0.0 else (fixTimes.size - 1) / ((fixTimes.last() - fixTimes.first()) / 1000.0).coerceAtLeast(0.1)
    }

    fun onPressure(hPa: Float) {
        pressure = hPa
        pressureAt = SystemClock.elapsedRealtime()
    }

    /** Called by the location listener on the engine thread (the service passes [looper]). */
    fun onLocation(l: Location) {
        val st = _state.value
        if (st.status != TrackStatus.RECORDING && st.status != TrackStatus.WAITING_FOR_GPS) return
        val acc = if (l.hasAccuracy()) l.accuracy else Float.NaN
        if (!acc.isNaN() && acc > 100f) return
        val gpsAlt = when {
            Build.VERSION.SDK_INT >= 34 && l.hasMslAltitude() -> l.mslAltitudeMeters
            l.hasAltitude() -> l.altitude
            else -> Double.NaN
        }
        val vAcc = if (l.hasVerticalAccuracy()) l.verticalAccuracyMeters else Float.NaN
        val fresh = SystemClock.elapsedRealtime() - pressureAt < 5_000
        val alt = fuser.fuse(l.time, if (fresh) pressure else Float.NaN, gpsAlt, vAcc)
        addFix(l.time, l.latitude, l.longitude, alt, if (l.hasSpeed()) l.speed.toDouble() else Double.NaN, acc, if (l.hasBearing()) l.bearing else Float.NaN)
    }

    /** Test seam and the shared tail of [onLocation]. */
    internal fun addFix(time: Long, lat: Double, lon: Double, alt: Double, speed: Double, acc: Float, bearing: Float = Float.NaN) {
        val s = session ?: return
        // in fast-lap mode every point also carries direction, G-force and satellites
        val lapMode = _state.value.lap.phase != LapPhase.NONE
        val detail = lapMode && settings.lapSensors
        val g = if (detail && peakG > 0f) peakG else Float.NaN
        if (detail) peakG = 0f
        val sats = if (detail) satellites else -1
        val brg = if (lapMode) bearing else Float.NaN
        val before = builder.size
        builder.add(time, lat, lon, alt, speed, acc, brg, g, sats)
        if (builder.size == before) return
        pending += LivePointEntity(
            sessionId = s.id, t = time, lat = lat, lon = lon,
            alt = alt.takeUnless { it.isNaN() }, speed = speed.takeUnless { it.isNaN() }, acc = acc.takeUnless { it.isNaN() },
            bearing = brg.takeUnless { it.isNaN() }, gForce = g.takeUnless { it.isNaN() }, sats = sats.takeIf { it >= 0 },
        )
        var st = _state.value
        if (st.status == TrackStatus.WAITING_FOR_GPS && (acc.isNaN() || acc <= 30f)) st = st.copy(status = TrackStatus.RECORDING)
        // the speed shown comes from the analysis (it can tell a believable GPS speed from a bogus one), so it is not set here
        st = st.copy(
            lastFixAt = clock(),
            fixCount = builder.size,
            accuracyM = acc,
            latitude = lat,
            longitude = lon,
            bearing = if (!bearing.isNaN()) bearing else st.bearing,
        )
        _state.value = st
        flushPending(force = false)
        trackMountain(lat, lon)

        val now = clock()
        if (builder.size < 20 || now - lastAnalysisAt >= ANALYSIS_EVERY_MS) {
            lastAnalysisAt = now
            analyzeNow(time)
        }
        val rate = fixRate(time)
        if (lapMode) lapTick(time, lat, lon, alt, speed, g, rate)
    }

    /** Feeds the lap detector and updates the live lap numbers. */
    private fun lapTick(t: Long, lat: Double, lon: Double, alt: Double, doppler: Double, g: Float, rate: Double) {
        // trust the GPS chip's speed when it gives one; fall back to movement over two seconds when it is missing or reads zero
        val fromPositions = displacementSpeed(t, lat, lon)
        // Once the chip has shown it reports a real speed, a zero from it means "stopped" (the two-second position baseline would
        // only make a stop look slower than it was). Until then a zero can mean the chip gives no speed at all.
        if (!doppler.isNaN() && doppler > 1.0) chipReportsSpeed = true
        val v = (if (!doppler.isNaN() && (doppler > 0.3 || chipReportsSpeed)) doppler else fromPositions).coerceIn(0.0, 80.0)
        detector.onSample(t, v, _state.value.activity, alt)?.let { handleLapEvent(it) }
        val st = _state.value
        val lap = st.lap
        if (lap.phase == LapPhase.NONE) return
        var top = lap.topSpeedMps
        var dist = lap.distanceM
        var peak = lap.maxG
        if (lap.phase == LapPhase.ACTIVE) {
            top = max(top, v.coerceAtMost(JUMP_MPS))
            // distance from the positions themselves (the speed figure is only as good as the chip's Doppler), ignoring leaps
            recentFixes.dropLast(1).lastOrNull()?.let { prev ->
                val dt = (t - prev.first) / 1000.0
                val step = Geo.distance(prev.second, prev.third, lat, lon)
                if (dt in 0.0..5.0 && step <= JUMP_MPS * max(dt, 0.1)) dist += step
            }
            if (!g.isNaN()) peak = if (peak.isNaN()) g.toDouble() else max(peak, g.toDouble())
        }
        _state.value = st.copy(lap = lap.copy(speedMps = v, topSpeedMps = top, distanceM = dist, maxG = peak, fixHz = rate, satellites = satellites, waitingForLift = detector.waitingForLift, trigger = detector.trigger, dropLeftM = detector.dropLeftM))
    }

    // ---- live analysis ------------------------------------------------------------------------------

    private fun analyzeNow(lastFixTime: Long) {
        val a = Segmenter.analyze(builder.build(), cfg)
        analysis = a
        val st = _state.value
        publish(
            st.copy(
                activity = a.activity, stats = a.stats, segments = a.segments, speedMps = a.currentSpeed,
                altM = if (a.hasAltitude) a.currentAlt else Double.NaN,
                lastRun = a.segments.lastOrNull { it.type == SegmentType.RUN },
            ),
        )
        checkAutoStop(a, lastFixTime)
    }

    private fun checkAutoStop(a: Analysis, lastFixTime: Long) {
        if (autoStopSent) return
        val st = _state.value
        if (st.status != TrackStatus.RECORDING) return
        val r = AutoStopPolicy.evaluate(
            enabled = settings.autoStop, idleMinutes = settings.autoStopMinutes, startTime = st.startTime, lastFixTime = lastFixTime,
            currentSpeed = a.currentSpeed, activity = a.activity,
            lastActiveEnd = a.segments.lastOrNull { it.type != SegmentType.REST }?.endTime, fastSince = fastSinceFix,
        )
        fastSinceFix = r.fastSince
        r.stop?.let { autoStopSent = true; _events.tryEmit(EngineEvent.AutoStop(it.reason, it.trimAfter)) }
    }

    // ---- mountain ----------------------------------------------------------------------------------

    private fun loadCatalog() {
        scope.launch(Dispatchers.IO) {
            val c = mountains.catalog()
            handler.post { catalog = c }
        }
    }

    /** While recording, names the mountain from the first fixes so the notification can say where you are. */
    private fun trackMountain(lat: Double, lon: Double) {
        val s = session ?: return
        if (s.mountainManual || s.mountainKey.isNotEmpty()) return
        val now = clock()
        if (now - lastMountainTryAt < 30_000) return
        val c = catalog ?: return
        lastMountainTryAt = now
        val m = c.nearest(lat, lon) ?: return
        val named = s.withMountain(m, manual = false)
        session = named
        db { sessions.saveLive(named) }
        publish(_state.value.copy(mountainName = m.name, mountainKey = m.key))
    }

    // ---- finishing ----------------------------------------------------------------------------------

    /**
     * Ends the day: trims the track if asked, analyses it for good, settles the mountain, and saves everything.
     * [onDone] is called on a background thread.
     */
    fun finish(trimAfter: Long? = null, batteryPercent: Int = -1, onDone: (FinishResult) -> Unit = {}) = handler.post {
        val st = _state.value
        val s = session
        if (s == null || st.status == TrackStatus.IDLE || st.status == TrackStatus.FINISHING) { onDone(FinishResult.Discarded); return@post }
        closeLap()
        flushPending(force = true)
        var track = builder.build()
        if (trimAfter != null && trimAfter < track.endTime) track = track.trimmedTo(track.startTime, trimAfter)
        publish(_state.value.copy(status = TrackStatus.FINISHING, stopArmedUntil = 0L))
        val cat = catalog
        scope.launch(Dispatchers.Default) {
            val result = try { save(s, track, cat, batteryPercent) } catch (e: Exception) { FinishResult.Discarded }
            handler.post { reset() }
            onDone(result)
        }
    }

    private suspend fun save(s: SessionEntity, track: Track, cat: MountainCatalog?, battery: Int): FinishResult {
        if (track.size < 20) { sessions.delete(s.id); return FinishResult.Discarded }
        val appSettings = settingsSource()
        val allowOnline = appSettings.onlineMountainLookup
        val a = Segmenter.analyze(track, SegmenterConfig.forSensitivity(appSettings.sensitivity))
        // nothing worth keeping: no runs, no lifts, no photos and only a few minutes (an accidental tap on Start)
        if (a.stats.runCount == 0 && a.stats.liftCount == 0 && track.endTime - track.startTime < 10 * 60_000L && sessions.photosOf(s.id).isEmpty()) {
            sessions.delete(s.id); return FinishResult.Discarded
        }
        var mountain: Mountain? = null
        var base = s
        if (!s.mountainManual) {
            mountain = (cat ?: mountains.catalog()).detect(track)
            if (mountain == null && allowOnline && a.stats.runCount > 0) {
                val i = track.size / 2
                mountain = overpass.lookup(track.lat[i], track.lon[i])?.also { mountains.remember(it) }
            }
            base = if (mountain != null) s.withMountain(mountain, manual = false) else s.copy(mountainKey = "", mountainName = "", mountainRegion = "", mountainLat = null, mountainLon = null)
        }
        val done = sessions.finish(base.copy(batteryEnd = battery), track, a)
        return FinishResult.Saved(done.id, a.stats, done.mountainName)
    }

    private fun reset() {
        session = null
        builder = TrackBuilder()
        analysis = Analysis.EMPTY
        pending = ArrayList()
        publish(LiveState())
    }

    // ---- recovery ------------------------------------------------------------------------------------

    /** Called once at app start: a day left unfinished (killed app, crash, flat battery) is offered back to the person. */
    suspend fun recoverInterrupted(): Boolean {
        val s = sessions.unfinished() ?: return false
        if (_state.value.isActive || _state.value.status == TrackStatus.FINISHING) return false
        val track = sessions.loadLiveTrack(s.id)
        if (track.size < 20) { sessions.delete(s.id); return false }
        val a = Segmenter.analyze(track, SegmenterConfig.forSensitivity(settingsSource().sensitivity))
        val lapsSoFar = sessions.lapCount(s.id)
        handler.post {
            lapIndex = lapsSoFar
            detector = LapDetector()
            session = s
            builder = TrackBuilder.from(track)
            analysis = a
            publish(
                LiveState(
                    status = TrackStatus.INTERRUPTED, sessionId = s.id, sport = Sport.entries.firstOrNull { it.name == s.sport } ?: Sport.SKI,
                    startTime = s.startTime, mountainName = s.mountainName, mountainKey = s.mountainKey, activity = Activity.RESTING, stats = a.stats,
                    segments = a.segments, lastRun = a.segments.lastOrNull { it.type == SegmentType.RUN },
                    lastFixAt = track.endTime, fixCount = track.size, message = "SkiLog was closed while recording.",
                ),
            )
            loadCatalog()
        }
        return true
    }

    // ---- plumbing ------------------------------------------------------------------------------------

    private fun flushPending(force: Boolean) {
        val now = clock()
        if (pending.isEmpty()) return
        if (!force && now - lastFlushAt < FLUSH_EVERY_MS && pending.size < 60) return
        val batch = pending
        pending = ArrayList()
        lastFlushAt = now
        val id = session?.id ?: return
        db { sessions.appendLive(id, batch) }
    }

    private fun publish(s: LiveState) { _state.value = s }

    /** Immutable snapshot of every GPS point recorded so far in the active day (including recent unflushed fixes). */
    suspend fun snapshotTrack(): Track {
        val deferred = CompletableDeferred<Track>()
        if (!handler.post { deferred.complete(builder.build()) }) return Track.EMPTY
        return deferred.await()
    }

    fun shutdown() { thread.quitSafely() }

    companion object {
        private const val ANALYSIS_EVERY_MS = 2_000L
        private const val FLUSH_EVERY_MS = 10_000L

        /** Nobody on skis moves this fast (216 km/h): a step implying more is a GPS leap, not movement. */
        private const val JUMP_MPS = 60.0
    }
}
