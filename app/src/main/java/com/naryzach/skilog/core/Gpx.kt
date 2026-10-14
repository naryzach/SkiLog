package com.naryzach.skilog.core

import org.xml.sax.Attributes
import org.xml.sax.InputSource
import org.xml.sax.helpers.DefaultHandler
import java.io.InputStream
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneOffset
import java.util.Locale
import javax.xml.parsers.SAXParserFactory

class GpxException(message: String) : Exception(message)

/** One `<trk>` of a GPX file with every `<trkseg>` joined up. */
class GpxTrack(val name: String, val track: Track)

object Gpx {

    /**
     * Reads every track in a GPX file. Understands `<ele>`, `<time>` and a `<speed>` extension (metres per second),
     * which is what Strava, Garmin and most ski apps export. Points without a time are skipped.
     */
    fun read(input: InputStream): List<GpxTrack> {
        val handler = GpxHandler()
        try {
            val factory = SAXParserFactory.newInstance()
            factory.isNamespaceAware = false
            // never resolve external entities from a file we did not write
            for (feature in listOf("http://apache.org/xml/features/disallow-doctype-decl", "http://xml.org/sax/features/external-general-entities", "http://xml.org/sax/features/external-parameter-entities")) {
                try { factory.setFeature(feature, feature.contains("disallow")) } catch (_: Exception) { }
            }
            factory.newSAXParser().parse(InputSource(input), handler)
        } catch (e: org.xml.sax.SAXException) {
            throw GpxException("That doesn't look like a GPX file (${e.message?.take(80) ?: "unreadable"}).")
        }
        val result = handler.tracks.filter { it.track.size > 1 }
        if (result.isEmpty()) throw GpxException(
            if (handler.pointsWithoutTime > 0) "This GPX file has no timestamps, so speeds and runs can't be worked out."
            else "No track points were found in that file."
        )
        return result
    }

    /** Splits a long track wherever there is a gap bigger than [gapMs] (separate days in one file). */
    fun splitOnGaps(track: Track, gapMs: Long = 4 * 3_600_000L): List<Track> {
        if (track.size < 2) return listOf(track)
        val out = ArrayList<Track>()
        var from = 0
        for (i in 1 until track.size) {
            if (track.t[i] - track.t[i - 1] > gapMs) { out += track.slice(from, i - 1); from = i }
        }
        out += track.slice(from, track.size - 1)
        return out
    }

    fun write(track: Track, name: String, out: OutputStream, creator: String = "SkiLog") {
        val w = out.bufferedWriter(Charsets.UTF_8)
        w.write("""<?xml version="1.0" encoding="UTF-8"?>""" + "\n")
        w.write("""<gpx version="1.1" creator="${esc(creator)}" xmlns="http://www.topografix.com/GPX/1/1">""" + "\n")
        w.write("  <metadata><name>${esc(name)}</name>")
        if (!track.isEmpty) w.write("<time>${Instant.ofEpochMilli(track.startTime)}</time>")
        w.write("</metadata>\n  <trk>\n    <name>${esc(name)}</name>\n    <type>skiing</type>\n    <trkseg>\n")
        for (i in 0 until track.size) {
            w.write("""      <trkpt lat="${"%.7f".format(Locale.US, track.lat[i])}" lon="${"%.7f".format(Locale.US, track.lon[i])}">""")
            if (!track.alt[i].isNaN()) w.write("<ele>${"%.2f".format(Locale.US, track.alt[i])}</ele>")
            w.write("<time>${Instant.ofEpochMilli(track.t[i])}</time>")
            val sat = track.sats?.get(i)?.toInt() ?: -1
            if (sat > 0) w.write("<sat>$sat</sat>")
            val course = track.bearing?.get(i) ?: Float.NaN
            val g = track.gForce?.get(i) ?: Float.NaN
            if (!track.speed[i].isNaN() || !course.isNaN() || !g.isNaN()) {
                w.write("<extensions>")
                if (!track.speed[i].isNaN()) w.write("<speed>${"%.2f".format(Locale.US, track.speed[i])}</speed>")
                if (!course.isNaN()) w.write("<course>${"%.1f".format(Locale.US, course)}</course>")
                if (!g.isNaN()) w.write("<gforce>${"%.2f".format(Locale.US, g)}</gforce>")
                w.write("</extensions>")
            }
            w.write("</trkpt>\n")
        }
        w.write("    </trkseg>\n  </trk>\n</gpx>\n")
        w.flush()
    }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    internal fun parseTime(text: String): Long? {
        val s = text.trim()
        if (s.isEmpty()) return null
        return try {
            Instant.parse(s).toEpochMilli()
        } catch (_: Exception) {
            try { OffsetDateTime.parse(s).toInstant().toEpochMilli() } catch (_: Exception) {
                try { LocalDateTime.parse(s).toInstant(ZoneOffset.UTC).toEpochMilli() } catch (_: Exception) { null }
            }
        }
    }

    private class GpxHandler : DefaultHandler() {
        val tracks = ArrayList<GpxTrack>()
        var pointsWithoutTime = 0

        private var builder: TrackBuilder? = null
        private var trackName = ""
        private var inTrk = false
        private var inPoint = false
        private var lat = Double.NaN
        private var lon = Double.NaN
        private var ele = Double.NaN
        private var time: Long? = null
        private var speed = Double.NaN
        private val text = StringBuilder()
        private var capture = false
        private var depthInTrkName = false

        override fun startElement(uri: String?, localName: String?, qName: String, attributes: Attributes) {
            val name = qName.substringAfter(':')
            text.setLength(0)
            when (name) {
                "trk" -> { inTrk = true; builder = TrackBuilder(); trackName = "" }
                "trkpt" -> {
                    inPoint = true
                    lat = attributes.getValue("lat")?.toDoubleOrNull() ?: Double.NaN
                    lon = attributes.getValue("lon")?.toDoubleOrNull() ?: Double.NaN
                    ele = Double.NaN; time = null; speed = Double.NaN
                }
                "name" -> { capture = inTrk && !inPoint; depthInTrkName = capture }
                "ele", "time", "speed" -> capture = true
            }
        }

        override fun characters(ch: CharArray, start: Int, length: Int) {
            if (capture) text.append(ch, start, length)
        }

        override fun endElement(uri: String?, localName: String?, qName: String) {
            when (qName.substringAfter(':')) {
                "name" -> if (depthInTrkName && trackName.isEmpty()) { trackName = text.toString().trim(); depthInTrkName = false; capture = false }
                "ele" -> if (inPoint) { ele = text.toString().trim().toDoubleOrNull() ?: Double.NaN; capture = false }
                "time" -> if (inPoint) { time = parseTime(text.toString()); capture = false }
                "speed" -> if (inPoint) { speed = text.toString().trim().toDoubleOrNull() ?: Double.NaN; capture = false }
                "trkpt" -> {
                    inPoint = false
                    val t = time
                    if (t == null) pointsWithoutTime++
                    else if (!lat.isNaN() && !lon.isNaN() && lat in -90.0..90.0 && lon in -180.0..180.0) builder?.add(t, lat, lon, ele, speed)
                }
                "trk" -> {
                    inTrk = false
                    builder?.let { tracks += GpxTrack(trackName, it.build()) }
                    builder = null
                }
            }
            capture = false
        }
    }
}
