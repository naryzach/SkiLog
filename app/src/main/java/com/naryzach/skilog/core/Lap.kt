package com.naryzach.skilog.core

import kotlin.math.atan2
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/** Everything measured about one fast lap. */
data class LapStats(
    val startTime: Long,
    val endTime: Long,
    val distanceM: Double,
    /** Descent from start to finish (negative if the lap went up). */
    val verticalM: Double,
    /** Distance over the full lap time. */
    val avgSpeed: Double,
    val topSpeed: Double,
    val avgSlopeDeg: Double,
    val maxSlopeDeg: Double,
    /** Peak total acceleration in g (1.0 is standing still); null when the phone's motion sensor wasn't recorded. */
    val maxG: Double?,
    /** GPS fixes per second the phone really delivered during the lap. */
    val fixHz: Double,
    /** Fewest satellites used in any fix, -1 if not recorded. */
    val minSats: Int,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double,
    val startAlt: Double,
    val endAlt: Double,
    /** Time from the start at 25%, 50%, 75% and 100% of the way down (or of the distance on a flat lap), in milliseconds. */
    val splitsMs: List<Long>,
) {
    val durationMs: Long get() = endTime - startTime
}

/**
 * A lap resampled every [stepM] meters along the way, so two laps of the same course can be laid on top of each other:
 * how far, how long it took to get there, how fast, how high and how many g.
 */
class LapProfile(
    val stepM: Double,
    val distance: DoubleArray,
    /** Seconds since the start of the lap. */
    val timeS: DoubleArray,
    val speed: DoubleArray,
    val alt: DoubleArray,
    /** NaN where unknown. */
    val g: DoubleArray,
) {
    val size: Int get() = distance.size
    val lengthM: Double get() = distance.lastOrNull() ?: 0.0
}

/** One lap's place on the map, for working out which laps are the same course. */
data class CourseLap(
    val id: Long,
    val startTime: Long,
    val durationMs: Long,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double,
    val verticalM: Double,
)

object Courses {
    const val START_TOLERANCE_M = 40.0
    const val END_TOLERANCE_M = 60.0

    /** Laps that start and finish in about the same places and drop about the same height are the same course. */
    fun same(a: CourseLap, b: CourseLap): Boolean {
        if (Geo.distance(a.startLat, a.startLon, b.startLat, b.startLon) > START_TOLERANCE_M) return false
        if (Geo.distance(a.endLat, a.endLon, b.endLat, b.endLon) > END_TOLERANCE_M) return false
        val tolerance = max(10.0, 0.15 * max(kotlin.math.abs(a.verticalM), kotlin.math.abs(b.verticalM)))
        return kotlin.math.abs(a.verticalM - b.verticalM) <= tolerance
    }

    /**
     * Groups laps into courses. Each group is sorted fastest first; the groups with most laps come first. A lap is compared
     * with the oldest lap of a group, so a course does not slowly drift as laps are added.
     */
    fun group(laps: List<CourseLap>): List<List<CourseLap>> {
        val groups = ArrayList<MutableList<CourseLap>>()
        for (lap in laps.sortedBy { it.startTime }) {
            val home = groups.firstOrNull { same(it.first(), lap) }
            if (home != null) home += lap else groups += mutableListOf(lap)
        }
        return groups
            .map { g -> g.sortedBy { it.durationMs } }
            .sortedWith(compareByDescending<List<CourseLap>> { it.size }.thenByDescending { g -> g.maxOf { it.startTime } })
    }
}

object Laps {
    private const val PAD_MS = 5_000L
    private const val MIN_LAP_MS = 3_000L

    /** Measures the stretch of [track] between [startMs] and [endMs]. Null when there are too few fixes to say anything. */
    fun measure(track: Track, startMs: Long, endMs: Long, cfg: SegmenterConfig = SegmenterConfig()): LapStats? {
        val p = prepare(track, startMs, endMs, cfg) ?: return null
        val c = p.ctx.c
        val lo = p.lo
        val hi = p.hi
        val duration = endMs - startMs

        var horizontal = 0.0
        for (i in lo + 1..hi) horizontal += p.ctx.step[i]
        val distance = p.cum[hi]
        val drop = p.ctx.altS[lo] - p.ctx.altS[hi]

        var top = 0.0
        var maxSlope = 0.0
        for (i in lo..hi) {
            top = max(top, p.v[i])
            if (p.ctx.hs[i] >= 2.0 && p.ctx.vs[i] < 0) maxSlope = max(maxSlope, Math.toDegrees(atan2(-p.ctx.vs[i], p.ctx.hs[i])))
        }

        var maxG: Double? = null
        p.sub.gForce?.let { col ->
            var best = Float.NaN
            for (i in lo..hi) { val g = col[c.orig[i]]; if (!g.isNaN() && (best.isNaN() || g > best)) best = g }
            if (!best.isNaN()) maxG = best.toDouble()
        }

        var minSats = -1
        p.sub.sats?.let { col ->
            for (i in lo..hi) { val s = col[c.orig[i]].toInt(); if (s >= 0 && (minSats < 0 || s < minSats)) minSats = s }
        }

        val dts = (lo + 1..hi).map { c.t[it] - c.t[it - 1] }.sorted()
        val fixHz = if (dts.isEmpty()) 0.0 else 1000.0 / max(1L, dts[dts.size / 2])

        return LapStats(
            startTime = startMs, endTime = endMs, distanceM = distance, verticalM = drop,
            avgSpeed = distance / (duration / 1000.0), topSpeed = top.coerceAtMost(60.0),
            avgSlopeDeg = if (horizontal > 1.0) Math.toDegrees(atan2(drop, horizontal)) else 0.0, maxSlopeDeg = maxSlope,
            maxG = maxG, fixHz = fixHz, minSats = minSats,
            startLat = c.lat[lo], startLon = c.lon[lo], endLat = c.lat[hi], endLon = c.lon[hi],
            startAlt = p.ctx.altS[lo], endAlt = p.ctx.altS[hi],
            splitsMs = splits(p, startMs, endMs, drop),
        )
    }

