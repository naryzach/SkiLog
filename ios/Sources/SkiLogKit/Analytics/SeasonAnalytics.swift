import Foundation

public struct DayStat: Identifiable, Equatable, Sendable {
    public let id: String
    public let date: Date
    public let dateKey: String
    public let timeZone: TimeZone
    public let startTimeMs: Int64
    public let mountainKey: String
    public let mountainName: String
    public let stats: SessionStats
    public let rating: Int

    public init(
        id: String,
        date: Date,
        dateKey: String,
        timeZone: TimeZone = .current,
        startTimeMs: Int64,
        mountainKey: String,
        mountainName: String,
        stats: SessionStats,
        rating: Int = 0
    ) {
        self.id = id
        self.date = date
        self.dateKey = dateKey
        self.timeZone = timeZone
        self.startTimeMs = startTimeMs
        self.mountainKey = mountainKey
        self.mountainName = mountainName
        self.stats = stats
        self.rating = rating
    }
}

public struct Totals: Equatable, Sendable {
    public let days: Int
    public let runs: Int
    public let lifts: Int
    public let distanceM: Double
    public let verticalM: Double
    public let liftVerticalM: Double
    public let topSpeed: Double
    public let avgSpeed: Double
    public let longestRunM: Double
    public let biggestDropM: Double
    public let steepestDeg: Double
    public let maxAlt: Double
    public let runMs: Int64
    public let liftMs: Int64
    public let restMs: Int64
    public let elapsedMs: Int64
    public let bestDayVerticalM: Double
    public let bestDayRuns: Int

    public var avgRunsPerDay: Double { days == 0 ? 0.0 : Double(runs) / Double(days) }
    public var avgVerticalPerDay: Double { days == 0 ? 0.0 : verticalM / Double(days) }

    public init(
        days: Int = 0,
        runs: Int = 0,
        lifts: Int = 0,
        distanceM: Double = 0.0,
        verticalM: Double = 0.0,
        liftVerticalM: Double = 0.0,
        topSpeed: Double = 0.0,
        avgSpeed: Double = 0.0,
        longestRunM: Double = 0.0,
        biggestDropM: Double = 0.0,
        steepestDeg: Double = 0.0,
        maxAlt: Double = 0.0,
        runMs: Int64 = 0,
        liftMs: Int64 = 0,
        restMs: Int64 = 0,
        elapsedMs: Int64 = 0,
        bestDayVerticalM: Double = 0.0,
        bestDayRuns: Int = 0
    ) {
        self.days = days
        self.runs = runs
        self.lifts = lifts
        self.distanceM = distanceM
        self.verticalM = verticalM
        self.liftVerticalM = liftVerticalM
        self.topSpeed = topSpeed
        self.avgSpeed = avgSpeed
        self.longestRunM = longestRunM
        self.biggestDropM = biggestDropM
        self.steepestDeg = steepestDeg
        self.maxAlt = maxAlt
        self.runMs = runMs
        self.liftMs = liftMs
        self.restMs = restMs
        self.elapsedMs = elapsedMs
        self.bestDayVerticalM = bestDayVerticalM
        self.bestDayRuns = bestDayRuns
    }
}

public struct MountainTotals: Identifiable, Equatable, Sendable {
    public var id: String { key }
    public let key: String
    public let name: String
    public let totals: Totals
    public let firstDay: Date
    public let lastDay: Date

    public init(key: String, name: String, totals: Totals, firstDay: Date, lastDay: Date) {
        self.key = key
        self.name = name
        self.totals = totals
        self.firstDay = firstDay
        self.lastDay = lastDay
    }
}

public struct Records: Equatable, Sendable {
    public let topSpeed: DayStat?
    public let mostVertical: DayStat?
    public let mostRuns: DayStat?
    public let longestRun: DayStat?
    public let biggestDrop: DayStat?
    public let longestDay: DayStat?
    public let steepest: DayStat?

    public init(
        topSpeed: DayStat? = nil,
        mostVertical: DayStat? = nil,
        mostRuns: DayStat? = nil,
        longestRun: DayStat? = nil,
        biggestDrop: DayStat? = nil,
        longestDay: DayStat? = nil,
        steepest: DayStat? = nil
    ) {
        self.topSpeed = topSpeed
        self.mostVertical = mostVertical
        self.mostRuns = mostRuns
        self.longestRun = longestRun
        self.biggestDrop = biggestDrop
        self.longestDay = longestDay
        self.steepest = steepest
    }
}

public enum SeasonAnalytics {
    public static let unknownMountainKey = "unknown"

