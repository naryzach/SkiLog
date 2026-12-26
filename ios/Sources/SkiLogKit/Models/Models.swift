import Foundation

// MARK: - Units & Formatting

public enum UnitSystem: String, Codable, CaseIterable, Sendable {
    case imperial = "Imperial"
    case metric = "Metric"

    public var label: String { rawValue }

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
        "\(num(speedValue(mps: mps, system: system), decimals: decimals)) \(speedLabel(system: system))"
    }

    public static func heightValue(m: Double, system: UnitSystem) -> Double {
        system == .imperial ? m / metersPerFoot : m
    }

    public static func heightLabel(system: UnitSystem) -> String {
        system == .imperial ? "ft" : "m"
    }

    public static func height(m: Double, system: UnitSystem) -> String {
        "\(num(heightValue(m: m, system: system), decimals: 0)) \(heightLabel(system: system))"
    }

    public static func distanceValue(m: Double, system: UnitSystem) -> Double {
        system == .imperial ? m / metersPerMile : m / 1000.0
    }

    public static func distanceLabel(system: UnitSystem) -> String {
        system == .imperial ? "mi" : "km"
    }

    public static func distance(m: Double, system: UnitSystem) -> String {
        let v = distanceValue(m: m, system: system)
        return "\(num(v, decimals: v < 10.0 ? 2 : 1)) \(distanceLabel(system: system))"
    }

    public static func distanceShort(m: Double, system: UnitSystem) -> String {
        if system == .imperial {
            return m < 400.0 ? height(m: m, system: system) : distance(m: m, system: system)
        } else {
            return m < 500.0 ? height(m: m, system: system) : distance(m: m, system: system)
        }
    }

    public static func scaleLabel(m: Double, system: UnitSystem) -> String {
        if system == .imperial {
            return m >= 1609.0 ? "\(num(m / metersPerMile, decimals: 1)) mi" : "\(num(m / metersPerFoot, decimals: 0)) ft"
        } else {
            return m >= 1000.0 ? "\(num(m / 1000.0, decimals: 1)) km" : "\(num(m, decimals: 0)) m"
        }
    }

    public static func slope(degrees: Double) -> String {
        "\(num(degrees, decimals: 0))°"
    }

    public static func duration(ms: Int64) -> String {
        let totalSeconds = max(0, ms / 1000)
        let h = totalSeconds / 3600
        let m = (totalSeconds % 3600) / 60
        let s = totalSeconds % 60
        if h > 0 {
            return String(format: "%dh %02dm", h, m)
        } else if m > 0 {
            return "\(m)m"
        } else {
            return "\(s)s"
        }
    }

    public static func clock(ms: Int64) -> String {
        let totalSeconds = max(0, ms / 1000)
        let h = totalSeconds / 3600
        let m = (totalSeconds % 3600) / 60
        let s = totalSeconds % 60
        if h > 0 {
            return String(format: "%d:%02d:%02d", h, m, s)
        } else {
            return String(format: "%d:%02d", m, s)
        }
    }

    public static func lapTime(ms: Int64) -> String {
        let hundredths = (max(0, ms) + 5) / 10
        let cs = hundredths % 100
        let sec = (hundredths / 100) % 60
        let min = hundredths / 6000
        if min > 0 {
            return String(format: "%d:%02d.%02d", min, sec, cs)
        } else {
            return String(format: "%d.%02d", sec, cs)
        }
    }

    public static func lapDelta(ms: Int64) -> String {
        let s = abs(Double(ms)) / 1000.0
        let sign = ms > 0 ? "+" : (ms < 0 ? "-" : "")
        return String(format: "%@%.2f s", sign, s)
    }

    private static let formatters = (0...3).map(makeFormatter)

    private static func makeFormatter(decimals: Int) -> NumberFormatter {
        let formatter = NumberFormatter()
        formatter.numberStyle = .decimal
        formatter.minimumFractionDigits = decimals
        formatter.maximumFractionDigits = decimals
        return formatter
    }

    /// Making a formatter is slow and the live screen needs dozens every second. Reading from one is thread safe.
    private static func numberFormatter(decimals: Int) -> NumberFormatter {
        formatters.indices.contains(decimals) ? formatters[decimals] : makeFormatter(decimals: decimals)
    }

    public static func num(_ value: Double, decimals: Int) -> String {
        let safe = value.isFinite ? value : 0.0
        let formatter = numberFormatter(decimals: decimals)
        let rounded = decimals == 0 ? safe.rounded() : safe
        return formatter.string(from: NSNumber(value: rounded)) ?? String(format: "%.\(decimals)f", rounded)
    }
}

