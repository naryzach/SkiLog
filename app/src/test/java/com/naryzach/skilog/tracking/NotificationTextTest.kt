package com.naryzach.skilog.tracking

import com.naryzach.skilog.core.Activity
import com.naryzach.skilog.core.SessionStats
import com.naryzach.skilog.core.UnitSystem
import com.naryzach.skilog.data.settings.Sport
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Locale

class NotificationTextTest {
    private val stats = SessionStats(runCount = 7, liftCount = 6, distanceM = 15_130.0, verticalM = 3_425.0, topSpeed = 21.0)
    private fun state(status: TrackStatus = TrackStatus.RECORDING, activity: Activity = Activity.SKIING, sport: Sport = Sport.SKI) =
        LiveState(status = status, sport = sport, activity = activity, stats = stats, speedMps = 10.0, altM = 1800.0, mountainName = "Crystal Mountain")

    private inline fun <T> us(block: () -> T): T {
        val saved = Locale.getDefault()
        Locale.setDefault(Locale.US)
        try { return block() } finally { Locale.setDefault(saved) }
    }

    @Test fun recordingShowsRunsDistanceAndVertical() = us {
        val c = NotificationText.compose(state(), UnitSystem.IMPERIAL)
        assertEquals("Skiing · 7 runs", c.title)
        assertEquals("9.40 mi · 11,237 ft vertical", c.text)
        assertTrue(c.bigText.contains("7 runs · 6 lifts · top 47 mph"))
        assertTrue(c.bigText.contains("Now 22 mph · 5,906 ft"))
        assertEquals("Crystal Mountain", c.subText)
        assertEquals("7 runs", c.chip)
    }

    @Test fun metricUnits() = us {
        val c = NotificationText.compose(state(), UnitSystem.METRIC)
        assertEquals("15.1 km · 3,425 m vertical", c.text)
        assertTrue(c.bigText.contains("top 76 km/h"))
    }

    @Test fun onTheLiftSaysSo() = us {
        assertEquals("On the lift · 7 runs", NotificationText.compose(state(activity = Activity.LIFT), UnitSystem.IMPERIAL).title)
        assertEquals("Resting · 7 runs", NotificationText.compose(state(activity = Activity.RESTING), UnitSystem.IMPERIAL).title)
    }

    @Test fun snowboardersRideRatherThanSki() = us {
        assertEquals("Riding · 7 runs", NotificationText.compose(state(sport = Sport.SNOWBOARD), UnitSystem.IMPERIAL).title)
    }

    @Test fun singularAndEmpty() = us {
        val empty = LiveState(status = TrackStatus.RECORDING, activity = Activity.LIFT, stats = SessionStats(), speedMps = 3.0)
        val c = NotificationText.compose(empty, UnitSystem.IMPERIAL)
        assertEquals("On the lift · No runs yet", c.title)
        assertTrue(c.bigText.contains("no top speed yet"))
        assertEquals("1 run", NotificationText.runs(1))
        assertEquals("1 lift", NotificationText.lifts(1))
    }

    @Test fun pausedAndWaitingStates() = us {
        assertEquals("Paused · 7 runs", NotificationText.compose(state(TrackStatus.PAUSED), UnitSystem.IMPERIAL).title)
        assertEquals("Looking for GPS…", NotificationText.compose(LiveState(status = TrackStatus.WAITING_FOR_GPS), UnitSystem.IMPERIAL).title)
        assertEquals("Recording was interrupted", NotificationText.compose(state(TrackStatus.INTERRUPTED), UnitSystem.IMPERIAL).title)
    }

    @Test fun fastLapReady() = us {
        val c = NotificationText.compose(state().copy(lap = LapLive(phase = LapPhase.ARMED)), UnitSystem.IMPERIAL)
        assertEquals("Fast lap · ready", c.title)
        assertEquals("Ready", c.chip)
        assertTrue(c.bigText.contains("The day so far"))
    }

    @Test fun fastLapWaitingForLift() = us {
        val c = NotificationText.compose(state(activity = Activity.LIFT).copy(lap = LapLive(phase = LapPhase.ARMED, waitingForLift = true)), UnitSystem.IMPERIAL)
        assertEquals("Fast lap · on the lift", c.title)
        assertEquals("Waiting until you get off the lift", c.text)
        assertEquals("Lift", c.chip)
        assertTrue(c.bigText.contains("The day so far"))
    }

    @Test fun fastLapSaysWhenItWillFire() = us {
        fun text(trigger: LapDetector.Trigger, dropLeft: Double = 5.0, u: UnitSystem = UnitSystem.IMPERIAL) =
            NotificationText.compose(state().copy(lap = LapLive(phase = LapPhase.ARMED, trigger = trigger, dropLeftM = dropLeft)), u).text
        assertEquals("Starts when you pass 6 mph", text(LapDetector.Trigger.SPEED))
        assertEquals("Starts when you pass 9 km/h", text(LapDetector.Trigger.SPEED, u = UnitSystem.METRIC))
        assertEquals("Starts once you head downhill", text(LapDetector.Trigger.DOWNHILL))
        assertEquals("7 ft more downhill", text(LapDetector.Trigger.CONFIRMING, dropLeft = 2.0))
        assertEquals("Tap Start now when you're ready", text(LapDetector.Trigger.MANUAL))
        assertTrue(NotificationText.lapTrigger(LapLive(phase = LapPhase.ARMED, trigger = LapDetector.Trigger.DOWNHILL), UnitSystem.IMPERIAL).contains("16 ft"))
    }

    @Test fun fastLapTimingShowsSpeedDistanceAndG() = us {
        val lap = LapLive(phase = LapPhase.ACTIVE, startTime = 5_000, speedMps = 20.0, topSpeedMps = 24.0, distanceM = 805.0, maxG = 1.84)
        val c = NotificationText.compose(state().copy(lap = lap), UnitSystem.IMPERIAL)
        assertEquals("Fast lap · timing", c.title)
        assertEquals("45 mph · top 54 mph", c.text)
        assertTrue(c.bigText.contains("0.50 mi so far · peak 1.8 g"))
        // without a motion sensor reading there is no G in the text
        val noG = NotificationText.compose(state().copy(lap = lap.copy(maxG = Double.NaN)), UnitSystem.METRIC)
        assertTrue(noG.bigText.contains("0.81 km so far"))
        assertTrue(!noG.bigText.contains(" g"))
    }

    @Test fun fastLapIsIgnoredWhilePaused() = us {
        val c = NotificationText.compose(state(TrackStatus.PAUSED).copy(lap = LapLive(phase = LapPhase.ACTIVE)), UnitSystem.IMPERIAL)
        assertEquals("Paused · 7 runs", c.title)
    }

    @Test fun savedTitle() {
        assertEquals("Crystal Mountain saved · 7 runs", NotificationText.savedTitle(7, "Crystal Mountain"))
        assertEquals("Day saved · 1 run", NotificationText.savedTitle(1, ""))
    }

    @Test fun theClockStopsWhilePaused() {
        val s = LiveState(status = TrackStatus.PAUSED, startTime = 1_000_000, pausedMs = 60_000, pausedAt = 1_600_000)
        assertEquals(540_000, s.elapsedMs(now = 9_999_999))
        val r = LiveState(status = TrackStatus.RECORDING, startTime = 1_000_000, pausedMs = 60_000)
        assertEquals(940_000, r.elapsedMs(now = 2_000_000))
    }
}
