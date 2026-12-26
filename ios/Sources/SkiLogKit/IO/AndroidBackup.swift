import Foundation

/// The `data.json` of a full backup of the Android app. Writing it too lets each app restore the other one's backups.
struct AndroidBackup: Codable {
    var sessions: [Session] = []
    var segments: [Segment] = []
    var mountains: [UserMountain] = []
    var laps: [Lap] = []
    var settings: [String: String] = [:]

    init() {}

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        sessions = try c.decode(Lossy<Session>.self, forKey: .sessions).elements
        segments = c.optional(.segments, as: Lossy<Segment>.self)?.elements ?? []
        mountains = c.optional(.mountains, as: Lossy<UserMountain>.self)?.elements ?? []
        laps = c.optional(.laps, as: Lossy<Lap>.self)?.elements ?? []
        settings = c.value(.settings, or: [:])
    }

    struct Session: Codable {
        var id: String
        var startTime: Int64
        var endTime: Int64?
        var zoneId: String
        var sport: String
        var title: String
        var mountainKey: String
        var mountainName: String
        var mountainRegion: String
        var mountainLat: Double?
        var mountainLon: Double?
        var mountainManual: Bool
        var notes: String
        var rating: Int
        var conditions: String
        var batteryStart: Int
        var batteryEnd: Int
        var source: String
        var pointCount: Int
        var runCount: Int
        var liftCount: Int
        var climbCount: Int
        var distanceM: Double
        var verticalM: Double
        var liftVerticalM: Double
        var topSpeed: Double
        var avgSpeed: Double
        var maxAlt: Double
        var minAlt: Double
        var runMs: Int64
        var liftMs: Int64
        var restMs: Int64
        var longestRunM: Double
        var biggestDropM: Double
        var steepestDeg: Double
        var trackDistanceM: Double
        var elapsedMs: Int64
    }

    struct Segment: Codable {
        var sessionId: String
        var idx: Int
        var type: String
        var startTime: Int64
        var endTime: Int64
        var startIdx: Int
        var endIdx: Int
        var startAlt: Double
        var endAlt: Double
        var distanceM: Double
        var verticalM: Double
        var maxSpeed: Double
        var avgSpeed: Double
        var movingMs: Int64
        var avgSlopeDeg: Double
        var maxSlopeDeg: Double
        var startLat: Double
        var startLon: Double
        var endLat: Double
        var endLon: Double
        var edited: Bool
    }

    struct Lap: Codable {
        var sessionId: String
        var idx: Int
        var name: String
        var startTime: Int64
        var endTime: Int64
        var distanceM: Double
        var verticalM: Double
        var avgSpeed: Double
        var topSpeed: Double
        var avgSlopeDeg: Double
        var maxSlopeDeg: Double
        var maxG: Double?
        var fixHz: Double
        var minSats: Int
        var startLat: Double
        var startLon: Double
        var endLat: Double
        var endLon: Double
        var startAlt: Double
        var endAlt: Double
        var splits: String
    }

    struct UserMountain: Codable {
        var key: String
        var name: String
        var lat: Double
        var lon: Double
        var radiusM: Double
        var country: String
        var region: String
        var source: String
    }
}

// Fields that an older version of the Android app didn't have yet must not cost the whole day.