    /** The lap resampled every [stepM] meters, or null when it is too short. */
    fun profile(track: Track, startMs: Long, endMs: Long, cfg: SegmenterConfig = SegmenterConfig(), stepM: Double = 5.0): LapProfile? {
        val p = prepare(track, startMs, endMs, cfg) ?: return null
        val total = p.cum[p.hi]
        if (total < stepM * 2) return null
        val c = p.ctx.c
        val n = floor(total / stepM).toInt() + 1
        val distance = DoubleArray(n) { it * stepM }
        val timeS = DoubleArray(n)
        val speed = DoubleArray(n)
        val alt = DoubleArray(n)
        val g = DoubleArray(n) { Double.NaN }
        val gCol = p.sub.gForce
        var i = p.lo
        for (k in 0 until n) {
            val d = distance[k]
            while (i < p.hi && p.cum[i + 1] < d) i++
            // d lies between sample i and i+1
            val j = min(i + 1, p.hi)
            val span = p.cum[j] - p.cum[i]
            val f = if (span <= 1e-9) 0.0 else ((d - p.cum[i]) / span).coerceIn(0.0, 1.0)
            timeS[k] = if (k == 0) 0.0 else (lerp(c.t[i].toDouble(), c.t[j].toDouble(), f) - startMs) / 1000.0
            speed[k] = lerp(p.v[i], p.v[j], f)
            alt[k] = lerp(p.ctx.altS[i], p.ctx.altS[j], f)
            if (gCol != null) {
                val a = gCol[c.orig[i]]; val b = gCol[c.orig[j]]
                if (!a.isNaN() && !b.isNaN()) g[k] = lerp(a.toDouble(), b.toDouble(), f)
            }
        }
        return LapProfile(stepM, distance, timeS, speed, alt, g)
    }

    /** How much slower (+) or faster (-) [a] was than [b] at each meter mark, in seconds. */
    fun gap(a: LapProfile, b: LapProfile): DoubleArray {
        val n = min(a.size, b.size)
        return DoubleArray(n) { a.timeS[it] - b.timeS[it] }
    }

    // ---- internals -----------------------------------------------------------------------------------

    private class Prepared(
        val sub: Track,
        val ctx: Segmenter.Context,
        val lo: Int,
        val hi: Int,
        /** Cumulative 3D distance from the first sample of the lap, per cleaned index. */
        val cum: DoubleArray,
        /** Speed per cleaned index with single-fix spikes removed. */
        val v: DoubleArray,
    )

    private fun prepare(track: Track, startMs: Long, endMs: Long, cfg: SegmenterConfig): Prepared? {
        if (endMs - startMs < MIN_LAP_MS) return null
        val sub = track.trimmedTo(startMs - PAD_MS, endMs + PAD_MS)
        if (sub.size < 4) return null
        val ctx = Segmenter.Context(Segmenter.Cleaned.from(sub, cfg), cfg)
        val c = ctx.c
        if (c.n < 4) return null
        val lo = c.t.indexOfFirst { it >= startMs }
        val hi = c.t.indexOfLast { it <= endMs }
        if (lo < 0 || hi - lo < 2) return null
        val cum = DoubleArray(c.n)
        for (i in lo + 1..hi) {
            val dz = ctx.altS[i] - ctx.altS[i - 1]
            cum[i] = cum[i - 1] + sqrt(ctx.step[i] * ctx.step[i] + dz * dz)
        }
        val raw = ctx.rawSpeed
        val v = DoubleArray(c.n) { i ->
            // median of three: a lone bogus fix can't become the lap's top speed
            val a = raw[max(0, i - 1)]; val b = raw[i]; val d = raw[min(c.n - 1, i + 1)]
            max(min(a, b), min(max(a, b), d)).coerceIn(0.0, 80.0)
        }
        return Prepared(sub, ctx, lo, hi, cum, v)
    }

    /** Times (ms from the start) of reaching 25, 50, 75 and 100% of the descent, or of the distance when the lap is flat. */
    private fun splits(p: Prepared, startMs: Long, endMs: Long, drop: Double): List<Long> {
        val c = p.ctx.c
        val byHeight = drop >= 15.0
        val total = p.cum[p.hi]
        val out = ArrayList<Long>(4)
        for (q in 1..3) {
            val fraction = q / 4.0
            var found = -1L
            for (i in p.lo + 1..p.hi) {
                val before = if (byHeight) p.ctx.altS[p.lo] - p.ctx.altS[i - 1] else p.cum[i - 1]
                val after = if (byHeight) p.ctx.altS[p.lo] - p.ctx.altS[i] else p.cum[i]
                val target = fraction * (if (byHeight) drop else total)
                if (after >= target && after > before) {
                    val f = ((target - before) / (after - before)).coerceIn(0.0, 1.0)
                    found = (lerp(c.t[i - 1].toDouble(), c.t[i].toDouble(), f) - startMs).toLong().coerceIn(0, endMs - startMs)
                    break
                }
            }
            out += if (found >= 0) found else (endMs - startMs) * q / 4
        }
        // keep them in order even if the altitude wobbled
        for (i in 1 until out.size) if (out[i] < out[i - 1]) out[i] = out[i - 1]
        out += endMs - startMs
        return out
    }

    private fun lerp(a: Double, b: Double, f: Double) = a + (b - a) * f
}
