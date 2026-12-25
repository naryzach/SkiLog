import Foundation

public struct SegmenterConfig: Equatable, Sendable {
    public var maxAccuracyM: Double = 40.0
    public var maxJumpSpeed: Double = 60.0
    public var altHalfWindowMs: Int64 = 3_000
    public var vsHalfWindowMs: Int64 = 5_000
    public var speedHalfWindowMs: Int64 = 2_500
    public var restSpeed: Double = 0.8
    public var climbRestSpeed: Double = 0.3
    public var legProminenceM: Double = 15.0
    public var minRunVerticalM: Double = 20.0
    public var minRunDurationMs: Int64 = 15_000
    public var minRunAvgSpeed: Double = 1.5
    public var minLiftVerticalM: Double = 30.0
    public var minClimbVerticalM: Double = 15.0
    public var liftMinAvgSpeed: Double = 1.3
    public var liftMinVerticalSpeed: Double = 0.12
    public var climbMinVerticalSpeed: Double = 0.05
    public var liftTrimVs: Double = 0.2
    public var restSplitMs: Int64 = 150_000
    public var gapSplitMs: Int64 = 300_000
    public var minRestMs: Int64 = 15_000
    public var rideDownMinVerticalM: Double = 80.0

    public init(
        maxAccuracyM: Double = 40.0,
        maxJumpSpeed: Double = 60.0,
        altHalfWindowMs: Int64 = 3_000,
        vsHalfWindowMs: Int64 = 5_000,
        speedHalfWindowMs: Int64 = 2_500,
        restSpeed: Double = 0.8,
        climbRestSpeed: Double = 0.3,
        legProminenceM: Double = 15.0,
        minRunVerticalM: Double = 20.0,
        minRunDurationMs: Int64 = 15_000,
        minRunAvgSpeed: Double = 1.5,
        minLiftVerticalM: Double = 30.0,
        minClimbVerticalM: Double = 15.0,
        liftMinAvgSpeed: Double = 1.3,
        liftMinVerticalSpeed: Double = 0.12,
        climbMinVerticalSpeed: Double = 0.05,
        liftTrimVs: Double = 0.2,
        restSplitMs: Int64 = 150_000,
        gapSplitMs: Int64 = 300_000,
        minRestMs: Int64 = 15_000,
        rideDownMinVerticalM: Double = 80.0
    ) {
        self.maxAccuracyM = maxAccuracyM
        self.maxJumpSpeed = maxJumpSpeed
        self.altHalfWindowMs = altHalfWindowMs
        self.vsHalfWindowMs = vsHalfWindowMs
        self.speedHalfWindowMs = speedHalfWindowMs
        self.restSpeed = restSpeed
        self.climbRestSpeed = climbRestSpeed
        self.legProminenceM = legProminenceM
        self.minRunVerticalM = minRunVerticalM
        self.minRunDurationMs = minRunDurationMs
        self.minRunAvgSpeed = minRunAvgSpeed
        self.minLiftVerticalM = minLiftVerticalM
        self.minClimbVerticalM = minClimbVerticalM
        self.liftMinAvgSpeed = liftMinAvgSpeed
        self.liftMinVerticalSpeed = liftMinVerticalSpeed
        self.climbMinVerticalSpeed = climbMinVerticalSpeed
        self.liftTrimVs = liftTrimVs
        self.restSplitMs = restSplitMs
        self.gapSplitMs = gapSplitMs
        self.minRestMs = minRestMs
        self.rideDownMinVerticalM = rideDownMinVerticalM
    }

    public static func forSensitivity(_ s: Sensitivity) -> SegmenterConfig {
        switch s {
        case .low:
            return SegmenterConfig(legProminenceM: 25.0, minRunVerticalM: 40.0, minLiftVerticalM: 60.0, minClimbVerticalM: 30.0)
        case .normal:
            return SegmenterConfig()
        case .high:
            return SegmenterConfig(legProminenceM: 8.0, minRunVerticalM: 10.0, minRunDurationMs: 8_000, minLiftVerticalM: 12.0, minClimbVerticalM: 8.0)
        }
    }
}

