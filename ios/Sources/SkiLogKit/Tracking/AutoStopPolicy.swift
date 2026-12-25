import Foundation

/// Decides when SkiLog should end the day automatically (driving home or long idle).
public enum AutoStopPolicy {
    public static let drivingSpeed: Double = 13.0
    public static let drivingForMs: Int64 = 150_000
    private static let drivingResetSpeed: Double = drivingSpeed * 0.7

    public struct Stop: Equatable, Sendable {
        public let reason: String
        public let trimAfter: Int64

        public init(reason: String, trimAfter: Int64) {
            self.reason = reason
            self.trimAfter = trimAfter
        }
    }

    public struct Result: Equatable, Sendable {
        public let stop: Stop?
        public let fastSince: Int64

        public init(stop: Stop?, fastSince: Int64) {
            self.stop = stop
            self.fastSince = fastSince
        }
    }

    public static func evaluate(
        enabled: Bool,
        idleMinutes: Int,
        startTime: Int64,
        lastFixTime: Int64,
        currentSpeed: Double,
        activity: Activity,
        lastActiveEnd: Int64?,
        fastSince: Int64
    ) -> Result {
        var fast = fastSince
        if currentSpeed >= drivingSpeed {
            if fast == 0 { fast = lastFixTime }
        } else if currentSpeed < drivingResetSpeed {
            fast = 0
        }
        if !enabled { return Result(stop: nil, fastSince: fast) }

        if fast != 0 && lastFixTime - fast >= drivingForMs {
            return Result(stop: Stop(reason: "it looks like you're driving", trimAfter: fast - 30_000), fastSince: fast)
        }
        let lastActive = lastActiveEnd ?? startTime
        if lastFixTime - lastActive >= Int64(idleMinutes) * 60_000 && activity != .skiing && activity != .onLift {
            return Result(stop: Stop(reason: "you haven't skied for a while", trimAfter: lastActive + 5 * 60_000), fastSince: fast)
        }
        return Result(stop: nil, fastSince: fast)
    }
}
