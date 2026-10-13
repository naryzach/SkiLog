package com.ryang.skilog.tracking

import android.location.Location
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.Looper
import android.os.SystemClock
import com.ryang.skilog.core.Activity
import com.ryang.skilog.core.Analysis
import com.ryang.skilog.core.Mountain
import com.ryang.skilog.core.MountainCatalog
import com.ryang.skilog.core.Segment
import com.ryang.skilog.core.SegmentType
import com.ryang.skilog.core.Segmenter
import com.ryang.skilog.core.SegmenterConfig
import com.ryang.skilog.core.SessionStats
import com.ryang.skilog.core.Track
import com.ryang.skilog.core.TrackBuilder
import com.ryang.skilog.data.db.LivePointEntity
import com.ryang.skilog.data.db.SessionEntity
import com.ryang.skilog.data.net.OverpassClient
import com.ryang.skilog.data.repo.MountainRepository
import com.ryang.skilog.data.repo.SessionRepository
import com.ryang.skilog.data.settings.AppSettings
import com.ryang.skilog.data.settings.Sport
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
import java.util.UUID

enum class TrackStatus { IDLE, WAITING_FOR_GPS, RECORDING, PAUSED, INTERRUPTED, FINISHING }

/** Everything the live screen and the notification show. */
data class LiveState(
    val status: TrackStatus = TrackStatus.IDLE,
    val sessionId: String? = null,
    val sport: Sport = Sport.SKI,
    val startTime: Long = 0L,
    val mountainName: String = "",
    val activity: Activity = Activity.RESTING,
    val stats: SessionStats = SessionStats(),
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
) {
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
        flushPending(force = true)
        publish(st.copy(status = TrackStatus.PAUSED, pausedAt = clock(), stopArmedUntil = 0L))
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
        addFix(l.time, l.latitude, l.longitude, alt, if (l.hasSpeed()) l.speed.toDouble() else Double.NaN, acc)
    }

    /** Test seam and the shared tail of [onLocation]. */
    internal fun addFix(time: Long, lat: Double, lon: Double, alt: Double, speed: Double, acc: Float) {
        val s = session ?: return
        val before = builder.size
        builder.add(time, lat, lon, alt, speed, acc)
        if (builder.size == before) return
        pending += LivePointEntity(sessionId = s.id, t = time, lat = lat, lon = lon, alt = alt, speed = speed, acc = acc)
        var st = _state.value
        if (st.status == TrackStatus.WAITING_FOR_GPS && (acc.isNaN() || acc <= 30f)) st = st.copy(status = TrackStatus.RECORDING)
        // the speed shown comes from the analysis (it can tell a believable GPS speed from a bogus one), so it is not set here
        st = st.copy(lastFixAt = clock(), fixCount = builder.size, accuracyM = acc)
        _state.value = st
        flushPending(force = false)
        trackMountain(lat, lon)
        val now = clock()
        if (builder.size < 20 || now - lastAnalysisAt >= ANALYSIS_EVERY_MS) {
            lastAnalysisAt = now
            analyzeNow(time)
        }
    }

    // ---- live analysis ------------------------------------------------------------------------------

    private fun analyzeNow(lastFixTime: Long) {
        val a = Segmenter.analyze(builder.build(), cfg)
        analysis = a
        val st = _state.value
        publish(
            st.copy(
                activity = a.activity, stats = a.stats, speedMps = a.currentSpeed,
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
        publish(_state.value.copy(mountainName = m.name))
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
        flushPending(force = true)
        var track = builder.build()
        if (trimAfter != null && trimAfter < track.endTime) track = track.trimmedTo(track.startTime, trimAfter)
        publish(st.copy(status = TrackStatus.FINISHING, stopArmedUntil = 0L))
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
        // nothing worth keeping: no runs, no lifts and only a few minutes (an accidental tap on Start)
        if (a.stats.runCount == 0 && a.stats.liftCount == 0 && track.endTime - track.startTime < 10 * 60_000L) { sessions.delete(s.id); return FinishResult.Discarded }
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
        handler.post {
            session = s
            builder = TrackBuilder.from(track)
            analysis = a
            publish(
                LiveState(
                    status = TrackStatus.INTERRUPTED, sessionId = s.id, sport = Sport.entries.firstOrNull { it.name == s.sport } ?: Sport.SKI,
                    startTime = s.startTime, mountainName = s.mountainName, activity = Activity.RESTING, stats = a.stats,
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

    fun shutdown() { thread.quitSafely() }

    companion object {
        private const val ANALYSIS_EVERY_MS = 2_000L
        private const val FLUSH_EVERY_MS = 10_000L
    }
}
