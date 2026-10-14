package com.naryzach.skilog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.time.ZoneOffset
import java.util.Locale
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream

class SkizTest {

    /** Packs a track the way the Ski Tracks app does: Track.xml, Nodes.csv, Segment.csv, Photos.csv. */
    private fun skiz(
        track: Track,
        attrs: String = """start="2026-02-20T08:56:53.000-08:00" tz="-08:00" name="Day 3 2025/2026" description="Heavenly" activity="skiing" conditions="unknown" rating="0"""",
        xml: String? = null,
        csvTransform: (List<String>) -> List<String> = { it },
        header: Boolean = false,
    ): ByteArray {
        val rows = (0 until track.size).map { i ->
            String.format(
                Locale.US, "%.3f,%.6f,%.6f,%.2f,152.7,%.2f,%.6f,%.6f", track.t[i] / 1000.0, track.lat[i], track.lon[i], track.alt[i],
                if (track.speed[i].isNaN()) 0.0 else track.speed[i], 8.5, 0.25,
            )
        }
        val csv = (if (header) listOf("time,lat,lon,alt,course,speed,hacc,vacc") else emptyList()) + csvTransform(rows)
        val out = ByteArrayOutputStream()
        ZipOutputStream(out).use { z ->
            z.putNextEntry(ZipEntry("Track.xml")); z.write((xml ?: "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n<track version=\"1.0\" $attrs>\n<metrics><distance>1</distance></metrics>\n</track>").toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("Nodes.csv")); z.write(csv.joinToString("\n").toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("Segment.csv")); z.write("4\n1,2,0,0,1,Lift 1,,ski_lift,,,,1,1,1,1,1,1,1,1,1,1,1\n".toByteArray()); z.closeEntry()
            z.putNextEntry(ZipEntry("Photos.csv")); z.closeEntry()
        }
        return out.toByteArray()
    }

    private val day = SimDay(seed = 8).queue(20).lap().lap().lap().track()

