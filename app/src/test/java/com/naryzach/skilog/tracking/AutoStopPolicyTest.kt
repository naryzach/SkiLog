package com.naryzach.skilog.tracking

import com.naryzach.skilog.core.Activity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoStopPolicyTest {
    private val start = 1_000_000L
    private fun eval(
        now: Long, speed: Double = 2.0, activity: Activity = Activity.RESTING, lastActive: Long? = null,
        fastSince: Long = 0, enabled: Boolean = true, minutes: Int = 120,
    ) = AutoStopPolicy.evaluate(enabled, minutes, start, now, speed, activity, lastActive, fastSince)

    @Test fun nothingHappensDuringANormalDay() {
        assertNull(eval(start + 3_600_000, speed = 10.0, activity = Activity.SKIING, lastActive = start + 3_590_000).stop)
        assertNull(eval(start + 600_000).stop) // ten minutes in the queue
    }

    @Test fun drivingIsNoticedAfterTwoAndAHalfMinutes() {
        var fast = 0L
        var stop: AutoStopPolicy.Stop? = null
        var t = start + 4_000_000
        val burstStart = t
        while (stop == null && t < burstStart + 400_000) {
            val r = eval(t, speed = 17.0, activity = Activity.MOVING, lastActive = start + 3_000_000, fastSince = fast)
            fast = r.fastSince; stop = r.stop; t += 1000
        }
        assertNotNull(stop)
        assertTrue("took ${(t - burstStart) / 1000}s", t - burstStart in 150_000..152_000)
        assertEquals(burstStart - 30_000, stop!!.trimAfter) // the first 30 s before the speed-up are cut off too
        assertTrue(stop.reason.contains("driving"))
    }

    @Test fun aFastRunDoesNotCountAsDrivingBecauseItDoesNotLastAndSpeedFallsBack() {
        var fast = 0L
        for (s in 0 until 40) { fast = eval(start + 1_000_000 + s * 1000L, speed = 15.0, activity = Activity.SKIING, fastSince = fast, lastActive = start + 999_000).fastSince }
        assertTrue(fast != 0L)
        val after = eval(start + 1_041_000, speed = 6.0, activity = Activity.SKIING, fastSince = fast, lastActive = start + 1_040_000)
        assertEquals(0L, after.fastSince)
        assertNull(after.stop)
    }

    @Test fun idleForTooLongStopsAndKeepsFiveMinutesAfterTheLastLift() {
        val lastActive = start + 1_000_000
        val r = eval(lastActive + 121 * 60_000L, lastActive = lastActive)
        assertNotNull(r.stop)
        assertEquals(lastActive + 5 * 60_000L, r.stop!!.trimAfter)
        assertTrue(r.stop.reason.contains("skied"))
    }

    @Test fun idleCountsFromTheStartWhenThereHasBeenNoRunYet() {
        assertNull(eval(start + 119 * 60_000L).stop)
        assertNotNull(eval(start + 121 * 60_000L).stop)
    }

    @Test fun stillMovingOnALiftIsNeverIdle() {
        assertNull(eval(start + 5 * 3_600_000L, speed = 3.0, activity = Activity.LIFT, lastActive = start).stop)
    }

    @Test fun theIdleTimeIsConfigurable() {
        assertNull(eval(start + 40 * 60_000L, minutes = 60).stop)
        assertNotNull(eval(start + 61 * 60_000L, minutes = 60).stop)
    }

    @Test fun disabledNeverStops() {
        var fast = 0L
        for (s in 0 until 400) fast = eval(start + 4_000_000 + s * 1000L, speed = 20.0, enabled = false, fastSince = fast).also { assertNull(it.stop) }.fastSince
        assertNull(eval(start + 20 * 3_600_000L, enabled = false).stop)
    }
}
