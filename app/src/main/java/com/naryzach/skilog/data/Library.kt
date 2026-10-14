package com.naryzach.skilog.data

import com.naryzach.skilog.core.Analytics
import com.naryzach.skilog.core.Courses
import com.naryzach.skilog.core.DayStat
import com.naryzach.skilog.core.Season
import com.naryzach.skilog.data.db.LapEntity
import com.naryzach.skilog.data.db.SegmentEntity
import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.settings.AppSettings

/** One consistent snapshot of everything the analytics screens read: finished days, every run, and the settings. */
class Library(
    val sessions: List<SessionEntity>,
    val runs: List<SegmentEntity>,
    val settings: AppSettings,
    /** Every fast lap, newest first. */
    val laps: List<LapEntity> = emptyList(),
) {
    /** Laps that start and finish in the same places: fastest first inside a course, most-skied courses first. */
    class Course(val number: Int, val laps: List<LapEntity>, val mountainName: String) {
        val best: LapEntity get() = laps.first()
        val name: String get() = laps.firstOrNull { it.name.isNotBlank() }?.name ?: ("Course $number" + if (mountainName.isNotBlank()) " at $mountainName" else "")
    }

    val courses: List<Course> by lazy {
        val byId = laps.associateBy { it.id }
        Courses.group(laps.map { it.toCourseLap() }).mapIndexed { i, group ->
            val inCourse = group.mapNotNull { byId[it.id] }
            Course(i + 1, inCourse, inCourse.firstNotNullOfOrNull { l -> session(l.sessionId)?.mountainName?.ifBlank { null } }.orEmpty())
        }
    }

    fun courseOf(lapId: Long): Course? = courses.firstOrNull { c -> c.laps.any { it.id == lapId } }

    /** Newest first. */
    val days: List<DayStat> by lazy { sessions.map { it.toDayStat() } }
    private val byId: Map<String, SessionEntity> by lazy { sessions.associateBy { it.id } }

    fun session(id: String): SessionEntity? = byId[id]

    val seasons: List<Season> by lazy { Analytics.seasonsPresent(days, settings.seasonStartMonth) }
    val currentSeason: Season get() = Season.of(java.time.LocalDate.now(), settings.seasonStartMonth)

    fun daysIn(season: Season?, mountainKey: String? = null): List<DayStat> = days.filter {
        (season == null || it.date in season) && (mountainKey == null || mountainKeyOf(it) == mountainKey)
    }

    /** Every run on days that match the filter, with the day it belongs to. */
    fun runsIn(season: Season?, mountainKey: String? = null): List<Pair<SegmentEntity, SessionEntity>> = runs.mapNotNull { r ->
        val s = byId[r.sessionId] ?: return@mapNotNull null
        if (season != null && s.date !in season) return@mapNotNull null
        if (mountainKey != null && (s.mountainKey.ifBlank { Analytics.UNKNOWN_KEY }) != mountainKey) return@mapNotNull null
        r to s
    }

    private fun mountainKeyOf(d: DayStat) = d.mountainKey.ifBlank { Analytics.UNKNOWN_KEY }

    companion object {
        val EMPTY = Library(emptyList(), emptyList(), AppSettings())
    }
}
