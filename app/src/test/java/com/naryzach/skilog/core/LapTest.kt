package com.naryzach.skilog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Random

/** Linear interpolation of a track to a faster sample rate: what a phone that really delivers 10 Hz would record. */
fun Track.upsample(factor: Int, withGForce: Boolean = false): Track {
    val b = TrackBuilder(size * factor + 8)
    val rnd = Random(5)
    for (i in 0 until size - 1) {
        for (k in 0 until factor) {
            val f = k.toDouble() / factor
            fun mix(a: Double, c: Double) = if (a.isNaN() || c.isNaN()) a else a + (c - a) * f
            b.add(
                t[i] + ((t[i + 1] - t[i]) * f).toLong(), mix(lat[i], lat[i + 1]), mix(lon[i], lon[i + 1]), mix(alt[i], alt[i + 1]),
                mix(speed[i], speed[i + 1]), acc[i], bearingDeg = 90f, g = if (withGForce) (1.0 + 0.2 * rnd.nextDouble()).toFloat() else Float.NaN,
                satellites = if (withGForce) 14 else -1,
            )
        }
    }
    return b.build()
}

class LapTest {
    /** A rest, a timed run, a rest. Returns the track and the start and end of the run. */
    private fun lapDay(seed: Long = 3, drop: Double = 250.0, speed: Double = 10.0, gps: Boolean = false): Triple<Track, Long, Long> {
        val day = SimDay(seed = seed, altNoise = if (gps) 3.0 else 0.8).rest(15)
        val start = day.t
        day.run(drop, avgSpeed = speed, slopeDeg = 14.0, weave = 20.0)
        val end = day.t - 1000
        day.rest(10)
        return Triple(day.track(), start, end)
    }

    @Test fun measuresARun() {
        val (track, s, e) = lapDay()
        val lap = Laps.measure(track, s, e)!!
        assertEquals(e - s, lap.durationMs)
        assertEquals(250.0, lap.verticalM, 8.0)
        assertTrue("distance ${lap.distanceM}", lap.distanceM in 900.0..1400.0)
        assertTrue("top ${lap.topSpeed}", lap.topSpeed > lap.avgSpeed && lap.topSpeed < 25.0)
        assertTrue("slope ${lap.avgSlopeDeg}", lap.avgSlopeDeg in 8.0..20.0)
        assertEquals(1.0, lap.fixHz, 0.01)
        assertNull(lap.maxG)
        assertEquals(-1, lap.minSats)
        assertTrue(lap.startAlt > lap.endAlt + 200)
    }

    @Test fun splitsGrowAndEndAtTheFinishTime() {
        val (track, s, e) = lapDay()
        val lap = Laps.measure(track, s, e)!!
        assertEquals(4, lap.splitsMs.size)
        assertEquals(lap.durationMs, lap.splitsMs.last())
        assertTrue(lap.splitsMs.zipWithNext().all { (a, b) -> b >= a })
        assertTrue(lap.splitsMs.first() > 0 && lap.splitsMs[2] < lap.durationMs)
    }

    @Test fun aFasterRunHasAShorterTimeAndTheGapShowsWhereItWasWon() {
        val (slow, s1, e1) = lapDay(seed = 1, speed = 7.0)
        val (fast, s2, e2) = lapDay(seed = 2, speed = 11.0)
        val a = Laps.measure(slow, s1, e1)!!
        val b = Laps.measure(fast, s2, e2)!!
        assertTrue(a.durationMs > b.durationMs + 5_000)
        val pa = Laps.profile(slow, s1, e1)!!
        val pb = Laps.profile(fast, s2, e2)!!
        val gap = Laps.gap(pa, pb)
        assertEquals(0.0, gap.first(), 1e-9)
        // at the end of the common distance the slow lap is behind by about the difference in finish times
        assertEquals((a.durationMs - b.durationMs) / 1000.0, gap.last(), 3.0)
        assertTrue(gap.last() > 3.0)
        assertTrue("slow lap has ${pa.lengthM} m, fast ${pb.lengthM}", kotlin.math.abs(pa.lengthM - pb.lengthM) < 0.08 * pa.lengthM)
    }

