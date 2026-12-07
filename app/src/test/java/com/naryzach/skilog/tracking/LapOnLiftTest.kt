package com.naryzach.skilog.tracking

import com.naryzach.skilog.core.Activity
import com.naryzach.skilog.core.Analysis
import com.naryzach.skilog.core.Segmenter
import com.naryzach.skilog.core.SimDay
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.core.TrackBuilder
import org.junit.Assert.assertEquals
import org.junit.Test

/** The lap detector fed the way the tracking engine feeds it: with the day analysis' activity, which lags a few seconds. */
class LapOnLiftTest {
    private val t0 = 1_800_000_000_000L

    private fun prefix(tr: Track, n: Int): Track {
        val b = TrackBuilder(n)
        for (i in 0 until n) b.add(tr.t[i], tr.lat[i], tr.lon[i], tr.alt[i], tr.speed[i], tr.acc[i])
        return b.build()
    }

    /** The lap left standing: when it is timed from, when it fired, and how long each taken-back start had lasted. */
    private class Outcome(val start: Long?, val noticed: Long?, val takenBackAfter: List<Long>)

    /** Arms at [armAtSec] and feeds the rest of the day the way the engine does. Times are seconds from the start. */
    private fun drive(tr: Track, armAtSec: Long): Outcome {
        val d = LapDetector()
        var activity = Activity.RESTING
        var analysed = 0L
        var armed = false
        var start: Long? = null
        var noticed: Long? = null
        val takenBack = ArrayList<Long>()
        var analysis = Analysis.EMPTY
        for (i in 0 until tr.size) {
            val t = tr.t[i]
            val sec = (t - t0) / 1000
            if (i < 20 || t - analysed >= 2_000) { analysed = t; analysis = Segmenter.analyze(prefix(tr, i + 1)); activity = analysis.activity }
            if (!armed && sec >= armAtSec) {
                d.arm(
                    t, onLift = activity == Activity.LIFT && LapDetector.isClimbing(tr, i),
                    atBottom = LapDetector.justSkiedDown(analysis.segments, analysis.currentAlt),
                )
                armed = true
            }
            if (!armed) continue
            when (val e = d.onSample(t, tr.speed[i], activity, tr.alt[i])) {
                is LapDetector.Event.Started -> { start = (e.time - t0) / 1000; noticed = sec }
                LapDetector.Event.Aborted -> { takenBack += sec - noticed!!; start = null; noticed = null }
                is LapDetector.Event.Ended -> break
                else -> {}
            }
        }
        return Outcome(start, noticed, takenBack)
    }

    /** A chair that gets up to speed over [ramp] seconds. */
    private fun SimDay.pullAway(speed: Double, ramp: Int) {
        for (k in 1..ramp) { val v = speed * k / ramp; lift(rise = v / 2.814, speed = v) }
    }

    /** Queue, ride, chair stops, ride on, wait at the top, ski down. Returns the track and when the top and the run were. */
    private fun ride(seed: Long, speed: Double, ramp: Int, altNoise: Double): Triple<Track, Long, Long> {
        val s = SimDay(seed = seed, altNoise = altNoise, startTime = t0).rest(30)
        s.pullAway(speed, ramp); s.lift(rise = 80.0, speed = speed)
        s.rest(30)
        s.pullAway(speed, ramp); s.lift(rise = 80.0, speed = speed)
        val top = (s.t - t0) / 1000
        s.rest(25)
        val runFrom = (s.t - t0) / 1000
        s.run(160.0).rest(15)
        return Triple(s.track(), top, runFrom)
    }

