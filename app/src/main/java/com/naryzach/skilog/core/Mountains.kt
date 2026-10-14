package com.naryzach.skilog.core

import kotlin.math.floor
import kotlin.math.max

/**
 * A place you can ski. [key] is stable across app versions and phones: "wd:Q..." for the bundled list (Wikidata ids),
 * "osm:..." for one found through OpenStreetMap, and "my:..." for one the person added.
 */
data class Mountain(
    val key: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val country: String = "",
    val region: String = "",
    /** How far from [lat]/[lon] still counts as being at this mountain. */
    val radiusM: Double = DEFAULT_RADIUS_M,
) {
    val subtitle: String get() = listOf(region, country).filter { it.isNotBlank() }.distinct().joinToString(", ")

    companion object {
        const val DEFAULT_RADIUS_M = 8_000.0
    }
}

/** Finds the mountain a track belongs to. Built from the bundled list plus anything the person added. */
class MountainCatalog(val all: List<Mountain>) {
    private val grid = HashMap<Long, MutableList<Mountain>>()

    init {
        for (m in all) grid.getOrPut(cell(m.lat, m.lon)) { ArrayList(2) }.add(m)
    }

    private fun cellOf(deg: Double) = floor(deg / CELL_DEG).toLong()
    private fun cell(lat: Double, lon: Double): Long = cellOf(lat) * 100_000L + cellOf(lon)

    /** The closest mountain whose own radius covers this spot, or null. */
    fun nearest(lat: Double, lon: Double): Mountain? {
        var best: Mountain? = null
        var bestDistance = Double.MAX_VALUE
        val cy = cellOf(lat)
        val cx = cellOf(lon)
        // a cell is 0.25 degrees (at least ~19 km wide at 70 degrees north), so one ring of neighbours is enough for radii up to ~15 km
        for (dy in -1L..1L) for (dx in -1L..1L) {
            val list = grid[(cy + dy) * 100_000L + (cx + dx)] ?: continue
            for (m in list) {
                val d = Geo.distance(lat, lon, m.lat, m.lon)
                if (d <= m.radiusM && d < bestDistance) { best = m; bestDistance = d }
            }
        }
        return best
    }

    /**
     * The mountain most of the track was spent near. Looks at up to ~400 evenly spaced fixes so a day that touches a
     * neighbouring resort (a drive past, a lift to the next area) still lands on the right one.
     */
    fun detect(track: Track): Mountain? {
        if (track.isEmpty) return null
        val stride = max(1, track.size / 400)
        val votes = HashMap<String, Int>()
        val byKey = HashMap<String, Mountain>()
        var samples = 0
        var i = 0
        while (i < track.size) {
            samples++
            nearest(track.lat[i], track.lon[i])?.let { m -> votes.merge(m.key, 1, Int::plus); byKey[m.key] = m }
            i += stride
        }
        val top = votes.maxByOrNull { it.value } ?: return null
        return if (top.value >= max(3, samples / 20)) byKey[top.key] else if (samples < 3) byKey[top.key] else null
    }

    /** Name search for picking a mountain by hand. Prefix matches rank above substring matches. */
    fun search(query: String, limit: Int = 40): List<Mountain> {
        val q = query.trim().lowercase()
        if (q.isEmpty()) return emptyList()
        val starts = ArrayList<Mountain>()
        val contains = ArrayList<Mountain>()
        for (m in all) {
            val n = m.name.lowercase()
            if (n.startsWith(q)) starts += m else if (n.contains(q) || m.region.lowercase().contains(q)) contains += m
        }
        return (starts.sortedBy { it.name } + contains.sortedBy { it.name }).take(limit)
    }

    /** Mountains sorted by distance from a point (for "near me" suggestions). */
    fun closest(lat: Double, lon: Double, count: Int = 5, maxM: Double = 60_000.0): List<Pair<Mountain, Double>> =
        all.map { it to Geo.distance(lat, lon, it.lat, it.lon) }.filter { it.second <= maxM }.sortedBy { it.second }.take(count)

    companion object {
        private const val CELL_DEG = 0.25

        /** Parses the bundled `resorts.tsv`: qid, name, lat, lon, country, region. */
        fun parseTsv(text: String): List<Mountain> = text.lineSequence().mapNotNull { line ->
            if (line.isBlank()) return@mapNotNull null
            val f = line.split('\t')
            if (f.size < 4) return@mapNotNull null
            val lat = f[2].toDoubleOrNull() ?: return@mapNotNull null
            val lon = f[3].toDoubleOrNull() ?: return@mapNotNull null
            Mountain(
                key = "wd:" + f[0], name = f[1], lat = lat, lon = lon,
                country = f.getOrElse(4) { "" }, region = f.getOrElse(5) { "" },
            )
        }.toList()
    }
}