extension AndroidBackup.Session {
    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        startTime = try c.decode(Int64.self, forKey: .startTime)
        endTime = c.optional(.endTime)
        zoneId = c.value(.zoneId, or: TimeZone.current.identifier)
        sport = c.value(.sport, or: Sport.ski.rawValue)
        title = c.value(.title, or: "")
        mountainKey = c.value(.mountainKey, or: "")
        mountainName = c.value(.mountainName, or: "")
        mountainRegion = c.value(.mountainRegion, or: "")
        mountainLat = c.optional(.mountainLat)
        mountainLon = c.optional(.mountainLon)
        mountainManual = c.value(.mountainManual, or: false)
        notes = c.value(.notes, or: "")
        rating = c.value(.rating, or: 0)
        conditions = c.value(.conditions, or: "")
        batteryStart = c.value(.batteryStart, or: -1)
        batteryEnd = c.value(.batteryEnd, or: -1)
        source = c.value(.source, or: SessionSource.recorded.rawValue)
        pointCount = c.value(.pointCount, or: 0)
        runCount = c.value(.runCount, or: 0)
        liftCount = c.value(.liftCount, or: 0)
        climbCount = c.value(.climbCount, or: 0)
        distanceM = c.value(.distanceM, or: 0)
        verticalM = c.value(.verticalM, or: 0)
        liftVerticalM = c.value(.liftVerticalM, or: 0)
        topSpeed = c.value(.topSpeed, or: 0)
        avgSpeed = c.value(.avgSpeed, or: 0)
        maxAlt = c.value(.maxAlt, or: 0)
        minAlt = c.value(.minAlt, or: 0)
        runMs = c.value(.runMs, or: 0)
        liftMs = c.value(.liftMs, or: 0)
        restMs = c.value(.restMs, or: 0)
        longestRunM = c.value(.longestRunM, or: 0)
        biggestDropM = c.value(.biggestDropM, or: 0)
        steepestDeg = c.value(.steepestDeg, or: 0)
        trackDistanceM = c.value(.trackDistanceM, or: 0)
        elapsedMs = c.value(.elapsedMs, or: 0)
    }
}

// MARK: - From this app

private extension Double {
    /// The Android app refuses a file with "NaN" in it.
    var orZero: Double { isFinite ? self : 0 }
}

extension AndroidBackup {
    init(sessions: [SkiSession], laps: [SkiLap], mountains: [Mountain], settings: AppSettings, pointCount: (String) -> Int) {
        for s in sessions {
            let st = s.stats
            self.sessions.append(Session(
                id: s.id, startTime: s.startTimeMs, endTime: s.endTimeMs, zoneId: s.timeZoneId, sport: s.sport, title: s.title,
                mountainKey: s.mountain?.key ?? "", mountainName: s.mountain?.name ?? "", mountainRegion: s.mountain?.subtitle ?? "",
                mountainLat: s.mountain.map(\.lat.orZero), mountainLon: s.mountain.map(\.lon.orZero), mountainManual: s.mountain != nil,
                notes: s.notes, rating: s.rating, conditions: s.conditions, batteryStart: s.batteryStart, batteryEnd: s.batteryEnd,
                source: s.source.rawValue, pointCount: pointCount(s.id), runCount: st.runCount, liftCount: st.liftCount,
                climbCount: st.climbCount, distanceM: st.distanceM.orZero, verticalM: st.verticalM.orZero,
                liftVerticalM: st.liftVerticalM.orZero, topSpeed: st.topSpeed.orZero, avgSpeed: st.avgSpeed.orZero,
                maxAlt: st.maxAlt.orZero, minAlt: st.minAlt.orZero, runMs: st.runMs, liftMs: st.liftMs, restMs: st.restMs,
                longestRunM: st.longestRunM.orZero, biggestDropM: st.biggestDropM.orZero, steepestDeg: st.steepestDeg.orZero,
                trackDistanceM: st.trackDistanceM.orZero, elapsedMs: st.elapsedMs
            ))
            for g in s.segments {
                segments.append(Segment(
                    sessionId: s.id, idx: g.idx, type: g.type.rawValue.uppercased(), startTime: g.startTimeMs, endTime: g.endTimeMs,
                    startIdx: g.startIdx, endIdx: g.endIdx, startAlt: g.startAlt.orZero, endAlt: g.endAlt.orZero,
                    distanceM: g.distanceM.orZero, verticalM: g.verticalM.orZero, maxSpeed: g.maxSpeed.orZero,
                    avgSpeed: g.avgSpeed.orZero, movingMs: g.movingMs, avgSlopeDeg: g.avgSlopeDeg.orZero,
                    maxSlopeDeg: g.maxSlopeDeg.orZero, startLat: g.startLat.orZero, startLon: g.startLon.orZero,
                    endLat: g.endLat.orZero, endLon: g.endLon.orZero, edited: g.edited
                ))
            }
            for (i, l) in laps.filter({ $0.sessionId == s.id }).sorted(by: { $0.startTimeMs < $1.startTimeMs }).enumerated() {
                self.laps.append(Lap(
                    sessionId: s.id, idx: i, name: l.name, startTime: l.startTimeMs, endTime: l.endTimeMs,
                    distanceM: l.distanceM.orZero, verticalM: l.verticalM.orZero, avgSpeed: l.avgSpeed.orZero,
                    topSpeed: l.topSpeed.orZero, avgSlopeDeg: l.avgSlopeDeg.orZero, maxSlopeDeg: l.maxSlopeDeg.orZero,
                    maxG: l.maxG.flatMap { $0.isFinite ? $0 : nil }, fixHz: l.fixHz.orZero, minSats: l.minSats,
                    startLat: l.startLat.orZero, startLon: l.startLon.orZero, endLat: l.endLat.orZero, endLon: l.endLon.orZero,
                    startAlt: l.startAlt.orZero, endAlt: l.endAlt.orZero, splits: l.splitsMs.map(String.init).joined(separator: ";")
                ))
            }
        }
        self.mountains = mountains.map {
            UserMountain(
                key: $0.key, name: $0.name, lat: $0.lat.orZero, lon: $0.lon.orZero, radiusM: $0.radiusM.orZero,
                country: $0.country, region: $0.region, source: $0.source == "OSM" ? "OSM" : "MANUAL"
            )
        }
        self.settings = [
            "units": "s:" + (settings.units == .metric ? "METRIC" : "IMPERIAL"),
            "theme": "s:" + settings.theme.rawValue,
            "sport": "s:" + settings.sport.rawValue,
            "season_start_month": "i:\(settings.seasonStartMonth)",
            "goal_vertical_m": "d:\(settings.goalVerticalM)",
            "goal_days": "i:\(settings.goalDays)",
            "sensitivity": "s:" + settings.sensitivity.rawValue,
            "gps_interval_sec": "i:\(settings.gpsIntervalSec)",
            "online_mountain_lookup": "b:\(settings.onlineMountainLookup)",
            "auto_stop": "b:\(settings.autoStop)",
            "auto_stop_minutes": "i:\(settings.autoStopMinutes)",
            "keep_screen_on": "b:\(settings.keepScreenOn)",
            "lap_auto_start": "b:\(settings.lapAutoStart)",
            "lap_auto_end": "b:\(settings.lapAutoEnd)",
            "lap_vibrate": "b:\(settings.lapVibrate)",
            "lap_sensors": "b:\(settings.lapSensors)"
        ]
    }