    @Test fun theProfileCoversTheLapAtEvenSpacing() {
        val (track, s, e) = lapDay()
        val lap = Laps.measure(track, s, e)!!
        val p = Laps.profile(track, s, e)!!
        assertEquals(lap.distanceM, p.lengthM, 5.0)
        assertTrue(p.distance.toList().zipWithNext().all { (a, b) -> kotlin.math.abs(b - a - 5.0) < 1e-6 })
        assertTrue(p.timeS.toList().zipWithNext().all { (a, b) -> b >= a })
        assertEquals(lap.durationMs / 1000.0, p.timeS.last(), 3.0)
        assertTrue(p.alt.first() > p.alt.last() + 200)
        assertTrue(p.g.all { it.isNaN() })
    }

    @Test fun aTenHertzTrackGivesTheSameLapWithTheRateReported() {
        val (track, s, e) = lapDay()
        val one = Laps.measure(track, s, e)!!
        val fast = track.upsample(10)
        val ten = Laps.measure(fast, s, e)!!
        assertEquals(10.0, ten.fixHz, 0.5)
        assertEquals(one.distanceM, ten.distanceM, one.distanceM * 0.03)
        assertEquals(one.verticalM, ten.verticalM, 5.0)
        assertEquals(one.topSpeed, ten.topSpeed, one.topSpeed * 0.12)
        assertEquals(one.durationMs, ten.durationMs)
    }

    @Test fun gForceAndSatellitesComeThroughWhenRecorded() {
        val (track, s, e) = lapDay()
        val rich = track.upsample(5, withGForce = true)
        val lap = Laps.measure(rich, s, e)!!
        assertNotNull(lap.maxG)
        assertTrue("g ${lap.maxG}", lap.maxG!! in 1.0..1.25)
        assertEquals(14, lap.minSats)
        val p = Laps.profile(rich, s, e)!!
        assertTrue(p.g.any { !it.isNaN() })
    }

    @Test fun gpsOnlyAltitudeStillGivesAUsableLap() {
        val (track, s, e) = lapDay(gps = true)
        val lap = Laps.measure(track, s, e)!!
        assertEquals(250.0, lap.verticalM, 15.0)
    }

    @Test fun tooShortOrEmptyGivesNothing() {
        val (track, s, _) = lapDay()
        assertNull(Laps.measure(track, s, s + 1_000))
        assertNull(Laps.measure(Track.EMPTY, 0, 60_000))
        assertNull(Laps.profile(track, s, s + 1_000))
        // far from any fix
        assertNull(Laps.measure(track, s + 3_600_000, s + 3_700_000))
    }

    // ---- courses ---------------------------------------------------------------------------------------

    private fun lap(id: Int, day: Int, ms: Long, startLat: Double = 46.93, endLat: Double = 46.92, vertical: Double = 300.0) =
        CourseLap(id.toLong(), day * 86_400_000L, ms, startLat, -121.48, endLat, -121.48, vertical)

    @Test fun lapsFromTheSameGateToTheSameFinishAreOneCourse() {
        val groups = Courses.group(
            listOf(
                lap(1, 1, 52_000), lap(2, 2, 49_500, startLat = 46.93001), lap(3, 3, 51_000, endLat = 46.92004),
                lap(4, 4, 70_000, startLat = 46.95, endLat = 46.94),
            ),
        )
        assertEquals(2, groups.size)
        assertEquals(listOf(2L, 3L, 1L), groups[0].map { it.id }) // fastest first
        assertEquals(listOf(4L), groups[1].map { it.id })
    }

    @Test fun theSamePlaceButADifferentDropIsADifferentCourse() {
        assertFalse(Courses.same(lap(1, 1, 50_000, vertical = 300.0), lap(2, 1, 50_000, vertical = 150.0)))
        assertTrue(Courses.same(lap(1, 1, 50_000, vertical = 300.0), lap(2, 1, 50_000, vertical = 320.0)))
    }

    @Test fun startingFarFromTheGateIsAnotherCourse() {
        // 0.001 degrees of latitude is about 111 m
        assertFalse(Courses.same(lap(1, 1, 50_000), lap(2, 1, 50_000, startLat = 46.931)))
        assertFalse(Courses.same(lap(1, 1, 50_000), lap(2, 1, 50_000, endLat = 46.9209)))
    }

    @Test fun courseGroupsAreOrderedByHowOftenYouSkiThem() {
        val a = (1..2).map { lap(it, it, 50_000L + it) }
        val b = (3..6).map { lap(it, it, 60_000L + it, startLat = 46.99, endLat = 46.98) }
        val groups = Courses.group(a + b)
        assertEquals(listOf(4, 2), groups.map { it.size })
    }
}
