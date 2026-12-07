package com.naryzach.skilog.ui.days

import com.naryzach.skilog.data.db.SessionEntity
import com.naryzach.skilog.data.repo.MergeRules
import com.naryzach.skilog.data.repo.SessionRepository.MergeResult
import com.naryzach.skilog.ui.components.Fmt

/** One line naming a recording, so the person can see exactly what is about to be combined. */
private fun line(s: SessionEntity): String {
    val to = s.endTime?.let { Fmt.time(it, s.zone) } ?: "…"
    return "• ${Fmt.shortDay(s.date)}, ${Fmt.time(s.startTime, s.zone)} – $to · ${Fmt.count(s.runCount, "run")}"
}

/** What the person should know before merging [picked] (which already pass [MergeRules.refusal]). */
internal fun mergeNotes(picked: List<SessionEntity>): String = buildString {
    append("Runs and lifts are worked out again; your hand corrections are kept where they still fit.")
    if (MergeRules.overlaps(picked)) append(" Their times overlap, so where they do only one recording's GPS is used.")
    append(" You can undo from the message at the bottom until you leave this screen.")
}

internal fun mergeConfirmation(picked: List<SessionEntity>): String =
    picked.sortedBy { it.startTime }.joinToString("\n") { line(it) } + "\n\nThey become one day. " + mergeNotes(picked)

internal fun mergedMessage(result: MergeResult.Merged): String {
    val s = result.session
    val lost = if (result.lostEdits > 0) " ${Fmt.count(result.lostEdits, "hand correction")} no longer fitted." else ""
    return "Merged into one day: ${Fmt.count(s.runCount, "run")}, ${Fmt.count(s.liftCount, "lift")}.$lost"
}
