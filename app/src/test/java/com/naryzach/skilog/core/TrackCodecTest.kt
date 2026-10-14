package com.naryzach.skilog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test

class TrackCodecTest {
    @Test fun roundTripKeepsEverythingToSensorPrecision() {
        val src = SimDay(seed = 11).lap().lap().track()
        val bytes = TrackCodec.encode(src)
        val back = TrackCodec.decode(bytes)
        assertEquals(src.size, back.size)
        for (i in 0 until src.size step 37) {
            assertEquals(src.t[i], back.t[i])
            assertEquals(src.lat[i], back.lat[i], 1e-7)
            assertEquals(src.lon[i], back.lon[i], 1e-7)
            assertEquals(src.alt[i], back.alt[i], 0.006)
            assertEquals(src.speed[i], back.speed[i], 0.006)
            assertEquals(src.acc[i].toDouble(), back.acc[i].toDouble(), 0.06)
        }
    }

    @Test fun unknownValuesStayUnknown() {
        val b = TrackBuilder()
        b.add(1000, 47.0, -121.0)
        b.add(2000, 47.0001, -121.0001, 1500.5)
        b.add(3000, 47.0002, -121.0002, Double.NaN, 3.5, 8f)
        val back = TrackCodec.decode(TrackCodec.encode(b.build()))
        assertTrue(back.alt[0].isNaN() && back.speed[0].isNaN() && back.acc[0].isNaN())
        assertEquals(1500.5, back.alt[1], 0.01)
        assertTrue(back.alt[2].isNaN())
        assertEquals(3.5, back.speed[2], 0.01)
        assertEquals(8.0, back.acc[2].toDouble(), 0.05)
    }

    @Test fun aDayIsSmall() {
        val day = SimDay(seed = 2)
        repeat(12) { day.lap() }
        val track = day.track()
        val bytes = TrackCodec.encode(track)
        val perFix = bytes.size.toDouble() / track.size
        assertTrue("$perFix bytes per fix", perFix < 14.0)
    }

    @Test fun emptyTrackRoundTrips() {
        assertEquals(0, TrackCodec.decode(TrackCodec.encode(Track.EMPTY)).size)
    }

    @Test fun garbageIsRejected() {
        try { TrackCodec.decode(byteArrayOf(1, 2, 3, 4, 5)); fail() } catch (_: TrackCodec.FormatException) { }
        val good = TrackCodec.encode(SimDay().lap().track())
        try { TrackCodec.decode(good.copyOf(good.size / 2)); fail() } catch (_: Exception) { }
    }

    @Test fun builderIgnoresOutOfOrderFixes() {
        val b = TrackBuilder()
        b.add(2000, 1.0, 1.0); b.add(1000, 2.0, 2.0); b.add(2000, 3.0, 3.0); b.add(3000, 4.0, 4.0)
        assertEquals(2, b.size)
    }

    @Test fun trimmedToKeepsTheWindow() {
        val t = SimDay().rest(100).track()
        val cut = t.trimmedTo(t.t[20], t.t[59])
        assertEquals(40, cut.size)
    }
}
