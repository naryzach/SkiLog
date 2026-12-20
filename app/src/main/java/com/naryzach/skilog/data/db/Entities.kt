package com.naryzach.skilog.data.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey
import com.naryzach.skilog.core.CourseLap
import com.naryzach.skilog.core.DayStat
import com.naryzach.skilog.core.LapStats
import com.naryzach.skilog.core.Mountain
import com.naryzach.skilog.core.Segment
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.core.SessionStats
import kotlinx.serialization.Serializable
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/** One day (or one outing) on snow. The statistics are cached here so lists and analytics never need the GPS points. */
@Serializable
@Entity(tableName = "sessions", indices = [Index("startTime")])
data class SessionEntity(
    @PrimaryKey val id: String,
    val startTime: Long,
    /** Null while the day is still being recorded. */
    val endTime: Long? = null,
    val zoneId: String = ZoneId.systemDefault().id,
    val sport: String = "SKI",
    val title: String = "",
    val mountainKey: String = "",
    val mountainName: String = "",
    val mountainRegion: String = "",
    val mountainLat: Double? = null,
    val mountainLon: Double? = null,
    /** True once the person picked the mountain themselves, so automatic detection never overrides it. */
    val mountainManual: Boolean = false,
    val notes: String = "",
    val rating: Int = 0,
    val conditions: String = "",
    val batteryStart: Int = -1,
    val batteryEnd: Int = -1,
    /** RECORDED or IMPORTED. */
    val source: String = "RECORDED",
    val pointCount: Int = 0,
    val runCount: Int = 0,
    val liftCount: Int = 0,
    val climbCount: Int = 0,
    val distanceM: Double = 0.0,
    val verticalM: Double = 0.0,
    val liftVerticalM: Double = 0.0,
    val topSpeed: Double = 0.0,
    val avgSpeed: Double = 0.0,
    val maxAlt: Double = 0.0,
    val minAlt: Double = 0.0,
    val runMs: Long = 0,
    val liftMs: Long = 0,
    val restMs: Long = 0,
    val longestRunM: Double = 0.0,
    val biggestDropM: Double = 0.0,
    val steepestDeg: Double = 0.0,
    val trackDistanceM: Double = 0.0,
    val elapsedMs: Long = 0,
) {
    val zone: ZoneId get() = runCatching { ZoneId.of(zoneId) }.getOrDefault(ZoneId.systemDefault())
    val date: LocalDate get() = Instant.ofEpochMilli(startTime).atZone(zone).toLocalDate()
    val isFinished: Boolean get() = endTime != null

    val stats: SessionStats
        get() = SessionStats(
            runCount, liftCount, climbCount, distanceM, verticalM, liftVerticalM, topSpeed, avgSpeed, maxAlt, minAlt,
            runMs, liftMs, restMs, longestRunM, biggestDropM, steepestDeg, trackDistanceM, elapsedMs,
        )

    fun withStats(s: SessionStats) = copy(
        runCount = s.runCount, liftCount = s.liftCount, climbCount = s.climbCount, distanceM = s.distanceM, verticalM = s.verticalM,
        liftVerticalM = s.liftVerticalM, topSpeed = s.topSpeed, avgSpeed = s.avgSpeed, maxAlt = s.maxAlt, minAlt = s.minAlt,
        runMs = s.runMs, liftMs = s.liftMs, restMs = s.restMs, longestRunM = s.longestRunM, biggestDropM = s.biggestDropM,
        steepestDeg = s.steepestDeg, trackDistanceM = s.trackDistanceM, elapsedMs = s.elapsedMs,
    )

    fun withMountain(m: Mountain?, manual: Boolean) = copy(
        mountainKey = m?.key.orEmpty(), mountainName = m?.name.orEmpty(), mountainRegion = m?.subtitle.orEmpty(),
        mountainLat = m?.lat, mountainLon = m?.lon, mountainManual = manual,
    )

    fun toDayStat() = DayStat(id, date, startTime, mountainKey, mountainName, stats, rating)

    /** What to call this day in a list: its title, else the mountain, else just "Ski day". */
    val displayTitle: String get() = title.ifBlank { mountainName.ifBlank { "Ski day" } }
}

