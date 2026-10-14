package com.naryzach.skilog.core

import kotlin.math.atan2
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

enum class SegmentType(val label: String) {
    RUN("Run"),
    LIFT("Lift"),

    /** Going up under your own power (skinning, hiking, a slow tow). Not counted as a lift. */
    CLIMB("Climb"),

    /** Standing around, queueing, walking about, traversing the flat. */
    REST("Rest");

    companion object {
        fun fromName(name: String): SegmentType = entries.firstOrNull { it.name == name } ?: REST
    }
}

/** What the person is doing right now (shown live and in the notification). */
enum class Activity(val label: String) {
    SKIING("Skiing"),
    LIFT("On the lift"),
    CLIMBING("Climbing"),
    RESTING("Resting"),
    MOVING("Moving"),
}

enum class Sensitivity(val label: String, val blurb: String) {
    LOW("Fewer, bigger runs", "Ignores anything under about 40 m of vertical. Good for GPS-only phones."),
    NORMAL("Balanced", "Counts runs of about 20 m of vertical or more."),
    HIGH("Short runs too", "Counts runs down to about 10 m, such as bunny hills and park laps."),
}

data class SegmenterConfig(
    val maxAccuracyM: Double = 40.0,
    val maxJumpSpeed: Double = 60.0,
    val altHalfWindowMs: Long = 3_000,
    val vsHalfWindowMs: Long = 5_000,
    val speedHalfWindowMs: Long = 2_500,
    val restSpeed: Double = 0.8,
    /** Skinning or hiking is slower than a walk to the lift, so climbs use a lower "standing still" speed. */
    val climbRestSpeed: Double = 0.3,
    val legProminenceM: Double = 15.0,
    val minRunVerticalM: Double = 20.0,
    val minRunDurationMs: Long = 15_000,
    val minRunAvgSpeed: Double = 1.5,
    val minLiftVerticalM: Double = 30.0,
    val minClimbVerticalM: Double = 15.0,
    val liftMinAvgSpeed: Double = 1.3,
    /** Slower than this a rise is not a lift (the wander round a top station, a magic carpet) - real chairs and gondolas climb at 0.3 m/s or more. */
    val liftMinVerticalSpeed: Double = 0.12,
    val climbMinVerticalSpeed: Double = 0.05,
    val liftTrimVs: Double = 0.2,
    val restSplitMs: Long = 150_000,
    val gapSplitMs: Long = 300_000,
    val minRestMs: Long = 15_000,
    val rideDownMinVerticalM: Double = 80.0,
) {
    companion object {
        fun forSensitivity(s: Sensitivity): SegmenterConfig = when (s) {
            Sensitivity.LOW -> SegmenterConfig(legProminenceM = 25.0, minRunVerticalM = 40.0, minLiftVerticalM = 60.0, minClimbVerticalM = 30.0)
            Sensitivity.NORMAL -> SegmenterConfig()
            Sensitivity.HIGH -> SegmenterConfig(legProminenceM = 8.0, minRunVerticalM = 10.0, minLiftVerticalM = 12.0, minClimbVerticalM = 8.0, minRunDurationMs = 8_000)
        }
    }
}

/**
 * One stretch of a day. Indices point into the ORIGINAL [Track] (inclusive), so it can be drawn or exported.
 * For runs [verticalM] is the descent; for lifts and climbs it is the ascent.
 */
data class Segment(
    val type: SegmentType,
    val startIdx: Int,
    val endIdx: Int,
    val startTime: Long,
    val endTime: Long,
    val distanceM: Double,
    val verticalM: Double,
    val startAlt: Double,
    val endAlt: Double,
    val maxSpeed: Double,
    val avgSpeed: Double,
    val movingMs: Long,
    val avgSlopeDeg: Double,
    val maxSlopeDeg: Double,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double,
) {
    val durationMs: Long get() = endTime - startTime
}

