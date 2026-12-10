package com.naryzach.skilog.core

import androidx.compose.ui.graphics.ImageBitmap
import kotlin.math.atan
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.round
import kotlin.math.sinh
import kotlin.math.tan

enum class TerrainStyle(val label: String) {
    NONE("Clean"),
    TRAILS("Trails"),
    TOPO("Topo"),
    SATELLITE("Satellite"),
}

data class TerrainBounds(
    val minLat: Double,
    val maxLat: Double,
    val minLon: Double,
    val maxLon: Double,
) {
    val centerLat: Double get() = (minLat + maxLat) / 2.0
    val centerLon: Double get() = (minLon + maxLon) / 2.0
}

class TerrainImage(
    val bitmap: ImageBitmap,
    val bounds: TerrainBounds,
    val style: TerrainStyle,
)

/** A block of tiles at one zoom level: columns [minX]..[maxX], rows [minY]..[maxY]. */
class TileRange(val z: Int, val minX: Int, val maxX: Int, val minY: Int, val maxY: Int) {
    val count: Long get() = (maxX - minX + 1).toLong() * (maxY - minY + 1)
}

object TileMath {
    /**
     * The tiles that cover the box from ([minLat], [minLon]) to ([maxLat], [maxLon]) at [zoom], all of them. If that is more
     * than [maxTiles] (a very tall screen, say), the next coarser zoom is used, whose tiles are four times the area, and so on
     * down to [minZoom]. Dropping tiles to stay under the number would leave part of the map empty.
     */
    fun rangeCovering(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double, zoom: Int, maxTiles: Int, minZoom: Int = 10): TileRange {
        var z = zoom
        while (true) {
            val r = TileRange(z, lonToTileX(minLon, z), lonToTileX(maxLon, z), latToTileY(maxLat, z), latToTileY(minLat, z))
            if (r.count <= maxTiles || z <= minZoom) return r
            z--
        }
    }

    fun lonToTileX(lon: Double, z: Int): Int {
        val n = 1 shl z
        return floor((lon + 180.0) / 360.0 * n).toInt().coerceIn(0, n - 1)
    }

    fun latToTileY(lat: Double, z: Int): Int {
        val rad = Math.toRadians(lat)
        val n = 1 shl z
        val y = (1.0 - ln(tan(rad) + 1.0 / cos(rad)) / Math.PI) / 2.0 * n
        return floor(y).toInt().coerceIn(0, n - 1)
    }

    fun tileXToLon(x: Int, z: Int): Double {
        val n = 1 shl z
        return x.toDouble() / n * 360.0 - 180.0
    }

    fun tileYToLat(y: Int, z: Int): Double {
        val n = 1 shl z
        val sinhVal = sinh(Math.PI * (1.0 - 2.0 * y / n))
        return Math.toDegrees(atan(sinhVal))
    }

    /** Computes the best tile zoom level for the current meters-per-pixel on screen. */
    fun zoomForScale(screenMetersPerPx: Double, lat: Double): Int {
        if (screenMetersPerPx <= 0.0) return 14
        val latRad = Math.toRadians(lat)
        val factor = 156543.034 * cos(latRad) / screenMetersPerPx
        val z = round(ln(factor.coerceAtLeast(1.0)) / ln(2.0)).toInt()
        return z.coerceIn(12, 16)
    }

    /** Chooses zoom level based on the width of the area in meters. */
    fun selectZoom(widthM: Double): Int = when {
        widthM < 6_000.0 -> 15
        widthM < 16_000.0 -> 14
        widthM < 35_000.0 -> 13
        else -> 12
    }
}
