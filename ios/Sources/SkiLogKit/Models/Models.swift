import Foundation

public enum UnitSystem: String, Codable, CaseIterable, Sendable {
    case imperial = "Imperial"
    case metric = "Metric"

    public var blurb: String {
        switch self {
        case .imperial: return "mph, feet, miles"
        case .metric: return "km/h, meters, kilometers"
        }
    }

    public static var localeDefault: UnitSystem {
        let region = Locale.current.region?.identifier ?? "US"
        return (region == "US" || region == "LR" || region == "MM") ? .imperial : .metric
    }
}

public enum Units {
    public static let metersPerFoot: Double = 0.3048
    public static let metersPerMile: Double = 1609.344
    public static let mpsToMph: Double = 2.2369363
    public static let mpsToKmh: Double = 3.6

    public static func speedValue(mps: Double, system: UnitSystem) -> Double {
        mps * (system == .imperial ? mpsToMph : mpsToKmh)
    }

    public static func speedLabel(system: UnitSystem) -> String {
        system == .imperial ? "mph" : "km/h"
    }

    public static func speed(mps: Double, system: UnitSystem, decimals: Int = 0) -> String {
        let val = speedValue(mps: mps, system: system)
        return String(format: "%.\(decimals)f %@", val, speedLabel(system: system))
    }

    public static func heightValue(m: Double, system: UnitSystem) -> Double {
        system == .imperial ? m / metersPerFoot : m
    }

    public static func heightLabel(system: UnitSystem) -> String {
        system == .imperial ? "ft" : "m"
    }

    public static func height(m: Double, system: UnitSystem) -> String {
        let val = heightValue(m: m, system: system)
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        formatter.maximumFractionDigits = 0
        let formatted = formatter.string(from: NSNumber(value: val)) ?? "\(Int(val))"
        return "\(formatted) \(heightLabel(system: system))"
    }

    public static func distanceValue(m: Double, system: UnitSystem) -> Double {
        system == .imperial ? m / metersPerMile : m / 1000.0
    }

    public static func distanceLabel(system: UnitSystem) -> String {
        system == .imperial ? "mi" : "km"
    }

    public static func distance(m: Double, system: UnitSystem) -> String {
        let val = distanceValue(m: m, system: system)
        let decimals = val < 10.0 ? 2 : 1
        return String(format: "%.\(decimals)f %@", val, distanceLabel(system: system))
    }

    public static func slope(degrees: Double) -> String {
        return "\(Int(degrees.rounded()))°"
    }

    public static func duration(ms: Int64) -> String {
        let totalSeconds = max(0, ms / 1000)
        let hours = totalSeconds / 3600
        let minutes = (totalSeconds % 3600) / 60
        let seconds = totalSeconds % 60
        if hours > 0 {
            return String(format: "%dh %02dm", hours, minutes)
        } else if minutes > 0 {
            return "\(minutes)m"
        } else {
            return "\(seconds)s"
        }
    }
}

public enum SegmentType: String, Codable, CaseIterable, Sendable {
    case run = "Run"
    case lift = "Lift"
    case climb = "Climb"
    case rest = "Rest"

    public var systemIcon: String {
        switch self {
        case .run: return "figure.skiing.downhill"
        case .lift: return "cablecar.fill"
        case .climb: return "figure.hiking"
        case .rest: return "cup.and.saucer.fill"
        }
    }
}

public enum Activity: String, Codable, CaseIterable, Sendable {
    case skiing = "Skiing"
    case onLift = "On the Lift"
    case climbing = "Climbing"
    case resting = "Resting"
    case moving = "Moving"
}

public struct Mountain: Codable, Identifiable, Equatable, Hashable, Sendable {
    public var id: String { key }
    public var key: String
    public var name: String
    public var region: String
    public var country: String
    public var lat: Double
    public var lon: Double
    public var radiusM: Double

    public init(
        key: String,
        name: String,
        region: String,
        country: String,
        lat: Double,
        lon: Double,
        radiusM: Double = 8_000.0
    ) {
        self.key = key
        self.name = name
        self.region = region
        self.country = country
        self.lat = lat
        self.lon = lon
        self.radiusM = radiusM
    }

    public var subtitle: String {
        let parts = [region, country].filter { !$0.isEmpty }
        return parts.joined(separator: ", ")
    }
}

public struct SessionStats: Codable, Equatable, Sendable {
    public var runCount: Int
    public var liftCount: Int
    public var climbCount: Int
    public var distanceM: Double
    public var verticalM: Double
    public var liftVerticalM: Double
    public var topSpeed: Double
    public var avgSpeed: Double
    public var maxAlt: Double
    public var minAlt: Double
    public var runMs: Int64
    public var liftMs: Int64
    public var restMs: Int64
    public var elapsedMs: Int64
    public var longestRunM: Double
    public var biggestDropM: Double
    public var steepestDeg: Double

