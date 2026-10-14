package com.naryzach.skilog.core

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackExtrasTest {
    private fun richTrack(): Track {
        val b = TrackBuilder(4)
        // the first fixes have no extras, the later ones do: the builder has to back-fill and keep up as it grows
        for (i in 0 until 30) {
            val extras = i >= 10
            b.add(
                1000L * (i + 1), 47.0 + i * 1e-5, -121.0, 1500.0 - i, 5.0 + i * 0.1, 4f,
                bearingDeg = if (extras) 180f + i else Float.NaN, g = if (extras) 1f + i * 0.02f else Float.NaN, satellites = if (extras) 10 + (i % 5) else -1,
            )
        }
        return b.build()
    }

    @Test fun anOrdinaryDayHasNoExtrasAndKeepsTheSmallFormat() {
        val plain = SimDay().lap().track()
        assertFalse(plain.hasExtras)
        val bytes = TrackCodec.encode(plain)
        assertEquals('1', bytes[3].toInt().toChar())
        assertFalse(TrackCodec.decode(bytes).hasExtras)
    }

    @Test fun extrasSurviveTheCodec() {
        val src = richTrack()
        assertTrue(src.hasExtras)
        val bytes = TrackCodec.encode(src)
        assertEquals('2', bytes[3].toInt().toChar())
        assertTrue(TrackCodec.isTrack(bytes))
        val back = TrackCodec.decode(bytes)
        assertEquals(src.size, back.size)
        assertNotNull(back.bearing); assertNotNull(back.gForce); assertNotNull(back.sats)
        for (i in 0 until src.size) {
            if (i < 10) {
                assertTrue(back.bearing!![i].isNaN() && back.gForce!![i].isNaN())
                assertEquals(-1, back.sats!![i].toInt())
            } else {
                assertEquals(src.bearing!![i], back.bearing!![i], 0.06f)
                assertEquals(src.gForce!![i], back.gForce!![i], 0.006f)
                assertEquals(src.sats!![i], back.sats!![i])
            }
        }
        // the basic columns are untouched
        assertArrayEquals(src.t, back.t)
        assertEquals(src.alt[7], back.alt[7], 0.006)
    }

    @Test fun onlyTheColumnsThatExistAreStored() {
        val b = TrackBuilder()
        for (i in 0 until 20) b.add(1000L * (i + 1), 47.0, -121.0 + i * 1e-5, 1500.0, 3.0, 5f, g = 1.1f)
        val back = TrackCodec.decode(TrackCodec.encode(b.build()))
        assertNull(back.bearing)
        assertNull(back.sats)
        assertNotNull(back.gForce)
        assertEquals(1.1f, back.gForce!![5], 0.006f)
    }

    @Test fun slicingAndTrimmingCarryTheExtras() {
        val t = richTrack()
        val s = t.slice(12, 20)
        assertEquals(9, s.size)
        assertEquals(t.gForce!![12], s.gForce!![0], 0f)
        val trimmed = t.trimmedTo(t.t[15], t.t[25])
        assertEquals(11, trimmed.size)
        assertEquals(t.sats!![15], trimmed.sats!![0])
        assertEquals(t.bearing!![25], trimmed.bearing!!.last(), 0f)
    }

    @Test fun theBuilderCopiesExtrasWhenStartedFromATrack() {
        val t = richTrack()
        val again = TrackBuilder.from(t)
        again.add(1000L * 31, 47.1, -121.0, 1400.0, 5.0, 4f, bearingDeg = 200f, g = 1.4f, satellites = 12)
        val built = again.build()
        assertEquals(31, built.size)
        assertEquals(1.4f, built.gForce!!.last(), 0f)
        assertEquals(t.gForce!![20], built.gForce!![20], 0f)
    }

    @Test fun anOldVersionOneTrackStillDecodes() {
        // bytes written by the first release of the app (SKT1, six columns)
        val old = TrackCodec.encode(SimDay(seed = 9).lap().track())
        val back = TrackCodec.decode(old)
        assertTrue(back.size > 100)
        assertFalse(back.hasExtras)
    }
}
