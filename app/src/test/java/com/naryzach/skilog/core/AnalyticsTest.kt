package com.naryzach.skilog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.util.Locale

class AnalyticsTest {
    private fun day(id: String, date: String, mountain: String, runs: Int, vertical: Double, top: Double = 20.0, dist: Double = 20_000.0, avg: Double = 9.0, longest: Double = 2000.0, drop: Double = 400.0, elapsed: Long = 6 * 3_600_000L) =
        DayStat(
            id, LocalDate.parse(date), LocalDate.parse(date).toEpochDay() * 86_400_000L, if (mountain.isEmpty()) "" else "k-$mountain", mountain,
            SessionStats(runCount = runs, liftCount = runs, distanceM = dist, verticalM = vertical, liftVerticalM = vertical, topSpeed = top, avgSpeed = avg, longestRunM = longest, biggestDropM = drop, elapsedMs = elapsed, maxAlt = 2000.0),
        )

    private val days = listOf(
        day("a", "2025-12-20", "Crystal", 10, 4000.0, top = 21.0),
        day("b", "2026-01-10", "Stevens", 14, 6000.0, top = 25.0, longest = 3000.0),
        day("c", "2026-03-01", "Crystal", 8, 3000.0, top = 18.0),
        day("d", "2026-07-02", "Cardrona", 12, 5000.0, top = 22.0),
        day("e", "2026-06-30", "", 0, 0.0, top = 0.0),
    )

    @Test fun totalsAddUp() {
        val t = Analytics.totals(days)
        assertEquals(5, t.days)
        assertEquals(44, t.runs)
        assertEquals(18_000.0, t.verticalM, 0.001)
        assertEquals(25.0, t.topSpeed, 0.001)
        assertEquals(6000.0, t.bestDayVerticalM, 0.001)
        assertEquals(14, t.bestDayRuns)
        assertEquals(3000.0, t.longestRunM, 0.001)
        assertEquals(8.8, t.avgRunsPerDay, 0.001)
        assertEquals(9.0, t.avgSpeed, 0.001)
    }

    @Test fun emptyTotalsAreZero() {
        val t = Analytics.totals(emptyList())
        assertEquals(0, t.days); assertEquals(0.0, t.avgRunsPerDay, 0.0); assertEquals(0.0, t.maxAlt, 0.0)
    }

    @Test fun seasonsRunJulyToJune() {
        val s = Analytics.bySeason(days, 7)
        assertEquals(listOf("2026/27", "2025/26"), s.map { it.first.label })
        assertEquals(1, s[0].second.days)
        assertEquals(4, s[1].second.days)
        assertEquals(Season(2025), Season.of(LocalDate.parse("2026-06-30")))
        assertEquals(Season(2026), Season.of(LocalDate.parse("2026-07-01")))
    }

    @Test fun aCalendarYearSeasonIsPossible() {
        assertEquals(Season(2026, 1), Season.of(LocalDate.parse("2026-12-31"), 1))
        assertEquals("2026", Season(2026, 1).label)
        assertEquals("2025/26", Season(2025).label)
        assertEquals("2099/00", Season(2099).label)
        assertTrue(LocalDate.parse("2026-01-01") in Season(2025))
        assertTrue(LocalDate.parse("2026-07-01") !in Season(2025))
    }

    @Test fun mountainsAreRankedByDays() {
        val m = Analytics.byMountain(days)
        assertEquals("Crystal", m[0].name)
        assertEquals(2, m[0].totals.days)
        assertEquals(7000.0, m[0].totals.verticalM, 0.001)
        assertEquals(LocalDate.parse("2025-12-20"), m[0].firstDay)
        assertEquals(LocalDate.parse("2026-03-01"), m[0].lastDay)
        assertTrue(m.any { it.name == "Unknown mountain" && it.key == Analytics.UNKNOWN_KEY })
    }

    @Test fun recordsPointToTheRightDays() {
        val r = Analytics.records(days)
        assertEquals("b", r.topSpeed?.id)
        assertEquals("b", r.mostVertical?.id)
        assertEquals("b", r.mostRuns?.id)
        assertEquals("b", r.longestRun?.id)
        assertNull(Analytics.records(emptyList()).topSpeed)
        // a day with nothing recorded is never a record
        assertTrue(Analytics.records(listOf(days[4])).mostVertical == null)
    }

    @Test fun cumulativeVerticalIsOrderedByTime() {
        val c = Analytics.cumulativeVertical(days.shuffled(java.util.Random(1)))
        assertEquals(days.sortedBy { it.startTime }.map { it.date }, c.map { it.first })
        assertEquals(18_000.0, c.last().second, 0.001)
        assertTrue(c.zipWithNext().all { (a, b) -> a.second <= b.second })
    }

    @Test fun goalProgress() {
        assertEquals(0.5, Analytics.progress(5.0, 10.0)!!, 0.0001)
        assertNull(Analytics.progress(5.0, 0.0))
    }

    @Test fun unitsFormatForBothSystems() {
        val saved = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try {
            assertEquals("47 mph", Units.speed(21.0, UnitSystem.IMPERIAL))
            assertEquals("76 km/h", Units.speed(21.0, UnitSystem.METRIC))
            assertEquals("1,000 ft", Units.height(304.8, UnitSystem.IMPERIAL))
            assertEquals("305 m", Units.height(304.8, UnitSystem.METRIC))
            assertEquals("1.00 mi", Units.distance(1609.344, UnitSystem.IMPERIAL))
            assertEquals("12.5 km", Units.distance(12_500.0, UnitSystem.METRIC))
            assertEquals("820 ft", Units.distanceShort(250.0, UnitSystem.IMPERIAL))
            assertEquals("1.24 mi", Units.distanceShort(2000.0, UnitSystem.IMPERIAL))
            assertEquals("2h 05m", Units.duration(2 * 3_600_000L + 5 * 60_000L))
            assertEquals("45s", Units.duration(45_000))
            assertEquals("1:05:09", Units.clock(3_909_000))
            assertEquals("5:09", Units.clock(309_000))
            assertEquals(UnitSystem.IMPERIAL, UnitSystem.localeDefault(Locale.US))
            assertEquals(UnitSystem.METRIC, UnitSystem.localeDefault(Locale.FRANCE))
        } finally {
            Locale.setDefault(saved)
        }
    }
}