// MARK: - Core Enums

public enum SegmentType: String, Codable, CaseIterable, Sendable {
    case run = "Run"
    case lift = "Lift"
    case climb = "Climb"
    case rest = "Rest"

    public var label: String { rawValue }

    public var systemIcon: String {
        switch self {
        case .run: return "figure.skiing.downhill"
        case .lift: return "cablecar.fill"
        case .climb: return "figure.hiking"
        case .rest: return "cup.and.saucer.fill"
        }
    }

    public static func fromAndroidName(_ name: String) -> SegmentType {
        switch name.uppercased() {
        case "RUN": return .run
        case "LIFT": return .lift
        case "CLIMB": return .climb
        default: return .rest
        }
    }

    public var androidName: String {
        switch self {
        case .run: return "RUN"
        case .lift: return "LIFT"
        case .climb: return "CLIMB"
        case .rest: return "REST"
        }
    }
}

public enum Activity: String, Codable, CaseIterable, Sendable {
    case skiing = "Skiing"
    case onLift = "On the lift"
    case climbing = "Climbing"
    case resting = "Resting"
    case moving = "Moving"

    public var label: String { rawValue }

    public func label(for sport: Sport) -> String {
        if self == .skiing && sport == .snowboard { return "Riding" }
        return rawValue
    }
}

public enum Sensitivity: String, Codable, CaseIterable, Sendable {
    case low = "LOW"
    case normal = "NORMAL"
    case high = "HIGH"

    public var label: String {
        switch self {
        case .low: return "Fewer, bigger runs"
        case .normal: return "Balanced"
        case .high: return "Short runs too"
        }
    }

    public var blurb: String {
        switch self {
        case .low: return "Ignores anything under about 40 m of vertical. Good for GPS-only phones."
        case .normal: return "Counts runs of about 20 m of vertical or more."
        case .high: return "Counts runs down to about 10 m, such as bunny hills and park laps."
        }
    }
}

public enum ThemeMode: String, Codable, CaseIterable, Sendable {
    case system = "SYSTEM"
    case light = "LIGHT"
    case dark = "DARK"

    public var label: String {
        switch self {
        case .system: return "System"
        case .light: return "Light"
        case .dark: return "Dark"
        }
    }
}

public enum Sport: String, Codable, CaseIterable, Sendable {
    case ski = "SKI"
    case snowboard = "SNOWBOARD"

    public var label: String {
        switch self {
        case .ski: return "Skiing"
        case .snowboard: return "Snowboarding"
        }
    }

    public var verb: String {
        switch self {
        case .ski: return "Skiing"
        case .snowboard: return "Riding"
        }
    }

    public var noun: String {
        switch self {
        case .ski: return "ski"
        case .snowboard: return "snowboard"
        }
    }

    public var tabTitle: String {
        switch self {
        case .ski: return "Ski"
        case .snowboard: return "Board"
        }
    }
}

public enum BackupTarget: String, Codable, CaseIterable, Sendable {
    case none = "NONE"
    case folder = "FOLDER"
    case webdav = "WEBDAV"

    public var label: String {
        switch self {
        case .none: return "Not set up"
        case .folder: return "Cloud / device folder"
        case .webdav: return "NAS / WebDAV server"
        }
    }
}

public enum AutoBackup: String, Codable, CaseIterable, Sendable {
    case off = "OFF"
    case afterDay = "AFTER_DAY"
    case daily = "DAILY"
    case weekly = "WEEKLY"

    public var label: String {
        switch self {
        case .off: return "Off"
        case .afterDay: return "After every ski day"
        case .daily: return "Daily"
        case .weekly: return "Weekly"
        }
    }
}

public enum TerrainStyle: String, Codable, CaseIterable, Sendable {
    case none = "NONE"
    case trails = "TRAILS"
    case topo = "TOPO"
    case satellite = "SATELLITE"

