package com.naryzach.skilog.core

import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Compares the numbers measured from a noisy track with the same day recorded with perfect sensors
 * (the simulated path does not depend on the noise), so inflation from GPS jitter shows up directly.
 */
class SegmenterAccuracyTest {

    private fun day(noisy: Boolean, speed: Boolean, altNoise: Double, posNoise: Double) =
        (if (noisy) SimDay(seed = 21, altNoise = altNoise, positionNoise = posNoise, withSpeed = speed) else SimDay(seed = 21, altNoise = 0.0, positionNoise = 0.0, speedNoise = 0.0, withSpeed = true))
            .let { d -> repeat(6) { d.queue(40).lift(420.0).rest(30).run(420.0, avgSpeed = 8.0, slopeDeg = 12.0, weave = 30.0).rest(20) }; d.track() }

    private fun compare(label: String, speed: Boolean, altNoise: Double, posNoise: Double, distTolerance: Double, vertTolerance: Double) {
        val truth = Segmenter.analyze(day(false, true, 0.0, 0.0)).stats
        val real = Segmenter.analyze(day(true, speed, altNoise, posNoise)).stats
        val dist = real.distanceM / truth.distanceM
        val vert = real.verticalM / truth.verticalM
        val longest = real.longestRunM / truth.longestRunM
        val top = real.topSpeed / truth.topSpeed
        println("$label: runs ${real.runCount}/${truth.runCount} distance x${"%.3f".format(dist)} vertical x${"%.3f".format(vert)} longest x${"%.3f".format(longest)} top x${"%.3f".format(top)} drop ${"%.0f".format(real.biggestDropM)} vs ${"%.0f".format(truth.biggestDropM)}")
        assertTrue("$label distance x$dist", dist in (1 - distTolerance)..(1 + distTolerance))
        assertTrue("$label vertical x$vert", vert in (1 - vertTolerance)..(1 + vertTolerance))
    }

    @Test fun baroWithDoppler() = compare("baro+doppler", true, 0.8, 2.0, 0.03, 0.03)
    @Test fun gpsAltitudeWithDoppler() = compare("gps-alt+doppler", true, 3.5, 2.5, 0.03, 0.05)
    @Test fun gpxWithoutSpeed() = compare("gpx no speed", false, 3.5, 2.5, 0.08, 0.05)
}
