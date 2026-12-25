import Foundation

/// A ski season runs from `startMonth` of `startYear` for twelve months (July to June by default, e.g. 2026/27).
public struct Season: Hashable, Comparable, Codable, Sendable {
    public static let defaultStartMonth: Int = 7

    public let startYear: Int
    public let startMonth: Int

    public init(startYear: Int, startMonth: Int = Season.defaultStartMonth) {
        self.startYear = startYear
        self.startMonth = max(1, min(12, startMonth))
    }

    public var label: String {
        if startMonth == 1 {
            return "\(startYear)"
        }
        return String(format: "%d/%02d", startYear, (startYear + 1) % 100)
    }

    public static func < (lhs: Season, rhs: Season) -> Bool {
        lhs.startYear < rhs.startYear
    }

    public static func of(date: Date, timeZone: TimeZone = .current, startMonth: Int = defaultStartMonth) -> Season {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let comps = cal.dateComponents([.year, .month], from: date)
        let year = comps.year ?? 2026
        let month = comps.month ?? 1
        return Season(startYear: month >= startMonth ? year : year - 1, startMonth: startMonth)
    }

    public static func current(startMonth: Int = defaultStartMonth) -> Season {
        of(date: Date(), timeZone: .current, startMonth: startMonth)
    }

    public static func monthName(_ month: Int) -> String {
        let clamped = max(1, min(12, month))
        let formatter = DateFormatter()
        formatter.locale = .current
        return formatter.monthSymbols[clamped - 1]
    }
}
