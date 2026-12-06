package com.naryzach.skilog.data

import com.naryzach.skilog.core.Segmenter
import com.naryzach.skilog.core.SimDay
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.core.TrackBuilder
import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.repo.SessionRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class MergeTest {

    @Test
    fun mergeMorningAndAfternoonRecordingsPreservesAllRunsAndLifts() {
        val tMorning = 1_800_000_000_000L
        val morning = SimDay(seed = 1, startTime = tMorning)
            .rest(20)
            .lift(rise = 350.0, speed = 3.5)
            .rest(15)
            .run(drop = 350.0, avgSpeed = 11.0)
            .rest(20)
            .track()

        // 1 hour lunch break before second recording
        val tAfternoon = morning.endTime + 3_600_000L
        val afternoon = SimDay(seed = 2, startTime = tAfternoon)
            .rest(20)
            .lift(rise = 300.0, speed = 3.5)
            .rest(15)
            .run(drop = 300.0, avgSpeed = 12.0)
            .rest(20)
            .track()

        // Pass in reverse order to ensure merge sorts chronologically
        val merged = Track.merge(listOf(afternoon, morning))

        assertEquals(morning.size + afternoon.size, merged.size)
        assertEquals(morning.startTime, merged.startTime)
        assertEquals(afternoon.endTime, merged.endTime)
        for (i in 1 until merged.size) {
            assertTrue("timestamps must strictly increase", merged.t[i] > merged.t[i - 1])
        }

        val analysis = Segmenter.analyze(merged)
        assertEquals(2, analysis.stats.runCount)
        assertEquals(2, analysis.stats.liftCount)
        assertTrue("combined vertical ${analysis.stats.verticalM}", analysis.stats.verticalM > 550.0)
    }

    @Test
    fun mergeOverlappingTracksPrefersHigherAccuracyAndPreservesExtras() {
        val a = TrackBuilder().apply {
            add(1000L, 46.90, -121.40, 1500.0, 5.0, 12f, bearingDeg = 90f, g = 1.2f, satellites = 10)
            add(2000L, 46.91, -121.41, 1490.0, 6.0, 15f, bearingDeg = 95f, g = 1.4f, satellites = 11)
        }.build()
        val b = TrackBuilder().apply {
            // Same timestamp 2000L with better accuracy (4f < 15f), but no extras
            add(2000L, 46.911, -121.411, 1491.0, 6.5, 4f)
            add(3000L, 46.92, -121.42, 1480.0, 7.0, 5f)
        }.build()

        val merged = Track.merge(listOf(a, b))
        assertEquals(3, merged.size)
        assertEquals(1000L, merged.t[0])
        assertEquals(2000L, merged.t[1])
        assertEquals(3000L, merged.t[2])
        // Better accuracy fix from b wins at 2000L, while keeping extras from a
        assertEquals(46.911, merged.lat[1], 1e-6)
        assertEquals(4f, merged.acc[1], 1e-4f)
        assertEquals(95f, merged.bearing!![1], 1e-4f)
        assertEquals(1.4f, merged.gForce!![1], 1e-4f)
        assertEquals(11.toByte(), merged.sats!![1])
    }

    @Test
    fun mergeSessionMetadataCombinesNotesConditionsMountainAndTimes() {
        val morning = SessionEntity(
            id = "s1", startTime = 10_000L, endTime = 20_000L,
            mountainKey = "wd:123", mountainName = "Crystal Mountain", mountainManual = false,
            notes = "Morning powder", rating = 4, conditions = "Powder,Bluebird",
            batteryStart = 95, batteryEnd = 70, source = "RECORDED",
        )
        val afternoon = SessionEntity(
            id = "s2", startTime = 30_000L, endTime = 45_000L,
            title = "Full day at Crystal",
            mountainKey = "wd:456", mountainName = "Custom Resort", mountainManual = true,
            notes = "Afternoon groomers", rating = 5, conditions = "Bluebird,Groomed",
            batteryStart = 68, batteryEnd = 40, source = "IMPORTED",
        )
        val track = TrackBuilder().apply {
            add(10_000L, 46.90, -121.40, 1500.0, 5.0, 5f)
            add(45_000L, 46.91, -121.41, 1400.0, 5.0, 5f)
        }.build()
        val analysis = Segmenter.analyze(track)

        val merged = SessionRepository.mergeSessionMetadata(
            keep = morning,
            orderedSessions = listOf(morning, afternoon),
            mergedTrack = track,
            analysis = analysis,
        )

        assertEquals("s1", merged.id)
        assertEquals(10_000L, merged.startTime)
        assertEquals(45_000L, merged.endTime)
        assertEquals("Full day at Crystal", merged.title)
        assertEquals("wd:456", merged.mountainKey)
        assertEquals("Custom Resort", merged.mountainName)
        assertTrue(merged.mountainManual)
        assertEquals("Morning powder\n\nAfternoon groomers", merged.notes)
        assertEquals(4, merged.rating)
        assertEquals("Powder,Bluebird,Groomed", merged.conditions)
        assertEquals(95, merged.batteryStart)
        assertEquals(40, merged.batteryEnd)
        assertEquals("RECORDED", merged.source)
        assertEquals(2, merged.pointCount)
    }
}