data class SessionStats(
    val runCount: Int = 0,
    val liftCount: Int = 0,
    val climbCount: Int = 0,
    /** Distance skied (runs only). */
    val distanceM: Double = 0.0,
    /** Total descent on runs. */
    val verticalM: Double = 0.0,
    /** Total ascent on lifts and climbs. */
    val liftVerticalM: Double = 0.0,
    val topSpeed: Double = 0.0,
    /** Distance / moving time on runs. */
    val avgSpeed: Double = 0.0,
    val maxAlt: Double = 0.0,
    val minAlt: Double = 0.0,
    val runMs: Long = 0,
    val liftMs: Long = 0,
    val restMs: Long = 0,
    val longestRunM: Double = 0.0,
    val biggestDropM: Double = 0.0,
    val steepestDeg: Double = 0.0,
    /** Everything the phone travelled, runs + lifts + walking. */
    val trackDistanceM: Double = 0.0,
    val elapsedMs: Long = 0,
)

data class Analysis(
    val segments: List<Segment>,
    val stats: SessionStats,
    val activity: Activity,
    /** Latest ground speed (m/s), lightly smoothed. */
    val currentSpeed: Double,
    val currentAlt: Double,
    val acceptedFixes: Int,
    /** False when the track carries no altitude at all, so runs and lifts cannot be told apart. */
    val hasAltitude: Boolean,
) {
    companion object {
        val EMPTY = Analysis(emptyList(), SessionStats(), Activity.RESTING, 0.0, 0.0, 0, true)
    }
}

/**
 * Splits a GPS track into runs, lifts, climbs and rests. A pure function of the track, so the live notification,
 * the saved day, an imported GPX file and a "re-analyse" all give the same answer.
 *
 * How it works: the altitude is smoothed and cut into rising and falling legs wherever it reverses by more than
 * [SegmenterConfig.legProminenceM] (a lift is a rising leg, a run a falling one). Standing-still stretches are
 * trimmed off the ends of each leg, falling legs are split where somebody stopped for a long time, and each leg is
 * then judged on vertical, duration and speed.
 */
object Segmenter {

    fun analyze(track: Track, cfg: SegmenterConfig = SegmenterConfig()): Analysis {
        val c = Cleaned.from(track, cfg)
        if (c.n < 3) return Analysis.EMPTY.copy(acceptedFixes = c.n, hasAltitude = c.hasAltitude)
        val ctx = Context(c, cfg)

        val legs = zigzag(ctx.altS, cfg.legProminenceM)
        val classified = ArrayList<Piece>()
        for (leg in legs) {
            when (leg.dir) {
                -1 -> splitPieces(ctx, leg.a, leg.b, splitOnRest = true).forEach { classifyDown(ctx, it.first, it.second)?.let(classified::add) }
                1 -> splitPieces(ctx, leg.a, leg.b, splitOnRest = false).forEach { classifyUp(ctx, it.first, it.second)?.let(classified::add) }
            }
        }
        classified.sortBy { it.a }

        val segments = ArrayList<Segment>()
        var next = 0
        for (p in classified) {
            if (p.a > next) addRest(ctx, next, p.a - 1, segments)
            segments += ctx.build(p.type, p.a, p.b)
            next = p.b + 1
        }
        if (next < c.n) addRest(ctx, next, c.n - 1, segments)

        val stats = statsOf(ctx, segments)
        val last = c.n - 1
        return Analysis(
            segments = segments,
            stats = stats,
            activity = activityAt(ctx, segments, last),
            currentSpeed = ctx.spdLight[last],
            currentAlt = ctx.altS[last],
            acceptedFixes = c.n,
            hasAltitude = c.hasAltitude,
        )
    }

    // ---- cleaning ----------------------------------------------------------------------------

