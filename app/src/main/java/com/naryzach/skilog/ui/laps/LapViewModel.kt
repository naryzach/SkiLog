package com.naryzach.skilog.ui.laps

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.naryzach.skilog.AppContainer
import com.naryzach.skilog.core.LapProfile
import com.naryzach.skilog.core.Laps
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.data.db.LapEntity
import com.naryzach.skilog.data.settings.AppSettings
import com.naryzach.skilog.ui.components.Profiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlin.math.max

/** A lap's path for the map: points thinned to a few hundred, with the speed at each. */
class LapPath(val lat: DoubleArray, val lon: DoubleArray, val speed: DoubleArray)

/** Everything the lap screen draws that has to be worked out from the GPS track. */
class LapData(
    /** The other laps of this course, fastest first: what this one can be compared against. */
    val candidates: List<LapEntity>,
    val reference: LapEntity?,
    val profile: LapProfile?,
    val refProfile: LapProfile?,
    val path: LapPath?,
    val refPath: LapPath?,
)

@OptIn(ExperimentalCoroutinesApi::class)
class LapViewModel(private val c: AppContainer, val lapId: Long) : ViewModel() {
    val lap: StateFlow<LapEntity?> = c.sessions.laps.map { all -> all.firstOrNull { it.id == lapId } }.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val settings: StateFlow<AppSettings> = c.settings.settings.stateIn(viewModelScope, SharingStarted.Eagerly, AppSettings())

    /** The lap picked to compare against; null means "the best other lap of this course". */
    val chosenReference = MutableStateFlow<Long?>(null)
    val data = MutableStateFlow<LapData?>(null)
    val message = MutableStateFlow<String?>(null)

    private val tracks = HashMap<String, Track?>()

    init {
        viewModelScope.launch {
            // the laps of this course, and the picked reference: nothing else should make the charts be worked out again
            val key = combine(lap.filterNotNull(), c.library.filterNotNull(), chosenReference) { l, lib, picked ->
                val others = lib.courseOf(l.id)?.laps?.filter { it.id != l.id }.orEmpty()
                Triple(l, others, picked)
            }.distinctUntilChanged()
            key.collect { (l, others, picked) ->
                val reference = others.firstOrNull { it.id == picked } ?: others.firstOrNull()
                data.value = load(l, others, reference)
            }
        }
    }

    private suspend fun track(sessionId: String): Track? = if (tracks.containsKey(sessionId)) tracks[sessionId] else c.sessions.loadAnyTrack(sessionId).also { tracks[sessionId] = it }

    private suspend fun load(l: LapEntity, others: List<LapEntity>, reference: LapEntity?): LapData {
        val cfg = SegmenterConfig.forSensitivity(c.settings.current().sensitivity)
        val mine = track(l.sessionId)
        val theirs = if (reference == null) null else track(reference.sessionId)
        return withContext(Dispatchers.Default) {
            LapData(
                candidates = others, reference = reference,
                profile = mine?.let { Laps.profile(it, l.startTime, l.endTime, cfg) },
                refProfile = if (reference != null && theirs != null) Laps.profile(theirs, reference.startTime, reference.endTime, cfg) else null,
                path = mine?.let { path(it, l) },
                refPath = if (reference != null && theirs != null) path(theirs, reference) else null,
            )
        }
    }

    private fun path(track: Track, lap: LapEntity): LapPath? {
        val sub = track.trimmedTo(lap.startTime, lap.endTime)
        if (sub.size < 2) return null
        val raw = Profiles.rawSpeeds(sub)
        val stride = max(1, sub.size / 300)
        val idx = (0 until sub.size step stride).toMutableList().also { if (it.last() != sub.size - 1) it.add(sub.size - 1) }
        return LapPath(
            DoubleArray(idx.size) { sub.lat[idx[it]] }, DoubleArray(idx.size) { sub.lon[idx[it]] },
            DoubleArray(idx.size) { raw[idx[it]].let { v -> if (v.isNaN()) 0.0 else v } },
        )
    }

    /** Names the whole course: every lap on it takes the name, so it shows wherever the course does. */
    fun renameCourse(name: String) = viewModelScope.launch {
        val lib = c.library.value
        val ids = lib?.courseOf(lapId)?.laps?.map { it.id } ?: listOf(lapId)
        ids.forEach { c.sessions.renameLap(it, name) }
    }

    fun delete(onDone: () -> Unit) = viewModelScope.launch {
        c.sessions.deleteLap(lapId)
        onDone()
    }
}