    // MARK: - Into this app

    func content(catalog: MountainCatalog) -> BackupContent {
        func date(_ ms: Int64) -> Date { Date(timeIntervalSince1970: Double(ms) / 1000) }
        let segmentsByDay = Dictionary(grouping: segments, by: \.sessionId)
        var content = BackupContent()
        for s in sessions {
            guard let end = s.endTime else { continue }
            var mountain: Mountain?
            if !s.mountainKey.isEmpty, let lat = s.mountainLat, let lon = s.mountainLon {
                mountain = catalog.byKey(s.mountainKey)
                    ?? Mountain(key: s.mountainKey, name: s.mountainName, region: s.mountainRegion, lat: lat, lon: lon)
            }
            let stats = SessionStats(
                runCount: s.runCount, liftCount: s.liftCount, climbCount: s.climbCount, distanceM: s.distanceM, verticalM: s.verticalM,
                liftVerticalM: s.liftVerticalM, topSpeed: s.topSpeed, avgSpeed: s.avgSpeed, maxAlt: s.maxAlt, minAlt: s.minAlt,
                runMs: s.runMs, liftMs: s.liftMs, restMs: s.restMs, elapsedMs: s.elapsedMs, longestRunM: s.longestRunM,
                biggestDropM: s.biggestDropM, steepestDeg: s.steepestDeg, trackDistanceM: s.trackDistanceM
            )
            let parts = (segmentsByDay[s.id] ?? []).sorted { $0.idx < $1.idx }.compactMap { g -> SkiSegment? in
                guard let type = SegmentType.allCases.first(where: { $0.rawValue.uppercased() == g.type.uppercased() }) else { return nil }
                return SkiSegment(
                    idx: g.idx, type: type, startIdx: g.startIdx, endIdx: g.endIdx, startTime: date(g.startTime), endTime: date(g.endTime),
                    startAlt: g.startAlt, endAlt: g.endAlt, verticalM: g.verticalM, distanceM: g.distanceM, maxSpeed: g.maxSpeed,
                    avgSpeed: g.avgSpeed, movingMs: g.movingMs, avgSlopeDeg: g.avgSlopeDeg, maxSlopeDeg: g.maxSlopeDeg,
                    startLat: g.startLat, startLon: g.startLon, endLat: g.endLat, endLon: g.endLon, edited: g.edited
                )
            }
            content.sessions.append(SkiSession(
                id: s.id, startTime: date(s.startTime), endTime: date(end), timeZoneId: s.zoneId, sport: s.sport, title: s.title,
                mountain: mountain, notes: s.notes, rating: min(5, max(0, s.rating)), conditions: s.conditions,
                source: SessionSource(rawValue: s.source) ?? .recorded, batteryStart: s.batteryStart, batteryEnd: s.batteryEnd,
                stats: stats, segments: parts
            ))
        }
        content.laps = laps.map { l in
            SkiLap(
                // The numbers of the other phone mean nothing here.
                id: l.startTime &* 1000 &+ Int64(l.idx % 1000), sessionId: l.sessionId, name: l.name, startTimeMs: l.startTime, endTimeMs: l.endTime,
                distanceM: l.distanceM, verticalM: l.verticalM, avgSpeed: l.avgSpeed, topSpeed: l.topSpeed, avgSlopeDeg: l.avgSlopeDeg,
                maxSlopeDeg: l.maxSlopeDeg, maxG: l.maxG, fixHz: l.fixHz, minSats: l.minSats, startLat: l.startLat, startLon: l.startLon,
                endLat: l.endLat, endLon: l.endLon, startAlt: l.startAlt, endAlt: l.endAlt,
                splitsMs: l.splits.split(separator: ";").compactMap { Int64($0) }
            )
        }
        content.mountains = mountains.map {
            Mountain(key: $0.key, name: $0.name, region: $0.region, country: $0.country, lat: $0.lat, lon: $0.lon, radiusM: $0.radiusM, source: $0.source == "OSM" ? "OSM" : "CUSTOM")
        }
        if !settings.isEmpty { content.settings = appSettings }
        return content
    }