    public var label: String {
        switch self {
        case .none: return "Clean"
        case .trails: return "Trails"
        case .topo: return "Topo"
        case .satellite: return "Satellite"
        }
    }
}

public enum SessionSource: String, Codable, Sendable {
    case recorded = "RECORDED"
    case imported = "IMPORTED"
}

// MARK: - Settings

public struct AppSettings: Codable, Equatable, Sendable {
    public var units: UnitSystem
    public var theme: ThemeMode
    public var sport: Sport
    public var seasonStartMonth: Int
    public var goalVerticalM: Double
    public var goalDays: Int
    public var sensitivity: Sensitivity
    public var gpsIntervalSec: Int
    public var onlineMountainLookup: Bool
    public var autoStop: Bool
    public var autoStopMinutes: Int
    public var keepScreenOn: Bool
    public var lapAutoStart: Bool
    public var lapAutoEnd: Bool
    public var lapVibrate: Bool
    public var lapSensors: Bool

    public init(
        units: UnitSystem = .localeDefault,
        theme: ThemeMode = .system,
        sport: Sport = .ski,
        seasonStartMonth: Int = Season.defaultStartMonth,
        goalVerticalM: Double = 0.0,
        goalDays: Int = 0,
        sensitivity: Sensitivity = .normal,
        gpsIntervalSec: Int = 1,
        onlineMountainLookup: Bool = true,
        autoStop: Bool = true,
        autoStopMinutes: Int = 120,
        keepScreenOn: Bool = false,
        lapAutoStart: Bool = true,
        lapAutoEnd: Bool = true,
        lapVibrate: Bool = true,
        lapSensors: Bool = true
    ) {
        self.units = units
        self.theme = theme
        self.sport = sport
        self.seasonStartMonth = seasonStartMonth
        self.goalVerticalM = goalVerticalM
        self.goalDays = goalDays
        self.sensitivity = sensitivity
        self.gpsIntervalSec = gpsIntervalSec
        self.onlineMountainLookup = onlineMountainLookup
        self.autoStop = autoStop
        self.autoStopMinutes = autoStopMinutes
        self.keepScreenOn = keepScreenOn
        self.lapAutoStart = lapAutoStart
        self.lapAutoEnd = lapAutoEnd
        self.lapVibrate = lapVibrate
        self.lapSensors = lapSensors
    }
}

public struct BackupSettings: Codable, Equatable, Sendable {
    public var target: BackupTarget
    public var folderPath: String
    public var folderLabel: String
    public var webDavUrl: String
    public var webDavUser: String
    /// Only read, to move the password of an earlier version into the keychain. It is never written here any more.
    public var webDavPassword: String
    public var webDavFolder: String
    public var auto: AutoBackup
    public var wifiOnly: Bool
    public var keepLast: Int
    public var lastBackupAt: Int64
    public var lastBackupOk: Bool
    public var lastBackupMessage: String
    /// Keeps the permission for the chosen folder. A plain path stops working when the app is started again.
    public var folderBookmark: Data?
    /// The one certificate the user looked at and accepted, for a server with a self-made certificate.
    public var trustedCertSha256: String = ""
    /// What the last good backup contained, so that an automatic one is skipped when nothing changed.
    public var lastFingerprint: String = ""

    public init(
        target: BackupTarget = .none,
        folderPath: String = "",
        folderLabel: String = "",
        webDavUrl: String = "",
        webDavUser: String = "",
        webDavPassword: String = "",
        webDavFolder: String = "SkiLog",
        auto: AutoBackup = .off,
        wifiOnly: Bool = true,
        keepLast: Int = 10,
        lastBackupAt: Int64 = 0,
        lastBackupOk: Bool = true,
        lastBackupMessage: String = ""
    ) {
        self.target = target
        self.folderPath = folderPath
        self.folderLabel = folderLabel
        self.webDavUrl = webDavUrl
        self.webDavUser = webDavUser
        self.webDavPassword = webDavPassword
        self.webDavFolder = webDavFolder
        self.auto = auto
        self.wifiOnly = wifiOnly
        self.keepLast = keepLast
        self.lastBackupAt = lastBackupAt
        self.lastBackupOk = lastBackupOk
        self.lastBackupMessage = lastBackupMessage
    }

