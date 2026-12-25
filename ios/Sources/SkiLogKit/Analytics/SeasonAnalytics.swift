import Foundation

public struct MountainStat: Identifiable, Sendable {
    public var id: String { name }
    public let name: String
    public let count: Int
    public let verticalM: Double

    public init(name: String, count: Int, verticalM: Double) {
        self.name = name
        self.count = count
        self.verticalM = verticalM
    }
}

public struct MonthVerticalStat: Identifiable, Sendable {
    public var id: String { month }
    public let month: String
    public let verticalM: Double
    public let days: Int

    public init(month: String, verticalM: Double, days: Int) {
        self.month = month
        self.verticalM = verticalM
        self.days = days
    }
}

public struct SeasonSummary: Sendable {
    public let totalDays: Int
    public let totalVerticalM: Double
    public let totalDistanceM: Double
    public let topSpeedMps: Double
    public let totalRuns: Int
    public let avgVerticalPerDayM: Double
    public let mountainsVisited: Int

    public init(
        totalDays: Int,
        totalVerticalM: Double,
        totalDistanceM: Double,
        topSpeedMps: Double,
        totalRuns: Int,
        avgVerticalPerDayM: Double,
        mountainsVisited: Int
    ) {
        self.totalDays = totalDays
        self.totalVerticalM = totalVerticalM
        self.totalDistanceM = totalDistanceM
        self.topSpeedMps = topSpeedMps
        self.totalRuns = totalRuns
        self.avgVerticalPerDayM = avgVerticalPerDayM
        self.mountainsVisited = mountainsVisited
    }
}

public enum SeasonAnalytics {
    public static func computeSummary(sessions: [SkiSession]) -> SeasonSummary {
        let finished = sessions.filter { $0.isFinished }
        let totalDays = finished.count
        guard totalDays > 0 else {
            return SeasonSummary(
                totalDays: 0,
                totalVerticalM: 0,
                totalDistanceM: 0,
                topSpeedMps: 0,
                totalRuns: 0,
                avgVerticalPerDayM: 0,
                mountainsVisited: 0
            )
        }

        let totalVertical = finished.reduce(0.0) { $0 + $1.stats.verticalM }
        let totalDistance = finished.reduce(0.0) { $0 + $1.stats.distanceM }
        let topSpeed = finished.map { $0.stats.topSpeed }.max() ?? 0.0
        let totalRuns = finished.reduce(0) { $0 + $1.stats.runCount }
        let avgVertical = totalVertical / Double(totalDays)

        let uniqueMountains = Set(finished.compactMap { $0.mountain?.key }.filter { !$0.isEmpty })

        return SeasonSummary(
            totalDays: totalDays,
            totalVerticalM: totalVertical,
            totalDistanceM: totalDistance,
            topSpeedMps: topSpeed,
            totalRuns: totalRuns,
            avgVerticalPerDayM: avgVertical,
            mountainsVisited: max(1, uniqueMountains.count)
        )
    }

    public static func mountainBreakdown(sessions: [SkiSession]) -> [MountainStat] {
        var counts: [String: (count: Int, vertical: Double)] = [:]
        for s in sessions where s.isFinished {
            let mName = s.mountain?.name ?? (s.title.isEmpty ? "Local Resort" : s.title)
            let cur = counts[mName, default: (count: 0, vertical: 0.0)]
            counts[mName] = (cur.count + 1, cur.vertical + s.stats.verticalM)
        }

        return counts.map { MountainStat(name: $0.key, count: $0.value.count, verticalM: $0.value.vertical) }
            .sorted { $0.verticalM > $1.verticalM }
    }

    public static func monthlyProgression(sessions: [SkiSession]) -> [MonthVerticalStat] {
        let formatter = DateFormatter()
        formatter.dateFormat = "MMM yyyy"

        var months: [String: (vertical: Double, days: Int, order: Date)] = [:]
        for s in sessions where s.isFinished {
            let key = formatter.string(from: s.startTime)
            let cur = months[key, default: (vertical: 0.0, days: 0, order: s.startTime)]
            months[key] = (cur.vertical + s.stats.verticalM, cur.days + 1, cur.order)
        }

        return months.map { MonthVerticalStat(month: $0.key, verticalM: $0.value.vertical, days: $0.value.days) }
    }
}