public struct Analysis: Equatable, Sendable {
    public let segments: [SkiSegment]
    public let stats: SessionStats
    public let activity: Activity
    public let currentSpeed: Double
    public let currentAlt: Double
    public let acceptedFixes: Int
    public let hasAltitude: Bool

    public static let empty = Analysis(
        segments: [],
        stats: SessionStats(),
        activity: .resting,
        currentSpeed: 0.0,
        currentAlt: 0.0,
        acceptedFixes: 0,
        hasAltitude: true
    )

    public init(
        segments: [SkiSegment],
        stats: SessionStats,
        activity: Activity,
        currentSpeed: Double,
        currentAlt: Double,
        acceptedFixes: Int,
        hasAltitude: Bool
    ) {
        self.segments = segments
        self.stats = stats
        self.activity = activity
        self.currentSpeed = currentSpeed
        self.currentAlt = currentAlt
        self.acceptedFixes = acceptedFixes
        self.hasAltitude = hasAltitude
    }
}

/// Splits a GPS track into runs, lifts, climbs and rests. Pure function of the track.
public enum Segmenter {

    public static func analyze(track: Track, cfg: SegmenterConfig = SegmenterConfig()) -> Analysis {
        let c = Cleaned.from(track: track, cfg: cfg)
        if c.n < 3 {
            return Analysis(
                segments: [],
                stats: SessionStats(),
                activity: .resting,
                currentSpeed: 0.0,
                currentAlt: 0.0,
                acceptedFixes: c.n,
                hasAltitude: c.hasAltitude
            )
        }
        let ctx = Context(c: c, cfg: cfg)
        let legs = zigzag(alt: ctx.altS, p: cfg.legProminenceM)
        var classified: [Piece] = []
        for leg in legs {
            if leg.dir == -1 {
                for (a, b) in splitPieces(ctx: ctx, a: leg.a, b: leg.b, splitOnRest: true) {
                    if let p = classifyDown(ctx: ctx, from: a, to: b) { classified.append(p) }
                }
            } else if leg.dir == 1 {
                for (a, b) in splitPieces(ctx: ctx, a: leg.a, b: leg.b, splitOnRest: false) {
                    if let p = classifyUp(ctx: ctx, from: a, to: b) { classified.append(p) }
                }
            }
        }
        classified.sort { $0.a < $1.a }

        var segments: [SkiSegment] = []
        var next = 0
        for p in classified {
            if p.a > next { addRest(ctx: ctx, a: next, b: p.a - 1, into: &segments) }
            segments.append(ctx.build(type: p.type, a: p.a, b: p.b, idx: segments.count))
            next = p.b + 1
        }
        if next < c.n { addRest(ctx: ctx, a: next, b: c.n - 1, into: &segments) }

        let stats = statsOf(ctx: ctx, segments: segments)
        let last = c.n - 1
        return Analysis(
            segments: segments,
            stats: stats,
            activity: activityAt(ctx: ctx, segments: segments, i: last),
            currentSpeed: ctx.spdLight[last],
            currentAlt: ctx.altS[last],
            acceptedFixes: c.n,
            hasAltitude: c.hasAltitude
        )
    }

    // MARK: - Cleaning

    public final class Cleaned {
        public let n: Int
        public let orig: [Int]
        public let t: [Int64]
        public let lat: [Double]
        public let lon: [Double]
        public let alt: [Double]
        public let spd: [Double]
        public let hasAltitude: Bool

        public init(n: Int, orig: [Int], t: [Int64], lat: [Double], lon: [Double], alt: [Double], spd: [Double], hasAltitude: Bool) {
            self.n = n; self.orig = orig; self.t = t; self.lat = lat; self.lon = lon; self.alt = alt; self.spd = spd; self.hasAltitude = hasAltitude
        }

