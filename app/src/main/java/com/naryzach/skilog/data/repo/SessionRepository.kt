package com.naryzach.skilog.data.repo

import androidx.room.withTransaction
import com.naryzach.skilog.core.Analysis
import com.naryzach.skilog.core.Mountain
import com.naryzach.skilog.core.Segment
import com.naryzach.skilog.core.Segmenter
import com.naryzach.skilog.core.SegmenterConfig
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.Track
import com.naryzach.skilog.core.TrackBuilder
import com.naryzach.skilog.core.TrackCodec
import com.naryzach.skilog.data.db.AppDatabase
import com.naryzach.skilog.data.db.LapEntity
import com.naryzach.skilog.data.db.LivePointEntity
import com.naryzach.skilog.data.db.PhotoEntity
import com.naryzach.skilog.data.db.SegmentEntity
import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.db.TrackBlobEntity
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.withContext
import java.time.ZoneId
import java.util.UUID

class SessionRepository(private val db: AppDatabase) {
    private val sessions = db.sessionDao()
    private val segments = db.segmentDao()
    private val tracks = db.trackDao()

    val finished: Flow<List<SessionEntity>> = sessions.observeFinished()
    val allRuns: Flow<List<SegmentEntity>> = segments.observeAllRuns()
    val laps: Flow<List<LapEntity>> = db.lapDao().observeAll()

    fun observe(id: String): Flow<SessionEntity?> = sessions.observe(id)
    fun observeSegments(id: String): Flow<List<SegmentEntity>> = segments.observeFor(id)

    suspend fun get(id: String): SessionEntity? = sessions.get(id)
    suspend fun segmentsOf(id: String): List<SegmentEntity> = segments.listFor(id)

    // ---- fast laps -----------------------------------------------------------------------------

    suspend fun addLap(lap: LapEntity): Long = db.lapDao().insert(lap)
    suspend fun lap(id: Long): LapEntity? = db.lapDao().get(id)
    suspend fun lapsOf(sessionId: String): List<LapEntity> = db.lapDao().listFor(sessionId)
    suspend fun lapCount(sessionId: String): Int = db.lapDao().countFor(sessionId)
    suspend fun renameLap(id: Long, name: String) = db.lapDao().rename(id, name.trim())
    suspend fun deleteLap(id: Long) = db.lapDao().delete(id)

    // ---- photos --------------------------------------------------------------------------------

    fun observePhotos(sessionId: String): Flow<List<PhotoEntity>> = db.photoDao().observeFor(sessionId)
    suspend fun photosOf(sessionId: String): List<PhotoEntity> = db.photoDao().listFor(sessionId)
    suspend fun addPhoto(photo: PhotoEntity): Long = db.photoDao().insert(photo)
    suspend fun updatePhotoCaption(id: Long, caption: String) = db.photoDao().updateCaption(id, caption.trim())
    suspend fun deletePhoto(id: Long) = db.photoDao().delete(id)

    // ---- recording -----------------------------------------------------------------------------

    suspend fun unfinished(): SessionEntity? = sessions.unfinished()

    suspend fun saveLive(session: SessionEntity) = save(session)

    /** Adds the day or updates it in place, so the laps, segments and points that belong to it are kept. */
    suspend fun save(session: SessionEntity) {
        if (sessions.insertIfAbsent(session) == -1L) sessions.update(session)
    }

    suspend fun appendLive(sessionId: String, points: List<LivePointEntity>) {
        if (points.isNotEmpty()) tracks.addLive(points)
    }

    /** The points saved so far for a day that never got finished. */
    suspend fun loadLiveTrack(sessionId: String): Track = withContext(Dispatchers.Default) {
        val b = TrackBuilder()
        for (p in tracks.live(sessionId)) b.add(p.t, p.lat, p.lon, p.alt ?: Double.NaN, p.speed ?: Double.NaN, p.acc ?: Float.NaN, p.bearing ?: Float.NaN, p.gForce ?: Float.NaN, p.sats ?: -1)
        b.build()
    }