    public var isConfigured: Bool {
        switch target {
        case .none: return false
        case .folder: return !folderPath.isEmpty || folderBookmark != nil
        case .webdav: return !webDavUrl.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty
        }
    }
}

// MARK: - Reading saved settings

public extension AppSettings {
    /// Reads what it can: a missing or unknown value falls back to the default instead of losing everything else.
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let d = AppSettings()
        self.init(
            units: c.value(.units, or: d.units),
            theme: c.value(.theme, or: d.theme),
            sport: c.value(.sport, or: d.sport),
            seasonStartMonth: c.value(.seasonStartMonth, or: d.seasonStartMonth),
            goalVerticalM: c.value(.goalVerticalM, or: d.goalVerticalM),
            goalDays: c.value(.goalDays, or: d.goalDays),
            sensitivity: c.value(.sensitivity, or: d.sensitivity),
            gpsIntervalSec: c.value(.gpsIntervalSec, or: d.gpsIntervalSec),
            onlineMountainLookup: c.value(.onlineMountainLookup, or: d.onlineMountainLookup),
            autoStop: c.value(.autoStop, or: d.autoStop),
            autoStopMinutes: c.value(.autoStopMinutes, or: d.autoStopMinutes),
            keepScreenOn: c.value(.keepScreenOn, or: d.keepScreenOn),
            lapAutoStart: c.value(.lapAutoStart, or: d.lapAutoStart),
            lapAutoEnd: c.value(.lapAutoEnd, or: d.lapAutoEnd),
            lapVibrate: c.value(.lapVibrate, or: d.lapVibrate),
            lapSensors: c.value(.lapSensors, or: d.lapSensors)
        )
        limitToRanges()
    }

    /// Keeps every number inside what the app can work with.
    mutating func limitToRanges() {
        seasonStartMonth = min(12, max(1, seasonStartMonth))
        goalVerticalM = goalVerticalM.isFinite ? min(10_000_000, max(0, goalVerticalM)) : 0
        goalDays = min(366, max(0, goalDays))
        gpsIntervalSec = min(10, max(1, gpsIntervalSec))
        autoStopMinutes = min(600, max(15, autoStopMinutes))
    }
}

public extension BackupSettings {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        let d = BackupSettings()
        self.init(
            target: c.value(.target, or: d.target),
            folderPath: c.value(.folderPath, or: d.folderPath),
            folderLabel: c.value(.folderLabel, or: d.folderLabel),
            webDavUrl: c.value(.webDavUrl, or: d.webDavUrl),
            webDavUser: c.value(.webDavUser, or: d.webDavUser),
            webDavPassword: c.value(.webDavPassword, or: d.webDavPassword),
            webDavFolder: c.value(.webDavFolder, or: d.webDavFolder),
            auto: c.value(.auto, or: d.auto),
            wifiOnly: c.value(.wifiOnly, or: d.wifiOnly),
            keepLast: min(50, max(1, c.value(.keepLast, or: d.keepLast))),
            lastBackupAt: c.value(.lastBackupAt, or: d.lastBackupAt),
            lastBackupOk: c.value(.lastBackupOk, or: d.lastBackupOk),
            lastBackupMessage: c.value(.lastBackupMessage, or: d.lastBackupMessage)
        )
        folderBookmark = c.optional(.folderBookmark)
        trustedCertSha256 = c.value(.trustedCertSha256, or: "")
        lastFingerprint = c.value(.lastFingerprint, or: "")
    }
}

// MARK: - Domain Entities

public struct Mountain: Codable, Identifiable, Equatable, Hashable, Sendable {
    public static let defaultRadiusM: Double = 8_000.0

    public var id: String { key }
    public var key: String
    public var name: String
    public var region: String
    public var country: String
    public var lat: Double
    public var lon: Double
    public var radiusM: Double
    public var source: String

    public init(
        key: String,
        name: String,
        region: String = "",
        country: String = "",
        lat: Double,
        lon: Double,
        radiusM: Double = Mountain.defaultRadiusM,
        source: String = "BUNDLED"
    ) {
        self.key = key
        self.name = name
        self.region = region
        self.country = country
        self.lat = lat
        self.lon = lon
        self.radiusM = radiusM
        self.source = source
    }

