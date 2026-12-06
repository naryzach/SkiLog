package com.naryzach.skilog.tracking

import com.naryzach.skilog.core.Activity
import kotlin.math.max

/**
 * Decides when a fast lap starts and ends from a stream of (time, speed) samples.
 *
 * Armed, it waits for you to move and then back-dates the start to when you actually pushed off (not when the speed finally
 * got big enough to notice). If armed while on a lift (or you get on one before starting), it holds off until you get off
 * the lift — either coming to a stop at the top or heading downhill — so the chairlift ride is never timed as a lap.
 * Active, it ends when you have been stopped for a few seconds, and back-dates the end to when you actually stopped.
 * Either side can instead be done by hand ([startNow], [finishNow]).
 */
class LapDetector(private val autoStart: Boolean = true, private val autoEnd: Boolean = true) {
    enum class Phase { IDLE, ARMED, ACTIVE }

    sealed interface Event {
        data class Started(val time: Long) : Event
        data class Ended(val time: Long, val reason: String) : Event

        /** Armed for ages and nobody moved. */
        data object ArmTimedOut : Event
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

    /** Start waiting for movement. If [onLift] is true, holds off until the person gets off the lift. */
    fun arm(now: Long, onLift: Boolean = false) {
        phase = Phase.ARMED
        armedAt = now
        waitingForLift = onLift
        liftWaitStartedAt = if (onLift) now else 0L
        liftRestSince = 0L
        recent.clear()
    }

    /** Begin timing right now. */
    fun startNow(now: Long) {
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

    /** Feed every fix; returns an event when something happens. [speed] is in metres per second. */
    fun onSample(t: Long, speed: Double, activity: Activity = Activity.MOVING): Event? = when (phase) {
        Phase.IDLE -> null
        Phase.ARMED -> armed(t, speed, activity)
        Phase.ACTIVE -> active(t, speed)
    }

    private fun armed(t: Long, v: Double, activity: Activity): Event? {
        if (activity == Activity.LIFT) {
            if (!waitingForLift) liftWaitStartedAt = t
            waitingForLift = true
            liftRestSince = 0L
            armedAt = t
            recent.clear()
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
        startNow(start)
        lastT = t
        lastV = v
        // distance already covered between the start and now (rough: half the speed over the time)
        travelled = v * max(0L, t - start) / 2000.0
        recent.clear()
        return Event.Started(start)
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
        private const val HISTORY_MS = 12_000L
    }
}
