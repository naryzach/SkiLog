package com.naryzach.skilog.data.repo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.util.LruCache
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import com.naryzach.skilog.core.Geo
import com.naryzach.skilog.core.Mountain
import com.naryzach.skilog.core.TerrainBounds
import com.naryzach.skilog.core.TerrainImage
import com.naryzach.skilog.core.TerrainStyle
import com.naryzach.skilog.core.TileMath
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.FileOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.cos
import kotlin.math.max

class TerrainRepository(
    private val context: Context,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build(),
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val tilesBaseDir = File(context.filesDir, "tiles").apply { mkdirs() }
    private val stitchedBaseDir = File(context.filesDir, "terrain").apply { mkdirs() }

    // In-memory tile cache: 180 tiles (256x256 each = ~45 MB max)
    private val tileMemoryCache = LruCache<String, ImageBitmap>(180)
    private val pendingTileDownloads = ConcurrentHashMap<String, Boolean>()

    private val _tileVersion = MutableStateFlow(0L)
    val tileVersion: StateFlow<Long> = _tileVersion.asStateFlow()

    private fun tileFile(style: TerrainStyle, z: Int, x: Int, y: Int): File {
        val dir = File(tilesBaseDir, "${style.name.lowercase()}/$z/$x").apply { mkdirs() }
        return File(dir, "$y.png")
    }

    private fun safeKey(key: String): String =
        key.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "unknown" }

    fun isMountainFullyCached(key: String): Boolean {
        val marker = File(tilesBaseDir, "cached_${safeKey(key)}.flag")
        return marker.exists()
    }

    /**
     * Gets a tile synchronously from memory or disk; if missing, triggers background download
     * and notifies via [tileVersion].
     */
    fun getTile(style: TerrainStyle, z: Int, x: Int, y: Int): ImageBitmap? {
        if (style == TerrainStyle.NONE) return null
        val cacheKey = "${style.name}-$z-$x-$y"

        // 1. Memory cache
        tileMemoryCache.get(cacheKey)?.let { return it }

        // 2. Disk cache
        val f = tileFile(style, z, x, y)
        if (f.exists() && f.length() > 0) {
            try {
                val bmp = BitmapFactory.decodeFile(f.absolutePath)
                if (bmp != null) {
                    val img = bmp.asImageBitmap()
                    tileMemoryCache.put(cacheKey, img)
                    return img
                }
            } catch (_: Exception) {}
        }

        // 3. Queue download in background
        if (pendingTileDownloads.putIfAbsent(cacheKey, true) == null) {
            scope.launch {
                val downloaded = downloadAndCacheTile(style, z, x, y)
                pendingTileDownloads.remove(cacheKey)
                if (downloaded != null) {
                    tileMemoryCache.put(cacheKey, downloaded.asImageBitmap())
                    _tileVersion.value++
                }
            }
        }

        return null
    }

    private fun downloadAndCacheTile(style: TerrainStyle, z: Int, x: Int, y: Int): Bitmap? {
        val f = tileFile(style, z, x, y)
        try {
            val bmp: Bitmap? = when (style) {
                TerrainStyle.TRAILS -> {
                    val topo = downloadRawTile("https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/$z/$y/$x")
                    val pistes = downloadRawTile("https://tiles.opensnowmap.org/pistes/$z/$x/$y.png")
                    if (topo == null && pistes == null) null
                    else {
                        val result = Bitmap.createBitmap(256, 256, Bitmap.Config.ARGB_8888)
                        val canvas = Canvas(result)
                        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                        if (topo != null) canvas.drawBitmap(topo, 0f, 0f, paint)
                        if (pistes != null) canvas.drawBitmap(pistes, 0f, 0f, paint)
                        result
                    }
                }
                TerrainStyle.TOPO -> {
                    downloadRawTile("https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/$z/$y/$x")
                }
                TerrainStyle.SATELLITE -> {
                    downloadRawTile("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x")
                }
                TerrainStyle.NONE -> null
            }

            if (bmp != null) {
                FileOutputStream(f).use { out ->
                    bmp.compress(Bitmap.CompressFormat.PNG, 95, out)
                }
                return bmp
            }
        } catch (_: Exception) {}
        return null
    }

    private fun downloadRawTile(url: String): Bitmap? = try {
        val req = Request.Builder()
            .url(url)
            .header("User-Agent", "SkiLog/1.0 (personal ski tracker)")
            .build()
        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) null
            else res.body?.byteStream()?.use { BitmapFactory.decodeStream(it) }
        }
    } catch (_: Exception) {
        null
    }

    /**
     * Pre-fetches high-resolution tiles for zoom 13, 14, and 15 so the mountain is completely
     * available offline with rich trail details.
     */
    suspend fun prefetchMountain(m: Mountain) = withContext(Dispatchers.IO) {
        val dLat = m.radiusM / Geo.METRES_PER_DEGREE_LAT
        val dLon = m.radiusM / Geo.metresPerDegreeLon(m.lat).coerceAtLeast(1000.0)
        val minLat = m.lat - dLat
        val maxLat = m.lat + dLat
        val minLon = m.lon - dLon
        val maxLon = m.lon + dLon

        for (z in 13..15) {
            val minX = TileMath.lonToTileX(minLon, z)
            val maxX = TileMath.lonToTileX(maxLon, z)
            val minY = TileMath.latToTileY(maxLat, z)
            val maxY = TileMath.latToTileY(minLat, z)

            for (ty in minY..maxY) {
                for (tx in minX..maxX) {
                    downloadAndCacheTile(TerrainStyle.TRAILS, z, tx, ty)
                    downloadAndCacheTile(TerrainStyle.TOPO, z, tx, ty)
                }
            }
        }

        File(tilesBaseDir, "cached_${safeKey(m.key)}.flag").createNewFile()
        _tileVersion.value++
    }

    /** Legacy single-image load/cache for overview screens, now using crisp zoom levels */
    suspend fun load(
        key: String,
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        style: TerrainStyle,
    ): TerrainImage? = withContext(Dispatchers.IO) {
        if (style == TerrainStyle.NONE) return@withContext null
        val latMargin = max(0.005, (maxLat - minLat) * 0.10)
        val lonMargin = max(0.008, (maxLon - minLon) * 0.10)
        val expMinLat = minLat - latMargin
        val expMaxLat = maxLat + latMargin
        val expMinLon = minLon - lonMargin
        val expMaxLon = maxLon + lonMargin

        val centerLat = (expMinLat + expMaxLat) / 2.0
        val widthM = (expMaxLon - expMinLon) * Geo.METRES_PER_DEGREE_LAT * cos(Math.toRadians(centerLat))
        val zoom = TileMath.selectZoom(widthM)

        val minTileX = TileMath.lonToTileX(expMinLon, zoom)
        val maxTileX = TileMath.lonToTileX(expMaxLon, zoom)
        val minTileY = TileMath.latToTileY(expMaxLat, zoom)
        val maxYTile = TileMath.latToTileY(expMinLat, zoom)

        val countX = (maxTileX - minTileX + 1).coerceAtMost(8)
        val countY = (maxYTile - minTileY + 1).coerceAtMost(8)
        val endTileX = minTileX + countX - 1
        val endTileY = minTileY + countY - 1

        val stitched = Bitmap.createBitmap(countX * 256, countY * 256, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(stitched)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        var anySuccess = false

        for (ty in minTileY..endTileY) {
            for (tx in minTileX..endTileX) {
                val dx = (tx - minTileX) * 256f
                val dy = (ty - minTileY) * 256f
                val tileBmp = downloadAndCacheTile(style, zoom, tx, ty)
                if (tileBmp != null) {
                    canvas.drawBitmap(tileBmp, dx, dy, paint)
                    anySuccess = true
                }
            }
        }

        if (!anySuccess) {
            stitched.recycle()
            return@withContext null
        }

        val bMinLon = TileMath.tileXToLon(minTileX, zoom)
        val bMaxLon = TileMath.tileXToLon(endTileX + 1, zoom)
        val bMaxLat = TileMath.tileYToLat(minTileY, zoom)
        val bMinLat = TileMath.tileYToLat(endTileY + 1, zoom)
        TerrainImage(stitched.asImageBitmap(), TerrainBounds(bMinLat, bMaxLat, bMinLon, bMaxLon), style)
    }
}