    internal class Cleaned(
        val n: Int,
        val orig: IntArray,
        val t: LongArray,
        val lat: DoubleArray,
        val lon: DoubleArray,
        val alt: DoubleArray,
        val spd: DoubleArray,
        val hasAltitude: Boolean,
    ) {
        companion object {
            fun from(track: Track, cfg: SegmenterConfig): Cleaned {
                val keep = IntArray(track.size)
                var k = 0
                var rejects = 0
                for (i in 0 until track.size) {
                    val t = track.t[i]
                    val acc = track.acc[i]
                    if (!acc.isNaN() && acc > cfg.maxAccuracyM) continue
                    if (track.lat[i].isNaN() || track.lon[i].isNaN()) continue
                    if (k > 0) {
                        val p = keep[k - 1]
                        if (t <= track.t[p]) continue
                        val dtS = (t - track.t[p]) / 1000.0
                        val d = Geo.distance(track.lat[p], track.lon[p], track.lat[i], track.lon[i])
                        // a teleport: far too fast to be real. Skip it, unless we keep skipping (then the earlier fix was the bad one).
                        if (d > 30.0 && d / dtS > cfg.maxJumpSpeed && rejects < 5) { rejects++; continue }
                    }
                    rejects = 0
                    keep[k++] = i
                }
                val t = LongArray(k) { track.t[keep[it]] }
                val lat = DoubleArray(k) { track.lat[keep[it]] }
                val lon = DoubleArray(k) { track.lon[keep[it]] }
                val spd = DoubleArray(k) { track.speed[keep[it]] }
                val alt = DoubleArray(k) { track.alt[keep[it]] }
                // fill gaps in altitude from the nearest known value
                val firstKnown = alt.indexOfFirst { !it.isNaN() }
                val has = firstKnown >= 0
                if (has) {
                    var prev = alt[firstKnown]
                    for (i in 0 until k) { if (alt[i].isNaN()) alt[i] = prev else prev = alt[i] }
                } else alt.fill(0.0)
                return Cleaned(k, keep.copyOf(k), t, lat, lon, alt, spd, has)
            }
        }
    }

    // ---- derived signals ---------------------------------------------------------------------

    internal class Context(val c: Cleaned, val cfg: SegmenterConfig) {
        val n = c.n
        val altS = windowMean(c.t, c.alt, cfg.altHalfWindowMs)
        val vs = windowSlope(c.t, altS, cfg.vsHalfWindowMs)
        val hs: DoubleArray
        val spdLight: DoubleArray

        /** Per-fix speed before any smoothing (the GPS chip's own, or from lightly smoothed positions), for judging how steady a ride is. */
        val rawSpeed: DoubleArray
        val rest: BooleanArray
        val restLow: BooleanArray

        /** [rest] with short bursts of apparent movement inside a long stand-still filled in (for spotting long rests). */
        val restClosed: BooleanArray

        /** Horizontal distance covered between sample i-1 and i. */
        val step = DoubleArray(n)

        init {
            val doppler = dopplerUsable()
            val moveSpeed: DoubleArray
            if (doppler) {
                val filled = DoubleArray(n) { if (c.spd[it].isNaN()) 0.0 else c.spd[it] }
                hs = windowMean(c.t, filled, cfg.speedHalfWindowMs)
                // a median, so one bogus fix can't become the day's top speed
                spdLight = windowMedian(c.t, filled, 2_000)
                // The GPS chip's Doppler speed is far steadier than differencing positions, which jitter by a few metres
                for (i in 1 until n) {
                    val dt = (c.t[i] - c.t[i - 1]) / 1000.0
                    step[i] = if (dt <= 5.0) 0.5 * (filled[i - 1] + filled[i]) * dt
                    else Geo.distance(c.lat[i - 1], c.lon[i - 1], c.lat[i], c.lon[i])
                }
                moveSpeed = windowMedian(c.t, filled, 3_000)
                rawSpeed = filled
            } else {
                // no speed from the GPS chip (e.g. a GPX file): positions jitter by a few metres, which differencing turns into
                // phantom speed, so smooth them first
                val sLat = windowMean(c.t, c.lat, 2_000)
                val sLon = windowMean(c.t, c.lon, 2_000)
                hs = displacementSpeed(c.t, sLat, sLon, cfg.speedHalfWindowMs + 1_500)
                spdLight = displacementSpeed(c.t, sLat, sLon, 2_000)
                for (i in 1 until n) step[i] = Geo.distance(sLat[i - 1], sLon[i - 1], sLat[i], sLon[i])
                moveSpeed = windowMedian(c.t, spdLight, 3_000)
                rawSpeed = spdLight
            }
            // "standing still" is decided on a median, so a stray spike (indoors at the lodge, say) can't make a lunch look like skiing
            rest = BooleanArray(n) { moveSpeed[it] < cfg.restSpeed }
            // displacement-based speeds jitter a little even when standing still, so the climb threshold needs more headroom
            val low = if (doppler) cfg.climbRestSpeed else cfg.climbRestSpeed + 0.2
            restLow = BooleanArray(n) { moveSpeed[it] < low }
            restClosed = closeBlips(rest, c.t, 6_000L)
        }