        public static func from(track: Track, cfg: SegmenterConfig) -> Cleaned {
            var keep: [Int] = []
            keep.reserveCapacity(track.count)
            var rejects = 0
            for i in 0..<track.count {
                let ti = track.t[i]
                let acc = track.acc[i]
                if !acc.isNaN && Double(acc) > cfg.maxAccuracyM { continue }
                if track.lat[i].isNaN || track.lon[i].isNaN { continue }
                if let p = keep.last {
                    if ti <= track.t[p] { continue }
                    let dtS = Double(ti - track.t[p]) / 1000.0
                    let d = Geo.distance(lat1: track.lat[p], lon1: track.lon[p], lat2: track.lat[i], lon2: track.lon[i])
                    if d > 30.0 && d / dtS > cfg.maxJumpSpeed && rejects < 5 {
                        rejects += 1
                        continue
                    }
                }
                rejects = 0
                keep.append(i)
            }
            let k = keep.count
            let t = keep.map { track.t[$0] }
            let lat = keep.map { track.lat[$0] }
            let lon = keep.map { track.lon[$0] }
            let spd = keep.map { track.speed[$0] }
            var alt = keep.map { track.alt[$0] }
            let firstKnown = alt.firstIndex { !$0.isNaN }
            let has = firstKnown != nil
            if let fk = firstKnown {
                var prev = alt[fk]
                for i in 0..<k {
                    if alt[i].isNaN { alt[i] = prev } else { prev = alt[i] }
                }
            } else {
                alt = Array(repeating: 0.0, count: k)
            }
            return Cleaned(n: k, orig: keep, t: t, lat: lat, lon: lon, alt: alt, spd: spd, hasAltitude: has)
        }
    }

    // MARK: - Context

    public final class Context {
        public let c: Cleaned
        public let cfg: SegmenterConfig
        public let n: Int
        public let altS: [Double]
        public let vs: [Double]
        public let hs: [Double]
        public let spdLight: [Double]
        public let rawSpeed: [Double]
        public let rest: [Bool]
        public let restLow: [Bool]
        public let restClosed: [Bool]
        public var step: [Double]

        public init(c: Cleaned, cfg: SegmenterConfig) {
            self.c = c
            self.cfg = cfg
            self.n = c.n
            self.altS = Segmenter.windowMean(t: c.t, v: c.alt, halfMs: cfg.altHalfWindowMs)
            self.vs = Segmenter.windowSlope(t: c.t, v: self.altS, halfMs: cfg.vsHalfWindowMs)
            var stepArr = [Double](repeating: 0.0, count: n)

            let doppler = Self.dopplerUsable(c: c)
            let moveSpeed: [Double]
            if doppler {
                let filled = c.spd.map { $0.isNaN ? 0.0 : $0 }
                self.hs = Segmenter.windowMean(t: c.t, v: filled, halfMs: cfg.speedHalfWindowMs)
                self.spdLight = Segmenter.windowMedian(t: c.t, v: filled, halfMs: 2_000)
                if n > 1 {
                    for i in 1..<n {
                        let dt = Double(c.t[i] - c.t[i - 1]) / 1000.0
                        if dt <= 5.0 {
                            stepArr[i] = 0.5 * (filled[i - 1] + filled[i]) * dt
                        } else {
                            stepArr[i] = Geo.distance(lat1: c.lat[i - 1], lon1: c.lon[i - 1], lat2: c.lat[i], lon2: c.lon[i])
                        }
                    }
                }
                moveSpeed = Segmenter.windowMedian(t: c.t, v: filled, halfMs: 3_000)
                self.rawSpeed = filled
            } else {
                let sLat = Segmenter.windowMean(t: c.t, v: c.lat, halfMs: 2_000)
                let sLon = Segmenter.windowMean(t: c.t, v: c.lon, halfMs: 2_000)
                self.hs = Segmenter.displacementSpeed(t: c.t, lat: sLat, lon: sLon, halfMs: cfg.speedHalfWindowMs + 1_500)
                self.spdLight = Segmenter.displacementSpeed(t: c.t, lat: sLat, lon: sLon, halfMs: 2_000)
                if n > 1 {
                    for i in 1..<n {
                        stepArr[i] = Geo.distance(lat1: sLat[i - 1], lon1: sLon[i - 1], lat2: sLat[i], lon2: sLon[i])
                    }
                }
                moveSpeed = Segmenter.windowMedian(t: c.t, v: self.spdLight, halfMs: 3_000)
                self.rawSpeed = self.spdLight
            }
            self.step = stepArr
            self.rest = moveSpeed.map { $0 < cfg.restSpeed }
            let low = doppler ? cfg.climbRestSpeed : cfg.climbRestSpeed + 0.2
            self.restLow = moveSpeed.map { $0 < low }
            self.restClosed = Segmenter.closeBlips(still: self.rest, t: c.t, maxMs: 6_000)
        }

