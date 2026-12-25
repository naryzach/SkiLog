import Foundation

public struct LapStats: Equatable, Sendable {
    public let startTime: Int64
    public let endTime: Int64
    public let distanceM: Double
    public let verticalM: Double
    public let avgSpeed: Double
    public let topSpeed: Double
    public let avgSlopeDeg: Double
    public let maxSlopeDeg: Double
    public let maxG: Double?
    public let fixHz: Double
    public let minSats: Int
    public let startLat: Double
    public let startLon: Double
    public let endLat: Double
    public let endLon: Double
    public let startAlt: Double
    public let endAlt: Double
    public let splitsMs: [Int64]

    public var durationMs: Int64 { endTime - startTime }
}

public struct LapProfile: Equatable, Sendable {
    public let stepM: Double
    public let distance: [Double]
    public let timeS: [Double]
    public let speed: [Double]
    public let alt: [Double]
    public let g: [Double]

    public var count: Int { distance.count }
    public var lengthM: Double { distance.last ?? 0.0 }
}

public struct CourseLap: Equatable, Hashable, Sendable {
    public let id: Int64
    public let startTime: Int64
    public let durationMs: Int64
    public let startLat: Double
    public let startLon: Double
    public let endLat: Double
    public let endLon: Double
    public let verticalM: Double

    public init(id: Int64, startTime: Int64, durationMs: Int64, startLat: Double, startLon: Double, endLat: Double, endLon: Double, verticalM: Double) {
        self.id = id
        self.startTime = startTime
        self.durationMs = durationMs
        self.startLat = startLat
        self.startLon = startLon
        self.endLat = endLat
        self.endLon = endLon
        self.verticalM = verticalM
    }
}

public struct SkiCourse: Identifiable, Equatable, Sendable {
    public var id: Int64 { best.id }
    public let name: String
    /// Sorted fastest first.
    public let laps: [SkiLap]
    public var best: SkiLap { laps[0] }

    public init(name: String, laps: [SkiLap]) {
        self.name = name
        self.laps = laps
    }
}

public enum Courses {
    public static let startToleranceM: Double = 40.0
    public static let endToleranceM: Double = 60.0

    public static func same(_ a: CourseLap, _ b: CourseLap) -> Bool {
        if Geo.distance(lat1: a.startLat, lon1: a.startLon, lat2: b.startLat, lon2: b.startLon) > startToleranceM { return false }
        if Geo.distance(lat1: a.endLat, lon1: a.endLon, lat2: b.endLat, lon2: b.endLon) > endToleranceM { return false }
        let tolerance = max(10.0, 0.15 * max(abs(a.verticalM), abs(b.verticalM)))
        return abs(a.verticalM - b.verticalM) <= tolerance
    }

    public static func group(_ laps: [CourseLap]) -> [[CourseLap]] {
        var groups: [[CourseLap]] = []
        for lap in laps.sorted(by: { $0.startTime < $1.startTime }) {
            if let idx = groups.firstIndex(where: { same($0[0], lap) }) {
                groups[idx].append(lap)
            } else {
                groups.append([lap])
            }
        }
        return groups
            .map { $0.sorted { $0.durationMs < $1.durationMs } }
            .sorted { a, b in
                if a.count != b.count { return a.count > b.count }
                let aMax = a.map(\.startTime).max() ?? 0
                let bMax = b.map(\.startTime).max() ?? 0
                return aMax > bMax
            }
    }

    public static func groupLaps(_ laps: [SkiLap], mountainNameForSession: (String) -> String) -> [SkiCourse] {
        let byId = Dictionary(laps.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        let grouped = group(laps.map { $0.toCourseLap() })
        return grouped.enumerated().compactMap { index, cLaps in
            let full = cLaps.compactMap { byId[$0.id] }
            guard let first = full.first else { return nil }
            let customName = full.first(where: { !$0.name.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty })?.name
            let mName = mountainNameForSession(first.sessionId)
            let name = customName ?? (mName.isEmpty ? "Course \(index + 1)" : "\(mName) · Course \(index + 1)")
            return SkiCourse(name: name, laps: full)
        }
    }
}

public enum Laps {
    private static let padMs: Int64 = 5_000
    private static let minLapMs: Int64 = 3_000