    /** Stores the day's points and segments and marks it finished. */
    suspend fun finish(session: SessionEntity, track: Track, analysis: Analysis): SessionEntity {
        val end = if (track.isEmpty) session.endTime ?: session.startTime else track.endTime
        val done = session.withStats(analysis.stats).copy(
            startTime = if (track.isEmpty) session.startTime else minOf(session.startTime, track.startTime),
            endTime = end, pointCount = track.size,
        )
        val blob = withContext(Dispatchers.Default) { TrackCodec.encode(track) }
        db.withTransaction {
            save(done)
            tracks.putBlob(TrackBlobEntity(done.id, blob))
            segments.deleteFor(done.id)
            segments.insertAll(analysis.segments.mapIndexed { i, s -> SegmentEntity.from(done.id, i, s) })
            tracks.clearLive(done.id)
        }
        return done
    }

    suspend fun delete(id: String) = sessions.delete(id)

    // ---- reading ---------------------------------------------------------------------------------

    suspend fun loadTrack(id: String): Track? = withContext(Dispatchers.Default) {
        val bytes = tracks.blob(id) ?: return@withContext null
        runCatching { TrackCodec.decode(bytes) }.getOrNull()
    }

    /** The saved track, or for a day that is still being recorded the points kept so far. Null when there is neither. */
    suspend fun loadAnyTrack(id: String): Track? = loadTrack(id) ?: loadLiveTrack(id).takeIf { !it.isEmpty }

    // ---- editing -----------------------------------------------------------------------------------

    suspend fun updateDetails(id: String, title: String, notes: String, rating: Int, conditions: String) {
        val s = sessions.get(id) ?: return
        sessions.update(s.copy(title = title.trim(), notes = notes.trim(), rating = rating.coerceIn(0, 5), conditions = conditions))
    }

    suspend fun setMountain(id: String, mountain: Mountain?, manual: Boolean) {
        val s = sessions.get(id) ?: return
        sessions.update(s.withMountain(mountain, manual))
    }

    /** Re-runs the detection on the saved points (after changing sensitivity, or to undo manual edits). */
    suspend fun reanalyze(id: String, cfg: SegmenterConfig): Analysis? {
        val s = sessions.get(id) ?: return null
        val track = loadTrack(id) ?: return null
        val analysis = withContext(Dispatchers.Default) { Segmenter.analyze(track, cfg) }
        db.withTransaction {
            sessions.update(s.withStats(analysis.stats))
            segments.deleteFor(id)
            segments.insertAll(analysis.segments.mapIndexed { i, seg -> SegmentEntity.from(id, i, seg) })
        }
        return analysis
    }

    /** "That wasn't a run, it was a lift": changes one segment's type and refreshes the day's totals. */
    suspend fun changeSegmentType(segmentId: Long, type: SegmentType, cfg: SegmenterConfig): Boolean {
        val seg = segments.get(segmentId) ?: return false
        if (seg.segmentType == type) return true
        val session = sessions.get(seg.sessionId) ?: return false
        val track = loadTrack(seg.sessionId) ?: return false
        val rebuilt = withContext(Dispatchers.Default) { Segmenter.rebuild(track, seg.startIdx, seg.endIdx, type, cfg) } ?: return false
        db.withTransaction {
            segments.update(SegmentEntity.from(seg.sessionId, seg.idx, rebuilt, edited = true).copy(id = seg.id))
            val all = segments.listFor(seg.sessionId).map { it.toSegment() }
            val stats = Segmenter.aggregate(all, session.trackDistanceM, session.maxAlt, session.minAlt, session.elapsedMs)
            sessions.update(session.withStats(stats))
        }
        return true
    }

    /** Everything needed to put the recordings back as they were before a merge. */
    class MergeUndo(
        val sessions: List<SessionEntity>,
        val segments: List<SegmentEntity>,
        val blobs: List<TrackBlobEntity>,
        val laps: List<LapEntity>,
        val photos: List<PhotoEntity> = emptyList(),
    )

    sealed interface MergeResult {
        /** [lostEdits] counts hand corrections that no longer line up with a run or lift after the merge. */
        data class Merged(val session: SessionEntity, val undo: MergeUndo, val lostEdits: Int) : MergeResult
        data class Refused(val reason: String) : MergeResult
    }

