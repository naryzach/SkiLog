package com.naryzach.skilog.data.repo

import com.naryzach.skilog.data.db.SessionEntity

/** What may be merged. A merged entry is one ski day, so recordings from different days are refused. */
object MergeRules {
    /** Recordings dated differently still count as one outing (night skiing past midnight) when no further apart than this. */
    const val MAX_GAP_MS = 6 * 3_600_000L

    /** Why these can't become one day, or null when they can. */
    fun refusal(sessions: List<SessionEntity>): String? {
        val ordered = sessions.sortedBy { it.startTime }
        var previous = ordered.firstOrNull() ?: return null
        var end = previous.endTime ?: previous.startTime
        for (next in ordered.drop(1)) {
            if (next.date != previous.date && next.startTime - end > MAX_GAP_MS) {
                return "These recordings are from different days. Only recordings of the same ski day can be merged."
            }
            end = maxOf(end, next.endTime ?: next.startTime)
            previous = next
        }
        return null
    }

    /** True when any two of them were recording at the same time. */
    fun overlaps(sessions: List<SessionEntity>): Boolean {
        var end = Long.MIN_VALUE
        for (s in sessions.sortedBy { it.startTime }) {
            if (s.startTime < end) return true
            end = maxOf(end, s.endTime ?: s.startTime)
        }
        return false
    }
}