    public init(
        runCount: Int = 0,
        liftCount: Int = 0,
        climbCount: Int = 0,
        distanceM: Double = 0.0,
        verticalM: Double = 0.0,
        liftVerticalM: Double = 0.0,
        topSpeed: Double = 0.0,
        avgSpeed: Double = 0.0,
        maxAlt: Double = 0.0,
        minAlt: Double = 0.0,
        runMs: Int64 = 0,
        liftMs: Int64 = 0,
        restMs: Int64 = 0,
        elapsedMs: Int64 = 0,
        longestRunM: Double = 0.0,
        biggestDropM: Double = 0.0,
        steepestDeg: Double = 0.0
    ) {
        self.runCount = runCount
        self.liftCount = liftCount
        self.climbCount = climbCount
        self.distanceM = distanceM
        self.verticalM = verticalM
        self.liftVerticalM = liftVerticalM
        self.topSpeed = topSpeed
        self.avgSpeed = avgSpeed
        self.maxAlt = maxAlt
        self.minAlt = minAlt
        self.runMs = runMs
        self.liftMs = liftMs
        self.restMs = restMs
        self.elapsedMs = elapsedMs
        self.longestRunM = longestRunM
        self.biggestDropM = biggestDropM
        self.steepestDeg = steepestDeg
    }
}

public struct SkiSegment: Codable, Identifiable, Equatable, Hashable, Sendable {
    public var id: UUID
    public var type: SegmentType
    public var startTime: Date
    public var endTime: Date
    public var startAlt: Double
    public var endAlt: Double
    public var verticalM: Double
    public var distanceM: Double
    public var maxSpeed: Double
    public var avgSpeed: Double
    public var avgSlopeDeg: Double
    public var maxSlopeDeg: Double

    public init(
        id: UUID = UUID(),
        type: SegmentType,
        startTime: Date,
        endTime: Date,
        startAlt: Double,
        endAlt: Double,
        verticalM: Double,
        distanceM: Double,
        maxSpeed: Double,
        avgSpeed: Double,
        avgSlopeDeg: Double = 0.0,
        maxSlopeDeg: Double = 0.0
    ) {
        self.id = id
        self.type = type
        self.startTime = startTime
        self.endTime = endTime
        self.startAlt = startAlt
        self.endAlt = endAlt
        self.verticalM = verticalM
        self.distanceM = distanceM
        self.maxSpeed = maxSpeed
        self.avgSpeed = avgSpeed
        self.avgSlopeDeg = avgSlopeDeg
        self.maxSlopeDeg = maxSlopeDeg
    }

    public var durationMs: Int64 {
        Int64(endTime.timeIntervalSince(startTime) * 1000)
    }
}

public struct SkiSession: Codable, Identifiable, Equatable, Sendable {
    public var id: String
    public var startTime: Date
    public var endTime: Date?
    public var sport: String
    public var title: String
    public var mountain: Mountain?
    public var notes: String
    public var rating: Int
    public var conditions: String
    public var stats: SessionStats
    public var segments: [SkiSegment]

    public init(
        id: String = UUID().uuidString,
        startTime: Date,
        endTime: Date? = nil,
        sport: String = "Ski",
        title: String = "",
        mountain: Mountain? = nil,
        notes: String = "",
        rating: Int = 5,
        conditions: String = "Powder",
        stats: SessionStats = SessionStats(),
        segments: [SkiSegment] = []
    ) {
        self.id = id
        self.startTime = startTime
        self.endTime = endTime
        self.sport = sport
        self.title = title
        self.mountain = mountain
        self.notes = notes
        self.rating = rating
        self.conditions = conditions
        self.stats = stats
        self.segments = segments
    }

    public var displayTitle: String {
        if !title.isEmpty { return title }
        if let m = mountain, !m.name.isEmpty { return m.name }
        return "Ski Day"
    }

    public var isFinished: BooleanLiteralType {
        endTime != nil
    }
}

public enum Geo {
    public static func distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double) -> Double {
        let r = 6_371_000.0 // Earth radius in meters
        let phi1 = lat1 * .pi / 180.0
        let phi2 = lat2 * .pi / 180.0
        let deltaPhi = (lat2 - lat1) * .pi / 180.0
        let deltaLambda = (lon2 - lon1) * .pi / 180.0

        let a = sin(deltaPhi / 2.0) * sin(deltaPhi / 2.0) +
                cos(phi1) * cos(phi2) *
                sin(deltaLambda / 2.0) * sin(deltaLambda / 2.0)
        let c = 2.0 * atan2(sqrt(a), sqrt(1.0 - a))
        return r * c
    }
}
