package com.naryzach.skilog.core

import java.util.Random
import org.junit.Assert.assertTrue
import org.junit.Test

/** Random days with varied lifts, queues, rests and noise; the run and lift counts should come out right almost every time. */
class SegmenterFuzzTest {

    private class Result(val laps: Int, val runs: Int, val lifts: Int, val vertical: Double, val expectedVertical: Double)

    private fun randomDay(seed: Long, altNoise: Double, posNoise: Double, withSpeed: Boolean): Result {
        val r = Random(seed)
        val day = SimDay(seed = seed, altNoise = altNoise, positionNoise = posNoise, withSpeed = withSpeed)
        day.rest(30 + r.nextInt(120))
        val laps = 5 + r.nextInt(8)
        var vertical = 0.0
        repeat(laps) {
            val rise = 120.0 + r.nextInt(380)
            vertical += rise
            day.queue(10 + r.nextInt(150))
                .lift(rise, speed = 1.8 + r.nextDouble() * 4.5, pitch = 0.25 + r.nextDouble() * 0.3)
                .rest(5 + r.nextInt(120))
                .run(rise, avgSpeed = 5.0 + r.nextDouble() * 9.0, slopeDeg = 9.0 + r.nextDouble() * 18.0, weave = 10.0 + r.nextDouble() * 30.0)
                .rest(5 + r.nextInt(200))
            if (r.nextInt(6) == 0) day.flat(40 + r.nextInt(100), speed = 1.2 + r.nextDouble() * 1.5)
        }
        day.rest(120)
        val a = Segmenter.analyze(day.track())
        return Result(
            laps, a.segments.count { it.type == SegmentType.RUN }, a.segments.count { it.type == SegmentType.LIFT },
            a.stats.verticalM, vertical,
        )
    }

    private fun report(name: String, results: List<Result>): Pair<Int, String> {
        val bad = results.withIndex().filter { (_, r) -> r.runs != r.laps || r.lifts != r.laps }
        val worstVert = results.maxOf { kotlin.math.abs(it.vertical - it.expectedVertical) / it.expectedVertical }
        return bad.size to "$name: ${bad.size}/${results.size} days with a wrong count (" +
            bad.take(5).joinToString { (i, r) -> "seed ${i + 1}: laps ${r.laps}, runs ${r.runs}, lifts ${r.lifts}" } +
            "); worst vertical error ${"%.0f".format(worstVert * 100)}%"
    }

    @Test fun barometerAltitude() {
        val (bad, text) = report("baro", (1L..60L).map { randomDay(it, altNoise = 0.8, posNoise = 2.0, withSpeed = true) })
        println(text)
        assertTrue(text, bad <= 1)
    }

    @Test fun gpsOnlyAltitude() {
        val (bad, text) = report("gps-only", (1L..60L).map { randomDay(it, altNoise = 4.0, posNoise = 3.0, withSpeed = true) })
        println(text)
        assertTrue(text, bad <= 3)
    }

    @Test fun gpxStyleWithoutSpeed() {
        val (bad, text) = report("no-speed", (1L..60L).map { randomDay(it, altNoise = 3.0, posNoise = 2.5, withSpeed = false) })
        println(text)
        assertTrue(text, bad <= 4)
    }

    @Test fun verticalIsAccurate() {
        val results = (1L..40L).map { randomDay(it, altNoise = 0.8, posNoise = 2.0, withSpeed = true) }
        for (r in results) assertTrue("vertical ${r.vertical} vs ${r.expectedVertical}", kotlin.math.abs(r.vertical - r.expectedVertical) / r.expectedVertical < 0.08)
    }
}