@Serializable
@Entity(
    tableName = "segments",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class SegmentEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val idx: Int,
    val type: String,
    val startTime: Long,
    val endTime: Long,
    val startIdx: Int,
    val endIdx: Int,
    val startAlt: Double,
    val endAlt: Double,
    val distanceM: Double,
    val verticalM: Double,
    val maxSpeed: Double,
    val avgSpeed: Double,
    val movingMs: Long,
    val avgSlopeDeg: Double,
    val maxSlopeDeg: Double,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double,
    /** The person changed this one by hand. */
    val edited: Boolean = false,
) {
    val segmentType: SegmentType get() = SegmentType.fromName(type)
    val durationMs: Long get() = endTime - startTime

    fun toSegment() = Segment(
        segmentType, startIdx, endIdx, startTime, endTime, distanceM, verticalM, startAlt, endAlt, maxSpeed, avgSpeed, movingMs,
        avgSlopeDeg, maxSlopeDeg, startLat, startLon, endLat, endLon,
    )

    companion object {
        fun from(sessionId: String, index: Int, s: Segment, edited: Boolean = false) = SegmentEntity(
            sessionId = sessionId, idx = index, type = s.type.name, startTime = s.startTime, endTime = s.endTime,
            startIdx = s.startIdx, endIdx = s.endIdx, startAlt = s.startAlt, endAlt = s.endAlt, distanceM = s.distanceM,
            verticalM = s.verticalM, maxSpeed = s.maxSpeed, avgSpeed = s.avgSpeed, movingMs = s.movingMs,
            avgSlopeDeg = s.avgSlopeDeg, maxSlopeDeg = s.maxSlopeDeg, startLat = s.startLat, startLon = s.startLon,
            endLat = s.endLat, endLon = s.endLon, edited = edited,
        )
    }
}

/** The GPS points of a finished day, in the compact [com.naryzach.skilog.core.TrackCodec] form. */
@Entity(
    tableName = "track_blobs",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
)
class TrackBlobEntity(
    @PrimaryKey val sessionId: String,
    @ColumnInfo(typeAffinity = ColumnInfo.BLOB) val data: ByteArray,
)

/**
 * Points of the day being recorded right now, saved as they arrive so a crash or a killed app loses almost nothing.
 * Anything the phone did not report is null (SQLite stores NaN as NULL, so the columns must allow it).
 */
@Entity(
    tableName = "live_points",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
class LivePointEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val t: Long,
    val lat: Double,
    val lon: Double,
    val alt: Double?,
    val speed: Double?,
    val acc: Float?,
    val bearing: Float? = null,
    val gForce: Float? = null,
    val sats: Int? = null,
)

/** A fast lap: a timed run recorded in the high-detail mode. Its GPS points live in the day's track. */
@Serializable
@Entity(
    tableName = "laps",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class LapEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    /** Position among the day's laps, from 0. */
    val idx: Int,
    val name: String = "",
    val startTime: Long,
    val endTime: Long,
    val distanceM: Double,
    val verticalM: Double,
    val avgSpeed: Double,
    val topSpeed: Double,
    val avgSlopeDeg: Double,
    val maxSlopeDeg: Double,
    val maxG: Double? = null,
    val fixHz: Double = 0.0,
    val minSats: Int = -1,
    val startLat: Double,
    val startLon: Double,
    val endLat: Double,
    val endLon: Double,
    val startAlt: Double,
    val endAlt: Double,
    /** "t25;t50;t75;t100" in milliseconds from the start. */
    val splits: String = "",
) {
    val durationMs: Long get() = endTime - startTime
    val splitsMs: List<Long> get() = splits.split(';').mapNotNull { it.toLongOrNull() }

    fun toCourseLap() = CourseLap(id, startTime, durationMs, startLat, startLon, endLat, endLon, verticalM)

    companion object {
        fun from(sessionId: String, index: Int, s: LapStats, name: String = "") = LapEntity(
            sessionId = sessionId, idx = index, name = name, startTime = s.startTime, endTime = s.endTime, distanceM = s.distanceM,
            verticalM = s.verticalM, avgSpeed = s.avgSpeed, topSpeed = s.topSpeed, avgSlopeDeg = s.avgSlopeDeg, maxSlopeDeg = s.maxSlopeDeg,
            maxG = s.maxG, fixHz = s.fixHz, minSats = s.minSats, startLat = s.startLat, startLon = s.startLon, endLat = s.endLat, endLon = s.endLon,
            startAlt = s.startAlt, endAlt = s.endAlt, splits = s.splitsMs.joinToString(";"),
        )
    }
}

/** A photo taken during (or pinned to) a day. Only the MediaStore URI and coordinates live here — the JPEG stays in the phone's Photos gallery. */
@Serializable
@Entity(
    tableName = "photos",
    foreignKeys = [ForeignKey(SessionEntity::class, ["id"], ["sessionId"], onDelete = ForeignKey.CASCADE)],
    indices = [Index("sessionId")],
)
data class PhotoEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    val sessionId: String,
    val uri: String,
    val takenAt: Long,
    val lat: Double,
    val lon: Double,
    val alt: Double? = null,
    val caption: String = "",
)

/** A mountain the person added, or one found through OpenStreetMap and remembered for next time. */
@Serializable
@Entity(tableName = "user_mountains")
data class UserMountainEntity(
    @PrimaryKey val key: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val radiusM: Double = Mountain.DEFAULT_RADIUS_M,
    val country: String = "",
    val region: String = "",
    /** MANUAL or OSM. */
    val source: String = "MANUAL",
) {
    fun toMountain() = Mountain(key, name, lat, lon, country, region, radiusM)
}