        private static func dopplerUsable(c: Cleaned) -> Bool {
            let validCount = c.spd.reduce(0) { $0 + ($1.isNaN ? 0 : 1) }
            if Double(validCount) / Double(max(1, c.n)) < 0.8 { return false }
            var integrated = 0.0
            var sparse = 0.0
            var last = 0
            if c.n > 1 {
                for i in 1..<c.n {
                    let dt = Double(c.t[i] - c.t[i - 1]) / 1000.0
                    if dt <= 5.0 {
                        let s0 = c.spd[i - 1].isNaN ? 0.0 : c.spd[i - 1]
                        let s1 = c.spd[i].isNaN ? 0.0 : c.spd[i]
                        integrated += 0.5 * (s0 + s1) * dt
                    }
                    if c.t[i] - c.t[last] >= 10_000 {
                        sparse += Geo.distance(lat1: c.lat[last], lon1: c.lon[last], lat2: c.lat[i], lon2: c.lon[i])
                        last = i
                    }
                }
            }
            return !(sparse > 300.0 && integrated < 0.25 * sparse)
        }

        public func pathLength(a: Int, b: Int) -> Double {
            guard b > a else { return 0.0 }
            var s = 0.0
            for i in (a + 1)...b {
                let v = altS[i] - altS[i - 1]
                s += sqrt(step[i] * step[i] + v * v)
            }
            return s
        }

        public func movingMs(a: Int, b: Int, still: [Bool]? = nil) -> Int64 {
            guard b > a else { return 0 }
            let st = still ?? rest
            var ms: Int64 = 0
            for i in (a + 1)...b where !st[i] {
                ms += min(c.t[i] - c.t[i - 1], 10_000)
            }
            return ms
        }

        public func meanMovingSpeed(a: Int, b: Int, still: [Bool]? = nil) -> Double {
            let st = still ?? rest
            var sum = 0.0
            var count = 0
            for i in a...b where !st[i] {
                sum += hs[i]
                count += 1
            }
            return count == 0 ? 0.0 : sum / Double(count)
        }

        public func sparsePath(a: Int, b: Int) -> Double {
            guard b > a else { return 0.0 }
            var s = 0.0
            var last = a
            for i in (a + 1)...b {
                if c.t[i] - c.t[last] >= 10_000 || i == b {
                    s += Geo.distance(lat1: c.lat[last], lon1: c.lon[last], lat2: c.lat[i], lon2: c.lon[i])
                    last = i
                }
            }
            return s
        }

        public func build(type: SegmentType, a: Int, b: Int, idx: Int = 0) -> SkiSegment {
            var dist = 0.0
            var horizontal = 0.0
            var maxSp = 0.0
            var maxSlope = 0.0
            for i in a...b {
                if i > a {
                    let v = altS[i] - altS[i - 1]
                    dist += sqrt(step[i] * step[i] + v * v)
                    horizontal += step[i]
                }
                if spdLight[i] <= 60.0 { maxSp = max(maxSp, spdLight[i]) }
                if type == .run && hs[i] >= 2.0 && vs[i] < 0 {
                    maxSlope = max(maxSlope, atan2(-vs[i], hs[i]) * 180.0 / .pi)
                }
            }
            let moving = movingMs(a: a, b: b, still: type == .climb ? restLow : rest)
            let (down, up) = Segmenter.deadbandChange(alt: altS, a: a, b: b, dead: 3.0)
            let vertical: Double
            switch type {
            case .run: vertical = down
            case .lift, .climb: vertical = up
            case .rest: vertical = 0.0
            }
            let avg = moving > 0 ? dist / (Double(moving) / 1000.0) : 0.0
            let slope = (type == .run && horizontal > 1.0) ? (atan2(down, horizontal) * 180.0 / .pi) : 0.0
            return SkiSegment(
                idx: idx,
                type: type,
                startIdx: c.orig[a],
                endIdx: c.orig[b],
                startTime: Date(timeIntervalSince1970: Double(c.t[a]) / 1000.0),
                endTime: Date(timeIntervalSince1970: Double(c.t[b]) / 1000.0),
                startAlt: altS[a],
                endAlt: altS[b],
                verticalM: vertical,
                distanceM: dist,
                maxSpeed: maxSp,
                avgSpeed: avg,
                movingMs: moving,
                avgSlopeDeg: slope,
                maxSlopeDeg: maxSlope,
                startLat: c.lat[a],
                startLon: c.lon[a],
                endLat: c.lat[b],
                endLon: c.lon[b]
            )
        }
    }