    /**
     * Merges [otherIds] into [keepId]: combines their GPS tracks chronologically, re-runs run/lift detection (keeping hand
     * corrections), preserves notes/conditions/mountain/fast laps from every recording, and removes the absorbed sessions.
     * Refuses, changing nothing, if they are not one ski day or any of their tracks cannot be read.
     */
    suspend fun merge(keepId: String, otherIds: List<String>, cfg: SegmenterConfig): MergeResult {
        val failed = MergeResult.Refused("Couldn't merge those recordings.")
        val toAbsorb = otherIds.filter { it != keepId }.distinct()
        if (toAbsorb.isEmpty()) return failed
        val keep = sessions.get(keepId)?.takeIf { it.isFinished } ?: return failed
        val others = toAbsorb.mapNotNull { sessions.get(it)?.takeIf { s -> s.isFinished } }
        if (others.size != toAbsorb.size) return failed

        val allSessions = (listOf(keep) + others).sortedBy { it.startTime }
        MergeRules.refusal(allSessions)?.let { return MergeResult.Refused(it) }
        val loaded = allSessions.map { s ->
            loadTrack(s.id) ?: return MergeResult.Refused("The GPS track of ${s.displayTitle} (${s.date}) can't be read, so nothing was merged.")
        }
        if (loaded.all { it.isEmpty }) return failed
        val undo = MergeUndo(
            sessions = allSessions,
            segments = allSessions.flatMap { segments.listFor(it.id) },
            blobs = allSessions.mapNotNull { s -> tracks.blob(s.id)?.let { TrackBlobEntity(s.id, it) } },
            laps = allSessions.flatMap { db.lapDao().listFor(it.id) },
            photos = allSessions.flatMap { db.photoDao().listFor(it.id) },
        )

        val (mergedTrack, analysis, blob) = withContext(Dispatchers.Default) {
            val merged = Track.merge(loaded)
            Triple(merged, Segmenter.analyze(merged, cfg), TrackCodec.encode(merged))
        }
        val carried = withContext(Dispatchers.Default) { carryOverEdits(mergedTrack, analysis.segments, undo.segments.filter { it.edited }, cfg) }
        val finalSegments = carried.segments.map { it.first }
        val stats = Segmenter.aggregate(finalSegments, analysis.stats.trackDistanceM, analysis.stats.maxAlt, analysis.stats.minAlt, analysis.stats.elapsedMs)
        val mergedSession = mergeSessionMetadata(keep, allSessions, mergedTrack, analysis.copy(segments = finalSegments, stats = stats))
        db.withTransaction {
            undo.laps.sortedBy { it.startTime }.forEachIndexed { idx, lap -> db.lapDao().moveToSession(lap.id, keepId, idx) }
            for (photo in undo.photos) db.photoDao().moveToSession(photo.id, keepId)
            sessions.update(mergedSession)
            tracks.putBlob(TrackBlobEntity(keepId, blob))
            segments.deleteFor(keepId)
            segments.insertAll(carried.segments.mapIndexed { i, (seg, edited) -> SegmentEntity.from(keepId, i, seg, edited) })
            for (other in others) sessions.delete(other.id)
        }
        return MergeResult.Merged(mergedSession, undo, carried.lost)
    }

    /** Puts the recordings of a merge back exactly as they were. */
    suspend fun undoMerge(undo: MergeUndo) {
        db.withTransaction {
            for (s in undo.sessions) save(s)
            for (s in undo.sessions) segments.deleteFor(s.id)
            segments.insertAll(undo.segments)
            for (b in undo.blobs) tracks.putBlob(b)
            for (lap in undo.laps) db.lapDao().moveToSession(lap.id, lap.sessionId, lap.idx)
            for (photo in undo.photos) db.photoDao().moveToSession(photo.id, photo.sessionId)
        }
    }

    /** Segments after a merge, each marked if it carries a hand correction, and how many corrections found no home. */
    internal class CarriedEdits(val segments: List<Pair<Segment, Boolean>>, val lost: Int)