    public var subtitle: String {
        var parts: [String] = []
        if !region.isEmpty { parts.append(region) }
        if !country.isEmpty && country != region { parts.append(country) }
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
    public var trackDistanceM: Double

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
        steepestDeg: Double = 0.0,
        trackDistanceM: Double = 0.0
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
        self.trackDistanceM = trackDistanceM
    }
}

public extension SessionStats {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(
            runCount: c.value(.runCount, or: 0),
            liftCount: c.value(.liftCount, or: 0),
            climbCount: c.value(.climbCount, or: 0),
            distanceM: c.value(.distanceM, or: 0),
            verticalM: c.value(.verticalM, or: 0),
            liftVerticalM: c.value(.liftVerticalM, or: 0),
            topSpeed: c.value(.topSpeed, or: 0),
            avgSpeed: c.value(.avgSpeed, or: 0),
            maxAlt: c.value(.maxAlt, or: 0),
            minAlt: c.value(.minAlt, or: 0),
            runMs: c.value(.runMs, or: 0),
            liftMs: c.value(.liftMs, or: 0),
            restMs: c.value(.restMs, or: 0),
            elapsedMs: c.value(.elapsedMs, or: 0),
            longestRunM: c.value(.longestRunM, or: 0),
            biggestDropM: c.value(.biggestDropM, or: 0),
            steepestDeg: c.value(.steepestDeg, or: 0),
            trackDistanceM: c.value(.trackDistanceM, or: 0)
        )
    }
}

public struct SkiSegment: Codable, Identifiable, Equatable, Hashable, Sendable {
    public var id: UUID
    public var idx: Int
    public var type: SegmentType
    public var startIdx: Int
    public var endIdx: Int
    public var startTime: Date
    public var endTime: Date
    public var startAlt: Double
    public var endAlt: Double
    public var verticalM: Double
    public var distanceM: Double
    public var maxSpeed: Double
    public var avgSpeed: Double
    public var movingMs: Int64
    public var avgSlopeDeg: Double
    public var maxSlopeDeg: Double
    public var startLat: Double
    public var startLon: Double
    public var endLat: Double
    public var endLon: Double
    public var edited: Bool

    public init(
        id: UUID = UUID(),
        idx: Int = 0,
        type: SegmentType,
        startIdx: Int = 0,
        endIdx: Int = 0,
        startTime: Date,
        endTime: Date,
        startAlt: Double,
        endAlt: Double,
        verticalM: Double,
        distanceM: Double,
        maxSpeed: Double,
        avgSpeed: Double,
        movingMs: Int64 = 0,
        avgSlopeDeg: Double = 0.0,
        maxSlopeDeg: Double = 0.0,
        startLat: Double = 0.0,
        startLon: Double = 0.0,
        endLat: Double = 0.0,
        endLon: Double = 0.0,
        edited: Bool = false
    ) {
        self.id = id
        self.idx = idx
        self.type = type
        self.startIdx = startIdx
        self.endIdx = endIdx
        self.startTime = startTime
        self.endTime = endTime
        self.startAlt = startAlt
        self.endAlt = endAlt
        self.verticalM = verticalM
        self.distanceM = distanceM
        self.maxSpeed = maxSpeed
        self.avgSpeed = avgSpeed
        self.movingMs = movingMs > 0 ? movingMs : Int64(max(0, endTime.timeIntervalSince(startTime) * 1000))
        self.avgSlopeDeg = avgSlopeDeg
        self.maxSlopeDeg = maxSlopeDeg
        self.startLat = startLat
        self.startLon = startLon
        self.endLat = endLat
        self.endLon = endLon
        self.edited = edited
    }

    public var startTimeMs: Int64 { Int64((startTime.timeIntervalSince1970 * 1000.0).rounded()) }
    public var endTimeMs: Int64 { Int64((endTime.timeIntervalSince1970 * 1000.0).rounded()) }
    public var durationMs: Int64 { max(0, endTimeMs - startTimeMs) }

    public var isRideDown: Bool {
        type == .lift && endAlt < startAlt - 20.0
    }
}