    public static func totals(_ days: [DayStat]) -> Totals {
        guard !days.isEmpty else { return Totals() }
        var runs = 0, lifts = 0
        var dist = 0.0, vert = 0.0, liftVert = 0.0
        var top = 0.0, longest = 0.0, drop = 0.0, steep = 0.0
        var maxAlt = -Double.greatestFiniteMagnitude
        var runMs: Int64 = 0, liftMs: Int64 = 0, restMs: Int64 = 0, elapsed: Int64 = 0
        var bestVert = 0.0, bestRuns = 0
        var speedWeight = 0.0, speedDist = 0.0

        for d in days {
            let s = d.stats
            runs += s.runCount
            lifts += s.liftCount
            dist += s.distanceM
            vert += s.verticalM
            liftVert += s.liftVerticalM
            top = max(top, s.topSpeed)
            longest = max(longest, s.longestRunM)
            drop = max(drop, s.biggestDropM)
            steep = max(steep, s.steepestDeg)
            if s.runCount > 0 { maxAlt = max(maxAlt, s.maxAlt) }
            runMs += s.runMs
            liftMs += s.liftMs
            restMs += s.restMs
            elapsed += s.elapsedMs
            bestVert = max(bestVert, s.verticalM)
            bestRuns = max(bestRuns, s.runCount)
            if s.avgSpeed > 0 {
                speedWeight += s.avgSpeed * s.distanceM
                speedDist += s.distanceM
            }
        }

        return Totals(
            days: days.count,
            runs: runs,
            lifts: lifts,
            distanceM: dist,
            verticalM: vert,
            liftVerticalM: liftVert,
            topSpeed: top,
            avgSpeed: speedDist > 0 ? speedWeight / speedDist : 0.0,
            longestRunM: longest,
            biggestDropM: drop,
            steepestDeg: steep,
            maxAlt: maxAlt == -Double.greatestFiniteMagnitude ? 0.0 : maxAlt,
            runMs: runMs,
            liftMs: liftMs,
            restMs: restMs,
            elapsedMs: elapsed,
            bestDayVerticalM: bestVert,
            bestDayRuns: bestRuns
        )
    }

    /// Newest season first.
    public static func bySeason(_ days: [DayStat], startMonth: Int = Season.defaultStartMonth) -> [(Season, Totals)] {
        let grouped = Dictionary(grouping: days) { Season.of(date: $0.date, timeZone: $0.timeZone, startMonth: startMonth) }
        return grouped.map { ($0.key, totals($0.value)) }.sorted { $0.0 > $1.0 }
    }

    public static func seasonsPresent(_ days: [DayStat], startMonth: Int = Season.defaultStartMonth) -> [Season] {
        Array(Set(days.map { Season.of(date: $0.date, timeZone: $0.timeZone, startMonth: startMonth) })).sorted(by: >)
    }

    /// Most days first, then most vertical.
    public static func byMountain(_ days: [DayStat]) -> [MountainTotals] {
        let grouped = Dictionary(grouping: days) { $0.mountainKey.isEmpty ? unknownMountainKey : $0.mountainKey }
        return grouped.compactMap { key, list in
            guard let first = list.map(\.date).min(), let last = list.map(\.date).max() else { return nil }
            let name = list.first(where: { !$0.mountainName.isEmpty })?.mountainName ?? "Unknown mountain"
            return MountainTotals(key: key, name: name, totals: totals(list), firstDay: first, lastDay: last)
        }
        .sorted { a, b in
            if a.totals.days != b.totals.days { return a.totals.days > b.totals.days }
            return a.totals.verticalM > b.totals.verticalM
        }
    }

    public static func records(_ days: [DayStat]) -> Records {
        let withRuns = days.filter { $0.stats.runCount > 0 }
        return Records(
            topSpeed: withRuns.max(by: { $0.stats.topSpeed < $1.stats.topSpeed }),
            mostVertical: withRuns.max(by: { $0.stats.verticalM < $1.stats.verticalM }),
            mostRuns: withRuns.max(by: { $0.stats.runCount < $1.stats.runCount }),
            longestRun: withRuns.max(by: { $0.stats.longestRunM < $1.stats.longestRunM }),
            biggestDrop: withRuns.max(by: { $0.stats.biggestDropM < $1.stats.biggestDropM }),
            longestDay: withRuns.max(by: { $0.stats.elapsedMs < $1.stats.elapsedMs }),
            steepest: withRuns.max(by: { $0.stats.steepestDeg < $1.stats.steepestDeg })
        )
    }

    public static func cumulativeVertical(_ days: [DayStat]) -> [(Date, Double)] {
        var sum = 0.0
        return days.sorted(by: { $0.startTimeMs < $1.startTimeMs }).map {
            sum += $0.stats.verticalM
            return ($0.date, sum)
        }
    }

    public static func progress(value: Double, goal: Double) -> Double? {
        goal <= 0 ? nil : value / goal
    }
}
