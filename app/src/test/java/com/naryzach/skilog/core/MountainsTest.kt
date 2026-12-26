package com.naryzach.skilog.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File

class MountainsTest {
    private val real: MountainCatalog by lazy {
        MountainCatalog(MountainCatalog.parseTsv(File("src/main/assets/resorts.tsv").readText(Charsets.UTF_8)))
    }

    @Test fun theBundledListLoads() {
        assertTrue("only ${real.all.size} resorts", real.all.size > 1400)
        assertTrue(real.all.all { it.key.startsWith("wd:Q") && it.name.isNotBlank() })
    }

    @Test fun findsTheResortsYouWouldSkiInWashington() {
        fun at(lat: Double, lon: Double) = real.nearest(lat, lon)?.name
        assertEquals("Crystal Mountain", at(46.9350, -121.4750))
        assertEquals("Stevens Pass", at(47.7450, -121.0890))
        assertEquals("The Summit at Snoqualmie", at(47.4250, -121.4130))
        assertEquals("Mt. Baker", at(48.8600, -121.6750))
        assertEquals("Whistler Blackcomb", at(50.0800, -122.9500))
    }

    @Test fun aDayInZermattIsCalledZermatt() {
        fun at(lat: Double, lon: Double) = real.nearest(lat, lon)?.name
        // Rothorn, Sunnegga, Gornergrat, Schwarzsee, Trockener Steg and the way up to the Klein Matterhorn
        val places = listOf(46.019 to 7.792, 46.017 to 7.778, 45.983 to 7.785, 45.992 to 7.710, 45.971 to 7.723, 45.955 to 7.726)
        for ((lat, lon) in places) assertEquals("Zermatt", at(lat, lon))
        assertEquals("Plan Maison", at(45.934, 7.709)) // on the Italian side
        assertEquals("Zermatt", real.search("zermatt").first().name)
    }

    @Test fun powderHavenIsNotInCanada() {
        assertNull(real.nearest(50.1472, -123.2770))
        assertEquals("Powder Mountain", real.nearest(41.37, -111.77)?.name)
    }

    @Test fun bothAppsHaveTheSameList() {
        assertEquals(
            File("src/main/assets/resorts.tsv").readText(Charsets.UTF_8),
            File("../ios/Sources/SkiLogKit/Resources/resorts.tsv").readText(Charsets.UTF_8),
        )
    }

    @Test fun crystalMountainInWashingtonIsNotTheOneInBritishColumbia() {
        val m = real.nearest(46.93, -121.48)!!
        assertEquals("United States", m.country)
        val ca = real.nearest(49.88, -119.71)!!
        assertEquals("Canada", ca.country)
    }

    @Test fun nothingNearbyMeansNoMountain() {
        assertNull(real.nearest(47.6062, -122.3321)) // downtown Seattle
        assertNull(real.nearest(0.0, 0.0))
    }

    @Test fun aWholeDayVotesForTheRightMountain() {
        val day = SimDay(originLat = 46.9278, originLon = -121.4820).lap().lap().lap().track()
        assertEquals("Crystal Mountain", real.detect(day)?.name)
    }

    @Test fun aTrackThatOnlyPassesByIsNotAssigned() {
        val b = TrackBuilder()
        // a drive along I-90 past Snoqualmie: a handful of fixes within range, thousands outside
        for (i in 0 until 1000) b.add(i * 1000L, 47.55 + i * 0.0002, -122.2 + i * 0.0003)
        assertNull(real.detect(b.build()))
    }

    @Test fun userMountainsAreFoundToo() {
        val mine = Mountain("my:1", "Backyard Hill", 45.0, -100.0, radiusM = 500.0)
        val catalog = MountainCatalog(real.all + mine)
        assertEquals("Backyard Hill", catalog.nearest(45.001, -100.001)?.name)
        assertNull(catalog.nearest(45.01, -100.0))
    }

    @Test fun searchRanksPrefixFirst() {
        val r = real.search("crystal")
        assertTrue(r.isNotEmpty())
        assertTrue(r.first().name.lowercase().startsWith("crystal"))
        assertTrue(real.search("stevens").any { it.name == "Stevens Pass" })
        assertTrue(real.search("").isEmpty())
    }

    @Test fun closestListsNearbyResortsNearestFirst() {
        val list = real.closest(47.7, -121.1)
        assertNotNull(list.firstOrNull())
        assertEquals("Stevens Pass", list.first().first.name)
        assertTrue(list.zipWithNext().all { (a, b) -> a.second <= b.second })
    }

    @Test fun parsesMessyTsv() {
        val list = MountainCatalog.parseTsv("Q1\tA\t1.5\t2.5\tFrance\tAlps\n\nbad line\nQ2\tB\tx\t3\n Q3\tC\t4\t5\n")
        assertEquals(listOf("A", "C"), list.map { it.name })
        assertEquals("Alps, France", list[0].subtitle)
    }
}