public struct SkiPhoto: Codable, Identifiable, Equatable, Hashable, Sendable {
    public var id: Int64
    public var sessionId: String
    /// Relative filename inside the SkiLog photos directory, or file URI string
    public var fileName: String
    /// Optional PHAsset localIdentifier for opening in Apple Photos
    public var assetIdentifier: String?
    public var takenAtMs: Int64
    public var lat: Double
    public var lon: Double
    public var alt: Double?
    public var caption: String

    public init(
        id: Int64 = Int64(Date().timeIntervalSince1970 * 1000) + Int64.random(in: 1...9999),
        sessionId: String,
        fileName: String,
        assetIdentifier: String? = nil,
        takenAtMs: Int64,
        lat: Double,
        lon: Double,
        alt: Double? = nil,
        caption: String = ""
    ) {
        self.id = id
        self.sessionId = sessionId
        self.fileName = fileName
        self.assetIdentifier = assetIdentifier
        self.takenAtMs = takenAtMs
        self.lat = lat
        self.lon = lon
        self.alt = alt
        self.caption = caption
    }
}

public struct SkiLap: Codable, Identifiable, Equatable, Hashable, Sendable {
    public var id: Int64
    public var sessionId: String
    public var name: String
    public var startTimeMs: Int64
    public var endTimeMs: Int64
    public var distanceM: Double
    public var verticalM: Double
    public var avgSpeed: Double
    public var topSpeed: Double
    public var avgSlopeDeg: Double
    public var maxSlopeDeg: Double
    public var maxG: Double?
    public var fixHz: Double
    public var minSats: Int
    public var startLat: Double
    public var startLon: Double
    public var endLat: Double
    public var endLon: Double
    public var startAlt: Double
    public var endAlt: Double
    public var splitsMs: [Int64]

    public var durationMs: Int64 { max(0, endTimeMs - startTimeMs) }

    public init(
        id: Int64 = Int64(Date().timeIntervalSince1970 * 1000) + Int64.random(in: 1...9999),
        sessionId: String,
        name: String = "",
        startTimeMs: Int64,
        endTimeMs: Int64,
        distanceM: Double,
        verticalM: Double,
        avgSpeed: Double,
        topSpeed: Double,
        avgSlopeDeg: Double,
        maxSlopeDeg: Double,
        maxG: Double? = nil,
        fixHz: Double = 1.0,
        minSats: Int = -1,
        startLat: Double,
        startLon: Double,
        endLat: Double,
        endLon: Double,
        startAlt: Double,
        endAlt: Double,
        splitsMs: [Int64] = []
    ) {
        self.id = id
        self.sessionId = sessionId
        self.name = name
        self.startTimeMs = startTimeMs
        self.endTimeMs = endTimeMs
        self.distanceM = distanceM
        self.verticalM = verticalM
        self.avgSpeed = avgSpeed
        self.topSpeed = topSpeed
        self.avgSlopeDeg = avgSlopeDeg
        self.maxSlopeDeg = maxSlopeDeg
        self.maxG = maxG
        self.fixHz = fixHz
        self.minSats = minSats
        self.startLat = startLat
        self.startLon = startLon
        self.endLat = endLat
        self.endLon = endLon
        self.startAlt = startAlt
        self.endAlt = endAlt
        self.splitsMs = splitsMs
    }

    public func toCourseLap() -> CourseLap {
        CourseLap(
            id: id,
            startTime: startTimeMs,
            durationMs: durationMs,
            startLat: startLat,
            startLon: startLon,
            endLat: endLat,
            endLon: endLon,
            verticalM: verticalM
        )
    }
}

public struct SkiSession: Codable, Identifiable, Equatable, Sendable {
    public var id: String
    public var startTime: Date
    public var endTime: Date?
    public var timeZoneId: String
    public var sport: String
    public var title: String
    public var mountain: Mountain?
    public var notes: String
    public var rating: Int
    public var conditions: String
    public var source: SessionSource
    public var batteryStart: Int
    public var batteryEnd: Int
    public var stats: SessionStats
    public var segments: [SkiSegment]

