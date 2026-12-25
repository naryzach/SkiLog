import Foundation

public struct SkiLogPayload: Codable, Sendable {
    public var sessions: [SkiSession]
    public var unitSystem: UnitSystem
    public var defaultSport: String

    public init(
        sessions: [SkiSession] = [],
        unitSystem: UnitSystem = .imperial,
        defaultSport: String = "Ski"
    ) {
        self.sessions = sessions
        self.unitSystem = unitSystem
        self.defaultSport = defaultSport
    }
}

public final class SkiLogRepository: @unchecked Sendable {
    public let baseDirectory: URL
    private let dbFile: URL
    private let lock = NSLock()

    public private(set) var sessions: [SkiSession] = []
    public private(set) var unitSystem: UnitSystem = .imperial
    public private(set) var defaultSport: String = "Ski"

    public init(baseDirectory: URL) {
        self.baseDirectory = baseDirectory
        self.dbFile = baseDirectory.appendingPathComponent("ski_log.json")
        try? FileManager.default.createDirectory(at: baseDirectory, withIntermediateDirectories: true)
        load()
    }

    public static func defaultLocation() -> URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        return docs.appendingPathComponent("SkiLog", isDirectory: true)
    }

    public func load() {
        lock.lock()
        defer { lock.unlock() }

        guard let data = try? Data(contentsOf: dbFile) else {
            self.sessions = Self.seedSessions()
            self.unitSystem = UnitSystem.localeDefault
            self.defaultSport = "Ski"
            saveLocked()
            return
        }

        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        if let payload = try? decoder.decode(SkiLogPayload.self, from: data) {
            self.sessions = payload.sessions.isEmpty ? Self.seedSessions() : payload.sessions
            self.unitSystem = payload.unitSystem
            self.defaultSport = payload.defaultSport
        } else {
            self.sessions = Self.seedSessions()
        }
    }

    public func save() {
        lock.lock()
        defer { lock.unlock() }
        saveLocked()
    }

    private func saveLocked() {
        let payload = SkiLogPayload(
            sessions: self.sessions,
            unitSystem: self.unitSystem,
            defaultSport: self.defaultSport
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        if let data = try? encoder.encode(payload) {
            try? data.write(to: dbFile, options: .atomic)
        }
    }

    public func saveSession(_ session: SkiSession) {
        lock.lock()
        defer { lock.unlock() }
        if let idx = sessions.firstIndex(where: { $0.id == session.id }) {
            sessions[idx] = session
        } else {
            sessions.insert(session, at: 0)
        }
        saveLocked()
    }

    public func deleteSession(id: String) {
        lock.lock()
        defer { lock.unlock() }
        sessions.removeAll { $0.id == id }
        saveLocked()
    }

    public func updateUnitSystem(_ unit: UnitSystem) {
        lock.lock()
        defer { lock.unlock() }
        self.unitSystem = unit
        saveLocked()
    }

    public func updateDefaultSport(_ sport: String) {
        lock.lock()
        defer { lock.unlock() }
        self.defaultSport = sport
        saveLocked()
    }

    public func resetToDefaults() {
        lock.lock()
        defer { lock.unlock() }
        self.sessions = Self.seedSessions()
        self.unitSystem = UnitSystem.localeDefault
        self.defaultSport = "Ski"
        saveLocked()
    }

    // MARK: - Resort Catalog

    public static let bundledMountains: [Mountain] = [
        Mountain(key: "wd:Q1140026", name: "Whistler Blackcomb", region: "British Columbia", country: "Canada", lat: 50.1163, lon: -122.9535),
        Mountain(key: "wd:Q1325176", name: "Vail Ski Resort", region: "Colorado", country: "United States", lat: 39.6384, lon: -106.3742),
        Mountain(key: "wd:Q908151", name: "Palisades Tahoe", region: "California", country: "United States", lat: 39.1969, lon: -120.2356),
        Mountain(key: "wd:Q2091410", name: "Jackson Hole Mountain Resort", region: "Wyoming", country: "United States", lat: 43.5875, lon: -110.8279),
        Mountain(key: "wd:Q4807834", name: "Aspen Snowmass", region: "Colorado", country: "United States", lat: 39.2086, lon: -106.9497),
        Mountain(key: "wd:Q1771900", name: "Mammoth Mountain", region: "California", country: "United States", lat: 37.6308, lon: -119.0326),
        Mountain(key: "wd:Q908053", name: "Breckenridge", region: "Colorado", country: "United States", lat: 39.4802, lon: -106.0667),
        Mountain(key: "wd:Q1417254", name: "Park City Mountain Resort", region: "Utah", country: "United States", lat: 40.6514, lon: -111.5080),
        Mountain(key: "wd:Q858763", name: "Big Sky Resort", region: "Montana", country: "United States", lat: 45.2858, lon: -111.4012),
        Mountain(key: "wd:Q2269984", name: "Steamboat Ski Resort", region: "Colorado", country: "United States", lat: 40.4572, lon: -106.8045),
        Mountain(key: "wd:Q68904", name: "Zermatt Matterhorn", region: "Valais", country: "Switzerland", lat: 45.9763, lon: 7.7491),
        Mountain(key: "wd:Q1325200", name: "Chamonix Mont-Blanc", region: "Haute-Savoie", country: "France", lat: 45.9237, lon: 6.8694),
        Mountain(key: "wd:Q1530932", name: "Niseko United", region: "Hokkaido", country: "Japan", lat: 42.8622, lon: 140.6997)
    ]

    // MARK: - Curated Seed Sessions

    public static func seedSessions() -> [SkiSession] {
        let calendar = Calendar.current
        let now = Date()

        let whistler = bundledMountains[0]
        let vail = bundledMountains[1]
        let palisades = bundledMountains[2]

        // Session 1: Whistler Powder Day (10 days ago)
        let s1Date = calendar.date(byAdding: .day, value: -10, to: now)!
        let s1 = SkiSession(
            id: UUID().uuidString,
            startTime: s1Date,
            endTime: s1Date.addingTimeInterval(5.5 * 3600),
            sport: "Ski",
            title: "Peak to Creek Powder Day",
            mountain: whistler,
            notes: "14 inches of fresh blower powder overnight. First chair up Symphony Bowl, incredible conditions all morning.",
            rating: 5,
            conditions: "Deep Powder, -6°C",
            stats: SessionStats(
                runCount: 16,
                liftCount: 16,
                climbCount: 0,
                distanceM: 42_500.0,
                verticalM: 7_820.0,
                liftVerticalM: 7_820.0,
                topSpeed: 24.5, // ~55 mph (24.5 m/s)
                avgSpeed: 11.2,
                maxAlt: 2_180.0,
                minAlt: 675.0,
                runMs: 7_200_000,
                liftMs: 6_800_000,
                restMs: 3_600_000,
                elapsedMs: 19_800_000,
                longestRunM: 5_200.0,
                biggestDropM: 1_100.0,
                steepestDeg: 38.0
            ),
            segments: [
                SkiSegment(
                    type: .run,
                    startTime: s1Date,
                    endTime: s1Date.addingTimeInterval(420),
                    startAlt: 2180,
                    endAlt: 1530,
                    verticalM: 650,
                    distanceM: 3200,
                    maxSpeed: 24.5,
                    avgSpeed: 12.8,
                    avgSlopeDeg: 22.0,
                    maxSlopeDeg: 38.0
                ),
                SkiSegment(
                    type: .lift,
                    startTime: s1Date.addingTimeInterval(450),
                    endTime: s1Date.addingTimeInterval(900),
                    startAlt: 1530,
                    endAlt: 2180,
                    verticalM: 650,
                    distanceM: 1800,
                    maxSpeed: 5.0,
                    avgSpeed: 4.0
                )
            ]
        )

        // Session 2: Vail Back Bowls (18 days ago)
        let s2Date = calendar.date(byAdding: .day, value: -18, to: now)!
        let s2 = SkiSession(
            id: UUID().uuidString,
            startTime: s2Date,
            endTime: s2Date.addingTimeInterval(6.0 * 3600),
            sport: "Ski",
            title: "Sun Up & China Bowl Runs",
            mountain: vail,
            notes: "Endless corduroy groomers followed by wide open bowls in the afternoon sun.",
            rating: 5,
            conditions: "Packed Powder, Bluebird",
            stats: SessionStats(
                runCount: 18,
                liftCount: 18,
                climbCount: 0,
                distanceM: 48_200.0,
                verticalM: 8_450.0,
                liftVerticalM: 8_450.0,
                topSpeed: 26.2, // ~58 mph
                avgSpeed: 12.4,
                maxAlt: 3_527.0,
                minAlt: 2_475.0,
                runMs: 8_100_000,
                liftMs: 7_500_000,
                restMs: 4_200_000,
                elapsedMs: 21_600_000,
                longestRunM: 6_100.0,
                biggestDropM: 920.0,
                steepestDeg: 34.0
            )
        )

        // Session 3: Palisades Tahoe Spring Skiing (28 days ago)
        let s3Date = calendar.date(byAdding: .day, value: -28, to: now)!
        let s3 = SkiSession(
            id: UUID().uuidString,
            startTime: s3Date,
            endTime: s3Date.addingTimeInterval(4.5 * 3600),
            sport: "Snowboard",
            title: "KT-22 & Granite Chief Laps",
            mountain: palisades,
            notes: "Warm spring corn snow. Steep lines off KT-22 fingers in the morning, cruisy afternoon laps.",
            rating: 4,
            conditions: "Spring Corn, Sunny 45°F",
            stats: SessionStats(
                runCount: 14,
                liftCount: 14,
                climbCount: 0,
                distanceM: 34_800.0,
                verticalM: 5_920.0,
                liftVerticalM: 5_920.0,
                topSpeed: 21.8,
                avgSpeed: 10.5,
                maxAlt: 2_758.0,
                minAlt: 1_890.0,
                runMs: 5_800_000,
                liftMs: 6_100_000,
                restMs: 3_100_000,
                elapsedMs: 16_200_000,
                longestRunM: 3_800.0,
                biggestDropM: 610.0,
                steepestDeg: 42.0
            )
        )

        return [s1, s2, s3]
    }
}
