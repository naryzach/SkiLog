package com.naryzach.skilog.data

import com.naryzach.skilog.core.Segment
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.data.db.PhotoEntity
import com.naryzach.skilog.data.media.PhotoGeo
import com.naryzach.skilog.data.media.PhotoLocation
import com.naryzach.skilog.ui.components.distanceToSegmentSq
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class PhotoGeoTest {
    private val t0 = 1_800_000_000_000L

    /** One fix per [stepMs], moving 0.001 degrees north per fix from (46, -121), climbing 10 m per fix. */
    private fun track(fixes: Int, stepMs: Long = 1_000L, skip: IntRange = IntRange.EMPTY): Track {
        val keep = (0 until fixes).filter { it !in skip }
        return Track(
            t = LongArray(keep.size) { t0 + keep[it] * stepMs },
            lat = DoubleArray(keep.size) { 46.0 + keep[it] * 0.001 },
            lon = DoubleArray(keep.size) { -121.0 },
            alt = DoubleArray(keep.size) { 2000.0 + keep[it] * 10.0 },
            speed = DoubleArray(keep.size) { 5.0 },
            acc = FloatArray(keep.size) { 5f },
        )
    }

    // ---- when -------------------------------------------------------------------------------------------

    @Test
    fun theCamerasOwnTimeIsBelievedWhenItFitsTheWindow() {
        val launched = t0
        val now = t0 + 20_000
        assertEquals(t0 + 8_000, PhotoGeo.captureTime(exifTime = t0 + 8_000, modifiedAt = t0 + 15_000, launchedAt = launched, now = now))
    }

    @Test
    fun aWrongCameraClockFallsBackToTheFilesTimeThenToNow() {
        val launched = t0
        val now = t0 + 20_000
        // stamped an hour ago (camera clock wrong): use when the file was written
        assertEquals(t0 + 15_000, PhotoGeo.captureTime(t0 - 3_600_000, t0 + 15_000, launched, now))
        // nothing usable: the camera has only just closed
        assertEquals(now, PhotoGeo.captureTime(null, null, launched, now))
        assertEquals(now, PhotoGeo.captureTime(t0 + 3_600_000, t0 - 3_600_000, launched, now))
    }

    @Test
    fun aFewSecondsOfClockSlackAreAllowed() {
        assertEquals(t0 - 3_000, PhotoGeo.captureTime(t0 - 3_000, null, launchedAt = t0, now = t0 + 10_000))
    }

    @Test
    fun theSubSecondFieldIsUsedOrHalfASecond() {
        assertEquals(370L, PhotoGeo.subSecondMs("37"))
        assertEquals(5L, PhotoGeo.subSecondMs("005"))
        assertEquals(123L, PhotoGeo.subSecondMs("123456"))
        assertEquals(500L, PhotoGeo.subSecondMs(null))
        assertEquals(500L, PhotoGeo.subSecondMs(""))
        assertEquals(500L, PhotoGeo.subSecondMs("n/a"))
    }

    // ---- where ------------------------------------------------------------------------------------------

    @Test
    fun theTrackAtTheMomentOfTheShotIsUsedNotWhereThePhoneIsNow() {
        val track = track(61) // a minute of skiing
        val at = PhotoGeo.resolve(track, takenAt = t0 + 10_500, exif = null, lastFix = PhotoLocation(46.06, -121.0, 2600.0))!!
        assertEquals(46.0105, at.lat, 1e-9) // halfway between fixes 10 and 11
        assertEquals(2105.0, at.alt!!, 1e-6)
    }

    @Test
    fun theTrackBeatsTheCameraStamp() {
        val at = PhotoGeo.resolve(track(30), t0 + 5_000, exif = PhotoLocation(10.0, 10.0, null), lastFix = null)!!
        assertEquals(46.005, at.lat, 1e-9)
    }

    @Test
    fun withoutATrackTheCameraStampThenTheLastFixAreUsed() {
        val stamp = PhotoLocation(46.5, -121.5, 1800.0)
        val fix = PhotoLocation(46.6, -121.6, 1900.0)
        assertEquals(stamp, PhotoGeo.resolve(null, t0, exif = stamp, lastFix = fix))
        assertEquals(fix, PhotoGeo.resolve(Track.EMPTY, t0, exif = null, lastFix = fix))
        assertNull(PhotoGeo.resolve(null, t0, exif = null, lastFix = null))
    }

    @Test
    fun aNonsenseStampIsIgnored() {
        val fix = PhotoLocation(46.6, -121.6, null)
        assertEquals(fix, PhotoGeo.resolve(null, t0, exif = PhotoLocation(0.0, 0.0, null), lastFix = fix))
        assertEquals(fix, PhotoGeo.resolve(null, t0, exif = PhotoLocation(Double.NaN, 5.0, null), lastFix = fix))
        assertEquals(fix, PhotoGeo.resolve(null, t0, exif = PhotoLocation(95.0, 5.0, null), lastFix = fix))
    }

    @Test
    fun aShotAfterTheLastFixStaysAtTheLastFix() {
        val track = track(11) // fixes 0..10 s
        val at = PhotoGeo.resolve(track, t0 + 14_000)!!
        assertEquals(46.010, at.lat, 1e-9)
    }

    @Test
    fun aShotMuchLaterThanTheTrackIsNotPlacedOnIt() {
        assertNull(PhotoGeo.interpolateAt(track(11), t0 + 11_000 + 16 * 60_000))
    }

    @Test
    fun acrossAGapTheNearerFixIsUsedNotAStraightLine() {
        // no fixes from 10 s to 90 s (recording paused, or GPS lost in a gondola)
        val track = track(120, skip = 11..89)
        val early = PhotoGeo.interpolateAt(track, t0 + 20_000)!!
        val late = PhotoGeo.interpolateAt(track, t0 + 80_000)!!
        assertEquals(46.010, early.lat, 1e-9)
        assertEquals(46.090, late.lat, 1e-9)
    }

    @Test
    fun missingAltitudeIsNotInvented() {
        val t = Track(longArrayOf(t0, t0 + 1000), doubleArrayOf(46.0, 46.001), doubleArrayOf(-121.0, -121.0), doubleArrayOf(Double.NaN, Double.NaN), doubleArrayOf(0.0, 0.0), floatArrayOf(5f, 5f))
        assertNull(PhotoGeo.interpolateAt(t, t0 + 500)!!.alt)
    }

    // ---- which run ----------------------------------------------------------------------------------------

    private fun photo(id: Long, at: Long) = PhotoEntity(id = id, sessionId = "s", uri = "content://x/$id", takenAt = at, lat = 46.0, lon = -121.0)

    private fun segment(start: Long, end: Long) = Segment(SegmentType.RUN, 0, 10, start, end, 800.0, 200.0, 2200.0, 2000.0, 20.0, 10.0, end - start, 20.0, 30.0, 46.0, -121.0, 46.01, -121.0)

    @Test
    fun aPhotoBelongsToTheRunItWasTakenOnOrJustAroundIt() {
        val run = segment(t0 + 60_000, t0 + 180_000)
        val photos = listOf(photo(1, t0 + 20_000), photo(2, t0 + 40_000), photo(3, t0 + 100_000), photo(4, t0 + 200_000), photo(5, t0 + 220_000))
        assertEquals(listOf(2L, 3L, 4L), PhotoGeo.forSegment(photos, run).map { it.id })
    }

    // ---- tapping a line on the map ---------------------------------------------------------------------------

    @Test
    fun distanceToASegmentIsMeasuredToTheNearestPointOnIt() {
        assertEquals(25f, distanceToSegmentSq(5f, 5f, 0f, 0f, 10f, 0f), 1e-4f) // beside the middle: 5 px away
        assertEquals(50f, distanceToSegmentSq(15f, 5f, 0f, 0f, 10f, 0f), 1e-4f) // beyond the end: to the end point
        assertEquals(0f, distanceToSegmentSq(3f, 0f, 0f, 0f, 10f, 0f), 1e-6f)
        assertEquals(25f, distanceToSegmentSq(3f, 4f, 0f, 0f, 0f, 0f), 1e-6f) // a segment of no length is a point
    }
}