    public static func measure(track: Track, startMs: Int64, endMs: Int64, cfg: SegmenterConfig = SegmenterConfig()) -> LapStats? {
        guard let p = prepare(track: track, startMs: startMs, endMs: endMs, cfg: cfg) else { return nil }
        let c = p.ctx.c
        let lo = p.lo
        let hi = p.hi
        let duration = endMs - startMs

        var horizontal = 0.0
        for i in (lo + 1)...hi { horizontal += p.ctx.step[i] }
        let distance = p.cum[hi]
        let drop = p.ctx.altS[lo] - p.ctx.altS[hi]

        var top = 0.0
        var maxSlope = 0.0
        for i in lo...hi {
            top = max(top, p.v[i])
            if p.ctx.hs[i] >= 2.0 && p.ctx.vs[i] < 0 {
                maxSlope = max(maxSlope, atan2(-p.ctx.vs[i], p.ctx.hs[i]) * 180.0 / .pi)
            }
        }

        var maxG: Double? = nil
        if let col = p.sub.gForce {
            var best = Float.nan
            for i in lo...hi {
                let g = col[c.orig[i]]
                if !g.isNaN && (best.isNaN || g > best) { best = g }
            }
            if !best.isNaN { maxG = Double(best) }
        }

        var minSats = -1
        if let col = p.sub.sats {
            for i in lo...hi {
                let s = Int(col[c.orig[i]])
                if s >= 0 && (minSats < 0 || s < minSats) { minSats = s }
            }
        }

        let dts = ((lo + 1)...hi).map { c.t[$0] - c.t[$0 - 1] }.sorted()
        let fixHz = dts.isEmpty ? 0.0 : 1000.0 / Double(max(1, dts[dts.count / 2]))

        return LapStats(
            startTime: startMs,
            endTime: endMs,
            distanceM: distance,
            verticalM: drop,
            avgSpeed: distance / (Double(duration) / 1000.0),
            topSpeed: min(60.0, top),
            avgSlopeDeg: horizontal > 1.0 ? (atan2(drop, horizontal) * 180.0 / .pi) : 0.0,
            maxSlopeDeg: maxSlope,
            maxG: maxG,
            fixHz: fixHz,
            minSats: minSats,
            startLat: c.lat[lo],
            startLon: c.lon[lo],
            endLat: c.lat[hi],
            endLon: c.lon[hi],
            startAlt: p.ctx.altS[lo],
            endAlt: p.ctx.altS[hi],
            splitsMs: splits(p: p, startMs: startMs, endMs: endMs, drop: drop)
        )
    }

    public static func profile(track: Track, startMs: Int64, endMs: Int64, cfg: SegmenterConfig = SegmenterConfig(), stepM: Double = 5.0) -> LapProfile? {
        guard let p = prepare(track: track, startMs: startMs, endMs: endMs, cfg: cfg) else { return nil }
        let total = p.cum[p.hi]
        guard total >= stepM * 2.0 else { return nil }
        let c = p.ctx.c
        let n = Int(floor(total / stepM)) + 1
        var distance = [Double](repeating: 0, count: n)
        var timeS = [Double](repeating: 0, count: n)
        var speed = [Double](repeating: 0, count: n)
        var alt = [Double](repeating: 0, count: n)
        var g = [Double](repeating: .nan, count: n)
        let gCol = p.sub.gForce
        var i = p.lo
        for k in 0..<n {
            let d = Double(k) * stepM
            distance[k] = d
            while i < p.hi && p.cum[i + 1] < d { i += 1 }
            let j = min(i + 1, p.hi)
            let span = p.cum[j] - p.cum[i]
            let f = span <= 1e-9 ? 0.0 : max(0.0, min(1.0, (d - p.cum[i]) / span))
            timeS[k] = k == 0 ? 0.0 : (lerp(Double(c.t[i]), Double(c.t[j]), f) - Double(startMs)) / 1000.0
            speed[k] = lerp(p.v[i], p.v[j], f)
            alt[k] = lerp(p.ctx.altS[i], p.ctx.altS[j], f)
            if let gCol {
                let a = gCol[c.orig[i]]
                let b = gCol[c.orig[j]]
                if !a.isNaN && !b.isNaN { g[k] = lerp(Double(a), Double(b), f) }
            }
        }
        return LapProfile(stepM: stepM, distance: distance, timeS: timeS, speed: speed, alt: alt, g: g)
    }