        /**
         * Is the GPS chip's speed worth trusting? Normally yes, but a few phones and every mock-location app report a speed of
         * zero while the position moves, so when the speed adds up to far less than the distance the positions cover, ignore it.
         */
        private fun dopplerUsable(): Boolean {
            if (c.spd.count { !it.isNaN() }.toDouble() / max(1, n) < 0.8) return false
            var integrated = 0.0
            var sparse = 0.0
            var last = 0
            for (i in 1 until n) {
                val dt = (c.t[i] - c.t[i - 1]) / 1000.0
                if (dt <= 5.0) integrated += 0.5 * ((if (c.spd[i - 1].isNaN()) 0.0 else c.spd[i - 1]) + (if (c.spd[i].isNaN()) 0.0 else c.spd[i])) * dt
                if (c.t[i] - c.t[last] >= 10_000) { sparse += Geo.distance(c.lat[last], c.lon[last], c.lat[i], c.lon[i]); last = i }
            }
            return !(sparse > 300.0 && integrated < 0.25 * sparse)
        }

        /** 3D length of the path between two indices. */
        fun pathLength(a: Int, b: Int): Double {
            var s = 0.0
            for (i in a + 1..b) {
                val v = altS[i] - altS[i - 1]
                s += sqrt(step[i] * step[i] + v * v)
            }
            return s
        }

        fun movingMs(a: Int, b: Int, still: BooleanArray = rest): Long {
            var ms = 0L
            for (i in a + 1..b) if (!still[i]) ms += min(c.t[i] - c.t[i - 1], 10_000L)
            return ms
        }

        /** Mean smoothed ground speed over the samples that are not standing still. Robust where distance / time is not. */
        fun meanMovingSpeed(a: Int, b: Int, still: BooleanArray = rest): Double {
            var sum = 0.0
            var count = 0
            for (i in a..b) if (!still[i]) { sum += hs[i]; count++ }
            return if (count == 0) 0.0 else sum / count
        }

        /** Length of the path sampled every 10 s or so, which ignores GPS jitter (it only matters for "is this straight?"). */
        fun sparsePath(a: Int, b: Int): Double {
            var s = 0.0
            var last = a
            for (i in a + 1..b) if (c.t[i] - c.t[last] >= 10_000 || i == b) {
                s += Geo.distance(c.lat[last], c.lon[last], c.lat[i], c.lon[i]); last = i
            }
            return s
        }

        fun build(type: SegmentType, a: Int, b: Int): Segment {
            var dist = 0.0
            var horizontal = 0.0
            var maxSp = 0.0
            var maxSlope = 0.0
            for (i in a..b) {
                if (i > a) {
                    val v = altS[i] - altS[i - 1]
                    dist += sqrt(step[i] * step[i] + v * v)
                    horizontal += step[i]
                }
                if (spdLight[i] <= 60.0) maxSp = max(maxSp, spdLight[i])
                if (type == SegmentType.RUN && hs[i] >= 2.0 && vs[i] < 0) maxSlope = max(maxSlope, Math.toDegrees(atan2(-vs[i], hs[i])))
            }
            val moving = movingMs(a, b, if (type == SegmentType.CLIMB) restLow else rest)
            val (down, up) = deadbandChange(altS, a, b, 3.0)
            val vertical = when (type) {
                SegmentType.RUN -> down
                SegmentType.LIFT, SegmentType.CLIMB -> up
                SegmentType.REST -> 0.0
            }
            val avg = if (moving > 0) dist / (moving / 1000.0) else 0.0
            val slope = if (type == SegmentType.RUN && horizontal > 1.0) Math.toDegrees(atan2(down, horizontal)) else 0.0
            return Segment(
                type = type, startIdx = c.orig[a], endIdx = c.orig[b], startTime = c.t[a], endTime = c.t[b],
                distanceM = dist, verticalM = vertical, startAlt = altS[a], endAlt = altS[b],
                maxSpeed = maxSp, avgSpeed = avg, movingMs = moving, avgSlopeDeg = slope, maxSlopeDeg = maxSlope,
                startLat = c.lat[a], startLon = c.lon[a], endLat = c.lat[b], endLon = c.lon[b],
            )
        }
    }

