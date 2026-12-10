package com.naryzach.skilog.data

import com.naryzach.skilog.core.Geo
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.Segmenter
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.core.SimDay
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.core.TrackBuilder
import com.naryzach.skilog.data.db.SegmentEntity
import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.repo.MergeRules
import com.naryzach.skilog.data.repo.SessionRepository
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant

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

    private val t0 = 1_800_000_000_000L

    /** The same recording as seen by a second receiver: [eastM] to one side, started [lateMs] later. */
    private fun second(tr: Track, eastM: Double, lateMs: Long, speeds: Boolean): Track {
        val b = TrackBuilder(tr.size)
        val dLon = eastM / Geo.metersPerDegreeLon(tr.lat[0])
        for (i in 0 until tr.size) b.add(tr.t[i] + lateMs, tr.lat[i], tr.lon[i] + dLon, tr.alt[i] + 20.0, if (speeds) tr.speed[i] else Double.NaN, tr.acc[i])
        return b.build()
    }

    @Test
    fun twoRecordingsOfTheSameTimeDoNotAddDistance() {
        val day = SimDay(seed = 1, startTime = t0).lap().lap().track()
        val alone = Segmenter.analyze(day).stats
        // GPS gives both the same clock, give or take a fraction of a second
        for (offsetMs in listOf(0L, 500L)) for (speeds in listOf(true, false)) {
            val both = Segmenter.analyze(Track.merge(listOf(day, second(day, 12.0, offsetMs, speeds)))).stats
            assertEquals("runs, offset=$offsetMs speeds=$speeds", alone.runCount, both.runCount)
            assertEquals("distance, offset=$offsetMs speeds=$speeds", alone.distanceM, both.distanceM, alone.distanceM * 0.02)
        }
        // one started when the other was already going, and carried on after it stopped
        fun part(tr: Track, range: IntRange) = TrackBuilder().apply {
            for (i in range) add(tr.t[i], tr.lat[i], tr.lon[i], tr.alt[i], tr.speed[i], tr.acc[i])
        }.build()
        val early = part(day, 0 until day.size * 2 / 3)
        val late = part(second(day, 12.0, 0L, speeds = true), day.size / 3 until day.size)
        val joined = Segmenter.analyze(Track.merge(listOf(early, late))).stats
        assertEquals(alone.runCount, joined.runCount)
        assertEquals(alone.distanceM, joined.distanceM, alone.distanceM * 0.03)
    }

    @Test
    fun theSecondRecordingStillFillsABreakInTheFirst() {
        val full = SimDay(seed = 1, startTime = t0).flat(300).track()
        val holed = TrackBuilder().apply {
            for (i in 0 until full.size) if (i !in 100..199) add(full.t[i], full.lat[i], full.lon[i], full.alt[i], full.speed[i], full.acc[i])
        }.build()
        val merged = Track.merge(listOf(holed, second(full, 5.0, 0L, speeds = false)))
        assertEquals(full.size, merged.size)
    }

    private fun session(id: String, start: String, end: String) = SessionEntity(
        id = id, zoneId = "America/Los_Angeles",
        startTime = Instant.parse(start).toEpochMilli(), endTime = Instant.parse(end).toEpochMilli(),
    )

    @Test
    fun onlyRecordingsOfOneSkiDayMayBeMerged() {
        val morning = session("a", "2026-12-05T17:00:00Z", "2026-12-05T19:00:00Z")
        val evening = session("b", "2026-12-06T03:00:00Z", "2026-12-06T05:00:00Z") // still the 5th locally
        val weekLater = session("c", "2026-12-12T17:00:00Z", "2026-12-12T19:00:00Z")
        val nextMorning = session("d", "2026-12-06T17:00:00Z", "2026-12-06T19:00:00Z")
        assertNull(MergeRules.refusal(listOf(evening, morning)))
        assertNotNull(MergeRules.refusal(listOf(morning, weekLater)))
        assertNotNull(MergeRules.refusal(listOf(morning, evening, nextMorning)))
        // night skiing that runs past midnight
        val late = session("e", "2026-12-06T06:00:00Z", "2026-12-06T07:30:00Z")
        val afterMidnight = session("f", "2026-12-06T08:15:00Z", "2026-12-06T09:00:00Z")
        assertNull(MergeRules.refusal(listOf(late, afterMidnight)))
        assertFalse(MergeRules.overlaps(listOf(morning, evening)))
        assertTrue(MergeRules.overlaps(listOf(morning, session("g", "2026-12-05T18:00:00Z", "2026-12-05T20:00:00Z"))))
    }

    @Test
    fun aHandCorrectionSurvivesAMerge() {
        val morning = SimDay(seed = 1, startTime = t0).lap().track()
        val afternoon = SimDay(seed = 2, startTime = morning.endTime + 3_600_000L).lap().track()
        val before = Segmenter.analyze(morning).segments.first { it.type == SegmentType.RUN }
        val edit = SegmentEntity.from("a", 0, before.copy(type = SegmentType.LIFT), edited = true)
        val merged = Track.merge(listOf(morning, afternoon))
        val carried = SessionRepository.carryOverEdits(merged, Segmenter.analyze(merged).segments, listOf(edit), SegmenterConfig())
        assertEquals(0, carried.lost)
        val changed = carried.segments.single { it.second }.first
        assertEquals(SegmentType.LIFT, changed.type)
        assertTrue(changed.startTime < morning.endTime)
        assertEquals(1, carried.segments.count { it.first.type == SegmentType.RUN })
    }
}

