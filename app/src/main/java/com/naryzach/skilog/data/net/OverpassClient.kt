package com.naryzach.skilog.data.net

import com.naryzach.skilog.core.Geo
import com.naryzach.skilog.core.Mountain
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import okhttp3.FormBody
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.TimeUnit

/**
 * Asks OpenStreetMap (through the public Overpass API) which ski area covers a spot. Only the rounded coordinates of
 * where the ski day started are sent, nothing else. Used only for places missing from the built-in list.
 */
class OverpassClient(
    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS).readTimeout(20, TimeUnit.SECONDS).callTimeout(25, TimeUnit.SECONDS).build(),
    private val endpoint: String = "https://overpass-api.de/api/interpreter",
) {
    /** Null when nothing is named there, or when there is no connection. Never throws. */
    suspend fun lookup(lat: Double, lon: Double, radiusM: Int = 3000): Mountain? = withContext(Dispatchers.IO) {
        try {
            val body = FormBody.Builder().add("data", query(lat, lon, radiusM)).build()
            val request = Request.Builder().url(endpoint).header("User-Agent", "SkiLog/1.0 (personal ski tracker)").post(body).build()
            http.newCall(request).execute().use { r ->
                if (!r.isSuccessful) null else parse(r.body?.string().orEmpty(), lat, lon)
            }
        } catch (_: Exception) {
            null
        }
    }

    companion object {
        private val json = Json { ignoreUnknownKeys = true; isLenient = true }

        /**
         * A bounding box rather than `around:`, which the public server often times out on. The position is rounded to about
         * 100 m on purpose: there is no reason to send more than that.
         */
        fun query(lat: Double, lon: Double, radiusM: Int): String {
            val la = Math.round(lat * 1000) / 1000.0
            val lo = Math.round(lon * 1000) / 1000.0
            val dLat = radiusM / Geo.METERS_PER_DEGREE_LAT
            val dLon = radiusM / Geo.metersPerDegreeLon(la).coerceAtLeast(1_000.0)
            fun f(v: Double) = "%.4f".format(java.util.Locale.US, v)
            return "[out:json][timeout:15][bbox:${f(la - dLat)},${f(lo - dLon)},${f(la + dLat)},${f(lo + dLon)}];" +
                """nwr["landuse"="winter_sports"]["name"];out tags center 12;"""
        }

        /** Picks the named ski area closest to the point. */
        fun parse(text: String, lat: Double, lon: Double): Mountain? {
            if (text.isBlank()) return null
            val root = try { json.parseToJsonElement(text).jsonObject } catch (_: Exception) { return null }
            val elements = try { root["elements"]?.jsonArray ?: return null } catch (_: Exception) { return null }
            var best: Mountain? = null
            var bestD = Double.MAX_VALUE
            for (e in elements) {
                val o = e as? JsonObject ?: continue
                val name = (o["tags"] as? JsonObject)?.get("name")?.let { (it as? JsonPrimitive)?.content }?.trim().orEmpty()
                if (name.isEmpty()) continue
                val center = o["center"] as? JsonObject
                val eLat = (center?.get("lat") ?: o["lat"])?.jsonPrimitive?.doubleOrNull ?: continue
                val eLon = (center?.get("lon") ?: o["lon"])?.jsonPrimitive?.doubleOrNull ?: continue
                val d = Geo.distance(lat, lon, eLat, eLon)
                if (d < bestD) {
                    bestD = d
                    val id = (o["id"] as? JsonPrimitive)?.content ?: "?"
                    val type = (o["type"] as? JsonPrimitive)?.content ?: "x"
                    best = Mountain("osm:$type/$id", name, eLat, eLon, radiusM = 4_000.0)
                }
            }
            return best
        }
    }
}
