import Foundation

/// What may be merged. A merged entry is one ski day, so recordings from different days are refused.
public enum MergeRules {
    /// Recordings dated differently still count as one outing (night skiing past midnight) when no further apart than this.
    public static let maxGapMs: Int64 = 6 * 3_600_000

    /// Why these sessions can't become one day, or nil when they can.
    public static func refusal(_ sessions: [SkiSession]) -> String? {
        let ordered = sessions.sorted { $0.startTimeMs < $1.startTimeMs }
        guard var previous = ordered.first else { return nil }
        var end = previous.endTimeMs ?? previous.startTimeMs
        for next in ordered.dropFirst() {
            if next.localDateKey != previous.localDateKey && next.startTimeMs - end > maxGapMs {
                return "These recordings are from different days. Only recordings of the same ski day can be merged."
            }
            end = max(end, next.endTimeMs ?? next.startTimeMs)
            previous = next
        }
        return nil
    }

    /// True when any two sessions were recording at the same time.
    public static func overlaps(_ sessions: [SkiSession]) -> Bool {
        var end = Int64.min
        for s in sessions.sorted(by: { $0.startTimeMs < $1.startTimeMs }) {
            if s.startTimeMs < end { return true }
            end = max(end, s.endTimeMs ?? s.startTimeMs)
        }
        return false
    }

    public static func mergeNotes(for sessions: [SkiSession]) -> String {
        var msg = "Runs and lifts are worked out again; your hand corrections are kept where they still fit."
        if overlaps(sessions) {
            msg += " Their times overlap, so where they do only one recording's GPS is used."
        }
        msg += " You can undo from the banner at the bottom."
        return msg
    }
}