    public init(
        id: String = UUID().uuidString,
        startTime: Date,
        endTime: Date? = nil,
        timeZoneId: String = TimeZone.current.identifier,
        sport: String = Sport.ski.rawValue,
        title: String = "",
        mountain: Mountain? = nil,
        notes: String = "",
        rating: Int = 0,
        conditions: String = "",
        source: SessionSource = .recorded,
        batteryStart: Int = -1,
        batteryEnd: Int = -1,
        stats: SessionStats = SessionStats(),
        segments: [SkiSegment] = []
    ) {
        self.id = id
        self.startTime = startTime
        self.endTime = endTime
        self.timeZoneId = timeZoneId
        self.sport = sport
        self.title = title
        self.mountain = mountain
        self.notes = notes
        self.rating = rating
        self.conditions = conditions
        self.source = source
        self.batteryStart = batteryStart
        self.batteryEnd = batteryEnd
        self.stats = stats
        self.segments = segments
    }

    /// Only what a day can't do without must be readable; the rest falls back to "not given".
    public init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        self.init(
            id: try c.decode(String.self, forKey: .id),
            startTime: try c.decode(Date.self, forKey: .startTime),
            endTime: c.optional(.endTime),
            timeZoneId: c.value(.timeZoneId, or: TimeZone.current.identifier),
            sport: c.value(.sport, or: Sport.ski.rawValue),
            title: c.value(.title, or: ""),
            mountain: c.optional(.mountain),
            notes: c.value(.notes, or: ""),
            rating: min(5, max(0, c.value(.rating, or: 0))),
            conditions: c.value(.conditions, or: ""),
            source: c.value(.source, or: .recorded),
            batteryStart: c.value(.batteryStart, or: -1),
            batteryEnd: c.value(.batteryEnd, or: -1),
            stats: c.value(.stats, or: SessionStats()),
            segments: c.optional(.segments, as: Lossy<SkiSegment>.self)?.elements ?? []
        )
    }

    public var startTimeMs: Int64 { Int64((startTime.timeIntervalSince1970 * 1000.0).rounded()) }
    public var endTimeMs: Int64? { endTime.map { Int64(($0.timeIntervalSince1970 * 1000.0).rounded()) } }

    public var timeZone: TimeZone {
        TimeZone(identifier: timeZoneId) ?? .current
    }

    /// Local calendar date string "YYYY-MM-DD" in the session's recording timezone.
    public var localDateKey: String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        let comps = cal.dateComponents([.year, .month, .day], from: startTime)
        return String(format: "%04d-%02d-%02d", comps.year ?? 2026, comps.month ?? 1, comps.day ?? 1)
    }

    public var displayTitle: String {
        if !title.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return title }
        if let m = mountain, !m.name.isEmpty { return m.name }
        return "Ski Day"
    }

    public var isFinished: Bool {
        endTime != nil
    }

    public var mountainKey: String { mountain?.key ?? "" }
    public var mountainName: String { mountain?.name ?? "" }
    public var mountainRegion: String { mountain?.subtitle ?? "" }

    public func toDayStat() -> DayStat {
        DayStat(
            id: id,
            date: startTime,
            dateKey: localDateKey,
            timeZone: timeZone,
            startTimeMs: startTimeMs,
            mountainKey: mountainKey,
            mountainName: mountainName,
            stats: stats,
            rating: rating
        )
    }
}

public enum SkiConditions {
    public static let all: [String] = [
        "Powder", "Packed powder", "Groomed", "Corduroy", "Spring snow",
        "Slush", "Icy", "Crud", "Wind", "Fog", "Bluebird", "Snowing",
        "Crowded", "Empty"
    ]
}

// MARK: - Geo

public enum Geo {
    public static let earthRadiusM: Double = 6_371_008.8
    public static let metersPerDegreeLat: Double = 111_194.9

    public static func distance(lat1: Double, lon1: Double, lat2: Double, lon2: Double) -> Double {
        let p1 = lat1 * .pi / 180.0
        let p2 = lat2 * .pi / 180.0
        let dp = p2 - p1
        let dl = (lon2 - lon1) * .pi / 180.0
        let sinDp = sin(dp / 2.0)
        let sinDl = sin(dl / 2.0)
        let a = sinDp * sinDp + cos(p1) * cos(p2) * sinDl * sinDl
        return 2.0 * earthRadiusM * asin(min(1.0, sqrt(max(0.0, a))))
    }

    public static func metersPerDegreeLon(lat: Double) -> Double {
        metersPerDegreeLat * cos(lat * .pi / 180.0)
    }
}
