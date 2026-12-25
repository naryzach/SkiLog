import Foundation

/// Decides when a fast lap starts and ends from a stream of (time, speed, activity, altitude) samples.
public final class LapDetector {
    public enum Phase: Equatable, Sendable { case idle, armed, active }

    public enum Event: Equatable, Sendable {
        case started(time: Int64)
        case ended(time: Int64, reason: String)
        case armTimedOut
        case aborted
    }

    public enum Trigger: Equatable, Sendable { case speed, lift, downhill, confirming, manual }

    public static let restSpeed: Double = 0.8
    public static let startSpeed: Double = 2.5
    public static let fastStartSpeed: Double = 5.0
    public static let stopSpeed: Double = 1.0
    public static let resumeSpeed: Double = 1.5
    public static let stopForMs: Int64 = 3_000
    public static let minLapMs: Int64 = 5_000
    public static let minDistanceM: Double = 50.0
    public static let maxLapMs: Int64 = 20 * 60_000
    public static let armTimeoutMs: Int64 = 10 * 60_000
    public static let liftExitRestMs: Int64 = 2_000
    public static let maxLiftWaitMs: Int64 = 30 * 60_000
    public static let confirmDropM: Double = 5.0
    public static let liftRiseM: Double = 6.0
    private static let climbLookBackMs: Int64 = 8_000
    private static let climbRiseM: Double = 6.0
    private static let bottomWithinM: Double = 15.0
    private static let heightWindowMs: Int64 = 3_000
    private static let historyMs: Int64 = 12_000

    public private(set) var autoStart: Bool
    public private(set) var autoEnd: Bool
    public private(set) var phase: Phase = .idle
    public private(set) var startedAt: Int64 = 0
    public private(set) var waitingForLift: Bool = false
    public private(set) var dropLeftM: Double = LapDetector.confirmDropM

    public var trigger: Trigger {
        if waitingForLift { return .lift }
        if !autoStart { return .manual }
        if pendingStart != 0 { return .confirming }
        if rodeLift { return .downhill }
        return .speed
    }

    private var armedAt: Int64 = 0
    private var liftWaitStartedAt: Int64 = 0
    private var liftRestSince: Int64 = 0
    private var recent: [(Int64, Double)] = []
    private var lastT: Int64 = 0
    private var lastV: Double = 0.0
    private var traveled: Double = 0.0
    private var slowSince: Int64 = 0

    private var heights: [(Int64, Double)] = []
    private var startHeight: Double = .nan

    private var pendingStart: Int64 = 0
    private var pendingHeight: Double = .nan
    private var pendingTravel: Double = 0.0
    private var pendingT: Int64 = 0
    private var pendingStillSince: Int64 = 0
    private var rodeLift: Bool = false

    public init(autoStart: Bool = true, autoEnd: Bool = true) {
        self.autoStart = autoStart
        self.autoEnd = autoEnd
    }

    public func setAuto(start: Bool, end: Bool) {
        autoStart = start
        autoEnd = end
        if !start { pendingStart = 0 }
    }

    public func arm(now: Int64, onLift: Bool = false, atBottom: Bool = false) {
        phase = .armed
        armedAt = now
        waitingForLift = onLift
        liftWaitStartedAt = onLift ? now : 0
        liftRestSince = 0
        recent.removeAll()
        heights.removeAll()
        pendingStart = 0
        startHeight = .nan
        dropLeftM = Self.confirmDropM
        rodeLift = onLift || atBottom
    }

    public func startNow(now: Int64) {
        pendingStart = 0
        startHeight = .nan
        phase = .active
        waitingForLift = false
        liftWaitStartedAt = 0
        liftRestSince = 0
        startedAt = now
        lastT = now
        lastV = 0.0
        traveled = 0.0
        slowSince = 0
    }

    public func cancel() {
        pendingStart = 0
        startHeight = .nan
        phase = .idle
        waitingForLift = false
        liftWaitStartedAt = 0
        liftRestSince = 0
        recent.removeAll()
    }

    public func finishNow(now: Int64) -> Event? {
        guard phase == .active else { return nil }
        phase = .idle
        return .ended(time: now, reason: "you ended it")
    }

