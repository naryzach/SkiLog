package com.naryzach.skilog.data.media

import android.content.Context
import android.net.Uri
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.data.db.PhotoEntity
import com.naryzach.skilog.data.repo.SessionRepository
import com.naryzach.skilog.tracking.TrackingEngine

/** Puts a picture the camera has just taken on the map of the day it was taken in. */
class PhotoPinner(private val sessions: SessionRepository, private val tracking: TrackingEngine) {
    sealed interface Outcome {
        data class Pinned(val photo: PhotoEntity) : Outcome

        /** The picture is safe in the Photos app, but SkiLog could not tell where it was taken. */
        data class NotPinned(val reason: String) : Outcome
    }

    /**
     * [launchedAt] is when the camera was opened, [sessionId] the day that was being recorded then. The position comes from the
     * recorded track at the time the shutter was pressed (read from the picture), not from where the phone is now: the camera app
     * can take a while to hand back, and the person has often skied on by then.
     */
    suspend fun pin(context: Context, uri: Uri, launchedAt: Long, sessionId: String): Outcome {
        PhotoStore.afterCapture(context, uri)
        val now = System.currentTimeMillis()
        val exif = PhotoStore.readExif(context, uri)
        val takenAt = PhotoGeo.captureTime(exif.takenAt, exif.modifiedAt, launchedAt, now)

        val live = tracking.state.value
        val recording = live.sessionId == sessionId
        val track: Track? = if (recording) tracking.snapshotTrack() else sessions.loadAnyTrack(sessionId)
        val lastFix = if (recording && !live.latitude.isNaN() && !live.longitude.isNaN()) {
            PhotoLocation(live.latitude, live.longitude, live.altM.takeUnless { it.isNaN() })
        } else null

        val where = PhotoGeo.resolve(track, takenAt, exif.location, lastFix)
            ?: return Outcome.NotPinned("The picture is in your Photos app, but SkiLog doesn't know where you were yet.")
        val photo = PhotoEntity(sessionId = sessionId, uri = uri.toString(), takenAt = takenAt, lat = where.lat, lon = where.lon, alt = where.alt)
        // the day can have been deleted while the camera was open; the picture is still in the Photos app
        val id = runCatching { sessions.addPhoto(photo) }.getOrNull()
            ?: return Outcome.NotPinned("The picture is in your Photos app, but the day it belongs to is gone.")
        return Outcome.Pinned(photo.copy(id = id))
    }
}
