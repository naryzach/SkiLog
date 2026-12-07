package com.naryzach.skilog.tracking

import com.naryzach.skilog.core.Activity
import com.naryzach.skilog.core.Segment
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.Track
import kotlin.math.abs
import kotlin.math.max

/**
 * Decides when a fast lap starts and ends from a stream of (time, speed) samples.
 *
 * Armed, it waits for you to move and then back-dates the start to when you actually pushed off (not when the speed finally
 * got big enough to notice). While you are on a lift it holds off until you get off.
 *
 * Speed alone cannot tell a push-off from a chair pulling away, so how a start happens depends on what has been seen:
 *  - no sign of a lift: the lap starts on speed at once, and is taken back ([Event.Aborted]) if you then climb
 *    [LIFT_RISE_M] instead of going down;
 *  - a lift since arming, or armed at the bottom of a run (where the next thing is usually a chair): movement only makes the
 *    start provisional, until you are [CONFIRM_DROP_M] below where you set off.
 * Either way the time counts from the push-off. [trigger] says which applies, so the person can be told.
 * Active, it ends when you have been stopped for a few seconds, and back-dates the end to when you actually stopped.
 * Either side can instead be done by hand ([startNow], [finishNow]).
 */
class LapDetector(autoStart: Boolean = true, autoEnd: Boolean = true) {
    enum class Phase { IDLE, ARMED, ACTIVE }

    sealed interface Event {
        data class Started(val time: Long) : Event
        data class Ended(val time: Long, val reason: String) : Event

        /** Armed for ages and nobody moved. */
        data object ArmTimedOut : Event

        /** The lap that had just started was a lift pulling away: nothing is timed, and it is armed again. */
        data object Aborted : Event
    }

    /** What an armed lap is waiting for. */
    enum class Trigger { SPEED, LIFT, DOWNHILL, CONFIRMING, MANUAL }

    var autoStart: Boolean = autoStart
        private set
    var autoEnd: Boolean = autoEnd
        private set

    val trigger: Trigger
        get() = when {
            waitingForLift -> Trigger.LIFT
            !autoStart -> Trigger.MANUAL
            pendingStart != 0L -> Trigger.CONFIRMING
            rodeLift -> Trigger.DOWNHILL
            else -> Trigger.SPEED
        }

    /** While [Trigger.CONFIRMING], how much further down it has to go. */
    var dropLeftM: Double = CONFIRM_DROP_M
        private set

    /** Changes the options of a lap already armed or running. */
    fun setAuto(start: Boolean, end: Boolean) {
        autoStart = start
        autoEnd = end
        if (!start) pendingStart = 0L
    }

    var phase: Phase = Phase.IDLE
        private set
    var startedAt: Long = 0L
        private set

    /** True while armed and holding off because the person is riding a lift. */
    var waitingForLift: Boolean = false
        private set

    private var armedAt = 0L
    private var liftWaitStartedAt = 0L
    private var liftRestSince = 0L
    private val recent = ArrayList<Pair<Long, Double>>()
    private var lastT = 0L
    private var lastV = 0.0
    private var travelled = 0.0
    private var slowSince = 0L

    /** Altitudes of the last few seconds, to smooth out sensor noise. */
    private val heights = ArrayList<Pair<Long, Double>>()

    /** Where an instant start set off from, until the ground has proved it was not a lift; NaN otherwise. */
    private var startHeight = Double.NaN

    /** A start that has been seen but not yet proved to be downhill; 0 when there is none. */
    private var pendingStart = 0L
    private var pendingHeight = Double.NaN
    private var pendingTravel = 0.0
    private var pendingT = 0L
    private var pendingStillSince = 0L

    /** A lift has been ridden since arming, or one is likely next, so only going downhill can start a lap. */
    private var rodeLift = false