    public func onSample(t: Int64, speed: Double, activity: Activity = .moving, altitude: Double = .nan) -> Event? {
        switch phase {
        case .idle:
            return nil
        case .armed:
            record(t: t, altitude: altitude)
            return armed(t: t, v: speed, activity: activity)
        case .active:
            if !startHeight.isNaN { record(t: t, altitude: altitude) }
            return takeBackIfClimbing(t: t) ?? active(t: t, v: speed)
        }
    }

    private func record(t: Int64, altitude: Double) {
        if altitude.isNaN { return }
        heights.append((t, altitude))
        while heights.count > 1 && t - heights[0].0 > Self.historyMs {
            heights.removeFirst()
        }
    }

    private func takeBackIfClimbing(t: Int64) -> Event? {
        guard !startHeight.isNaN else { return nil }
        let height = heightAt(at: t)
        if height.isNaN { return nil }
        if height <= startHeight - Self.confirmDropM {
            startHeight = .nan
            return nil
        }
        if height < startHeight + Self.liftRiseM { return nil }
        startHeight = .nan
        phase = .armed
        holdForLift(t: t)
        return .aborted
    }

    private func heightAt(at: Int64) -> Double {
        var sum = 0.0
        var n = 0
        for (ti, h) in heights where ti <= at && at - ti <= Self.heightWindowMs {
            sum += h
            n += 1
        }
        return n == 0 ? .nan : sum / Double(n)
    }

    private func climbing(t: Int64) -> Bool {
        let now = heightAt(at: t)
        let before = heightAt(at: t - Self.climbLookBackMs)
        return now.isNaN || before.isNaN || now - before >= Self.climbRiseM
    }

    private func holdForLift(t: Int64) {
        if !waitingForLift { liftWaitStartedAt = t }
        waitingForLift = true
        rodeLift = true
        pendingStart = 0
        liftRestSince = 0
        armedAt = t
        recent.removeAll()
    }

    private func begin(start: Int64, t: Int64, v: Double, distance: Double) -> Event {
        startNow(now: start)
        lastT = t
        lastV = v
        traveled = distance
        recent.removeAll()
        return .started(time: start)
    }

    private func confirm(t: Int64, v: Double) -> Event? {
        pendingTravel += v * Double(max(0, min(5_000, t - pendingT))) / 1000.0
        pendingT = t
        if v < Self.restSpeed {
            if pendingStillSince == 0 { pendingStillSince = t }
            if t - pendingStillSince >= Self.liftExitRestMs {
                pendingStart = 0
                dropLeftM = Self.confirmDropM
                armedAt = t
                recent.removeAll()
            }
            return nil
        }
        pendingStillSince = 0
        let height = heightAt(at: t)
        if height.isNaN { return nil }
        if height >= pendingHeight + Self.liftRiseM {
            holdForLift(t: t)
            return nil
        }
        dropLeftM = max(0.0, min(Self.confirmDropM, height - (pendingHeight - Self.confirmDropM)))
        return height <= pendingHeight - Self.confirmDropM ? begin(start: pendingStart, t: t, v: v, distance: pendingTravel) : nil
    }