    public static func deadbandChange(alt: [Double], a: Int, b: Int, dead: Double) -> (down: Double, up: Double) {
        guard b > a else { return (0.0, 0.0) }
        var ref = alt[a]
        var down = 0.0
        var up = 0.0
        for i in (a + 1)...b {
            let d = alt[i] - ref
            if d >= dead { up += d; ref = alt[i] }
            else if d <= -dead { down -= d; ref = alt[i] }
        }
        return (down, up)
    }

    // MARK: - Legs

    struct Leg { let a: Int; let b: Int; let dir: Int }

    static func zigzag(alt: [Double], p: Double) -> [Leg] {
        let n = alt.count
        guard n > 0 else { return [] }
        var out: [Leg] = []
        var hi = 0
        var lo = 0
        var dir = 0
        var start = 0
        if n > 1 {
            for i in 1..<n {
                let a = alt[i]
                if dir == 0 {
                    if a > alt[hi] { hi = i }
                    if a < alt[lo] { lo = i }
                    if alt[hi] - alt[lo] >= p {
                        if hi > lo {
                            if lo > 0 { out.append(Leg(a: 0, b: lo, dir: 0)) }
                            start = lo; dir = 1
                        } else {
                            if hi > 0 { out.append(Leg(a: 0, b: hi, dir: 0)) }
                            start = hi; dir = -1
                        }
                    }
                } else if dir == 1 {
                    if a >= alt[hi] { hi = i }
                    else if alt[hi] - a >= p {
                        out.append(Leg(a: start, b: hi, dir: 1))
                        start = hi; dir = -1; lo = i
                    }
                } else {
                    if a <= alt[lo] { lo = i }
                    else if a - alt[lo] >= p {
                        out.append(Leg(a: start, b: lo, dir: -1))
                        start = lo; dir = 1; hi = i
                    }
                }
            }
        }
        if dir == 0 {
            out.append(Leg(a: 0, b: n - 1, dir: 0))
        } else if dir == 1 {
            out.append(Leg(a: start, b: hi, dir: 1))
            if hi < n - 1 { out.append(Leg(a: hi, b: n - 1, dir: 0)) }
        } else {
            out.append(Leg(a: start, b: lo, dir: -1))
            if lo < n - 1 { out.append(Leg(a: lo, b: n - 1, dir: 0)) }
        }
        return out
    }

    private static func splitPieces(ctx: Context, a: Int, b: Int, splitOnRest: Bool) -> [(Int, Int)] {
        let t = ctx.c.t
        var cuts: [(Int, Int)] = []
        var i = a
        while i < b {
            if t[i + 1] - t[i] >= ctx.cfg.gapSplitMs {
                cuts.append((i, i + 1))
                i += 1
                continue
            }
            if splitOnRest && ctx.restClosed[i] {
                var j = i
                while j + 1 <= b && ctx.restClosed[j + 1] && t[j + 1] - t[j] < ctx.cfg.gapSplitMs {
                    j += 1
                }
                if t[j] - t[i] >= ctx.cfg.restSplitMs {
                    cuts.append((i - 1, j + 1))
                }
                i = j > i ? j : i + 1
            } else {
                i += 1
            }
        }
        var pieces: [(Int, Int)] = []
        var from = a
        for (before, after) in cuts {
            if before - from >= 2 { pieces.append((from, before)) }
            from = after
        }
        if b - from >= 2 { pieces.append((from, b)) }
        return pieces
    }

