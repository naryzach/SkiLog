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

    // Heavenly, on a 1440 x 3168 phone showing the whole mountain at about 13 m a pixel: the box on screen is 18.7 km by 41 km
    private val lat = 38.93
    private val widthDeg = 18_700.0 / 111_320.0 / kotlin.math.cos(Math.toRadians(lat))
    private val heightDeg = 41_200.0 / 111_320.0

    @Test
    fun aTallScreenNeedsMoreThanTheNineByNineTilesThatOnceCappedTheMap() {
        val z = TileMath.zoomForScale(13.0, lat)
        val r = TileMath.rangeCovering(lat - heightDeg / 2, lat + heightDeg / 2, -119.94 - widthDeg / 2, -119.94 + widthDeg / 2, z, maxTiles = 1000)
        assertEquals(z, r.z)
        assertTrue("rows ${r.maxY - r.minY + 1}", r.maxY - r.minY + 1 > 9)
    }

    @Test
    fun theRangeCoversTheWholeBoxAtTheChosenZoom() {
        val z = TileMath.zoomForScale(13.0, lat)
        val minLat = lat - heightDeg / 2; val maxLat = lat + heightDeg / 2
        val minLon = -119.94 - widthDeg / 2; val maxLon = -119.94 + widthDeg / 2
        val r = TileMath.rangeCovering(minLat, maxLat, minLon, maxLon, z, maxTiles = 1000)
        // the tiles' own edges reach beyond every side of the box
        assertTrue(TileMath.tileXToLon(r.minX, r.z) <= minLon && TileMath.tileXToLon(r.maxX + 1, r.z) >= maxLon)
        assertTrue(TileMath.tileYToLat(r.minY, r.z) >= maxLat && TileMath.tileYToLat(r.maxY + 1, r.z) <= minLat)
    }

    @Test
    fun tooManyTilesStepsDownToAZoomWhoseTilesAreBigger() {
        val z = TileMath.zoomForScale(13.0, lat)
        val r = TileMath.rangeCovering(lat - heightDeg / 2, lat + heightDeg / 2, -119.94 - widthDeg / 2, -119.94 + widthDeg / 2, z, maxTiles = 40)
        assertTrue(r.z < z)
        assertTrue(r.count <= 40)
    }

    @Test
    fun theZoomNeverGoesBelowTheFloorEvenIfTheBoxIsHuge() {
        val r = TileMath.rangeCovering(-60.0, 60.0, -170.0, 170.0, zoom = 14, maxTiles = 4, minZoom = 10)
        assertEquals(10, r.z)
    }
}