    private func armed(t: Int64, v: Double, activity: Activity) -> Event? {
        if activity == .onLift && (waitingForLift || climbing(t: t)) {
            holdForLift(t: t)
            if t - liftWaitStartedAt > Self.maxLiftWaitMs {
                phase = .idle
                waitingForLift = false
                return .armTimedOut
            }
            return nil
        }
        if waitingForLift {
            if t - liftWaitStartedAt > Self.maxLiftWaitMs {
                phase = .idle
                waitingForLift = false
                return .armTimedOut
            }
            if activity == .skiing {
                waitingForLift = false
                liftRestSince = 0
            } else if activity == .resting && v < Self.restSpeed {
                if liftRestSince == 0 { liftRestSince = t }
                armedAt = t
                recent.removeAll()
                if t - liftRestSince >= Self.liftExitRestMs {
                    waitingForLift = false
                    liftRestSince = 0
                }
                return nil
            } else {
                liftRestSince = 0
                armedAt = t
                recent.removeAll()
                return nil
            }
        }
        if pendingStart != 0 { return confirm(t: t, v: v) }
        recent.append((t, v))
        while recent.count > 1 && t - recent[0].0 > Self.historyMs { recent.removeFirst() }
        if t - armedAt > Self.armTimeoutMs {
            phase = .idle
            return .armTimedOut
        }
        if !autoStart { return nil }
        let n = recent.count
        let moving = v >= Self.fastStartSpeed || (n >= 2 && v >= Self.startSpeed && recent[n - 2].1 >= Self.startSpeed)
        if !moving { return nil }

        var start = max(armedAt, recent[0].0)
        for i in stride(from: n - 1, through: 0, by: -1) {
            let (ti, vi) = recent[i]
            if vi < Self.restSpeed {
                if i + 1 < n {
                    let (tj, vj) = recent[i + 1]
                    start = vj > vi ? ti + Int64((Self.restSpeed - vi) / (vj - vi) * Double(tj - ti)) : tj
                } else {
                    start = ti
                }
                break
            }
        }
        start = max(start, armedAt)
        let covered = v * Double(max(0, t - start)) / 2000.0
        let hAtStart = heightAt(at: start)
        let height = hAtStart.isNaN ? heightAt(at: t) : hAtStart
        if !rodeLift {
            let event = begin(start: start, t: t, v: v, distance: covered)
            startHeight = height
            return event
        }
        if height.isNaN { return begin(start: start, t: t, v: v, distance: covered) }
        pendingStart = start
        dropLeftM = Self.confirmDropM
        pendingHeight = height
        pendingTravel = covered
        pendingT = t
        pendingStillSince = 0
        return nil
    }

    private func active(t: Int64, v: Double) -> Event? {
        let dt = max(0, min(5_000, t - lastT))
        traveled += v * Double(dt) / 1000.0
        let prevT = lastT
        let prevV = lastV
        lastT = t
        lastV = v
        if t - startedAt >= Self.maxLapMs {
            phase = .idle
            return .ended(time: t, reason: "it ran too long")
        }
        if !autoEnd { return nil }
        if v < Self.stopSpeed {
            if slowSince == 0 {
                if prevV > v && prevV >= Self.stopSpeed && prevT > 0 {
                    slowSince = prevT + Int64((prevV - Self.stopSpeed) / (prevV - v) * Double(t - prevT))
                } else {
                    slowSince = t
                }
            }
            if t - slowSince >= Self.stopForMs && slowSince - startedAt >= Self.minLapMs && traveled >= Self.minDistanceM {
                phase = .idle
                return .ended(time: slowSince, reason: "you stopped")
            }
        } else if v >= Self.resumeSpeed {
            slowSince = 0
        }
        return nil
    }

    public static func justSkiedDown(segments: [SkiSegment], altitude: Double) -> Bool {
        guard let last = segments.last(where: { $0.type != .rest }) else { return false }
        return last.type == .run && !altitude.isNaN && abs(altitude - last.endAlt) <= bottomWithinM
    }

    public static func isClimbing(track: Track, last: Int? = nil) -> Bool {
        let lastIdx = last ?? (track.count - 1)
        guard lastIdx >= 0 && lastIdx < track.count else { return true }
        let now = track.t[lastIdx]
        func mean(from: Int64, to: Int64) -> Double {
            var sum = 0.0
            var n = 0
            var i = lastIdx
            while i >= 0 && track.t[i] >= from {
                if track.t[i] <= to && !track.alt[i].isNaN {
                    sum += track.alt[i]
                    n += 1
                }
                i -= 1
            }
            return n == 0 ? .nan : sum / Double(n)
        }
        let rise = mean(from: now - heightWindowMs, to: now) - mean(from: now - climbLookBackMs - heightWindowMs, to: now - climbLookBackMs)
        return rise.isNaN || rise >= climbRiseM
    }

    public static func triggerDescription(trigger: Trigger, waitingForLift: Bool, dropLeftM: Double, units: UnitSystem) -> String {
        let drop = Units.height(m: confirmDropM, system: units)
        switch waitingForLift ? Trigger.lift : trigger {
        case .speed:
            return "Starts as soon as you pass \(Units.speed(mps: startSpeed, system: units))."
        case .lift:
            return "Waiting until you get off the lift."
        case .downhill:
            return "Starts once you're moving and \(drop) below where you set off. Timed from your push-off."
        case .confirming:
            return "Starts after \(Units.height(m: dropLeftM, system: units)) more downhill. Timed from your push-off."
        case .manual:
            return "Auto start is off. Tap Start now when you're ready."
        }
    }
}