    private var appSettings: AppSettings {
        var s = AppSettings()
        func text(_ key: String) -> String? {
            guard let typed = settings[key], typed.count >= 2 else { return nil }
            return String(typed.dropFirst(2))
        }
        func bool(_ key: String) -> Bool? { text(key).map { $0.lowercased() == "true" } }
        if let v = text("units") { s.units = v == "METRIC" ? .metric : .imperial }
        if let v = text("theme").flatMap({ ThemeMode(rawValue: $0) }) { s.theme = v }
        if let v = text("sport").flatMap({ Sport(rawValue: $0) }) { s.sport = v }
        if let v = text("season_start_month").flatMap({ Int($0) }) { s.seasonStartMonth = v }
        if let v = text("goal_vertical_m").flatMap({ Double($0) }) { s.goalVerticalM = v }
        if let v = text("goal_days").flatMap({ Int($0) }) { s.goalDays = v }
        if let v = text("sensitivity").flatMap({ Sensitivity(rawValue: $0) }) { s.sensitivity = v }
        if let v = text("gps_interval_sec").flatMap({ Int($0) }) { s.gpsIntervalSec = v }
        if let v = bool("online_mountain_lookup") { s.onlineMountainLookup = v }
        if let v = bool("auto_stop") { s.autoStop = v }
        if let v = text("auto_stop_minutes").flatMap({ Int($0) }) { s.autoStopMinutes = v }
        if let v = bool("keep_screen_on") { s.keepScreenOn = v }
        if let v = bool("lap_auto_start") { s.lapAutoStart = v }
        if let v = bool("lap_auto_end") { s.lapAutoEnd = v }
        if let v = bool("lap_vibrate") { s.lapVibrate = v }
        if let v = bool("lap_sensors") { s.lapSensors = v }
        s.limitToRanges()
        return s
    }
}