    /** Total descent and ascent, ignoring wobbles smaller than [dead] metres (so sensor noise does not add up). */
    internal fun deadbandChange(alt: DoubleArray, a: Int, b: Int, dead: Double): Pair<Double, Double> {
        var ref = alt[a]
        var down = 0.0
        var up = 0.0
        for (i in a + 1..b) {
            val d = alt[i] - ref
            if (d >= dead) { up += d; ref = alt[i] } else if (d <= -dead) { down -= d; ref = alt[i] }
        }
        return down to up
    }

    // ---- legs ---------------------------------------------------------------------------------

    internal data class Leg(val a: Int, val b: Int, val dir: Int)

    /** Cuts a series into rising (+1), falling (-1) and flat (0) legs; a reversal must exceed [p] to count. */
    internal fun zigzag(alt: DoubleArray, p: Double): List<Leg> {
        val n = alt.size
        if (n == 0) return emptyList()
        val out = ArrayList<Leg>()
        var hi = 0
        var lo = 0
        var dir = 0
        var start = 0
        for (i in 1 until n) {
            val a = alt[i]
            when (dir) {
                0 -> {
                    if (a > alt[hi]) hi = i
                    if (a < alt[lo]) lo = i
                    if (alt[hi] - alt[lo] >= p) {
                        if (hi > lo) {
                            if (lo > 0) out += Leg(0, lo, 0)
                            start = lo; dir = 1
                        } else {
                            if (hi > 0) out += Leg(0, hi, 0)
                            start = hi; dir = -1
                        }
                    }
                }
                1 -> {
                    if (a >= alt[hi]) hi = i
                    else if (alt[hi] - a >= p) { out += Leg(start, hi, 1); start = hi; dir = -1; lo = i }
                }
                else -> {
                    if (a <= alt[lo]) lo = i
                    else if (a - alt[lo] >= p) { out += Leg(start, lo, -1); start = lo; dir = 1; hi = i }
                }
            }
        }
        when (dir) {
            0 -> out += Leg(0, n - 1, 0)
            1 -> { out += Leg(start, hi, 1); if (hi < n - 1) out += Leg(hi, n - 1, 0) }
            else -> { out += Leg(start, lo, -1); if (lo < n - 1) out += Leg(lo, n - 1, 0) }
        }
        return out
    }

    /**
     * Cuts a leg wherever the track has a big hole in time, and (for runs) wherever somebody stood still for a long
     * time, so lunch at a mid-mountain lodge ends one run and the next begins. Returns inclusive index pairs.
     */
    private fun splitPieces(ctx: Context, a: Int, b: Int, splitOnRest: Boolean): List<Pair<Int, Int>> {
        val t = ctx.c.t
        val cuts = ArrayList<Pair<Int, Int>>() // (last index of the piece before, first index of the piece after)
        var i = a
        while (i < b) {
            if (t[i + 1] - t[i] >= ctx.cfg.gapSplitMs) { cuts += i to i + 1; i++; continue }
            if (splitOnRest && ctx.restClosed[i]) {
                var j = i
                while (j + 1 <= b && ctx.restClosed[j + 1] && t[j + 1] - t[j] < ctx.cfg.gapSplitMs) j++
                if (t[j] - t[i] >= ctx.cfg.restSplitMs) cuts += (i - 1) to (j + 1)
                i = if (j > i) j else i + 1 // re-visit j so a time gap right after the rest is still noticed
            } else i++
        }
        val pieces = ArrayList<Pair<Int, Int>>()
        var from = a
        for ((before, after) in cuts) {
            if (before - from >= 2) pieces += from to before
            from = after
        }
        if (b - from >= 2) pieces += from to b
        return pieces
    }