    /**
     * Start waiting for movement. If [onLift] is true, holds off until the person gets off the lift. [atBottom] says they have
     * just skied down, so the next movement may well be a chair and a lap only starts going downhill.
     */
    fun arm(now: Long, onLift: Boolean = false, atBottom: Boolean = false) {
        phase = Phase.ARMED
        armedAt = now
        waitingForLift = onLift
        liftWaitStartedAt = if (onLift) now else 0L
        liftRestSince = 0L
        recent.clear()
        heights.clear()
        pendingStart = 0L
        startHeight = Double.NaN
        dropLeftM = CONFIRM_DROP_M
        rodeLift = onLift || atBottom
    }

    /** Begin timing right now. */
    fun startNow(now: Long) {
        pendingStart = 0L
        startHeight = Double.NaN
        phase = Phase.ACTIVE
        waitingForLift = false
        liftWaitStartedAt = 0L
        liftRestSince = 0L
        startedAt = now
        lastT = now
        lastV = 0.0
        travelled = 0.0
        slowSince = 0L
    }

    fun cancel() {
        pendingStart = 0L
        startHeight = Double.NaN
        phase = Phase.IDLE
        waitingForLift = false
        liftWaitStartedAt = 0L
        liftRestSince = 0L
        recent.clear()
    }

    fun finishNow(now: Long): Event.Ended? {
        if (phase != Phase.ACTIVE) return null
        phase = Phase.IDLE
        return Event.Ended(now, "you ended it")
    }

    /**
     * Feed every fix; returns an event when something happens. [speed] is in metres per second and [altitude] in metres
     * (NaN when the phone has none, in which case movement alone starts the lap).
     */
    fun onSample(t: Long, speed: Double, activity: Activity = Activity.MOVING, altitude: Double = Double.NaN): Event? = when (phase) {
        Phase.IDLE -> null
        Phase.ARMED -> {
            record(t, altitude)
            armed(t, speed, activity)
        }
        Phase.ACTIVE -> {
            if (!startHeight.isNaN()) record(t, altitude)
            takeBackIfClimbing(t) ?: active(t, speed)
        }
    }

    private fun record(t: Long, altitude: Double) {
        if (altitude.isNaN()) return
        heights += t to altitude
        while (heights.size > 1 && t - heights.first().first > HISTORY_MS) heights.removeAt(0)
    }

    /** An instant start still has to show it was not a chair pulling away: climbing says it was, dropping settles it. */
    private fun takeBackIfClimbing(t: Long): Event? {
        if (startHeight.isNaN()) return null
        val height = heightAt(t)
        if (height.isNaN()) return null
        if (height <= startHeight - CONFIRM_DROP_M) { startHeight = Double.NaN; return null }
        if (height < startHeight + LIFT_RISE_M) return null
        startHeight = Double.NaN
        phase = Phase.ARMED
        holdForLift(t)
        return Event.Aborted
    }

    /** The mean altitude over the few seconds up to [at]; NaN when there is none. */
    private fun heightAt(at: Long): Double {
        var sum = 0.0
        var n = 0
        for ((ti, h) in heights) if (ti <= at && at - ti <= HEIGHT_WINDOW_MS) { sum += h; n++ }
        return if (n == 0) Double.NaN else sum / n
    }

    /** Whether the last few seconds have actually gone up (true when there is no altitude to ask). */
    private fun climbing(t: Long): Boolean {
        val now = heightAt(t)
        val before = heightAt(t - CLIMB_LOOK_BACK_MS)
        return now.isNaN() || before.isNaN() || now - before >= CLIMB_RISE_M
    }

    private fun holdForLift(t: Long) {
        if (!waitingForLift) liftWaitStartedAt = t
        waitingForLift = true
        rodeLift = true
        pendingStart = 0L
        liftRestSince = 0L
        armedAt = t
        recent.clear()
    }

    private fun begin(start: Long, t: Long, v: Double, distance: Double): Event {
        startNow(start)
        lastT = t
        lastV = v
        travelled = distance
        recent.clear()
        return Event.Started(start)
    }

