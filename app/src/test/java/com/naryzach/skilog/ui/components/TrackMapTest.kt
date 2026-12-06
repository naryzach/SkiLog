package com.naryzach.skilog.ui.components

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import com.naryzach.skilog.core.TerrainBounds
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

class TrackMapTest {

    @Test
    fun geometryStaysEqualWhenLiveTrackGrowsInsideTerrainBounds() {
        val bounds = TerrainBounds(46.90, 46.96, -121.52, -121.44)
        val line1 = listOf(MapLine(doubleArrayOf(46.93, 46.931), doubleArrayOf(-121.48, -121.479), Color.Blue))
        val line2 = listOf(MapLine(doubleArrayOf(46.93, 46.931, 46.932), doubleArrayOf(-121.48, -121.479, -121.478), Color.Blue))

        val g1 = MapGeometry.build(line1, bounds, 1080f, 2000f, 18f)
        val g2 = MapGeometry.build(line2, bounds, 1080f, 2000f, 18f)

        assertNotNull(g1)
        assertEquals(g1, g2)
    }

    @Test
    fun remapViewportPreservesGeographicCenterAndScaleWhenBoundsGrow() {
        val w = 1080f
        val h = 2000f
        val prev = MapGeometry.build(
            lines = listOf(MapLine(doubleArrayOf(46.92, 46.94), doubleArrayOf(-121.50, -121.46), Color.Blue)),
            terrainBounds = null,
            w = w,
            h = h,
            margin = 18f,
        )!!
        val next = MapGeometry.build(
            lines = listOf(MapLine(doubleArrayOf(46.91, 46.95), doubleArrayOf(-121.51, -121.45), Color.Blue)),
            terrainBounds = null,
            w = w,
            h = h,
            margin = 18f,
        )!!

        // User zoomed in 6x centered on (46.935, -121.475)
        val targetLat = 46.935
        val targetLon = -121.475
        val oldZoom = 6f
        val oldPt = prev.project(targetLat, targetLon)
        val oldPan = Offset(w / 2f - oldPt.x * oldZoom, h / 2f - oldPt.y * oldZoom)

        val (newZoom, newPan) = remapViewport(prev, next, w, h, oldZoom, oldPan)

        // Ground scale (metres per pixel) must match
        assertEquals(prev.metresPerPx / oldZoom, next.metresPerPx / newZoom, 1e-4)

        // Screen center must still project to the exact same geographic coordinates
        val (remappedLat, remappedLon) = next.unproject((w / 2f - newPan.x) / newZoom, (h / 2f - newPan.y) / newZoom)
        assertEquals(targetLat, remappedLat, 1e-6)
        assertEquals(targetLon, remappedLon, 1e-6)
    }
}