    private class Piece(val type: SegmentType, val a: Int, val b: Int)

    private fun classifyDown(ctx: Context, from: Int, to: Int): Piece? {
        var a = from
        var b = to
        while (a < b && ctx.rest[a]) a++
        while (b > a && ctx.rest[b]) b--
        if (b - a < 2) return null
        val cfg = ctx.cfg
        val drop = ctx.altS[a] - ctx.altS[b]
        val duration = ctx.c.t[b] - ctx.c.t[a]
        if (drop < cfg.minRunVerticalM || duration < cfg.minRunDurationMs) return null
        if (ctx.movingMs(a, b) <= 0) return null
        if (ctx.meanMovingSpeed(a, b) < cfg.minRunAvgSpeed) return null
        return Piece(if (looksLikeRideDown(ctx, a, b, drop)) SegmentType.LIFT else SegmentType.RUN, a, b)
    }

    /**
     * A gondola ridden back down is steady and dead straight, which skiing never is. Real runs vary their speed by 33 to 70% and
     * wander; a real gondola ride varied by 19% and was 98% straight.
     */
    private fun looksLikeRideDown(ctx: Context, a: Int, b: Int, drop: Double): Boolean {
        if (drop < ctx.cfg.rideDownMinVerticalM) return false
        // the slow stretches at the stations at each end say nothing about the ride, so judge the middle
        val margin = ((b - a) * 0.15).toInt()
        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        var maxSp = 0.0
        for (i in a + margin..b - margin) {
            if (ctx.rest[i]) continue
            val v = ctx.rawSpeed[i]
            sum += v; sumSq += v * v; count++
            maxSp = max(maxSp, ctx.hs[i])
        }
        if (count < 20) return false
        val mean = sum / count
        val sd = sqrt(max(0.0, sumSq / count - mean * mean))
        val path = ctx.sparsePath(a, b)
        val net = Geo.distance(ctx.c.lat[a], ctx.c.lon[a], ctx.c.lat[b], ctx.c.lon[b])
        val straight = if (path > 0) net / path else 0.0
        return maxSp <= 9.0 && sd / mean <= 0.25 && straight >= 0.95
    }

    private fun classifyUp(ctx: Context, from: Int, to: Int): Piece? {
        val cfg = ctx.cfg
        var a = from
        var b = to
        // first only drop the stretches where nothing moves at all, so a slow climb survives
        while (a < b && ctx.restLow[a]) a++
        while (b > a && ctx.restLow[b]) b--
        if (b - a < 2) return null
        if (ctx.movingMs(a, b, ctx.restLow) <= 0) return null
        fun climbRate(i: Int, j: Int) = (ctx.altS[j] - ctx.altS[i]) / ((ctx.c.t[j] - ctx.c.t[i]) / 1000.0).coerceAtLeast(1.0)
        if (ctx.meanMovingSpeed(a, b, ctx.restLow) >= cfg.liftMinAvgSpeed) {
            // lift-like pace: also trim the queue creep before boarding and the glide after unloading
            while (a < b && (ctx.rest[a] || ctx.vs[a] < cfg.liftTrimVs)) a++
            while (b > a && (ctx.rest[b] || ctx.vs[b] < cfg.liftTrimVs)) b--
            if (b - a < 2 || ctx.movingMs(a, b) <= 0) return null
            val rise = ctx.altS[b] - ctx.altS[a]
            return when {
                rise >= cfg.minLiftVerticalM && ctx.meanMovingSpeed(a, b) >= cfg.liftMinAvgSpeed && climbRate(a, b) >= cfg.liftMinVerticalSpeed -> Piece(SegmentType.LIFT, a, b)
                rise >= cfg.minClimbVerticalM && climbRate(a, b) >= cfg.climbMinVerticalSpeed -> Piece(SegmentType.CLIMB, a, b)
                else -> null
            }
        }
        return if (ctx.altS[b] - ctx.altS[a] >= cfg.minClimbVerticalM && climbRate(a, b) >= cfg.climbMinVerticalSpeed) Piece(SegmentType.CLIMB, a, b) else null
    }

