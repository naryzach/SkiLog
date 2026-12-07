package com.naryzach.skilog.tracking

import com.naryzach.skilog.core.Activity
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.core.Units
import com.naryzach.skilog.data.settings.Sport

data class NotificationContent(
    val title: String,
    /** The collapsed second line. */
    val text: String,
    /** Shown when the notification is expanded. */
    val bigText: String,
    /** Where it fits: the mountain. */
    val subText: String,
    /** A few characters for a status-bar chip on phones that promote ongoing notifications. */
    val chip: String,
)

/** The words on the ongoing notification, kept free of Android types so they can be tested. */
object NotificationText {

    fun runs(n: Int) = if (n == 1) "1 run" else "$n runs"
    fun lifts(n: Int) = if (n == 1) "1 lift" else "$n lifts"

    fun activityLabel(a: Activity, sport: Sport): String = when {
        a == Activity.SKIING && sport == Sport.SNOWBOARD -> "Riding"
        else -> a.label
    }

    fun compose(s: LiveState, u: UnitSystem): NotificationContent {
        val st = s.stats
        val runText = if (st.runCount == 0) "No runs yet" else runs(st.runCount)
        val summary = "${Units.distance(st.distanceM, u)} · ${Units.height(st.verticalM, u)} vertical"
        val top = if (st.topSpeed > 0) "top ${Units.speed(st.topSpeed, u)}" else "no top speed yet"
        val now = buildString {
            append("Now ${Units.speed(s.speedMps, u)}")
            if (!s.altM.isNaN()) append(" · ${Units.height(s.altM, u)}")
        }
        val sub = s.mountainName
        if (s.status == TrackStatus.RECORDING && s.lap.phase != LapPhase.NONE) return lapContent(s, u, summary, sub)
        return when (s.status) {
            TrackStatus.IDLE -> NotificationContent("Starting SkiLog…", "Getting ready to track", "Getting ready to track your day.", sub, "…")
            TrackStatus.FINISHING -> NotificationContent("Saving your day…", runText, "Working out your runs and lifts and saving the day.", sub, "Saving")
            TrackStatus.WAITING_FOR_GPS -> NotificationContent(
                title = "Looking for GPS…", text = if (st.runCount > 0) "$runText so far · $summary" else "Step outside for a clear view of the sky",
                bigText = "Waiting for a good GPS fix. It usually takes under a minute outdoors.", subText = sub, chip = "GPS…",
            )
            TrackStatus.PAUSED -> NotificationContent(
                title = "Paused · $runText", text = summary,
                bigText = "$summary\n$runText · ${lifts(st.liftCount)} · $top\nTracking is paused to save battery.", subText = sub, chip = "Paused",
            )
            TrackStatus.INTERRUPTED -> NotificationContent(
                title = "Recording was interrupted", text = "Tap to resume or save your day",
                bigText = "SkiLog was closed while recording. Open it to resume or save the day.", subText = sub, chip = "Resume",
            )
            else -> NotificationContent(
                title = "${activityLabel(s.activity, s.sport)} · $runText", text = summary,
                bigText = "$summary\n${runs(st.runCount)} · ${lifts(st.liftCount)} · $top\n$now", subText = sub,
                chip = if (st.runCount == 0) "0 runs" else runs(st.runCount),
            )
        }
    }

    fun savedTitle(runCount: Int, mountain: String): String =
        if (mountain.isBlank()) "Day saved · ${runs(runCount)}" else "$mountain saved · ${runs(runCount)}"

    /** Says when an armed lap is going to start, for the screen and the notification. */
    fun lapTrigger(lap: LapLive, u: UnitSystem): String {
        val drop = Units.height(LapDetector.CONFIRM_DROP_M, u)
        return when (if (lap.waitingForLift) LapDetector.Trigger.LIFT else lap.trigger) {
            LapDetector.Trigger.SPEED -> "Starts as soon as you pass ${Units.speed(LapDetector.START_SPEED, u)}."
            LapDetector.Trigger.LIFT -> "Waiting until you get off the lift."
            LapDetector.Trigger.DOWNHILL -> "Starts once you're moving and $drop below where you set off. Timed from your push-off."
            LapDetector.Trigger.CONFIRMING -> "Starts after ${Units.height(lap.dropLeftM, u)} more downhill. Timed from your push-off."
            LapDetector.Trigger.MANUAL -> "Auto start is off. Tap Start now when you're ready."
        }
    }

    private fun lapContent(s: LiveState, u: UnitSystem, daySummary: String, sub: String): NotificationContent {
        val lap = s.lap
        return if (lap.phase == LapPhase.ARMED) {
            val trigger = if (lap.waitingForLift) LapDetector.Trigger.LIFT else lap.trigger
            val (title, text, chip) = when (trigger) {
                LapDetector.Trigger.LIFT -> Triple("Fast lap · on the lift", "Waiting until you get off the lift", "Lift")
                LapDetector.Trigger.SPEED -> Triple("Fast lap · ready", "Starts when you pass ${Units.speed(LapDetector.START_SPEED, u)}", "Ready")
                LapDetector.Trigger.DOWNHILL -> Triple("Fast lap · ready", "Starts once you head downhill", "Ready")
                LapDetector.Trigger.CONFIRMING -> Triple("Fast lap · starting", "${Units.height(lap.dropLeftM, u)} more downhill", "Starting")
                LapDetector.Trigger.MANUAL -> Triple("Fast lap · manual start", "Tap Start now when you're ready", "Manual")
            }
            NotificationContent(
                title = title, text = text,
                bigText = "${lapTrigger(lap, u)}\nThe day so far: $daySummary", subText = sub, chip = chip,
            )
        } else {
            val now = "${Units.speed(lap.speedMps, u)} · top ${Units.speed(lap.topSpeedMps, u)}"
            NotificationContent(
                title = "Fast lap · timing", text = now,
                bigText = buildString {
                    append(now); append('\n'); append("${Units.distance(lap.distanceM, u)} so far")
                    if (!lap.maxG.isNaN()) append(" · peak ${Units.num(lap.maxG, 1)} g")
                },
                subText = sub, chip = "Lap",
            )
        }
    }
}