    companion object {
        /**
         * Re-applies "that was actually a lift" corrections to a freshly analyzed day: each goes to the segment it shares most
         * time with, provided that overlap is at least half of both.
         */
        internal fun carryOverEdits(track: Track, fresh: List<Segment>, edits: List<SegmentEntity>, cfg: SegmenterConfig): CarriedEdits {
            val out = fresh.map { it to false }.toMutableList()
            var lost = 0
            for (edit in edits.sortedByDescending { it.durationMs }) {
                fun shared(s: Segment) = minOf(s.endTime, edit.endTime) - maxOf(s.startTime, edit.startTime)
                val best = out.indices.filter { !out[it].second }.maxByOrNull { shared(out[it].first) }
                val seg = best?.let { out[it].first }
                if (best == null || seg == null || shared(seg) <= 0 || shared(seg) * 2 < edit.durationMs || shared(seg) * 2 < seg.durationMs) {
                    lost++
                    continue
                }
                val changed = if (seg.type == edit.segmentType) seg else Segmenter.rebuild(track, seg.startIdx, seg.endIdx, edit.segmentType, cfg)
                if (changed == null) lost++ else out[best] = changed to true
            }
            return CarriedEdits(out, lost)
        }

        internal fun mergeSessionMetadata(
            keep: SessionEntity,
            orderedSessions: List<SessionEntity>,
            mergedTrack: Track,
            analysis: Analysis,
        ): SessionEntity {
            val earliest = orderedSessions.first()
            val latest = orderedSessions.last()
            val mountainSource = when {
                keep.mountainManual -> keep
                orderedSessions.any { it.mountainManual } -> orderedSessions.first { it.mountainManual }
                keep.mountainKey.isNotBlank() -> keep
                orderedSessions.any { it.mountainKey.isNotBlank() } -> orderedSessions.first { it.mountainKey.isNotBlank() }
                keep.mountainName.isNotBlank() -> keep
                else -> orderedSessions.firstOrNull { it.mountainName.isNotBlank() } ?: keep
            }
            val title = keep.title.ifBlank { orderedSessions.firstOrNull { it.title.isNotBlank() }?.title.orEmpty() }
            val notes = orderedSessions.map { it.notes.trim() }.filter { it.isNotBlank() }.distinct().joinToString("\n\n")
            val rating = if (keep.rating > 0) keep.rating else orderedSessions.maxOf { it.rating }
            val conditions = orderedSessions
                .flatMap { it.conditions.split(',') }
                .map { it.trim() }
                .filter { it.isNotBlank() }
                .distinct()
                .joinToString(",")
            val start = minOf(mergedTrack.startTime, earliest.startTime)
            val end = maxOf(mergedTrack.endTime, orderedSessions.mapNotNull { it.endTime }.maxOrNull() ?: mergedTrack.endTime)
            return keep.withStats(analysis.stats).copy(
                startTime = start,
                endTime = end,
                zoneId = earliest.zoneId,
                title = title,
                mountainKey = mountainSource.mountainKey,
                mountainName = mountainSource.mountainName,
                mountainRegion = mountainSource.mountainRegion,
                mountainLat = mountainSource.mountainLat,
                mountainLon = mountainSource.mountainLon,
                mountainManual = mountainSource.mountainManual,
                notes = notes,
                rating = rating,
                conditions = conditions,
                batteryStart = earliest.batteryStart,
                batteryEnd = latest.batteryEnd,
                source = if (orderedSessions.any { it.source == "RECORDED" }) "RECORDED" else keep.source,
                pointCount = mergedTrack.size,
            )
        }
    }

    // ---- importing ---------------------------------------------------------------------------------

    sealed interface ImportResult {
        data class Added(val id: String, val analysis: Analysis) : ImportResult
        data object Duplicate : ImportResult
        data object TooShort : ImportResult
    }

    /** Extra details an import can bring along (Ski Tracks files carry a name, rating and sport). */
    data class ImportDetails(
        val title: String = "",
        val notes: String = "",
        val rating: Int = 0,
        val conditions: String = "",
        val sport: String = "SKI",
        val zone: ZoneId = ZoneId.systemDefault(),
    )

    /** Adds a day from GPS points that did not come from live recording (a GPX or Ski Tracks file). */
    suspend fun importTrack(track: Track, mountain: Mountain?, cfg: SegmenterConfig, details: ImportDetails = ImportDetails()): ImportResult {
        if (track.size < 30 || track.endTime - track.startTime < 120_000) return ImportResult.TooShort
        if (sessions.countStartingBetween(track.startTime - 90_000, track.startTime + 90_000) > 0) return ImportResult.Duplicate
        val analysis = withContext(Dispatchers.Default) { Segmenter.analyze(track, cfg) }
        val base = SessionEntity(
            id = UUID.randomUUID().toString(), startTime = track.startTime, endTime = track.endTime, zoneId = details.zone.id,
            title = details.title, notes = details.notes, rating = details.rating.coerceIn(0, 5), conditions = details.conditions,
            sport = details.sport, source = "IMPORTED",
        ).withMountain(mountain, manual = false)
        val saved = finish(base, track, analysis)
        return ImportResult.Added(saved.id, analysis)
    }
}
