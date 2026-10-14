package com.naryzach.skilog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class GpxTest {
    @Test fun writeThenReadKeepsTheTrack() {
        val src = SimDay(seed = 4).lap().track()
        val out = ByteArrayOutputStream()
        Gpx.write(src, "Crystal & <Friends>", out)
        val xml = out.toString(Charsets.UTF_8)
        assertTrue(xml.contains("Crystal &amp; &lt;Friends&gt;"))
        val back = Gpx.read(ByteArrayInputStream(out.toByteArray()))
        assertEquals(1, back.size)
        assertEquals("Crystal & <Friends>", back[0].name)
        val t = back[0].track
        assertEquals(src.size, t.size)
        assertEquals(src.t[10], t.t[10])
        assertEquals(src.lat[10], t.lat[10], 1e-6)
        assertEquals(src.alt[10], t.alt[10], 0.01)
        assertEquals(src.speed[10], t.speed[10], 0.01)
    }

    @Test fun roundTripGivesTheSameRuns() {
        val src = SimDay(seed = 9).lap().lap().lap().track()
        val out = ByteArrayOutputStream()
        Gpx.write(src, "day", out)
        val back = Gpx.read(ByteArrayInputStream(out.toByteArray()))[0].track
        val a = Segmenter.analyze(src)
        val b = Segmenter.analyze(back)
        assertEquals(a.stats.runCount, b.stats.runCount)
        assertEquals(a.stats.verticalM, b.stats.verticalM, a.stats.verticalM * 0.01)
    }

    @Test fun readsAnotherAppsFile() {
        val xml = """<?xml version="1.0"?>
            <gpx version="1.1" creator="Strava" xmlns="http://www.topografix.com/GPX/1/1" xmlns:gpxtpx="http://www.garmin.com/xmlschemas/TrackPointExtension/v1">
              <metadata><time>2026-02-01T16:00:00Z</time></metadata>
              <wpt lat="47.0" lon="-121.0"><name>Lodge</name></wpt>
              <trk><name>Morning Ski</name><trkseg>
                <trkpt lat="47.00010" lon="-121.00010"><ele>1500.5</ele><time>2026-02-01T16:00:00Z</time><extensions><gpxtpx:TrackPointExtension><gpxtpx:hr>120</gpxtpx:hr></gpxtpx:TrackPointExtension></extensions></trkpt>
                <trkpt lat="47.00020" lon="-121.00020"><ele>1499.0</ele><time>2026-02-01T16:00:01.500Z</time><extensions><speed>4.5</speed></extensions></trkpt>
                <trkpt lat="47.00030" lon="-121.00030"><ele>1498.0</ele><time>2026-02-01T09:00:03-07:00</time></trkpt>
                <trkpt lat="47.00030" lon="-121.00030"><ele>1498.0</ele></trkpt>
              </trkseg></trk>
            </gpx>""".trimIndent()
        val tracks = Gpx.read(ByteArrayInputStream(xml.toByteArray()))
        assertEquals(1, tracks.size)
        assertEquals("Morning Ski", tracks[0].name)
        val t = tracks[0].track
        assertEquals(3, t.size) // the point without a time is skipped
        assertEquals(1500.5, t.alt[0], 0.001)
        assertTrue(t.speed[0].isNaN())
        assertEquals(4.5, t.speed[1], 0.001)
        assertEquals(1500L, t.t[1] - t.t[0])
        assertEquals(3000L, t.t[2] - t.t[0]) // the -07:00 offset is honoured
    }

    @Test fun twoTracksComeBackSeparately() {
        val xml = """<gpx version="1.1"><trk><name>A</name><trkseg>
            <trkpt lat="1" lon="1"><time>2026-02-01T16:00:00Z</time></trkpt><trkpt lat="1.001" lon="1"><time>2026-02-01T16:00:05Z</time></trkpt>
            </trkseg></trk><trk><name>B</name><trkseg>
            <trkpt lat="2" lon="2"><time>2026-02-02T16:00:00Z</time></trkpt><trkpt lat="2.001" lon="2"><time>2026-02-02T16:00:05Z</time></trkpt>
            </trkseg></trk></gpx>"""
        val tracks = Gpx.read(ByteArrayInputStream(xml.toByteArray()))
        assertEquals(listOf("A", "B"), tracks.map { it.name })
    }

    @Test fun splitsDaysOnBigGaps() {
        val b = TrackBuilder()
        for (i in 0 until 100) b.add(1_000_000L + i * 1000, 47.0 + i * 1e-5, -121.0)
        for (i in 0 until 50) b.add(1_000_000L + 24 * 3_600_000L + i * 1000, 47.0 + i * 1e-5, -121.0)
        val days = Gpx.splitOnGaps(b.build())
        assertEquals(listOf(100, 50), days.map { it.size })
    }

    @Test fun rejectsFilesWithoutTimesOrPoints() {
        try { Gpx.read(ByteArrayInputStream("""<gpx><trk><trkseg><trkpt lat="1" lon="1"/><trkpt lat="1" lon="2"/></trkseg></trk></gpx>""".toByteArray())); fail() }
        catch (e: GpxException) { assertTrue(e.message!!.contains("timestamps")) }
        try { Gpx.read(ByteArrayInputStream("<gpx></gpx>".toByteArray())); fail() } catch (e: GpxException) { assertTrue(e.message!!.contains("No track points")) }
        try { Gpx.read(ByteArrayInputStream("this is not xml".toByteArray())); fail() } catch (e: GpxException) { assertTrue(e.message!!.contains("GPX")) }
    }

    @Test fun doctypesAreRefused() {
        val evil = """<?xml version="1.0"?><!DOCTYPE gpx [<!ENTITY x SYSTEM "file:///etc/passwd">]><gpx><trk><trkseg><trkpt lat="1" lon="1"><time>2026-02-01T16:00:00Z</time></trkpt></trkseg></trk></gpx>"""
        try { Gpx.read(ByteArrayInputStream(evil.toByteArray())); fail() } catch (_: GpxException) { }
    }
}
