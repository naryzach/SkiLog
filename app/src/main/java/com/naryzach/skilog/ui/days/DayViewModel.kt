package com.naryzach.skilog.ui.days

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.naryzach.skilog.AppContainer
import com.naryzach.skilog.core.Mountain
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.core.TerrainBounds
import com.naryzach.skilog.core.TerrainStyle
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.data.db.LapEntity
import com.naryzach.skilog.data.db.PhotoEntity
import com.naryzach.skilog.data.db.SegmentEntity
import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.repo.SessionRepository.MergeResult
import com.naryzach.skilog.data.settings.AppSettings
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class DayViewModel(private val c: AppContainer, val id: String) : ViewModel() {
    val session: StateFlow<SessionEntity?> = c.sessions.observe(id).stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val segments: StateFlow<List<SegmentEntity>> = c.sessions.observeSegments(id).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())
    val settings: StateFlow<AppSettings> = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    val laps: StateFlow<List<LapEntity>> = c.sessions.laps.map { all -> all.filter { it.sessionId == id }.sortedBy { it.startTime } }.stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    val photos: StateFlow<List<PhotoEntity>> = c.sessions.observePhotos(id).stateIn(viewModelScope, SharingStarted.Eagerly, emptyList())

    fun setPhotoCaption(photoId: Long, caption: String) = viewModelScope.launch { c.sessions.updatePhotoCaption(photoId, caption) }

    /** Takes the pin off the map. The picture itself stays in the Photos app. */
    fun removePhoto(photoId: Long) = viewModelScope.launch { c.sessions.deletePhoto(photoId) }

    /** Null until the GPS points are read from the database. */
    val track = MutableStateFlow<Track?>(null)
    val trackMissing = MutableStateFlow(false)
    val busy = MutableStateFlow(false)
    val message = MutableStateFlow<String?>(null)

    val terrainBounds = MutableStateFlow<TerrainBounds?>(null)
    val terrainStyle = MutableStateFlow(TerrainStyle.TRAILS)

    init {
        viewModelScope.launch { reloadTrack() }
    }

    private suspend fun reloadTrack() {
        val t = c.sessions.loadTrack(id)
        track.value = t
        trackMissing.value = t == null
        if (t != null && !t.isEmpty) {
            var minLat = 90.0; var maxLat = -90.0; var minLon = 180.0; var maxLon = -180.0
            for (i in 0 until t.size) {
                minLat = minOf(minLat, t.lat[i])
                maxLat = maxOf(maxLat, t.lat[i])
                minLon = minOf(minLon, t.lon[i])
                maxLon = maxOf(maxLon, t.lon[i])
            }
            terrainBounds.value = c.terrain.overviewBounds(minLat, maxLat, minLon, maxLon)
        }
    }

    fun setTerrainStyle(style: TerrainStyle) {
        terrainStyle.value = style
    }

    private suspend fun config() = SegmenterConfig.forSensitivity(c.settings.current().sensitivity)

    fun saveDetails(title: String, notes: String, rating: Int, conditions: String) = viewModelScope.launch {
        c.sessions.updateDetails(id, title, notes, rating, conditions)
    }

    fun setMountain(m: Mountain?) = viewModelScope.launch { c.sessions.setMountain(id, m, manual = true) }

    fun reanalyze() = viewModelScope.launch {
        busy.value = true
        val a = c.sessions.reanalyze(id, config())
        busy.value = false
        message.value = if (a == null) "Couldn't re-analyze this day." else "Found ${a.stats.runCount} runs and ${a.stats.liftCount} lifts."
    }

    /** Set after a merge, while it can still be undone from the message at the bottom. */
    val merged = MutableStateFlow<MergeResult.Merged?>(null)

    fun mergeWith(otherIds: List<String>) = viewModelScope.launch {
        busy.value = true
        when (val result = c.sessions.merge(id, otherIds, config())) {
            is MergeResult.Merged -> { reloadTrack(); merged.value = result }
            is MergeResult.Refused -> message.value = result.reason
        }
        busy.value = false
    }

    fun undoMerge(result: MergeResult.Merged) = viewModelScope.launch {
        busy.value = true
        c.sessions.undoMerge(result.undo)
        reloadTrack()
        busy.value = false
    }

    fun changeType(segmentId: Long, type: SegmentType) = viewModelScope.launch {
        if (!c.sessions.changeSegmentType(segmentId, type, config())) message.value = "That stretch is too short to change."
    }

    fun delete(onDone: () -> Unit) = viewModelScope.launch {
        c.sessions.delete(id)
        onDone()
    }
}