    private fun check(altNoise: Double, startSlackSec: Long) {
        val wrong = ArrayList<String>()
        for (speed in listOf(2.8, 3.5, 5.0)) for (ramp in listOf(1, 5)) for (seed in 1L..6L) {
            val (track, top, runFrom) = ride(seed, speed, ramp, altNoise)
            // armed before boarding, and armed part-way up (before the chair stops)
            for (armAt in listOf(10L, 50L)) {
                val o = drive(track, armAt)
                val start = o.start
                val where = "speed=$speed ramp=$ramp seed=$seed armedAt=$armAt start=$start top=$top run=$runFrom takenBack=${o.takenBackAfter}"
                // whatever fired on the chair must have been taken back quickly, and the lap left standing is the run
                if (start == null || start < top || start !in runFrom - 3..runFrom + startSlackSec || o.takenBackAfter.any { it > 20 }) wrong += where
            }
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    @Test fun aStoppedOrJustBoardedChairIsNeverTimedWithABarometer() = check(altNoise = 0.8, startSlackSec = 5)

    @Test fun norWithNoisyGpsOnlyAltitude() = check(altNoise = 3.0, startSlackSec = 8)

    /** Off the chair, only a few seconds' pause, then a skate across the flat before it drops away. */
    @Test fun aQuickGetawayAcrossTheFlatIsStillTimedFromThePushOff() {
        val wrong = ArrayList<String>()
        for (pause in listOf(4, 8, 25)) for (flat in listOf(6, 15, 30)) for (seed in 1L..6L) {
            val s = SimDay(seed = seed, startTime = t0).rest(30).lift(rise = 150.0, speed = 3.0)
            s.rest(pause)
            val pushOff = (s.t - t0) / 1000
            s.flat(flat, speed = 3.5)
            s.run(160.0).rest(15)
            val start = drive(s.track(), 60L).start
            if (start == null || start !in pushOff - 3..pushOff + 5) wrong += "pause=$pause flat=$flat seed=$seed start=$start pushOff=$pushOff"
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    /** Armed at the top, or on the flat, with no lift since: speed alone fires it, without waiting for any drop. */
    @Test fun withNoLiftSinceArmingItFiresOnSpeedWithinSeconds() {
        val wrong = ArrayList<String>()
        for (seed in 1L..8L) for (altNoise in listOf(0.8, 3.0)) {
            val top = SimDay(seed = seed, altNoise = altNoise, startTime = t0).rest(30).lift(rise = 150.0, speed = 3.0).rest(40)
            val armAt = (top.t - t0) / 1000 - 10
            val pushOff = (top.t - t0) / 1000
            top.flat(20, speed = 3.5).run(160.0).rest(15)
            val flat = SimDay(seed = seed, altNoise = altNoise, startTime = t0).rest(30)
            val flatPush = (flat.t - t0) / 1000
            flat.flat(40, speed = 4.0).rest(20)
            for ((name, o, push) in listOf(Triple("top", drive(top.track(), armAt), pushOff), Triple("flat", drive(flat.track(), 5L), flatPush))) {
                if (o.noticed == null || o.noticed - push > 4 || o.takenBackAfter.isNotEmpty()) {
                    wrong += "$name seed=$seed noise=$altNoise pushOff=$push noticed=${o.noticed} takenBack=${o.takenBackAfter}"
                }
            }
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }

    /** Ski down, arm in the lift queue, board: nothing should fire until the run at the top. */
    @Test fun armedInTheQueueAfterARunItDoesNotFireOnBoarding() {
        val wrong = ArrayList<String>()
        for (seed in 1L..6L) for (speed in listOf(2.8, 3.5, 5.0)) for (altNoise in listOf(0.8, 3.0)) {
            val s = SimDay(seed = seed, altNoise = altNoise, startTime = t0).lap(rise = 150.0).rest(20)
            val armAt = (s.t - t0) / 1000 - 5
            s.pullAway(speed, 1); s.lift(rise = 150.0, speed = speed)
            s.rest(25)
            val runFrom = (s.t - t0) / 1000
            s.run(150.0).rest(15)
            val o = drive(s.track(), armAt)
            val start = o.start
            if (o.takenBackAfter.isNotEmpty() || start == null || start !in runFrom - 3..runFrom + 8) {
                wrong += "seed=$seed speed=$speed noise=$altNoise start=$start run=$runFrom takenBack=${o.takenBackAfter}"
            }
        }
        assertEquals(wrong.joinToString("\n"), 0, wrong.size)
    }
}

