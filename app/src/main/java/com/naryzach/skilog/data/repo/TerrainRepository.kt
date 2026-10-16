package com.naryzach.skilog.data.repo

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.os.SystemClock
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
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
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

/**
 * Map tiles under the track: kept on disk once seen (so a mountain saved for offline use works with no signal) and in memory
 * while they are on screen. Drawing never waits for the disk or the network: [getTilePiece] answers from memory at once and
 * queues the rest on a small pool of threads.
 */
class TerrainRepository(
    private val context: Context,
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(10, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .callTimeout(25, TimeUnit.SECONDS)
        .build(),
) {
    @OptIn(ExperimentalCoroutinesApi::class)
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO.limitedParallelism(TILE_THREADS))
    private val tilesBaseDir = File(context.filesDir, "tiles").apply { mkdirs() }

    // Tiles in memory, counted in bytes: about 64 MB is some 250 tiles.
    private val tileMemoryCache = object : LruCache<String, ImageBitmap>(MEMORY_CACHE_BYTES) {
        override fun sizeOf(key: String, value: ImageBitmap): Int = value.width * value.height * 4
    }
    private val pending = ConcurrentHashMap<String, Boolean>()
    private val failedAt = ConcurrentHashMap<String, Long>()

    private val _tileVersion = MutableStateFlow(0L)
    val tileVersion: StateFlow<Long> = _tileVersion.asStateFlow()

    /** Part of a tile to draw: the whole tile, or a corner-sized piece of a coarser one while the right one loads. */
    class TilePiece(val image: ImageBitmap, val srcX: Int, val srcY: Int, val srcSize: Int)

    private fun memoryKey(style: TerrainStyle, z: Int, x: Int, y: Int) = "${style.name}-$z-$x-$y"

    private fun tilePath(style: TerrainStyle, z: Int, x: Int, y: Int) = File(tilesBaseDir, "${style.name.lowercase()}/$z/$x/$y.png")

    private fun safeKey(key: String): String = key.replace(Regex("[^a-zA-Z0-9_-]"), "_").ifBlank { "unknown" }

    fun isMountainFullyCached(key: String): Boolean = File(tilesBaseDir, "cached_${safeKey(key)}.flag").exists()

    /**
     * The tile for the screen right now, or null. Only memory is looked at, so this is safe to call while drawing; a tile that
     * is not there yet is queued, and [tileVersion] changes when it arrives. Until then the nearest coarser tile that is in
     * memory stands in for it, enlarged, so the map has no holes while it sharpens (or when the phone has no signal and only
     * the coarser levels were saved).
     */
    fun getTilePiece(style: TerrainStyle, z: Int, x: Int, y: Int): TilePiece? {
        if (style == TerrainStyle.NONE) return null
        tileMemoryCache.get(memoryKey(style, z, x, y))?.let { return TilePiece(it, 0, 0, TILE_PX) }
        schedule(style, z, x, y, allowNetwork = true)
        for (k in 1..MAX_FALLBACK_LEVELS) {
            val pz = z - k
            if (pz < 0) break
            val px = x shr k
            val py = y shr k
            val parent = tileMemoryCache.get(memoryKey(style, pz, px, py)) ?: continue
            val size = TILE_PX shr k
            return TilePiece(parent, (x - (px shl k)) * size, (y - (py shl k)) * size, size)
        }
        // nothing coarser is in memory either: bring the parent in from disk (never from the network) as a stand-in
        if (z > 0) schedule(style, z - 1, x shr 1, y shr 1, allowNetwork = false)
        return null
    }

    private fun schedule(style: TerrainStyle, z: Int, x: Int, y: Int, allowNetwork: Boolean) {
        val k = memoryKey(style, z, x, y)
        // a tile that just failed (no signal, say) is left alone for a while instead of being retried on every frame
        failedAt[k]?.let { if (SystemClock.elapsedRealtime() - it < RETRY_AFTER_MS) return }
        if (pending.putIfAbsent(k, true) != null) return
        scope.launch {
            try {
                val bmp = fetchTile(style, z, x, y, allowNetwork)
                if (bmp != null) {
                    tileMemoryCache.put(k, bmp.asImageBitmap())
                    failedAt.remove(k)
                    _tileVersion.update { it + 1 }
                } else {
                    if (failedAt.size > MAX_REMEMBERED_FAILURES) failedAt.clear()
                    failedAt[k] = SystemClock.elapsedRealtime()
                }
            } catch (_: Exception) {
                failedAt[k] = SystemClock.elapsedRealtime()
            } finally {
                pending.remove(k)
            }
        }
    }

    // ---- disk and network -----------------------------------------------------------------------------

    /** From disk if it is there, otherwise (when allowed) from the network. */
    private fun fetchTile(style: TerrainStyle, z: Int, x: Int, y: Int, allowNetwork: Boolean): Bitmap? {
        readTile(style, z, x, y)?.let { return it }
        return if (allowNetwork) downloadTile(style, z, x, y) else null
    }

    private fun readTile(style: TerrainStyle, z: Int, x: Int, y: Int): Bitmap? {
        val f = tilePath(style, z, x, y)
        if (f.length() <= 0L) return null
        return try { BitmapFactory.decodeFile(f.absolutePath) } catch (_: Exception) { null }
    }

    private fun writeTile(style: TerrainStyle, z: Int, x: Int, y: Int, bmp: Bitmap) {
        val f = tilePath(style, z, x, y)
        try {
            f.parentFile?.mkdirs()
            // written under another name and then renamed, so a tile cut short by a killed app is never mistaken for a whole one
            val temp = File(f.parentFile, "$y.tmp")
            FileOutputStream(temp).use { out -> bmp.compress(Bitmap.CompressFormat.PNG, 95, out) }
            if (!temp.renameTo(f)) temp.delete()
        } catch (_: Exception) { }
    }

    private class Raw(val bitmap: Bitmap?, val notFound: Boolean)

    private fun rawTile(url: String): Raw = try {
        val req = Request.Builder().url(url).header("User-Agent", "SkiLog/1.1 (personal ski tracker)").build()
        http.newCall(req).execute().use { res ->
            when {
                res.isSuccessful -> Raw(res.body?.byteStream()?.use { BitmapFactory.decodeStream(it) }, false)
                res.code == 404 -> Raw(null, true)
                else -> Raw(null, false)
            }
        }
    } catch (_: Exception) {
        Raw(null, false)
    }

    /** The plain topographic tile, shared by the Topo and Trails styles so it is only fetched once. */
    private fun topoBase(z: Int, x: Int, y: Int): Bitmap? {
        readTile(TerrainStyle.TOPO, z, x, y)?.let { return it }
        val bmp = rawTile("https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/$z/$y/$x").bitmap ?: return null
        writeTile(TerrainStyle.TOPO, z, x, y, bmp)
        return bmp
    }

    private fun downloadTile(style: TerrainStyle, z: Int, x: Int, y: Int): Bitmap? = when (style) {
        TerrainStyle.NONE -> null
        TerrainStyle.TOPO -> topoBase(z, x, y)
        TerrainStyle.SATELLITE -> rawTile("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/$z/$y/$x").bitmap
            ?.also { writeTile(style, z, x, y, it) }
        TerrainStyle.TRAILS -> {
            val topo = topoBase(z, x, y)
            val pistes = rawTile("https://tiles.opensnowmap.org/pistes/$z/$x/$y.png")
            if (topo == null) null
            else {
                val result = Bitmap.createBitmap(TILE_PX, TILE_PX, Bitmap.Config.ARGB_8888)
                val canvas = Canvas(result)
                val paint = Paint(Paint.FILTER_BITMAP_FLAG)
                canvas.drawBitmap(topo, 0f, 0f, paint)
                pistes.bitmap?.let { canvas.drawBitmap(it, 0f, 0f, paint) }
                // no pistes there is a normal answer (404); a failed request is not, and must not be saved as "no pistes"
                if (pistes.bitmap != null || pistes.notFound) writeTile(style, z, x, y, result)
                result
            }
        }
    }

    // ---- saving a mountain for offline use ---------------------------------------------------------------

    /**
     * Fetches the Topo and Trails tiles for zoom 13 to 15 over the whole mountain, skipping what is already on disk. Returns
     * true, and marks the mountain as saved, only when every tile is there; if the phone lost its signal part way, nothing
     * is marked and a second try carries on from where it stopped.
     */
    suspend fun prefetchMountain(m: Mountain): Boolean = withContext(Dispatchers.IO) {
        val dLat = m.radiusM / Geo.METRES_PER_DEGREE_LAT
        val dLon = m.radiusM / Geo.metresPerDegreeLon(m.lat).coerceAtLeast(1000.0)
        var failures = 0
        for (z in PREFETCH_ZOOMS) {
            val minX = TileMath.lonToTileX(m.lon - dLon, z)
            val maxX = TileMath.lonToTileX(m.lon + dLon, z)
            val minY = TileMath.latToTileY(m.lat + dLat, z)
            val maxY = TileMath.latToTileY(m.lat - dLat, z)
            for (ty in minY..maxY) {
                for (tx in minX..maxX) {
                    currentCoroutineContext().ensureActive()
                    for (style in listOf(TerrainStyle.TOPO, TerrainStyle.TRAILS)) {
                        if (tilePath(style, z, tx, ty).length() > 0L) continue
                        val bmp = fetchTile(style, z, tx, ty, allowNetwork = true)
                        if (bmp == null) failures++ else bmp.recycle()
                    }
                }
            }
        }
        if (failures == 0) File(tilesBaseDir, "cached_${safeKey(m.key)}.flag").createNewFile()
        _tileVersion.update { it + 1 }
        failures == 0
    }

    // ---- an overview of an area ----------------------------------------------------------------------------

    /** The area to show for a set of tracks (or a mountain): the box around them with a margin, so the map has some context. */
    fun overviewBounds(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double): TerrainBounds {
        val latMargin = max(0.005, (maxLat - minLat) * 0.10)
        val lonMargin = max(0.008, (maxLon - minLon) * 0.10)
        return TerrainBounds(minLat - latMargin, maxLat + latMargin, minLon - lonMargin, maxLon + lonMargin)
    }

    /** Legacy single-image load for overview screens. The maps now draw tiles straight from [getTilePiece]. */
    suspend fun load(
        key: String,
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        style: TerrainStyle,
    ): TerrainImage? = withContext(Dispatchers.IO) {
        if (style == TerrainStyle.NONE) return@withContext null
        val expanded = overviewBounds(minLat, maxLat, minLon, maxLon)
        val centerLat = (expanded.minLat + expanded.maxLat) / 2.0
        val widthM = (expanded.maxLon - expanded.minLon) * Geo.METRES_PER_DEGREE_LAT * cos(Math.toRadians(centerLat))
        val zoom = TileMath.selectZoom(widthM)

        val minTileX = TileMath.lonToTileX(expanded.minLon, zoom)
        val maxTileX = TileMath.lonToTileX(expanded.maxLon, zoom)
        val minTileY = TileMath.latToTileY(expanded.maxLat, zoom)
        val maxYTile = TileMath.latToTileY(expanded.minLat, zoom)

        val countX = (maxTileX - minTileX + 1).coerceAtMost(8)
        val countY = (maxYTile - minTileY + 1).coerceAtMost(8)
        val endTileX = minTileX + countX - 1
        val endTileY = minTileY + countY - 1

        val stitched = Bitmap.createBitmap(countX * TILE_PX, countY * TILE_PX, Bitmap.Config.ARGB_8888)
        val canvas = Canvas(stitched)
        val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        var anySuccess = false

        for (ty in minTileY..endTileY) {
            for (tx in minTileX..endTileX) {
                currentCoroutineContext().ensureActive()
                val tileBmp = fetchTile(style, zoom, tx, ty, allowNetwork = true)
                if (tileBmp != null) {
                    canvas.drawBitmap(tileBmp, (tx - minTileX) * TILE_PX.toFloat(), (ty - minTileY) * TILE_PX.toFloat(), paint)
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

    companion object {
        const val TILE_PX = 256
        private const val TILE_THREADS = 6
        private const val MEMORY_CACHE_BYTES = 64 * 1024 * 1024
        private const val RETRY_AFTER_MS = 45_000L
        private const val MAX_REMEMBERED_FAILURES = 4_000
        private const val MAX_FALLBACK_LEVELS = 3
        private val PREFETCH_ZOOMS = 13..15
    }
}