    private struct Piece { let type: SegmentType; let a: Int; let b: Int }

    private static func classifyDown(ctx: Context, from: Int, to: Int) -> Piece? {
        var a = from
        var b = to
        while a < b && ctx.rest[a] { a += 1 }
        while b > a && ctx.rest[b] { b -= 1 }
        if b - a < 2 { return nil }
        let cfg = ctx.cfg
        let drop = ctx.altS[a] - ctx.altS[b]
        let duration = ctx.c.t[b] - ctx.c.t[a]
        if drop < cfg.minRunVerticalM || duration < cfg.minRunDurationMs { return nil }
        if ctx.movingMs(a: a, b: b) <= 0 { return nil }
        if ctx.meanMovingSpeed(a: a, b: b) < cfg.minRunAvgSpeed { return nil }
        return Piece(type: looksLikeRideDown(ctx: ctx, a: a, b: b, drop: drop) ? .lift : .run, a: a, b: b)
    }

    private static func looksLikeRideDown(ctx: Context, a: Int, b: Int, drop: Double) -> Bool {
        if drop < ctx.cfg.rideDownMinVerticalM { return false }
        let margin = Int(Double(b - a) * 0.15)
        guard a + margin <= b - margin else { return false }
        var sum = 0.0
        var sumSq = 0.0
        var count = 0
        var maxSp = 0.0
        for i in (a + margin)...(b - margin) {
            if ctx.rest[i] { continue }
            let v = ctx.rawSpeed[i]
            sum += v; sumSq += v * v; count += 1
            maxSp = max(maxSp, ctx.hs[i])
        }
        if count < 20 { return false }
        let mean = sum / Double(count)
        guard mean > 0 else { return false }
        let sd = sqrt(max(0.0, sumSq / Double(count) - mean * mean))
        let path = ctx.sparsePath(a: a, b: b)
        let net = Geo.distance(lat1: ctx.c.lat[a], lon1: ctx.c.lon[a], lat2: ctx.c.lat[b], lon2: ctx.c.lon[b])
        let straight = path > 0 ? net / path : 0.0
        return maxSp <= 9.0 && sd / mean <= 0.25 && straight >= 0.95
    }

    private static func classifyUp(ctx: Context, from: Int, to: Int) -> Piece? {
        let cfg = ctx.cfg
        var a = from
        var b = to
        while a < b && ctx.restLow[a] { a += 1 }
        while b > a && ctx.restLow[b] { b -= 1 }
        if b - a < 2 { return nil }
        if ctx.movingMs(a: a, b: b, still: ctx.restLow) <= 0 { return nil }
        func climbRate(_ i: Int, _ j: Int) -> Double {
            (ctx.altS[j] - ctx.altS[i]) / max(1.0, Double(ctx.c.t[j] - ctx.c.t[i]) / 1000.0)
        }
        if ctx.meanMovingSpeed(a: a, b: b, still: ctx.restLow) >= cfg.liftMinAvgSpeed {
            while a < b && (ctx.rest[a] || ctx.vs[a] < cfg.liftTrimVs) { a += 1 }
            while b > a && (ctx.rest[b] || ctx.vs[b] < cfg.liftTrimVs) { b -= 1 }
            if b - a < 2 || ctx.movingMs(a: a, b: b) <= 0 { return nil }
            let rise = ctx.altS[b] - ctx.altS[a]
            if rise >= cfg.minLiftVerticalM && ctx.meanMovingSpeed(a: a, b: b) >= cfg.liftMinAvgSpeed && climbRate(a, b) >= cfg.liftMinVerticalSpeed {
                return Piece(type: .lift, a: a, b: b)
            } else if rise >= cfg.minClimbVerticalM && climbRate(a, b) >= cfg.climbMinVerticalSpeed {
                return Piece(type: .climb, a: a, b: b)
            } else {
                return nil
            }
        }
        if ctx.altS[b] - ctx.altS[a] >= cfg.minClimbVerticalM && climbRate(a, b) >= cfg.climbMinVerticalSpeed {
            return Piece(type: .climb, a: a, b: b)
        }
        return nil
    }

