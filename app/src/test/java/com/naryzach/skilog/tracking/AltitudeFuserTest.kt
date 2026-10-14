package com.naryzach.skilog.tracking

import java.util.Random
import kotlin.math.abs
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AltitudeFuserTest {
    private fun pressureAt(alt: Double): Float {
        // inverse of the standard-atmosphere formula
        return (1013.25 * Math.pow(1.0 - alt / 44330.0, 5.255)).toFloat()
    }

    @Test fun formulaMatchesAndroid() {
        assertEquals(0.0, AltitudeFuser.altitudeFromPressure(1013.25), 0.001)
        assertEquals(1500.0, AltitudeFuser.altitudeFromPressure(pressureAt(1500.0).toDouble()), 0.5)
    }

    @Test fun withoutABarometerGpsPassesThrough() {
        val f = AltitudeFuser()
        assertEquals(1234.5, f.fuse(0, Float.NaN, 1234.5, 5f), 0.0)
        assertTrue(f.fuse(1000, Float.NaN, Double.NaN, Float.NaN).isNaN())
    }

    @Test fun relativeHeightFollowsTheBarometerNotNoisyGps() {
        val rnd = Random(1)
        val f = AltitudeFuser()
        var trueAlt = 1300.0
        var worstStepError = 0.0
        var prevFused = Double.NaN
        for (i in 0 until 600) {
            // 600 s of a lift going up at 1 m/s while the GPS altitude is wildly noisy
            trueAlt += 1.0
            val gps = trueAlt + rnd.nextGaussian() * 8.0 + 12.0 // also biased 12 m
            val fused = f.fuse(i * 1000L, pressureAt(trueAlt), gps, 10f)
            if (!prevFused.isNaN()) worstStepError = maxOf(worstStepError, abs((fused - prevFused) - 1.0))
            prevFused = fused
        }
        assertTrue("steps should be near 1 m, worst error $worstStepError", worstStepError < 2.0)
    }

    @Test fun absoluteAltitudeConvergesToGps() {
        val rnd = Random(2)
        val f = AltitudeFuser()
        var last = 0.0
        for (i in 0 until 1800) last = f.fuse(i * 1000L, pressureAt(1500.0), 1500.0 + 25.0 + rnd.nextGaussian() * 3.0, 6f)
        // the barometer alone would read 1500; GPS says 1525: the fused value must settle on the GPS figure
        assertEquals(1525.0, last, 3.0)
    }

    @Test fun weatherDriftIsAbsorbed() {
        val f = AltitudeFuser()
        var fused = 0.0
        // standing still at 2000 m for 2 hours while the air pressure falls ~2 hPa (looks like +17 m of altitude)
        for (i in 0 until 7200) {
            val hPa = pressureAt(2000.0) - 2.0f * i / 7200f
            fused = f.fuse(i * 1000L, hPa, 2000.0, 8f)
        }
        assertEquals(2000.0, fused, 4.0)
    }

    @Test fun poorGpsAltitudeIsIgnoredAfterTheFirstFix() {
        val f = AltitudeFuser()
        val a = f.fuse(0, pressureAt(1000.0), 1000.0, 5f)
        val b = f.fuse(1000, pressureAt(1000.0), 1400.0, 80f) // junk GPS altitude, awful accuracy
        assertEquals(a, b, 0.5)
    }

    @Test fun nonsensePressureFallsBackToGps() {
        val f = AltitudeFuser()
        assertEquals(1000.0, f.fuse(0, 0f, 1000.0, 5f), 0.0)
        assertEquals(1000.0, f.fuse(0, 5000f, 1000.0, 5f), 0.0)
    }

    @Test fun aStuckBarometerIsDroppedInFavourOfGps() {
        val f = AltitudeFuser()
        var last = 0.0
        // GPS climbs 1 m a second for 10 minutes while the pressure reading never changes
        for (i in 0 until 600) last = f.fuse(i * 1000L, pressureAt(1000.0), 1000.0 + i, 8f)
        assertEquals(1000.0 + 599, last, 3.0)
        assertTrue(f.barometerIgnored)
    }

    @Test fun aBarometerThatAgreesIsNeverDropped() {
        val rnd = Random(3)
        val f = AltitudeFuser()
        for (i in 0 until 3000) f.fuse(i * 1000L, pressureAt(1000.0 + i * 0.5), 1000.0 + i * 0.5 + rnd.nextGaussian() * 10, 12f)
        assertTrue(!f.barometerIgnored)
    }

    @Test fun theBarometerIsTriedAgainAfterAWhile() {
        val f = AltitudeFuser()
        for (i in 0 until 600) f.fuse(i * 1000L, pressureAt(1000.0), 1000.0 + i, 8f)
        assertTrue(f.barometerIgnored)
        // an hour later the pressure follows the GPS again
        var alt = 0.0
        for (i in 4000 until 4600) alt = f.fuse(i * 1000L, pressureAt(1600.0 + (i - 4000)), 1600.0 + (i - 4000), 8f)
        assertEquals(2199.0, alt, 5.0)
        assertTrue(!f.barometerIgnored)
    }
}
