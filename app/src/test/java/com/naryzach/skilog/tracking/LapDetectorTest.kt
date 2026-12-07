package com.naryzach.skilog.tracking

import com.naryzach.skilog.core.Activity
import com.naryzach.skilog.tracking.LapDetector.Event
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class LapDetectorTest {
    private val t0 = 10_000_000L

    /** Feeds one sample a second from the speed list; returns every event with the time it came. */
    private fun feed(d: LapDetector, speeds: List<Double>, from: Long = t0): List<Pair<Long, Event>> {
        val out = ArrayList<Pair<Long, Event>>()
        speeds.forEachIndexed { i, v ->
            val t = from + i * 1000L
            d.onSample(t, v)?.let { out += t to it }
        }
        return out
    }

    private val standing = List(8) { 0.1 }

    @Test fun startsWhenYouPushOffAndBackDatesTheStart() {
        val d = LapDetector()
        d.arm(t0 - 5_000)
        // standing for 8 s, then 1.6, 4.0, 7.0 ... (seconds 8, 9, 10)
        val events = feed(d, standing + listOf(1.6, 4.0, 7.0, 9.0))
        val started = events.map { it.second }.filterIsInstance<Event.Started>().single()
        // speed crossed 0.8 between the standing sample at 7 s and the 1.6 m/s one at 8 s
        assertTrue("start ${started.time - t0}", started.time in t0 + 7_000..t0 + 8_000)
        assertEquals(LapDetector.Phase.ACTIVE, d.phase)
        // it noticed a second or two after the push, not at the push
        assertTrue(events.single().first > started.time)
    }

    @Test fun neverStartsBeforeItWasArmed() {
        val d = LapDetector()
        d.arm(t0 + 2_000)
        val started = feed(d, List(5) { 6.0 }).map { it.second }.filterIsInstance<Event.Started>().single()
        assertEquals(t0 + 2_000, started.time)
    }

    @Test fun walkingAboutAtTheGateDoesNotStartIt() {
        val d = LapDetector()
        d.arm(t0)
        assertTrue(feed(d, List(60) { if (it % 2 == 0) 1.4 else 0.4 }).isEmpty())
        assertEquals(LapDetector.Phase.ARMED, d.phase)
    }

    @Test fun aSingleSpikeDoesNotStartIt() {
        val d = LapDetector()
        d.arm(t0)
        assertTrue(feed(d, standing + listOf(3.0) + standing).isEmpty())
    }

    @Test fun endsWhenYouStopAndBackDatesTheFinish() {
        val d = LapDetector()
        d.arm(t0)
        // push off, ski 20 s at 10 m/s, brake to a stop, stand still
        val speeds = standing + List(20) { 10.0 } + listOf(5.0, 0.4, 0.1, 0.0, 0.0, 0.0, 0.0, 0.0)
        val events = feed(d, speeds)
        val ended = events.map { it.second }.filterIsInstance<Event.Ended>().single()
        // speed fell through 1.0 between the 5.0 sample (at 28 s) and the 0.4 one (at 29 s)
        assertTrue("end ${ended.time - t0}", ended.time in t0 + 28_000..t0 + 29_000)
        assertEquals("you stopped", ended.reason)
        assertEquals(LapDetector.Phase.IDLE, d.phase)
    }

    @Test fun aPauseShorterThanThreeSecondsKeepsGoing() {
        val d = LapDetector()
        d.arm(t0)
        val speeds = standing + List(15) { 9.0 } + listOf(0.5, 0.5) + List(15) { 9.0 }
        assertTrue(feed(d, speeds).none { it.second is Event.Ended })
        assertEquals(LapDetector.Phase.ACTIVE, d.phase)
    }

    @Test fun stoppingRightAtTheGateDoesNotEndATimedLapBeforeItIsReal() {
        val d = LapDetector()
        d.startNow(t0)
        // a few steps then still: under the minimum distance, so it carries on timing
        val events = feed(d, listOf(2.0, 3.0, 2.0, 0.2, 0.1, 0.1, 0.1, 0.1, 0.1))
        assertTrue(events.none { it.second is Event.Ended })
    }

    @Test fun byHandEitherEndWorks() {
        val d = LapDetector(autoStart = false, autoEnd = false)
        d.arm(t0)
        assertTrue(feed(d, List(30) { 12.0 }).isEmpty()) // never starts by itself
        d.startNow(t0 + 40_000)
        assertTrue(feed(d, List(30) { 0.0 }, from = t0 + 40_000).isEmpty()) // never ends by itself
        val ended = d.finishNow(t0 + 80_000)
        assertNotNull(ended)
        assertEquals(t0 + 80_000, ended!!.time)
        assertNull(d.finishNow(t0 + 81_000))
    }

    @Test fun anArmedLapThatNeverHappensTimesOut() {
        val d = LapDetector()
        d.arm(t0)
        val e = d.onSample(t0 + LapDetector.ARM_TIMEOUT_MS + 1_000, 0.0)
        assertTrue(e is Event.ArmTimedOut)
        assertEquals(LapDetector.Phase.IDLE, d.phase)
    }

    @Test fun aLapThatNeverStopsIsCutOff() {
        val d = LapDetector()
        d.startNow(t0)
        val e = d.onSample(t0 + LapDetector.MAX_LAP_MS, 8.0)
        assertTrue(e is Event.Ended)
    }

    @Test fun cancelStopsEverything() {
        val d = LapDetector()
        d.arm(t0)
        d.cancel()
        assertEquals(LapDetector.Phase.IDLE, d.phase)
        assertTrue(feed(d, List(10) { 9.0 }).isEmpty())
    }

    @Test fun armedOnLiftWaitsUntilYouStopAndPushOff() {
        val d = LapDetector()
        d.arm(t0, onLift = true)
        assertTrue(d.waitingForLift)

        // 12-minute chairlift ride at 5 m/s (longer than normal ARM_TIMEOUT_MS): must neither start nor time out
        var t = t0
        for (sec in 1..720) {
            t = t0 + sec * 1000L
            assertNull("triggered at ${sec}s on lift", d.onSample(t, 5.0, Activity.LIFT))
        }
        assertEquals(LapDetector.Phase.ARMED, d.phase)
        assertTrue(d.waitingForLift)

        // Glide off the unload ramp (moving, not yet stopped or skiing downhill): still waiting
        for (sec in 1..4) {
            t += 1000L
            assertNull(d.onSample(t, 3.0, Activity.MOVING))
        }
        assertTrue(d.waitingForLift)

        // Stop at the top to strap in: after LIFT_EXIT_REST_MS waitingForLift clears
        for (sec in 1..5) {
            t += 1000L
            assertNull(d.onSample(t, 0.1, Activity.RESTING))
        }
        assertFalse(d.waitingForLift)
        assertEquals(LapDetector.Phase.ARMED, d.phase)

        // Push off for the run: starts and back-dates to the push-off, not the lift ride
        val pushOffStart = t
        val events = ArrayList<Event>()
        for (v in listOf(0.2, 1.6, 4.0, 7.0)) {
            t += 1000L
            d.onSample(t, v, Activity.SKIING)?.let { events += it }
        }
        val started = events.filterIsInstance<Event.Started>().single()
        assertTrue("start ${started.time - pushOffStart}", started.time in (pushOffStart + 1_000)..(pushOffStart + 2_000))
        assertEquals(LapDetector.Phase.ACTIVE, d.phase)
    }

    @Test fun armedOnLiftStartsImmediatelyWhenSkiingDownhill() {
        val d = LapDetector()
        d.arm(t0, onLift = true)
        var t = t0
        for (sec in 1..60) {
            t = t0 + sec * 1000L
            assertNull(d.onSample(t, 4.5, Activity.LIFT))
        }
        // Unload and immediately ski downhill without stopping
        t += 1000L
        val e = d.onSample(t, 6.0, Activity.SKIING)
        assertTrue(e is Event.Started)
        assertFalse(d.waitingForLift)
        assertEquals(LapDetector.Phase.ACTIVE, d.phase)
    }

    @Test fun briefFlatSpotMidLiftDoesNotTriggerStart() {
        val d = LapDetector()
        d.arm(t0, onLift = true)
        var t = t0
        for (sec in 1..30) { t += 1000L; assertNull(d.onSample(t, 5.0, Activity.LIFT)) }
        // Flat crest mid-lift where activity briefly reads MOVING at 5 m/s
        for (sec in 1..10) { t += 1000L; assertNull(d.onSample(t, 5.0, Activity.MOVING)) }
        for (sec in 1..30) { t += 1000L; assertNull(d.onSample(t, 5.0, Activity.LIFT)) }
        assertEquals(LapDetector.Phase.ARMED, d.phase)
        assertTrue(d.waitingForLift)
    }

    @Test fun boardingLiftAfterArmingHoldsUntilOffLift() {
        val d = LapDetector()
        d.arm(t0, onLift = false)
        assertFalse(d.waitingForLift)
        assertNull(d.onSample(t0 + 1_000L, 0.2, Activity.RESTING))
        assertNull(d.onSample(t0 + 2_000L, 4.5, Activity.LIFT))
        assertTrue(d.waitingForLift)
        assertNull(d.onSample(t0 + 3_000L, 5.0, Activity.LIFT))
        assertEquals(LapDetector.Phase.ARMED, d.phase)
    }

    @Test fun waitingOnLiftEventuallyTimesOut() {
        val d = LapDetector()
        d.arm(t0, onLift = true)
        val e = d.onSample(t0 + LapDetector.MAX_LIFT_WAIT_MS + 1_000L, 4.5, Activity.LIFT)
        assertTrue(e is Event.ArmTimedOut)
        assertEquals(LapDetector.Phase.IDLE, d.phase)
        assertFalse(d.waitingForLift)
    }

    /** Stands for five seconds at [height], then moves off at 3 m/s until the lap starts. Returns the time reached. */
    private fun setOff(d: LapDetector, height: Double): Long {
        var t = t0
        repeat(5) { t += 1000L; assertNull(d.onSample(t, 0.0, altitude = height)) }
        t += 1000L
        assertNull(d.onSample(t, 3.0, altitude = height))
        t += 1000L
        assertTrue(d.onSample(t, 3.0, altitude = height) is Event.Started)
        return t
    }

    @Test fun aStartThatThenClimbsIsTakenBackAndStaysArmed() {
        val d = LapDetector()
        d.arm(t0)
        assertEquals(LapDetector.Trigger.SPEED, d.trigger)
        var t = setOff(d, 100.0)
        var takenBack = false
        for (k in 1..15) {
            t += 1000L
            if (d.onSample(t, 3.0, altitude = 100.0 + k) is Event.Aborted) { takenBack = true; break }
        }
        assertTrue(takenBack)
        assertEquals(LapDetector.Phase.ARMED, d.phase)
        assertTrue(d.waitingForLift)
        assertEquals(LapDetector.Trigger.LIFT, d.trigger)
    }

    @Test fun onceItHasGoneDownhillALaterClimbDoesNotTakeItBack() {
        val d = LapDetector()
        d.arm(t0)
        var t = setOff(d, 100.0)
        for (k in 1..10) { t += 1000L; assertNull(d.onSample(t, 8.0, altitude = 100.0 - 2 * k)) }
        for (k in 1..20) { t += 1000L; assertNull(d.onSample(t, 6.0, altitude = 80.0 + 2 * k)) }
        assertEquals(LapDetector.Phase.ACTIVE, d.phase)
    }

    @Test fun switchingAutoStartOffLeavesItArmed() {
        val d = LapDetector()
        d.arm(t0)
        d.setAuto(start = false, end = true)
        assertEquals(LapDetector.Trigger.MANUAL, d.trigger)
        assertTrue(feed(d, List(20) { 12.0 }).isEmpty())
        assertEquals(LapDetector.Phase.ARMED, d.phase)
        d.setAuto(start = true, end = true)
        assertEquals(LapDetector.Trigger.SPEED, d.trigger)
    }

    @Test fun afterALiftItSaysHowMuchFurtherDownBeforeItFires() {
        val d = LapDetector()
        d.arm(t0, onLift = true)
        var t = t0
        repeat(6) { t += 1000L; d.onSample(t, 0.1, Activity.RESTING, 100.0) }
        assertEquals(LapDetector.Trigger.DOWNHILL, d.trigger)
        repeat(2) { t += 1000L; d.onSample(t, 3.0, Activity.MOVING, 100.0) }
        assertEquals(LapDetector.Trigger.CONFIRMING, d.trigger)
        assertEquals(LapDetector.CONFIRM_DROP_M, d.dropLeftM, 0.01)
        repeat(4) { t += 1000L; d.onSample(t, 3.0, Activity.MOVING, 97.0) }
        assertEquals(2.0, d.dropLeftM, 0.8)
    }
}