    private fun addRest(ctx: Context, a: Int, b: Int, into: MutableList<Segment>) {
        if (b - a < 1) return
        if (ctx.c.t[b] - ctx.c.t[a] < ctx.cfg.minRestMs) return
        into += ctx.build(SegmentType.REST, a, b)
    }

    // ---- statistics ---------------------------------------------------------------------------

    private fun statsOf(ctx: Context, segments: List<Segment>): SessionStats =
        aggregate(segments, ctx.pathLength(0, ctx.n - 1), ctx.altS.max(), ctx.altS.min(), ctx.c.t[ctx.n - 1] - ctx.c.t[0])

    /** Day totals from a list of segments (also used after the person changes a segment by hand). */
    fun aggregate(segments: List<Segment>, trackDistanceM: Double, maxAlt: Double, minAlt: Double, elapsedMs: Long): SessionStats {
        var runs = 0; var lifts = 0; var climbs = 0
        var dist = 0.0; var down = 0.0; var up = 0.0
        var top = 0.0; var runMoving = 0L
        var runMs = 0L; var liftMs = 0L; var restMs = 0L
        var longest = 0.0; var biggest = 0.0; var steepest = 0.0
        for (s in segments) when (s.type) {
            SegmentType.RUN -> {
                runs++; dist += s.distanceM; down += s.verticalM; top = max(top, s.maxSpeed); runMoving += s.movingMs
                runMs += s.durationMs; longest = max(longest, s.distanceM); biggest = max(biggest, s.verticalM); steepest = max(steepest, s.maxSlopeDeg)
            }
            SegmentType.LIFT -> { lifts++; up += s.verticalM; liftMs += s.durationMs }
            SegmentType.CLIMB -> { climbs++; up += s.verticalM; liftMs += s.durationMs }
            SegmentType.REST -> restMs += s.durationMs
        }
        return SessionStats(
            runCount = runs, liftCount = lifts, climbCount = climbs,
            distanceM = dist, verticalM = down, liftVerticalM = up,
            topSpeed = top,
            avgSpeed = if (runMoving > 0) dist / (runMoving / 1000.0) else 0.0,
            maxAlt = maxAlt, minAlt = minAlt,
            runMs = runMs, liftMs = liftMs, restMs = restMs,
            longestRunM = longest, biggestDropM = biggest, steepestDeg = steepest,
            trackDistanceM = trackDistanceM,
            elapsedMs = elapsedMs,
        )
    }

    /**
     * Works out the numbers for the stretch [startIdx]..[endIdx] of [track] as if it were a [type]. Used when the person
     * says "that was actually a lift". Null when the stretch is too short to measure.
     */
    fun rebuild(track: Track, startIdx: Int, endIdx: Int, type: SegmentType, cfg: SegmenterConfig = SegmenterConfig()): Segment? {
        val c = Cleaned.from(track, cfg)
        if (c.n < 3) return null
        var a = c.orig.indexOfFirst { it >= startIdx }
        var b = c.orig.indexOfLast { it <= endIdx }
        if (a < 0 || b < 0) return null
        if (b - a < 1) return null
        a = a.coerceIn(0, c.n - 1); b = b.coerceIn(0, c.n - 1)
        return Context(c, cfg).build(type, a, b)
    }

    private fun activityAt(ctx: Context, segments: List<Segment>, i: Int): Activity {
        val hs = ctx.hs[i]
        val vs = ctx.vs[i]
        if (hs < ctx.cfg.restSpeed + 0.2) return Activity.RESTING
        if (vs <= -0.35) return Activity.SKIING
        if (vs >= 0.25 && hs >= 1.0) return if (hs >= ctx.cfg.liftMinAvgSpeed) Activity.LIFT else Activity.CLIMBING
        val last = segments.lastOrNull()
        if (last != null && ctx.c.t[i] - last.endTime <= 15_000) {
            when (last.type) {
                SegmentType.RUN -> return Activity.SKIING
                SegmentType.LIFT -> return Activity.LIFT
                else -> {}
            }
        }
        return Activity.MOVING
    }

