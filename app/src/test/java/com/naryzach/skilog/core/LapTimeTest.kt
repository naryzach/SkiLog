package com.naryzach.skilog.core

import org.junit.Assert.assertEquals
import org.junit.Test

class LapTimeTest {
    @Test fun timesToTheHundredth() {
        assertEquals("0.00", Units.lapTime(0))
        assertEquals("41.37", Units.lapTime(41_370))
        assertEquals("41.37", Units.lapTime(41_366)) // rounds
        assertEquals("59.99", Units.lapTime(59_990))
        assertEquals("1:00.00", Units.lapTime(60_000))
        assertEquals("1:12.05", Units.lapTime(72_050))
        assertEquals("12:03.40", Units.lapTime(723_400))
        assertEquals("0.00", Units.lapTime(-5))
    }

    @Test fun deltas() {
        assertEquals("+0.42 s", Units.lapDelta(420))
        assertEquals("-1.30 s", Units.lapDelta(-1_300))
        assertEquals("0.00 s", Units.lapDelta(0))
        assertEquals("+62.00 s", Units.lapDelta(62_000))
    }
}
