package com.naryzach.skilog.tracking

import com.naryzach.skilog.core.Activity

/** When SkiLog should end the day by itself, so forgetting to press Stop doesn't record the drive home and a flat battery. */
object AutoStopPolicy {
    /** Faster than any lift and than all but a racer's longest schuss: a car. */
    const val DRIVING_SPEED = 13.0
    const val DRIVING_FOR_MS = 150_000L
    private const val DRIVING_RESET_SPEED = DRIVING_SPEED * 0.7

    /** Where to cut the track, and why it was stopped. */
    data class Stop(val reason: String, val trimAfter: Long)

    /** [fastSince] is the time speed first went above [DRIVING_SPEED] in the current burst, or 0. */
    data class Result(val stop: Stop?, val fastSince: Long)

    /**
     * @param lastFixTime time of the newest fix
     * @param lastActiveEnd end of the latest run, lift or climb; null when there hasn't been one yet
     */
    fun evaluate(
        enabled: Boolean,
        idleMinutes: Int,
        startTime: Long,
        lastFixTime: Long,
        currentSpeed: Double,
        activity: Activity,
        lastActiveEnd: Long?,
        fastSince: Long,
    ): Result {
        var fast = fastSince
        if (currentSpeed >= DRIVING_SPEED) { if (fast == 0L) fast = lastFixTime }
        else if (currentSpeed < DRIVING_RESET_SPEED) fast = 0L
        if (!enabled) return Result(null, fast)

        if (fast != 0L && lastFixTime - fast >= DRIVING_FOR_MS) {
            return Result(Stop("it looks like you're driving", fast - 30_000), fast)
        }
        val lastActive = lastActiveEnd ?: startTime
        if (lastFixTime - lastActive >= idleMinutes * 60_000L && activity != Activity.SKIING && activity != Activity.LIFT) {
            return Result(Stop("you haven't skied for a while", lastActive + 5 * 60_000L), fast)
        }
        return Result(null, fast)
    }
}