    // ---- smoothing ----------------------------------------------------------------------------

    /** Mean of the samples within +-[halfMs] of each sample. */
    internal fun windowMean(t: LongArray, v: DoubleArray, halfMs: Long): DoubleArray {
        val n = t.size
        val pre = DoubleArray(n + 1)
        for (i in 0 until n) pre[i + 1] = pre[i] + v[i]
        val out = DoubleArray(n)
        var lo = 0
        var hi = 0
        for (i in 0 until n) {
            while (t[lo] < t[i] - halfMs) lo++
            if (hi < i) hi = i
            while (hi + 1 < n && t[hi + 1] <= t[i] + halfMs) hi++
            out[i] = (pre[hi + 1] - pre[lo]) / (hi - lo + 1)
        }
        return out
    }

    /** Rate of change per second across a +-[halfMs] window (0 when the window holds too little time to say). */
    internal fun windowSlope(t: LongArray, v: DoubleArray, halfMs: Long): DoubleArray {
        val n = t.size
        val out = DoubleArray(n)
        var lo = 0
        var hi = 0
        for (i in 0 until n) {
            while (t[lo] < t[i] - halfMs) lo++
            if (hi < i) hi = i
            while (hi + 1 < n && t[hi + 1] <= t[i] + halfMs) hi++
            val dt = t[hi] - t[lo]
            out[i] = if (dt >= halfMs / 2) (v[hi] - v[lo]) / (dt / 1000.0) else 0.0
        }
        return out
    }

    /** Fills stretches of "moving" shorter than [maxMs] that sit between two stretches of "still", so one false step does not end a rest. */
    internal fun closeBlips(still: BooleanArray, t: LongArray, maxMs: Long): BooleanArray {
        val out = still.copyOf()
        var i = 0
        val n = still.size
        while (i < n) {
            if (!still[i]) {
                var j = i
                while (j < n && !still[j]) j++
                // [i, j) is a run of movement; fill it when both sides are still and it is brief
                if (i > 0 && j < n && t[j] - t[i - 1] <= maxMs) for (k in i until j) out[k] = true
                i = j
            } else i++
        }
        return out
    }

    /** Median of the samples within +-[halfMs] of each sample: shrugs off single spikes that a mean would follow. */
    internal fun windowMedian(t: LongArray, v: DoubleArray, halfMs: Long): DoubleArray {
        val n = t.size
        val out = DoubleArray(n)
        var lo = 0
        var hi = 0
        var buf = DoubleArray(16)
        for (i in 0 until n) {
            while (t[lo] < t[i] - halfMs) lo++
            if (hi < i) hi = i
            while (hi + 1 < n && t[hi + 1] <= t[i] + halfMs) hi++
            val len = hi - lo + 1
            if (buf.size < len) buf = DoubleArray(len * 2)
            System.arraycopy(v, lo, buf, 0, len)
            java.util.Arrays.sort(buf, 0, len)
            out[i] = if (len % 2 == 1) buf[len / 2] else 0.5 * (buf[len / 2 - 1] + buf[len / 2])
        }
        return out
    }

    private fun displacementSpeed(t: LongArray, lat: DoubleArray, lon: DoubleArray, halfMs: Long): DoubleArray {
        val n = t.size
        val out = DoubleArray(n)
        var lo = 0
        var hi = 0
        for (i in 0 until n) {
            while (t[lo] < t[i] - halfMs) lo++
            if (hi < i) hi = i
            while (hi + 1 < n && t[hi + 1] <= t[i] + halfMs) hi++
            val dt = t[hi] - t[lo]
            out[i] = if (dt >= halfMs / 2) Geo.distance(lat[lo], lon[lo], lat[hi], lon[hi]) / (dt / 1000.0) else 0.0
        }
        return out
    }
}