    public static func gap(_ a: LapProfile, _ b: LapProfile) -> [Double] {
        let n = min(a.count, b.count)
        return (0..<n).map { a.timeS[$0] - b.timeS[$0] }
    }

    private struct Prepared {
        let sub: Track
        let ctx: Segmenter.Context
        let lo: Int
        let hi: Int
        let cum: [Double]
        let v: [Double]
    }

    private static func prepare(track: Track, startMs: Int64, endMs: Int64, cfg: SegmenterConfig) -> Prepared? {
        guard endMs - startMs >= minLapMs else { return nil }
        let sub = track.trimmedTo(fromMs: startMs - padMs, toMs: endMs + padMs)
        guard sub.count >= 4 else { return nil }
        let ctx = Segmenter.Context(c: Segmenter.Cleaned.from(track: sub, cfg: cfg), cfg: cfg)
        let c = ctx.c
        guard c.n >= 4 else { return nil }
        guard let lo = c.t.firstIndex(where: { $0 >= startMs }),
              let hi = c.t.lastIndex(where: { $0 <= endMs }),
              hi - lo >= 2 else { return nil }
        var cum = [Double](repeating: 0.0, count: c.n)
        for i in (lo + 1)...hi {
            let dz = ctx.altS[i] - ctx.altS[i - 1]
            cum[i] = cum[i - 1] + sqrt(ctx.step[i] * ctx.step[i] + dz * dz)
        }
        let raw = ctx.rawSpeed
        var v = [Double](repeating: 0.0, count: c.n)
        for i in 0..<c.n {
            let a = raw[max(0, i - 1)]
            let b = raw[i]
            let d = raw[min(c.n - 1, i + 1)]
            let med = max(min(a, b), min(max(a, b), d))
            v[i] = max(0.0, min(80.0, med))
        }
        return Prepared(sub: sub, ctx: ctx, lo: lo, hi: hi, cum: cum, v: v)
    }

    private static func splits(p: Prepared, startMs: Int64, endMs: Int64, drop: Double) -> [Int64] {
        let c = p.ctx.c
        let byHeight = drop >= 15.0
        let total = p.cum[p.hi]
        var out: [Int64] = []
        out.reserveCapacity(4)
        for q in 1...3 {
            let fraction = Double(q) / 4.0
            var found: Int64 = -1
            for i in (p.lo + 1)...p.hi {
                let before = byHeight ? (p.ctx.altS[p.lo] - p.ctx.altS[i - 1]) : p.cum[i - 1]
                let after = byHeight ? (p.ctx.altS[p.lo] - p.ctx.altS[i]) : p.cum[i]
                let target = fraction * (byHeight ? drop : total)
                if after >= target && after > before {
                    let f = max(0.0, min(1.0, (target - before) / (after - before)))
                    let t = Int64(lerp(Double(c.t[i - 1]), Double(c.t[i]), f)) - startMs
                    found = max(0, min(endMs - startMs, t))
                    break
                }
            }
            out.append(found >= 0 ? found : (endMs - startMs) * Int64(q) / 4)
        }
        for i in 1..<out.count where out[i] < out[i - 1] {
            out[i] = out[i - 1]
        }
        out.append(endMs - startMs)
        return out
    }

    private static func lerp(_ a: Double, _ b: Double, _ f: Double) -> Double {
        a + (b - a) * f
    }
}
