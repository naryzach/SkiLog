package com.naryzach.skilog.core

import java.time.LocalDate
import kotlin.math.max

/** What the analytics need to know about one day on snow. Built from the saved session. */
data class DayStat(
    val id: String,
    val date: LocalDate,
    val startTime: Long,
    val mountainKey: String,
    val mountainName: String,
    val stats: SessionStats,
    val rating: Int = 0,
)

data class Totals(
    val days: Int = 0,
    val runs: Int = 0,
    val lifts: Int = 0,
    val distanceM: Double = 0.0,
    val verticalM: Double = 0.0,
    val liftVerticalM: Double = 0.0,
    val topSpeed: Double = 0.0,
    /** Distance-weighted over all runs. */
    val avgSpeed: Double = 0.0,
    val longestRunM: Double = 0.0,
    val biggestDropM: Double = 0.0,
    val steepestDeg: Double = 0.0,
    val maxAlt: Double = 0.0,
    val runMs: Long = 0,
    val liftMs: Long = 0,
    val restMs: Long = 0,
    val elapsedMs: Long = 0,
    val bestDayVerticalM: Double = 0.0,
    val bestDayRuns: Int = 0,
) {
    val avgRunsPerDay: Double get() = if (days == 0) 0.0 else runs.toDouble() / days
    val avgVerticalPerDay: Double get() = if (days == 0) 0.0 else verticalM / days
}

data class MountainTotals(val key: String, val name: String, val totals: Totals, val firstDay: LocalDate, val lastDay: LocalDate)

/** The single best day / run for each measure, with the day it happened (for a "personal records" list). */
data class Records(
    val topSpeed: DayStat? = null,
    val mostVertical: DayStat? = null,
    val mostRuns: DayStat? = null,
    val longestRun: DayStat? = null,
    val biggestDrop: DayStat? = null,
    val longestDay: DayStat? = null,
    val steepest: DayStat? = null,
)

object Analytics {

    fun totals(days: List<DayStat>): Totals {
        if (days.isEmpty()) return Totals()
        var runs = 0; var lifts = 0
        var dist = 0.0; var vert = 0.0; var liftVert = 0.0
        var top = 0.0; var longest = 0.0; var drop = 0.0; var steep = 0.0; var maxAlt = Double.NEGATIVE_INFINITY
        var runMs = 0L; var liftMs = 0L; var restMs = 0L; var elapsed = 0L
        var bestVert = 0.0; var bestRuns = 0
        var speedWeight = 0.0; var speedDist = 0.0
        for (d in days) {
            val s = d.stats
            runs += s.runCount; lifts += s.liftCount
            dist += s.distanceM; vert += s.verticalM; liftVert += s.liftVerticalM
            top = max(top, s.topSpeed); longest = max(longest, s.longestRunM); drop = max(drop, s.biggestDropM); steep = max(steep, s.steepestDeg)
            if (s.runCount > 0) maxAlt = max(maxAlt, s.maxAlt)
            runMs += s.runMs; liftMs += s.liftMs; restMs += s.restMs; elapsed += s.elapsedMs
            bestVert = max(bestVert, s.verticalM); bestRuns = max(bestRuns, s.runCount)
            if (s.avgSpeed > 0) { speedWeight += s.avgSpeed * s.distanceM; speedDist += s.distanceM }
        }
        return Totals(
            days = days.size, runs = runs, lifts = lifts, distanceM = dist, verticalM = vert, liftVerticalM = liftVert,
            topSpeed = top, avgSpeed = if (speedDist > 0) speedWeight / speedDist else 0.0,
            longestRunM = longest, biggestDropM = drop, steepestDeg = steep,
            maxAlt = if (maxAlt == Double.NEGATIVE_INFINITY) 0.0 else maxAlt,
            runMs = runMs, liftMs = liftMs, restMs = restMs, elapsedMs = elapsed,
            bestDayVerticalM = bestVert, bestDayRuns = bestRuns,
        )
    }

    /** Newest season first. */
    fun bySeason(days: List<DayStat>, startMonth: Int): List<Pair<Season, Totals>> =
        days.groupBy { Season.of(it.date, startMonth) }
            .map { (season, list) -> season to totals(list) }
            .sortedByDescending { it.first }

    fun seasonsPresent(days: List<DayStat>, startMonth: Int): List<Season> =
        days.map { Season.of(it.date, startMonth) }.distinct().sortedDescending()

    /** Most days first (then most vertical). Days with no mountain are grouped under "Unknown mountain". */
    fun byMountain(days: List<DayStat>): List<MountainTotals> =
        days.groupBy { it.mountainKey.ifBlank { UNKNOWN_KEY } }
            .map { (key, list) ->
                val name = list.firstOrNull { it.mountainName.isNotBlank() }?.mountainName ?: "Unknown mountain"
                MountainTotals(key, name, totals(list), list.minOf { it.date }, list.maxOf { it.date })
            }
            .sortedWith(compareByDescending<MountainTotals> { it.totals.days }.thenByDescending { it.totals.verticalM })

    fun records(days: List<DayStat>): Records {
        val withRuns = days.filter { it.stats.runCount > 0 }
        return Records(
            topSpeed = withRuns.maxByOrNull { it.stats.topSpeed },
            mostVertical = withRuns.maxByOrNull { it.stats.verticalM },
            mostRuns = withRuns.maxByOrNull { it.stats.runCount },
            longestRun = withRuns.maxByOrNull { it.stats.longestRunM },
            biggestDrop = withRuns.maxByOrNull { it.stats.biggestDropM },
            longestDay = withRuns.maxByOrNull { it.stats.elapsedMs },
            steepest = withRuns.maxByOrNull { it.stats.steepestDeg },
        )
    }

    /** Running total of vertical across days, oldest first. */
    fun cumulativeVertical(days: List<DayStat>): List<Pair<LocalDate, Double>> {
        var sum = 0.0
        return days.sortedBy { it.startTime }.map { sum += it.stats.verticalM; it.date to sum }
    }

    /** Fraction of the goal reached, 0..1+, or null when no goal is set. */
    fun progress(value: Double, goal: Double): Double? = if (goal <= 0) null else value / goal

    const val UNKNOWN_KEY = "unknown"
}
