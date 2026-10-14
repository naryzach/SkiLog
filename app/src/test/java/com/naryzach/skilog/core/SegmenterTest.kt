package com.naryzach.skilog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SegmenterTest {

    private fun Analysis.count(type: SegmentType) = segments.count { it.type == type }

    private fun dump(a: Analysis): String =
        a.segments.joinToString("\n") { "${it.type} ${it.startIdx}-${it.endIdx} dur=${it.durationMs / 1000}s vert=${"%.0f".format(it.verticalM)} dist=${"%.0f".format(it.distanceM)} max=${"%.1f".format(it.maxSpeed)}" }

    @Test fun threeLapsGiveThreeRunsAndThreeLifts() {
        val track = SimDay().rest(60).lap().lap().lap().rest(120).track()
        val a = Segmenter.analyze(track)
        assertEquals(dump(a), 3, a.count(SegmentType.RUN))
        assertEquals(dump(a), 3, a.count(SegmentType.LIFT))
        assertEquals(0, a.count(SegmentType.CLIMB))
        // 3 x 300 m of vertical, either way
        assertEquals(900.0, a.stats.verticalM, 60.0)
        assertEquals(900.0, a.stats.liftVerticalM, 60.0)
        assertTrue("top speed ${a.stats.topSpeed}", a.stats.topSpeed in 9.0..22.0)
        assertTrue(a.stats.longestRunM > 1000.0)
        assertTrue(a.hasAltitude)
    }

    @Test fun runsAndLiftsAlternateAndNeverOverlap() {
        val a = Segmenter.analyze(SimDay().lap().lap().track())
        val sorted = a.segments
        for (i in 1 until sorted.size) assertTrue(sorted[i].startTime >= sorted[i - 1].endTime)
        val kinds = sorted.filter { it.type != SegmentType.REST }.map { it.type }
        assertEquals(listOf(SegmentType.LIFT, SegmentType.RUN, SegmentType.LIFT, SegmentType.RUN), kinds)
    }

    @Test fun gpsOnlyAltitudeIsStillSegmented() {
        val track = SimDay(altNoise = 4.0, seed = 3).lap().lap().lap().lap().track()
        val a = Segmenter.analyze(track)
        assertEquals(dump(a), 4, a.count(SegmentType.RUN))
        assertEquals(dump(a), 4, a.count(SegmentType.LIFT))
        assertEquals(1200.0, a.stats.verticalM, 250.0)
    }

    @Test fun standingStillAtTheTopIsNotPartOfTheRun() {
        val a = Segmenter.analyze(SimDay().queue(30).lift(300.0).rest(240).run(300.0).track())
        val run = a.segments.single { it.type == SegmentType.RUN }
        val lift = a.segments.single { it.type == SegmentType.LIFT }
        assertTrue("the 4 minute rest must not be in the run", run.durationMs < 150_000)
        assertTrue(run.startTime >= lift.endTime + 120_000)
        assertTrue(a.segments.any { it.type == SegmentType.REST && it.durationMs >= 200_000 })
    }

    @Test fun lunchInTheMiddleOfAHillSplitsIntoTwoRuns() {
        val a = Segmenter.analyze(SimDay().lift(500.0).rest(10).run(200.0).rest(1500).run(250.0).track())
        assertEquals(dump(a), 2, a.count(SegmentType.RUN))
    }

    @Test fun lunchSplitsTheRunEvenWithoutSpeedAndWithNoisyPositions() {
        val a = Segmenter.analyze(SimDay(withSpeed = false, positionNoise = 2.5, altNoise = 3.5).lift(500.0).rest(10).run(250.0).rest(2400).run(250.0).track())
        assertEquals(dump(a), 2, a.count(SegmentType.RUN))
        assertTrue(dump(a), a.segments.none { it.type == SegmentType.RUN && it.durationMs > 600_000 })
    }

    @Test fun lunchSplitsTheRunEvenWhenTheGpsSpikesIndoors() {
        val a = Segmenter.analyze(SimDay().lift(500.0).rest(10).run(250.0).restWithSpikes(1800).run(250.0).track())
        assertEquals(dump(a), 2, a.count(SegmentType.RUN))
        assertTrue(dump(a), a.segments.none { it.type == SegmentType.RUN && it.durationMs > 600_000 })
    }

    @Test fun indoorSpikesDoNotCountAsSkiingDistance() {
        val a = Segmenter.analyze(SimDay().lap().restWithSpikes(1800).lap().track())
        assertEquals(dump(a), 2, a.count(SegmentType.RUN))
        val clean = Segmenter.analyze(SimDay().lap().rest(1800).lap().track())
        assertTrue("distance ${a.stats.distanceM} vs ${clean.stats.distanceM}", a.stats.distanceM < clean.stats.distanceM * 1.03)
    }

    @Test fun aShortPauseOnARunStaysOneRun() {
        val a = Segmenter.analyze(SimDay().lift(400.0).rest(10).run(150.0).rest(60).run(200.0).track())
        assertEquals(dump(a), 1, a.count(SegmentType.RUN))
    }

    @Test fun aGondolaRiddenDownIsALiftNotARun() {
        val a = Segmenter.analyze(SimDay().rest(30).lift(500.0, speed = 5.0).rest(60).gondolaDown(500.0).rest(30).track())
        assertEquals(dump(a), 0, a.count(SegmentType.RUN))
        assertEquals(dump(a), 2, a.count(SegmentType.LIFT))
    }

    @Test fun walkingUphillIsAClimbNotALift() {
        val a = Segmenter.analyze(SimDay().rest(30).hike(120.0, speed = 0.6).rest(30).run(120.0).track())
        assertEquals(dump(a), 1, a.count(SegmentType.CLIMB))
        assertEquals(dump(a), 0, a.count(SegmentType.LIFT))
        assertEquals(dump(a), 1, a.count(SegmentType.RUN))
    }

    @Test fun walkingAroundTheBaseIsNotARun() {
        val a = Segmenter.analyze(SimDay().rest(60).flat(300, speed = 1.4).rest(60).track())
        assertEquals(0, a.count(SegmentType.RUN))
        assertEquals(0, a.count(SegmentType.LIFT))
    }

    @Test fun aCatTrackInsideARunDoesNotEndIt() {
        val a = Segmenter.analyze(SimDay().lift(500.0).rest(10).run(150.0).flat(90, speed = 4.0).run(200.0).track())
        assertEquals(dump(a), 1, a.count(SegmentType.RUN))
    }

    @Test fun aWildFixIsIgnored() {
        val clean = Segmenter.analyze(SimDay(seed = 5).lap().lap().track())
        val noisy = Segmenter.analyze(SimDay(seed = 5).lap().teleportFix().lap().track())
        assertEquals(clean.count(SegmentType.RUN), noisy.count(SegmentType.RUN))
        assertTrue("distance ${noisy.stats.trackDistanceM} vs ${clean.stats.trackDistanceM}", noisy.stats.trackDistanceM < clean.stats.trackDistanceM * 1.1)
    }

    @Test fun badAccuracyFixesAreDropped() {
        val src = SimDay().lap().track()
        val acc = FloatArray(src.size) { if (it % 7 == 0) 120f else 5f }
        val mangled = Track(src.t, DoubleArray(src.size) { if (it % 7 == 0) src.lat[it] + 0.01 else src.lat[it] }, src.lon, src.alt, src.speed, acc)
        val a = Segmenter.analyze(mangled)
        assertEquals(1, a.count(SegmentType.RUN))
        assertTrue(a.acceptedFixes < src.size)
    }

    @Test fun aTrackWithoutAltitudeReportsThat() {
        val a = Segmenter.analyze(SimDay(withAltitude = false).lap().lap().track())
        assertFalse(a.hasAltitude)
        assertEquals(0, a.count(SegmentType.RUN))
    }

    @Test fun aTrackWithoutSpeedStillWorks() {
        val a = Segmenter.analyze(SimDay(withSpeed = false).queue(30).lap().lap().lap().track())
        assertEquals(dump(a), 3, a.count(SegmentType.RUN))
        assertEquals(dump(a), 3, a.count(SegmentType.LIFT))
    }

    @Test fun aChipThatAlwaysReportsZeroSpeedIsIgnored() {
        val a = Segmenter.analyze(SimDay(fixedSpeed = 0.0).queue(30).lap().lap().lap().track())
        assertEquals(dump(a), 3, a.count(SegmentType.RUN))
        assertEquals(dump(a), 3, a.count(SegmentType.LIFT))
        assertTrue("top speed ${a.stats.topSpeed}", a.stats.topSpeed > 5.0)
    }

    @Test fun sensitivityDecidesIfAShortBunnyRunCounts() {
        val track = SimDay().rest(20).lift(18.0, speed = 2.0).rest(10).run(18.0, avgSpeed = 4.0, slopeDeg = 8.0).rest(20)
            .lift(18.0, speed = 2.0).rest(10).run(18.0, avgSpeed = 4.0, slopeDeg = 8.0).rest(20).track()
        val normal = Segmenter.analyze(track, SegmenterConfig.forSensitivity(Sensitivity.NORMAL))
        val high = Segmenter.analyze(track, SegmenterConfig.forSensitivity(Sensitivity.HIGH))
        assertEquals(dump(normal), 0, normal.count(SegmentType.RUN))
        assertEquals(dump(high), 2, high.count(SegmentType.RUN))
    }

    @Test fun midRunTheLiveActivityIsSkiing() {
        val full = SimDay().queue(30).lift(300.0).rest(20).run(300.0).track()
        val midRun = full.slice(0, full.size - 40)
        val a = Segmenter.analyze(midRun)
        assertEquals(Activity.SKIING, a.activity)
        assertEquals(dump(a), 1, a.count(SegmentType.RUN))
        assertTrue(a.currentSpeed > 3.0)
    }

    @Test fun midLiftTheLiveActivityIsLift() {
        val full = SimDay().queue(30).lift(300.0).rest(20).track()
        val a = Segmenter.analyze(full.slice(0, 30 + 60))
        assertEquals(Activity.LIFT, a.activity)
    }

    @Test fun standingAtTheEndIsResting() {
        val a = Segmenter.analyze(SimDay().lap().rest(90).track())
        assertEquals(Activity.RESTING, a.activity)
    }

    @Test fun statsAddUp() {
        val a = Segmenter.analyze(SimDay().lap().lap().track())
        val runs = a.segments.filter { it.type == SegmentType.RUN }
        assertEquals(runs.sumOf { it.distanceM }, a.stats.distanceM, 0.01)
        assertEquals(runs.sumOf { it.verticalM }, a.stats.verticalM, 0.01)
        assertTrue(a.stats.avgSpeed > 3.0 && a.stats.avgSpeed < a.stats.topSpeed)
        assertTrue(a.stats.maxAlt > a.stats.minAlt + 250)
        assertNotEquals(0.0, a.stats.steepestDeg, 0.0)
        assertTrue(a.stats.elapsedMs > 600_000)
    }

    @Test fun anEmptyOrTinyTrackIsHandled() {
        assertEquals(0, Segmenter.analyze(Track.EMPTY).segments.size)
        assertEquals(0, Segmenter.analyze(SimDay().rest(2).track()).segments.size)
    }

    @Test fun aLongDayIsFast() {
        val day = SimDay()
        repeat(25) { day.lap(rise = 350.0) }
        val track = day.track()
        val start = System.nanoTime()
        val a = Segmenter.analyze(track)
        val ms = (System.nanoTime() - start) / 1_000_000
        assertEquals(25, a.count(SegmentType.RUN))
        assertTrue("took ${ms}ms for ${track.size} fixes", ms < 500)
    }
}
