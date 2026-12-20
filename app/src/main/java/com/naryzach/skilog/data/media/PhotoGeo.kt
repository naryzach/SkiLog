package com.naryzach.skilog.data.media

import com.naryzach.skilog.core.Segment
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.data.db.PhotoEntity

data class PhotoLocation(val lat: Double, val lon: Double, val alt: Double?)

/** What the camera app wrote into the picture and what the media database knows about the file. Every part can be missing. */
data class PhotoExif(val takenAt: Long?, val modifiedAt: Long?, val location: PhotoLocation?)

/** Working out when and where a photo was taken. Pure functions, so they can be tested without a phone. */
object PhotoGeo {
    /** The camera app may take this long after we left, or stamp a clock a few seconds off, and still be believed. */
    private const val SLACK_MS = 5_000L

    /** Further apart than this, two fixes say little about what happened between them, so the nearer one is used rather than a straight line. */
    const val MAX_INTERPOLATE_GAP_MS = 30_000L

    /**
     * The moment of the shutter. The camera stamps the picture with its own time; that is believed when it falls between the moment
     * the camera was opened and now. Failing that the file's last-written time, and failing that now (the camera has just closed).
     */
    fun captureTime(exifTime: Long?, modifiedAt: Long?, launchedAt: Long, now: Long): Long {
        val window = (launchedAt - SLACK_MS)..(now + SLACK_MS)
        exifTime?.takeIf { it in window }?.let { return it }
        modifiedAt?.takeIf { it in window }?.let { return it }
        return now
    }

    /** Milliseconds to add to an EXIF time that is whole seconds: its sub-second field ("37" is 0.37 s), or half a second when there is none. */
    fun subSecondMs(fraction: String?): Long {
        val digits = fraction?.trim()?.takeIf { it.isNotEmpty() && it.all(Char::isDigit) } ?: return 500L
        return digits.take(3).padEnd(3, '0').toLong()
    }

    /**
     * Where a photo was taken: the recorded track at that moment is the most trustworthy source, because the camera app's own
     * position stamp is often the phone's last network fix. Then the stamp, then the last fix we saw, otherwise nowhere.
     */
    fun resolve(track: Track?, takenAt: Long, exif: PhotoLocation? = null, lastFix: PhotoLocation? = null): PhotoLocation? {
        if (track != null) interpolateAt(track, takenAt)?.let { return it }
        return exif?.takeIf { it.isValid() } ?: lastFix?.takeIf { it.isValid() }
    }

    /**
     * The position on [track] at [timeMs]. Between two fixes it is a straight line, unless they are far apart in time (GPS lost,
     * recording paused), when the nearer fix is used. Null when [timeMs] is more than 15 minutes outside the track.
     */
    fun interpolateAt(track: Track, timeMs: Long, maxEdgeMarginMs: Long = 15 * 60_000L): PhotoLocation? {
        if (track.isEmpty) return null
        if (timeMs < track.startTime - maxEdgeMarginMs || timeMs > track.endTime + maxEdgeMarginMs) return null
        if (timeMs <= track.startTime) return at(track, 0)
        if (timeMs >= track.endTime) return at(track, track.size - 1)
        // the fixes either side of the moment
        var lo = 0
        var hi = track.size - 1
        while (lo + 1 < hi) {
            val mid = (lo + hi) ushr 1
            if (track.t[mid] <= timeMs) lo = mid else hi = mid
        }
        val gap = track.t[hi] - track.t[lo]
        if (gap > MAX_INTERPOLATE_GAP_MS) return at(track, if (timeMs - track.t[lo] <= track.t[hi] - timeMs) lo else hi)
        val f = (timeMs - track.t[lo]).toDouble() / gap.coerceAtLeast(1L).toDouble()
        val a0 = track.alt[lo]
        val a1 = track.alt[hi]
        val alt = when {
            !a0.isNaN() && !a1.isNaN() -> a0 + (a1 - a0) * f
            !a0.isNaN() -> a0
            !a1.isNaN() -> a1
            else -> null
        }
        return PhotoLocation(track.lat[lo] + (track.lat[hi] - track.lat[lo]) * f, track.lon[lo] + (track.lon[hi] - track.lon[lo]) * f, alt)
    }

    /** Photos taken during a run or lift, or just before it started or after it ended (at the top of the lift, say). */
    fun forSegment(photos: List<PhotoEntity>, seg: Segment, marginMs: Long = 30_000L): List<PhotoEntity> =
        photos.filter { it.takenAt in (seg.startTime - marginMs)..(seg.endTime + marginMs) }

    private fun at(track: Track, i: Int) = PhotoLocation(track.lat[i], track.lon[i], track.alt[i].takeUnless { it.isNaN() })

    private fun PhotoLocation.isValid() = !lat.isNaN() && !lon.isNaN() && lat in -90.0..90.0 && lon in -180.0..180.0 && !(lat == 0.0 && lon == 0.0)
}