    private static func addRest(ctx: Context, a: Int, b: Int, into: inout [SkiSegment]) {
        if b - a < 1 { return }
        if ctx.c.t[b] - ctx.c.t[a] < ctx.cfg.minRestMs { return }
        into.append(ctx.build(type: .rest, a: a, b: b, idx: into.count))
    }

    // MARK: - Statistics & Rebuild

    private static func statsOf(ctx: Context, segments: [SkiSegment]) -> SessionStats {
        let maxAlt = ctx.altS.max() ?? 0.0
        let minAlt = ctx.altS.min() ?? 0.0
        let elapsed = ctx.c.t[ctx.n - 1] - ctx.c.t[0]
        return aggregate(segments: segments, trackDistanceM: ctx.pathLength(a: 0, b: ctx.n - 1), maxAlt: maxAlt, minAlt: minAlt, elapsedMs: elapsed)
    }

    public static func aggregate(
        segments: [SkiSegment],
        trackDistanceM: Double,
        maxAlt: Double,
        minAlt: Double,
        elapsedMs: Int64
    ) -> SessionStats {
        var runs = 0, lifts = 0, climbs = 0
        var dist = 0.0, down = 0.0, up = 0.0
        var top = 0.0
        var runMoving: Int64 = 0
        var runMs: Int64 = 0, liftMs: Int64 = 0, restMs: Int64 = 0
        var longest = 0.0, biggest = 0.0, steepest = 0.0
        for s in segments {
            switch s.type {
            case .run:
                runs += 1
                dist += s.distanceM
                down += s.verticalM
                top = max(top, s.maxSpeed)
                runMoving += s.movingMs
                runMs += s.durationMs
                longest = max(longest, s.distanceM)
                biggest = max(biggest, s.verticalM)
                steepest = max(steepest, s.maxSlopeDeg)
            case .lift:
                lifts += 1
                up += s.verticalM
                liftMs += s.durationMs
            case .climb:
                climbs += 1
                up += s.verticalM
                liftMs += s.durationMs
            case .rest:
                restMs += s.durationMs
            }
        }
        return SessionStats(
            runCount: runs,
            liftCount: lifts,
            climbCount: climbs,
            distanceM: dist,
            verticalM: down,
            liftVerticalM: up,
            topSpeed: top,
            avgSpeed: runMoving > 0 ? dist / (Double(runMoving) / 1000.0) : 0.0,
            maxAlt: maxAlt,
            minAlt: minAlt,
            runMs: runMs,
            liftMs: liftMs,
            restMs: restMs,
            elapsedMs: elapsedMs,
            longestRunM: longest,
            biggestDropM: biggest,
            steepestDeg: steepest,
            trackDistanceM: trackDistanceM
        )
    }

    public static func rebuild(
        track: Track,
        startIdx: Int,
        endIdx: Int,
        type: SegmentType,
        idx: Int = 0,
        cfg: SegmenterConfig = SegmenterConfig()
    ) -> SkiSegment? {
        let c = Cleaned.from(track: track, cfg: cfg)
        if c.n < 3 { return nil }
        guard let aRaw = c.orig.firstIndex(where: { $0 >= startIdx }),
              let bRaw = c.orig.lastIndex(where: { $0 <= endIdx }),
              bRaw - aRaw >= 1 else { return nil }
        let a = max(0, min(c.n - 1, aRaw))
        let b = max(0, min(c.n - 1, bRaw))
        var seg = Context(c: c, cfg: cfg).build(type: type, a: a, b: b, idx: idx)
        seg.edited = true
        return seg
    }