    /** A provisional start: begin once it has gone downhill, drop it if it climbs or stops. */
    private fun confirm(t: Long, v: Double): Event? {
        pendingTravel += v * (t - pendingT).coerceIn(0L, 5_000L) / 1000.0
        pendingT = t
        if (v < REST_SPEED) {
            if (pendingStillSince == 0L) pendingStillSince = t
            if (t - pendingStillSince >= LIFT_EXIT_REST_MS) { pendingStart = 0L; dropLeftM = CONFIRM_DROP_M; armedAt = t; recent.clear() }
            return null
        }
        pendingStillSince = 0L
        val height = heightAt(t)
        if (height.isNaN()) return null
        if (height >= pendingHeight + LIFT_RISE_M) { holdForLift(t); return null }
        dropLeftM = (height - (pendingHeight - CONFIRM_DROP_M)).coerceIn(0.0, CONFIRM_DROP_M)
        return if (height <= pendingHeight - CONFIRM_DROP_M) begin(pendingStart, t, v, pendingTravel) else null
    }

    private fun armed(t: Long, v: Double, activity: Activity): Event? {
        // the day's analysis still says "lift" for a while after one ends, so once off it only a real climb counts
        if (activity == Activity.LIFT && (waitingForLift || climbing(t))) {
            holdForLift(t)
            if (t - liftWaitStartedAt > MAX_LIFT_WAIT_MS) {
                phase = Phase.IDLE
                waitingForLift = false
                return Event.ArmTimedOut
            }
            return null
        }
        if (waitingForLift) {
            if (t - liftWaitStartedAt > MAX_LIFT_WAIT_MS) {
                phase = Phase.IDLE
                waitingForLift = false
                return Event.ArmTimedOut
            }
            when {
                // Unloaded and immediately started skiing downhill: ready right now.
                activity == Activity.SKIING -> {
                    waitingForLift = false
                    liftRestSince = 0L
                }
                // Stopped at the top of the lift (e.g. to strap in or gather): once still for a couple seconds, switch to normal armed mode.
                activity == Activity.RESTING && v < REST_SPEED -> {
                    if (liftRestSince == 0L) liftRestSince = t
                    armedAt = t
                    recent.clear()
                    if (t - liftRestSince >= LIFT_EXIT_REST_MS) {
                        waitingForLift = false
                        liftRestSince = 0L
                    }
                    return null
                }
                // Still gliding off the unload ramp or crossing a flat mid-lift span: keep waiting.
                else -> {
                    liftRestSince = 0L
                    armedAt = t
                    recent.clear()
                    return null
                }
            }
        }
        if (pendingStart != 0L) return confirm(t, v)
        recent += t to v
        while (recent.size > 1 && t - recent.first().first > HISTORY_MS) recent.removeAt(0)
        if (t - armedAt > ARM_TIMEOUT_MS) { phase = Phase.IDLE; return Event.ArmTimedOut }
        if (!autoStart) return null
        val n = recent.size
        val moving = v >= FAST_START_SPEED || (n >= 2 && v >= START_SPEED && recent[n - 2].second >= START_SPEED)
        if (!moving) return null

        // walk back to where the speed last crossed "standing still"
        var start = max(armedAt, recent.first().first)
        for (i in n - 1 downTo 0) {
            val (ti, vi) = recent[i]
            if (vi < REST_SPEED) {
                start = if (i + 1 < n) {
                    val (tj, vj) = recent[i + 1]
                    if (vj > vi) ti + ((REST_SPEED - vi) / (vj - vi) * (tj - ti)).toLong() else tj
                } else ti
                break
            }
        }
        start = max(start, armedAt)
        // distance already covered between the start and now (rough: half the speed over the time)
        val covered = v * max(0L, t - start) / 2000.0
        val height = heightAt(start).let { if (it.isNaN()) heightAt(t) else it }
        if (!rodeLift) {
            // no lift about: go on speed alone, and take it back if the ground turns out to be rising
            val event = begin(start, t, v, covered)
            startHeight = height
            return event
        }
        if (height.isNaN()) return begin(start, t, v, covered)
        pendingStart = start
        dropLeftM = CONFIRM_DROP_M
        pendingHeight = height
        pendingTravel = covered
        pendingT = t
        pendingStillSince = 0L
        return null
    }

