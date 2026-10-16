package com.naryzach.skilog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.abs

class TerrainTest {

    @Test
    fun tileMathRoundTripAtEquatorAndPrimeMeridian() {
        val z = 13
        val tileX = TileMath.lonToTileX(0.0, z)
        val tileY = TileMath.latToTileY(0.0, z)

        val lon = TileMath.tileXToLon(tileX, z)
        val lat = TileMath.tileYToLat(tileY, z)

        // At zoom 13, each tile is roughly 0.04 degrees wide/high
        assertTrue("lon error too large", abs(lon - 0.0) < 0.05)
        assertTrue("lat error too large", abs(lat - 0.0) < 0.05)
    }

    @Test
    fun tileMathForWhistlerBlackcomb() {
        // Whistler coordinates: ~50.08° N, -122.95° W
        val z = 13
        val tileX = TileMath.lonToTileX(-122.95, z)
        val tileY = TileMath.latToTileY(50.08, z)

        val lonWest = TileMath.tileXToLon(tileX, z)
        val lonEast = TileMath.tileXToLon(tileX + 1, z)
        val latNorth = TileMath.tileYToLat(tileY, z)
        val latSouth = TileMath.tileYToLat(tileY + 1, z)

        assertTrue("Whistler lon inside tile", -122.95 in lonWest..lonEast)
        assertTrue("Whistler lat inside tile", 50.08 in latSouth..latNorth)
    }

    @Test
    fun selectZoomPicksAppropriateLevel() {
        assertEquals(15, TileMath.selectZoom(4_000.0))
        assertEquals(14, TileMath.selectZoom(12_000.0))
        assertEquals(13, TileMath.selectZoom(30_000.0))
        assertEquals(12, TileMath.selectZoom(50_000.0))
    }

    @Test
    fun zoomForScaleAdaptsToMetersPerPixel() {
        // At 50° latitude, overview (~12 m/px) should pick zoom 13
        assertEquals(13, TileMath.zoomForScale(12.0, 50.0))
        // Zooming in to 3 m/px should pick zoom 15
        assertEquals(15, TileMath.zoomForScale(3.0, 50.0))
        // Zooming in close to 1.5 m/px should pick zoom 16
        assertEquals(16, TileMath.zoomForScale(1.5, 50.0))
    }
}
