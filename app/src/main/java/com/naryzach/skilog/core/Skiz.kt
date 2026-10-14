package com.naryzach.skilog.core

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.zip.ZipInputStream
import javax.xml.parsers.SAXParserFactory
import kotlin.math.roundToLong

class SkizException(message: String) : Exception(message)

/** One day exported by the Ski Tracks app (a `.skiz` file). */
class SkizDay(
    val track: Track,
    /** The day's name in that app, e.g. "Day 3 2025/2026". */
    val name: String,
    /** The free text the person typed, usually the mountain ("Heavenly"). */
    val description: String,
    /** "skiing", "snowboarding", ... */
    val activity: String,
    /** The UTC offset the day was recorded in (the app only stores an offset, which is exact for that day). */
    val zone: ZoneId?,
    val rating: Int,
    val conditions: String,
    val device: String,
) {
    val isSnowboard: Boolean get() = activity.contains("snowboard", ignoreCase = true) || activity.equals("board", ignoreCase = true)

    /** Anything that isn't obviously something else (hiking, cycling ...) counts as a ski day. */
    val isSnowSport: Boolean
        get() = activity.isBlank() || listOf("ski", "snow", "board", "tele", "alpine").any { activity.contains(it, ignoreCase = true) }
}

/**
 * Reads Ski Tracks `.skiz` exports. A `.skiz` is a zip holding `Track.xml` (name, mountain description, time zone, the app's own
 * totals), `Nodes.csv` (the GPS points) and `Segment.csv` (that app's own runs and lifts, which are ignored: SkiLog works out
 * runs and lifts itself, the same way for every day).
 *
 * Nodes.csv columns: time (epoch seconds), latitude, longitude, altitude (m), heading, speed (m/s), horizontal accuracy (m),
 * vertical accuracy (m).
 */
object Skiz {
    private const val MAX_XML = 2 * 1024 * 1024
    private const val MAX_NODES = 256 * 1024 * 1024

    fun looksLikeSkiz(entryNames: Collection<String>): Boolean {
        val names = entryNames.map { it.substringAfterLast('/').lowercase() }
        return "track.xml" in names && "nodes.csv" in names
    }

    fun read(input: InputStream): SkizDay {
        var xml: ByteArray? = null
        var csv: ByteArray? = null
        try {
            ZipInputStream(input).use { zip ->
                var entry = zip.nextEntry
                while (entry != null) {
                    when (entry.name.substringAfterLast('/').lowercase()) {
                        "track.xml" -> xml = zip.readUpTo(MAX_XML)
                        "nodes.csv" -> csv = zip.readUpTo(MAX_NODES)
                    }
                    entry = zip.nextEntry
                }
            }
        } catch (e: SkizException) {
            throw e
        } catch (e: Exception) {
            throw SkizException("That doesn't look like a Ski Tracks file.")
        }
        val nodes = csv ?: throw SkizException("That Ski Tracks file has no GPS points in it.")
        val meta = xml?.let(::attributesOf).orEmpty()

        val rows = ArrayList<DoubleArray>(nodes.size / 60)
        String(nodes, Charsets.UTF_8).lineSequence().forEach { line ->
            if (line.isBlank()) return@forEach
            val f = line.split(',')
            if (f.size < 4) return@forEach
            val time = f[0].trim().toDoubleOrNull() ?: return@forEach
            val lat = f[1].trim().toDoubleOrNull() ?: return@forEach
            val lon = f[2].trim().toDoubleOrNull() ?: return@forEach
            if (lat !in -90.0..90.0 || lon !in -180.0..180.0 || (lat == 0.0 && lon == 0.0)) return@forEach
            val alt = f[3].trim().toDoubleOrNull() ?: Double.NaN
            val speed = f.getOrNull(5)?.trim()?.toDoubleOrNull()?.takeIf { it >= 0 && it < 150 } ?: Double.NaN
            val acc = f.getOrNull(6)?.trim()?.toDoubleOrNull()?.takeIf { it > 0 && it < 1000 } ?: Double.NaN
            rows += doubleArrayOf(time, lat, lon, alt, speed, acc)
        }
        if (rows.size < 2) throw SkizException("That Ski Tracks file has no usable GPS points in it.")
        if (rows.zipWithNext().any { (a, b) -> b[0] < a[0] }) rows.sortBy { it[0] }
        val b = TrackBuilder(rows.size + 16)
        for (r in rows) b.add((r[0] * 1000).roundToLong(), r[1], r[2], r[3], r[4], r[5].toFloat())

        return SkizDay(
            track = b.build(),
            name = meta["name"].orEmpty().trim(),
            description = meta["description"].orEmpty().trim(),
            activity = meta["activity"].orEmpty().trim(),
            zone = meta["tz"]?.trim()?.takeIf { it.isNotEmpty() }?.let { runCatching { ZoneOffset.of(it) as ZoneId }.getOrNull() },
            rating = meta["rating"]?.trim()?.toDoubleOrNull()?.toInt()?.coerceIn(0, 5) ?: 0,
            conditions = meta["conditions"].orEmpty().trim().lowercase().takeIf { it != "unknown" && it != "none" }.orEmpty(),
            device = meta["device"].orEmpty().trim(),
        )
    }

    private fun InputStream.readUpTo(limit: Int): ByteArray {
        val out = ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        while (true) {
            val n = read(buf)
            if (n < 0) break
            if (out.size() + n > limit) throw SkizException("That file is too big to be a Ski Tracks day.")
            out.write(buf, 0, n)
        }
        return out.toByteArray()
    }

    /** The attributes of the root `<track>` element; empty if the XML is unreadable (the GPS points are still worth importing). */
    private fun attributesOf(xml: ByteArray): Map<String, String> {
        val out = HashMap<String, String>()
        val handler = object : DefaultHandler() {
            override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
                if (qName == "track" && out.isEmpty()) for (i in 0 until attributes.length) out[attributes.getQName(i)] = attributes.getValue(i)
            }
        }
        try {
            val factory = SAXParserFactory.newInstance()
            for (feature in listOf("http://apache.org/xml/features/disallow-doctype-decl", "http://xml.org/sax/features/external-general-entities", "http://xml.org/sax/features/external-parameter-entities")) {
                try { factory.setFeature(feature, feature.contains("disallow")) } catch (_: Exception) { }
            }
            factory.newSAXParser().parse(InputSource(ByteArrayInputStream(xml)), handler)
        } catch (_: Exception) {
            // a damaged Track.xml only costs the name and the time zone
        }
        return out
    }
}