    @Test fun readsTheDayAndItsDetails() {
        val d = Skiz.read(ByteArrayInputStream(skiz(day, """name="Day 3 2025/2026" description="Heavenly" tz="-08:00" activity="skiing" rating="4" conditions="Powder" device="CPH2583/android-16/skitracks-2.2.62(687)"""")))
        assertEquals(day.size, d.track.size)
        assertEquals("Day 3 2025/2026", d.name)
        assertEquals("Heavenly", d.description)
        assertEquals(ZoneOffset.ofHours(-8), d.zone)
        assertEquals(4, d.rating)
        assertEquals("powder", d.conditions)
        assertTrue(d.isSnowSport)
        assertFalse(d.isSnowboard)
        assertEquals(day.t[100], d.track.t[100])
        assertEquals(day.lat[100], d.track.lat[100], 1e-6)
        assertEquals(day.alt[100], d.track.alt[100], 0.01)
        assertEquals(8.5, d.track.acc[100].toDouble(), 0.01)
    }

    @Test fun unknownConditionsAreDropped() {
        val d = Skiz.read(ByteArrayInputStream(skiz(day)))
        assertEquals("", d.conditions)
        assertEquals(0, d.rating)
    }

    @Test fun theRunsAndLiftsComeOutTheSameAsFromTheOriginalTrack() {
        val d = Skiz.read(ByteArrayInputStream(skiz(day)))
        val original = Segmenter.analyze(day)
        val imported = Segmenter.analyze(d.track)
        assertEquals(3, imported.stats.runCount)
        assertEquals(original.stats.runCount, imported.stats.runCount)
        assertEquals(original.stats.verticalM, imported.stats.verticalM, 5.0)
    }

    @Test fun snowboardingAndOtherActivities() {
        assertTrue(Skiz.read(ByteArrayInputStream(skiz(day, """activity="snowboarding""""))).isSnowboard)
        assertTrue(Skiz.read(ByteArrayInputStream(skiz(day, """activity="""""))).isSnowSport)
        assertFalse(Skiz.read(ByteArrayInputStream(skiz(day, """activity="hiking""""))).isSnowSport)
        assertFalse(Skiz.read(ByteArrayInputStream(skiz(day, """activity="cycling""""))).isSnowSport)
    }

    @Test fun aMissingOrBrokenTrackXmlStillGivesTheGpsPoints() {
        val broken = Skiz.read(ByteArrayInputStream(skiz(day, xml = "<track name=\"x\"")))
        assertEquals(day.size, broken.track.size)
        assertEquals("", broken.name)
        assertNull(broken.zone)
    }

    @Test fun aHeaderLineAndJunkRowsAreSkipped() {
        val d = Skiz.read(ByteArrayInputStream(skiz(day, header = true, csvTransform = { it + listOf("", "garbage", "1,2", "x,y,z,w") })))
        assertEquals(day.size, d.track.size)
    }

    @Test fun rowsOutOfOrderAreSorted() {
        val d = Skiz.read(ByteArrayInputStream(skiz(day, csvTransform = { it.reversed() })))
        assertEquals(day.size, d.track.size)
        assertTrue((1 until d.track.size).all { d.track.t[it] > d.track.t[it - 1] })
    }

    @Test fun badPositionsAreIgnored() {
        val d = Skiz.read(ByteArrayInputStream(skiz(day, csvTransform = { it + listOf("1771606617.000,95.0,10.0,100,0,0,5,1", "1771606618.000,0.0,0.0,100,0,0,5,1") })))
        assertEquals(day.size, d.track.size)
    }

    @Test fun anOddTimeZoneSpellingIsTolerated() {
        assertEquals(ZoneOffset.ofHoursMinutes(5, 30), Skiz.read(ByteArrayInputStream(skiz(day, """tz="+05:30""""))).zone)
        assertNull(Skiz.read(ByteArrayInputStream(skiz(day, """tz="Pacific""""))).zone)
    }

    @Test fun recognisesTheArchiveLayout() {
        assertTrue(Skiz.looksLikeSkiz(listOf("Track.xml", "Nodes.csv", "Segment.csv", "Photos.csv")))
        assertTrue(Skiz.looksLikeSkiz(listOf("folder/track.xml", "folder/nodes.csv")))
        assertFalse(Skiz.looksLikeSkiz(listOf("manifest.json", "data.json")))
        assertFalse(Skiz.looksLikeSkiz(listOf("Track.xml")))
    }

    @Test fun otherFilesAreRefusedPolitely() {
        try { Skiz.read(ByteArrayInputStream("not a zip".toByteArray())); fail() } catch (e: SkizException) { assertTrue(e.message!!.contains("Ski Tracks")) }
        val noNodes = ByteArrayOutputStream().also { o -> ZipOutputStream(o).use { z -> z.putNextEntry(ZipEntry("Track.xml")); z.write("<track/>".toByteArray()); z.closeEntry() } }.toByteArray()
        try { Skiz.read(ByteArrayInputStream(noNodes)); fail() } catch (e: SkizException) { assertTrue(e.message!!.contains("no GPS points")) }
        val emptyNodes = skiz(day, csvTransform = { emptyList() })
        try { Skiz.read(ByteArrayInputStream(emptyNodes)); fail() } catch (e: SkizException) { assertTrue(e.message!!.contains("no usable GPS points")) }
    }

    @Test fun aDoctypeInTrackXmlIsNotFollowed() {
        val evil = "<?xml version=\"1.0\"?><!DOCTYPE track [<!ENTITY x SYSTEM \"file:///etc/passwd\">]><track name=\"&x;\" tz=\"-08:00\"/>"
        val d = Skiz.read(ByteArrayInputStream(skiz(day, xml = evil)))
        assertEquals(day.size, d.track.size)
        assertEquals("", d.name) // the whole Track.xml is rejected rather than expanded
    }
}
