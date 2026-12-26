import Foundation

/// Decides whether a recording was a day on the mountain, or only a wrong tap or a try-out in the car park.
public enum DayCheck {
    public static let minPoints = 20
    public static let minDurationMs: Int64 = 10 * 60_000

    public static func isWorthKeeping(points: Int, stats: SessionStats, durationMs: Int64, photos: Int, laps: Int) -> Bool {
        // Pictures and laps were made on purpose, so a day that has some is always kept.
        if photos > 0 || laps > 0 { return true }
        if points < minPoints { return false }
        return stats.runCount > 0 || stats.liftCount > 0 || durationMs >= minDurationMs
    }
}