    private static func activityAt(ctx: Context, segments: [SkiSegment], i: Int) -> Activity {
        let hs = ctx.hs[i]
        let vs = ctx.vs[i]
        if hs < ctx.cfg.restSpeed + 0.2 { return .resting }
        if vs <= -0.35 { return .skiing }
        if vs >= 0.25 && hs >= 1.0 { return hs >= ctx.cfg.liftMinAvgSpeed ? .onLift : .climbing }
        if let last = segments.last, ctx.c.t[i] - last.endTimeMs <= 15_000 {
            if last.type == .run { return .skiing }
            if last.type == .lift { return .onLift }
        }
        return .moving
    }

    // MARK: - Smoothing

    static func windowMean(t: [Int64], v: [Double], halfMs: Int64) -> [Double] {
        let n = t.count
        guard n > 0 else { return [] }
        var pre = [Double](repeating: 0.0, count: n + 1)
        for i in 0..<n { pre[i + 1] = pre[i] + v[i] }
        var out = [Double](repeating: 0.0, count: n)
        var lo = 0
        var hi = 0
        for i in 0..<n {
            while t[lo] < t[i] - halfMs { lo += 1 }
            if hi < i { hi = i }
            while hi + 1 < n && t[hi + 1] <= t[i] + halfMs { hi += 1 }
            out[i] = (pre[hi + 1] - pre[lo]) / Double(hi - lo + 1)
        }
        return out
    }

    static func windowSlope(t: [Int64], v: [Double], halfMs: Int64) -> [Double] {
        let n = t.count
        guard n > 0 else { return [] }
        var out = [Double](repeating: 0.0, count: n)
        var lo = 0
        var hi = 0
        for i in 0..<n {
            while t[lo] < t[i] - halfMs { lo += 1 }
            if hi < i { hi = i }
            while hi + 1 < n && t[hi + 1] <= t[i] + halfMs { hi += 1 }
            let dt = t[hi] - t[lo]
            out[i] = dt >= halfMs / 2 ? (v[hi] - v[lo]) / (Double(dt) / 1000.0) : 0.0
        }
        return out
    }

    static func closeBlips(still: [Bool], t: [Int64], maxMs: Int64) -> [Bool] {
        var out = still
        let n = still.count
        var i = 0
        while i < n {
            if !still[i] {
                var j = i
                while j < n && !still[j] { j += 1 }
                if i > 0 && j < n && t[j] - t[i - 1] <= maxMs {
                    for k in i..<j { out[k] = true }
                }
                i = j
            } else {
                i += 1
            }
        }
        return out
    }

    static func windowMedian(t: [Int64], v: [Double], halfMs: Int64) -> [Double] {
        let n = t.count
        guard n > 0 else { return [] }
        var out = [Double](repeating: 0.0, count: n)
        var lo = 0
        var hi = 0
        var buf: [Double] = []
        buf.reserveCapacity(32)
        for i in 0..<n {
            while t[lo] < t[i] - halfMs { lo += 1 }
            if hi < i { hi = i }
            while hi + 1 < n && t[hi + 1] <= t[i] + halfMs { hi += 1 }
            buf.removeAll(keepingCapacity: true)
            buf.append(contentsOf: v[lo...hi])
            buf.sort()
            let len = buf.count
            out[i] = (len % 2 == 1) ? buf[len / 2] : 0.5 * (buf[len / 2 - 1] + buf[len / 2])
        }
        return out
    }

    static func displacementSpeed(t: [Int64], lat: [Double], lon: [Double], halfMs: Int64) -> [Double] {
        let n = t.count
        guard n > 0 else { return [] }
        var out = [Double](repeating: 0.0, count: n)
        var lo = 0
        var hi = 0
        for i in 0..<n {
            while t[lo] < t[i] - halfMs { lo += 1 }
            if hi < i { hi = i }
            while hi + 1 < n && t[hi + 1] <= t[i] + halfMs { hi += 1 }
            let dt = t[hi] - t[lo]
            out[i] = dt >= halfMs / 2 ? Geo.distance(lat1: lat[lo], lon1: lon[lo], lat2: lat[hi], lon2: lon[hi]) / (Double(dt) / 1000.0) : 0.0
        }
        return out
    }
}
