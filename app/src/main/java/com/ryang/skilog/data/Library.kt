package com.ryang.skilog.data

import com.ryang.skilog.core.Analytics
import com.ryang.skilog.core.DayStat
import com.ryang.skilog.core.Season
import com.ryang.skilog.data.db.SegmentEntity
import com.ryang.skilog.data.db.SessionEntity
import com.ryang.skilog.data.settings.AppSettings

/** One consistent snapshot of everything the analytics screens read: finished days, every run, and the settings. */
class Library(
    val sessions: List<SessionEntity>,
    val runs: List<SegmentEntity>,
    val settings: AppSettings,
) {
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