    private fun active(t: Long, v: Double): Event? {
        val dt = (t - lastT).coerceIn(0L, 5_000L)
        travelled += v * dt / 1000.0
        val prevT = lastT
        val prevV = lastV
        lastT = t
        lastV = v
        if (t - startedAt >= MAX_LAP_MS) { phase = Phase.IDLE; return Event.Ended(t, "it ran too long") }
        if (!autoEnd) return null
        if (v < STOP_SPEED) {
            if (slowSince == 0L) {
                // when did it cross "stopped"? somewhere between the last fast sample and this one
                slowSince = if (prevV > v && prevV >= STOP_SPEED && prevT > 0) prevT + ((prevV - STOP_SPEED) / (prevV - v) * (t - prevT)).toLong() else t
            }
            if (t - slowSince >= STOP_FOR_MS && slowSince - startedAt >= MIN_LAP_MS && travelled >= MIN_DISTANCE_M) {
                phase = Phase.IDLE
                return Event.Ended(slowSince, "you stopped")
            }
        } else if (v >= RESUME_SPEED) {
            slowSince = 0L
        }
        return null
    }

    companion object {
        const val REST_SPEED = 0.8
        const val START_SPEED = 2.5
        const val FAST_START_SPEED = 5.0
        const val STOP_SPEED = 1.0
        const val RESUME_SPEED = 1.5
        const val STOP_FOR_MS = 3_000L
        const val MIN_LAP_MS = 5_000L
        const val MIN_DISTANCE_M = 50.0
        const val MAX_LAP_MS = 20 * 60_000L
        const val ARM_TIMEOUT_MS = 10 * 60_000L
        const val LIFT_EXIT_REST_MS = 2_000L
        const val MAX_LIFT_WAIT_MS = 30 * 60_000L
        const val CONFIRM_DROP_M = 5.0
        const val LIFT_RISE_M = 6.0
        private const val CLIMB_LOOK_BACK_MS = 8_000L
        private const val CLIMB_RISE_M = 6.0

        /** Within this height of where the last run ended counts as still being at the bottom of it. */
        private const val BOTTOM_WITHIN_M = 15.0

        /** True when the last thing done was a run and [altitude] is still about where it ended. */
        fun justSkiedDown(segments: List<Segment>, altitude: Double): Boolean {
            val last = segments.lastOrNull { it.type != SegmentType.REST } ?: return false
            return last.type == SegmentType.RUN && !altitude.isNaN() && abs(altitude - last.endAlt) <= BOTTOM_WITHIN_M
        }

        /**
         * Whether the track has really been going up lately, as it does on a lift: the same test used while armed, for the
         * moment of arming. A high bar, because altitude from GPS alone wanders by metres. True when there is too little to say.
         */
        fun isClimbing(track: Track, last: Int = track.size - 1): Boolean {
            if (last < 0) return true
            val now = track.t[last]
            fun mean(from: Long, to: Long): Double {
                var sum = 0.0
                var n = 0
                var i = last
                while (i >= 0 && track.t[i] >= from) {
                    if (track.t[i] <= to && !track.alt[i].isNaN()) { sum += track.alt[i]; n++ }
                    i--
                }
                return if (n == 0) Double.NaN else sum / n
            }
            val rise = mean(now - HEIGHT_WINDOW_MS, now) - mean(now - CLIMB_LOOK_BACK_MS - HEIGHT_WINDOW_MS, now - CLIMB_LOOK_BACK_MS)
            return rise.isNaN() || rise >= CLIMB_RISE_M
        }
        private const val HEIGHT_WINDOW_MS = 3_000L
        private const val HISTORY_MS = 12_000L
    }
}
