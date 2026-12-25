import Foundation

public struct InterruptedSnapshot: Codable, Equatable, Sendable {
    public var sessionId: String
    public var startTimeMs: Int64
    public var lastFixAtMs: Int64
    public var pausedMs: Int64
    public var sport: Sport
    public var mountain: Mountain?
    public var stats: SessionStats
    public var segments: [SkiSegment]
    public var batteryStart: Int

    public init(
        sessionId: String,
        startTimeMs: Int64,
        lastFixAtMs: Int64,
        pausedMs: Int64 = 0,
        sport: Sport = .ski,
        mountain: Mountain? = nil,
        stats: SessionStats = SessionStats(),
        segments: [SkiSegment] = [],
        batteryStart: Int = -1
    ) {
        self.sessionId = sessionId
        self.startTimeMs = startTimeMs
        self.lastFixAtMs = lastFixAtMs
        self.pausedMs = pausedMs
        self.sport = sport
        self.mountain = mountain
        self.stats = stats
        self.segments = segments
        self.batteryStart = batteryStart
    }
}

public struct MergeUndoToken: Sendable {
    public let keptBefore: SkiSession
    public let keptTrackBefore: Track?
    public let removedSessions: [SkiSession]
    public let removedTracks: [String: Track]
    public let movedLapIds: [Int64: String]
    public let movedPhotoIds: [Int64: String]
}

public enum MergeOutcome: Sendable {
    case merged(session: SkiSession, undo: MergeUndoToken, lostEdits: Int)
    case refused(reason: String)
}

public struct SkiLogPayload: Codable, Sendable {
    public var formatVersion: Int
    public var sessions: [SkiSession]
    public var laps: [SkiLap]
    public var photos: [SkiPhoto]
    public var userMountains: [Mountain]
    public var settings: AppSettings
    public var backupSettings: BackupSettings
    public var interrupted: InterruptedSnapshot?

    public init(
        formatVersion: Int = 2,
        sessions: [SkiSession] = [],
        laps: [SkiLap] = [],
        photos: [SkiPhoto] = [],
        userMountains: [Mountain] = [],
        settings: AppSettings = AppSettings(),
        backupSettings: BackupSettings = BackupSettings(),
        interrupted: InterruptedSnapshot? = nil
    ) {
        self.formatVersion = formatVersion
        self.sessions = sessions
        self.laps = laps
        self.photos = photos
        self.userMountains = userMountains
        self.settings = settings
        self.backupSettings = backupSettings
        self.interrupted = interrupted
    }
}

/// Legacy v1 payload so upgrades from the earlier Swift version migrate seamlessly without data loss.
private struct LegacySkiLogPayload: Codable {
    let sessions: [SkiSession]
    let unitSystem: UnitSystem
    let defaultSport: String
}

public final class SkiLogRepository: @unchecked Sendable {
    public let baseDirectory: URL
    public let tracksDirectory: URL
    public let photosDirectory: URL
    private let dbFile: URL
    private let lock = NSLock()

    public private(set) var sessions: [SkiSession] = []
    public private(set) var laps: [SkiLap] = []
    public private(set) var photos: [SkiPhoto] = []
    public private(set) var userMountains: [Mountain] = []
    public private(set) var settings: AppSettings = AppSettings()
    public private(set) var backupSettings: BackupSettings = BackupSettings()
    public private(set) var interrupted: InterruptedSnapshot? = nil

    public let bundledMountains: [Mountain]
    private var cachedCatalog: MountainCatalog?

    public init(baseDirectory: URL) {
        self.baseDirectory = baseDirectory
        self.tracksDirectory = baseDirectory.appendingPathComponent("tracks", isDirectory: true)
        self.photosDirectory = baseDirectory.appendingPathComponent("photos", isDirectory: true)
        self.dbFile = baseDirectory.appendingPathComponent("ski_log.json")
        self.bundledMountains = MountainCatalog.loadBundledMountains()
        try? FileManager.default.createDirectory(at: baseDirectory, withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(at: tracksDirectory, withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(at: photosDirectory, withIntermediateDirectories: true)
        load()
    }

    public static func defaultLocation() -> URL {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first!
        return docs.appendingPathComponent("SkiLog", isDirectory: true)
    }

    public var catalog: MountainCatalog {
        lock.lock()
        defer { lock.unlock() }
        if let c = cachedCatalog { return c }
        let c = MountainCatalog(all: userMountains + bundledMountains)
        cachedCatalog = c
        return c
    }

    public func load() {
        lock.lock()
        defer { lock.unlock() }

        guard let data = try? Data(contentsOf: dbFile) else {
            self.sessions = []
            self.laps = []
            self.photos = []
            self.userMountains = []
            self.settings = AppSettings()
            self.backupSettings = BackupSettings()
            self.interrupted = nil
            saveLocked()
            return
        }

        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        if let payload = try? decoder.decode(SkiLogPayload.self, from: data) {
            self.sessions = payload.sessions.sorted { $0.startTime > $1.startTime }
            self.laps = payload.laps.sorted { $0.startTimeMs > $1.startTimeMs }
            self.photos = payload.photos.sorted { $0.takenAtMs < $1.takenAtMs }
            self.userMountains = payload.userMountains
            self.settings = payload.settings
            self.backupSettings = payload.backupSettings
            self.interrupted = payload.interrupted
            self.cachedCatalog = nil
        } else if let legacy = try? decoder.decode(LegacySkiLogPayload.self, from: data) {
            self.sessions = legacy.sessions.sorted { $0.startTime > $1.startTime }
            self.settings = AppSettings(
                units: legacy.unitSystem,
                sport: legacy.defaultSport.lowercased().contains("board") ? .snowboard : .ski
            )
            self.cachedCatalog = nil
            saveLocked()
        }
    }

    public func save() {
        lock.lock()
        defer { lock.unlock() }
        saveLocked()
    }

    private func saveLocked() {
        let payload = SkiLogPayload(
            formatVersion: 2,
            sessions: sessions,
            laps: laps,
            photos: photos,
            userMountains: userMountains,
            settings: settings,
            backupSettings: backupSettings,
            interrupted: interrupted
        )
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        if let data = try? encoder.encode(payload) {
            try? data.write(to: dbFile, options: .atomic)
        }
    }

    // MARK: - Track Storage (.skt blobs)

    public func trackURL(for sessionId: String) -> URL {
        let safe = sessionId.replacingOccurrences(of: "[^A-Za-z0-9_-]", with: "_", options: .regularExpression)
        return tracksDirectory.appendingPathComponent("\(safe).skt")
    }

    public func saveTrack(_ track: Track, for sessionId: String) {
        guard let data = try? TrackCodec.encode(track) else { return }
        try? data.write(to: trackURL(for: sessionId), options: .atomic)
    }

    public func saveTrackBlob(_ data: Data, for sessionId: String) {
        try? data.write(to: trackURL(for: sessionId), options: .atomic)
    }

    public func loadTrackBlob(for sessionId: String) -> Data? {
        try? Data(contentsOf: trackURL(for: sessionId))
    }

    public func loadTrack(for sessionId: String) -> Track? {
        guard let data = loadTrackBlob(for: sessionId) else { return nil }
        return try? TrackCodec.decode(data)
    }

    public func deleteTrack(for sessionId: String) {
        try? FileManager.default.removeItem(at: trackURL(for: sessionId))
    }

    // MARK: - Sessions CRUD

    public func session(id: String) -> SkiSession? {
        lock.lock()
        defer { lock.unlock() }
        return sessions.first { $0.id == id }
    }

    public func saveSession(_ session: SkiSession, track: Track? = nil) {
        lock.lock()
        defer { lock.unlock() }
        if let idx = sessions.firstIndex(where: { $0.id == session.id }) {
            sessions[idx] = session
        } else {
            sessions.append(session)
        }
        sessions.sort { $0.startTime > $1.startTime }
        if let track {
            saveTrack(track, for: session.id)
        }
        saveLocked()
    }

    public func deleteSession(id: String) {
        lock.lock()
        defer { lock.unlock() }
        sessions.removeAll { $0.id == id }
        laps.removeAll { $0.sessionId == id }
        photos.removeAll { $0.sessionId == id }
        deleteTrack(for: id)
        saveLocked()
    }

    public func updateSessionDetails(id: String, title: String, notes: String, rating: Int, conditions: String) {
        lock.lock()
        defer { lock.unlock() }
        guard let idx = sessions.firstIndex(where: { $0.id == id }) else { return }
        sessions[idx].title = title.trimmingCharacters(in: .whitespacesAndNewlines)
        sessions[idx].notes = notes.trimmingCharacters(in: .whitespacesAndNewlines)
        sessions[idx].rating = max(0, min(5, rating))
        sessions[idx].conditions = conditions
        saveLocked()
    }

    public func updateSessionMountain(id: String, mountain: Mountain?) {
        lock.lock()
        defer { lock.unlock() }
        guard let idx = sessions.firstIndex(where: { $0.id == id }) else { return }
        sessions[idx].mountain = mountain
        saveLocked()
    }

    // MARK: - Segment Reclassification & Re-analyze

    public func changeSegmentType(sessionId: String, segmentId: UUID, newType: SegmentType, cfg: SegmenterConfig? = nil) {
        lock.lock()
        defer { lock.unlock() }
        guard let sIdx = sessions.firstIndex(where: { $0.id == sessionId }),
              let segIdx = sessions[sIdx].segments.firstIndex(where: { $0.id == segmentId }) else { return }
        let oldSeg = sessions[sIdx].segments[segIdx]
        let config = cfg ?? SegmenterConfig.forSensitivity(settings.sensitivity)
        if let track = loadTrack(for: sessionId),
           var rebuilt = Segmenter.rebuild(track: track, startIdx: oldSeg.startIdx, endIdx: oldSeg.endIdx, type: newType, idx: oldSeg.idx, cfg: config) {
            rebuilt.id = oldSeg.id
            sessions[sIdx].segments[segIdx] = rebuilt
        } else {
            var updated = oldSeg
            updated.type = newType
            updated.edited = true
            if newType == .rest { updated.verticalM = 0 }
            sessions[sIdx].segments[segIdx] = updated
        }
        let s = sessions[sIdx]
        sessions[sIdx].stats = Segmenter.aggregate(
            segments: s.segments,
            trackDistanceM: s.stats.trackDistanceM,
            maxAlt: s.stats.maxAlt,
            minAlt: s.stats.minAlt,
            elapsedMs: s.stats.elapsedMs
        )
        saveLocked()
    }

    public func reanalyzeSession(id: String, cfg: SegmenterConfig? = nil) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        guard let sIdx = sessions.firstIndex(where: { $0.id == id }),
              let track = loadTrack(for: id),
              !track.isEmpty else { return false }
        let config = cfg ?? SegmenterConfig.forSensitivity(settings.sensitivity)
        let analysis = Segmenter.analyze(track: track, cfg: config)
        sessions[sIdx].segments = analysis.segments
        sessions[sIdx].stats = analysis.stats
        saveLocked()
        return true
    }

    // MARK: - Safer Day Merging & Undo

    public func mergeSessions(keepId: String, otherIds: [String], cfg: SegmenterConfig? = nil) -> MergeOutcome {
        lock.lock()
        defer { lock.unlock() }

        let allIds = [keepId] + otherIds.filter { $0 != keepId }
        let targets = allIds.compactMap { id in sessions.first { $0.id == id } }
        guard targets.count >= 2, let keptBefore = targets.first(where: { $0.id == keepId }) else {
            return .refused(reason: "Select at least two recordings to merge.")
        }
        if let reason = MergeRules.refusal(targets) {
            return .refused(reason: reason)
        }

        let ordered = targets.sorted { $0.startTimeMs < $1.startTimeMs }
        let config = cfg ?? SegmenterConfig.forSensitivity(settings.sensitivity)

        let keptTrackBefore = loadTrack(for: keepId)
        var removedTracks: [String: Track] = [:]
        var tracksToMerge: [Track] = []
        for s in ordered {
            if let tr = loadTrack(for: s.id), !tr.isEmpty {
                tracksToMerge.append(tr)
                if s.id != keepId { removedTracks[s.id] = tr }
            }
        }

        // Preserve any hand-edited segment classifications where time intervals match
        let handEdits: [SkiSegment] = ordered.flatMap { $0.segments.filter(\.edited) }
        let mergedTrack = Track.merge(tracksToMerge)
        var newSegments: [SkiSegment]
        var newStats: SessionStats
        var lostEdits = 0

        if !mergedTrack.isEmpty {
            let analysis = Segmenter.analyze(track: mergedTrack, cfg: config)
            newSegments = analysis.segments
            for edit in handEdits {
                let editMid = (edit.startTimeMs + edit.endTimeMs) / 2
                if let matchIdx = newSegments.firstIndex(where: { editMid >= $0.startTimeMs && editMid <= $0.endTimeMs }) {
                    let seg = newSegments[matchIdx]
                    if var rebuilt = Segmenter.rebuild(track: mergedTrack, startIdx: seg.startIdx, endIdx: seg.endIdx, type: edit.type, idx: seg.idx, cfg: config) {
                        rebuilt.id = seg.id
                        newSegments[matchIdx] = rebuilt
                    } else {
                        newSegments[matchIdx].type = edit.type
                        newSegments[matchIdx].edited = true
                    }
                } else {
                    lostEdits += 1
                }
            }
            newStats = Segmenter.aggregate(
                segments: newSegments,
                trackDistanceM: analysis.stats.trackDistanceM,
                maxAlt: analysis.stats.maxAlt,
                minAlt: analysis.stats.minAlt,
                elapsedMs: analysis.stats.elapsedMs
            )
            saveTrack(mergedTrack, for: keepId)
        } else {
            // Fallback when merging trackless sessions
            newSegments = ordered.flatMap(\.segments).sorted { $0.startTime < $1.startTime }
            for i in newSegments.indices { newSegments[i].idx = i }
            let start = ordered.map(\.startTimeMs).min() ?? keptBefore.startTimeMs
            let end = ordered.compactMap(\.endTimeMs).max() ?? start
            let maxAlt = ordered.map(\.stats.maxAlt).max() ?? 0
            let minAlt = ordered.map(\.stats.minAlt).filter { $0 > 0 }.min() ?? 0
            newStats = Segmenter.aggregate(
                segments: newSegments,
                trackDistanceM: ordered.reduce(0) { $0 + $1.stats.trackDistanceM },
                maxAlt: maxAlt,
                minAlt: minAlt,
                elapsedMs: max(0, end - start)
            )
        }

        let removedSessions = targets.filter { $0.id != keepId }
        let removedIdSet = Set(removedSessions.map(\.id))

        let combinedNotes = ordered.map { $0.notes.trimmingCharacters(in: .whitespacesAndNewlines) }.filter { !$0.isEmpty }.joined(separator: "\n\n")
        let rawConds: [String] = ordered.flatMap { s -> [String] in
            s.conditions.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        }
        var seenConds = Set<String>()
        let combinedConds = rawConds.filter { seenConds.insert($0).inserted }

        var updated = keptBefore
        updated.startTime = Date(timeIntervalSince1970: Double(mergedTrack.isEmpty ? (ordered.first?.startTimeMs ?? keptBefore.startTimeMs) : mergedTrack.startTime) / 1000.0)
        let finalEndMs = mergedTrack.isEmpty ? (ordered.compactMap(\.endTimeMs).max() ?? updated.startTimeMs) : mergedTrack.endTime
        updated.endTime = Date(timeIntervalSince1970: Double(finalEndMs) / 1000.0)
        if updated.mountain == nil { updated.mountain = ordered.compactMap(\.mountain).first }
        if updated.title.isEmpty { updated.title = ordered.first(where: { !$0.title.isEmpty })?.title ?? "" }
        updated.notes = combinedNotes
        updated.rating = ordered.map(\.rating).max() ?? updated.rating
        updated.conditions = combinedConds.joined(separator: ",")
        updated.segments = newSegments
        updated.stats = newStats

        var movedLaps: [Int64: String] = [:]
        for i in laps.indices where removedIdSet.contains(laps[i].sessionId) {
            movedLaps[laps[i].id] = laps[i].sessionId
            laps[i].sessionId = keepId
        }
        var movedPhotos: [Int64: String] = [:]
        for i in photos.indices where removedIdSet.contains(photos[i].sessionId) {
            movedPhotos[photos[i].id] = photos[i].sessionId
            photos[i].sessionId = keepId
        }

        sessions.removeAll { removedIdSet.contains($0.id) }
        for rid in removedIdSet { deleteTrack(for: rid) }
        if let idx = sessions.firstIndex(where: { $0.id == keepId }) {
            sessions[idx] = updated
        }
        sessions.sort { $0.startTime > $1.startTime }
        saveLocked()

        let undo = MergeUndoToken(
            keptBefore: keptBefore,
            keptTrackBefore: keptTrackBefore,
            removedSessions: removedSessions,
            removedTracks: removedTracks,
            movedLapIds: movedLaps,
            movedPhotoIds: movedPhotos
        )
        return .merged(session: updated, undo: undo, lostEdits: lostEdits)
    }

    public func undoMerge(_ undo: MergeUndoToken) {
        lock.lock()
        defer { lock.unlock() }
        if let idx = sessions.firstIndex(where: { $0.id == undo.keptBefore.id }) {
            sessions[idx] = undo.keptBefore
        } else {
            sessions.append(undo.keptBefore)
        }
        if let track = undo.keptTrackBefore {
            saveTrack(track, for: undo.keptBefore.id)
        }
        for s in undo.removedSessions {
            if !sessions.contains(where: { $0.id == s.id }) {
                sessions.append(s)
            }
            if let tr = undo.removedTracks[s.id] {
                saveTrack(tr, for: s.id)
            }
        }
        for i in laps.indices {
            if let orig = undo.movedLapIds[laps[i].id] { laps[i].sessionId = orig }
        }
        for i in photos.indices {
            if let orig = undo.movedPhotoIds[photos[i].id] { photos[i].sessionId = orig }
        }
        sessions.sort { $0.startTime > $1.startTime }
        saveLocked()
    }

    // MARK: - Laps

    public func addLap(_ lap: SkiLap) {
        lock.lock()
        defer { lock.unlock() }
        laps.removeAll { $0.id == lap.id }
        laps.append(lap)
        laps.sort { $0.startTimeMs > $1.startTimeMs }
        saveLocked()
    }

    public func laps(for sessionId: String) -> [SkiLap] {
        lock.lock()
        defer { lock.unlock() }
        return laps.filter { $0.sessionId == sessionId }.sorted { $0.startTimeMs < $1.startTimeMs }
    }

    public func courses() -> [SkiCourse] {
        lock.lock()
        defer { lock.unlock() }
        let nameMap = Dictionary(uniqueKeysWithValues: sessions.map { ($0.id, $0.mountainName) })
        return Courses.groupLaps(laps) { nameMap[$0] ?? "" }
    }

    public func course(forLapId lapId: Int64) -> SkiCourse? {
        courses().first { c in c.laps.contains { $0.id == lapId } }
    }

    public func renameCourse(lapIds: Set<Int64>, name: String) {
        lock.lock()
        defer { lock.unlock() }
        let trimmed = name.trimmingCharacters(in: .whitespacesAndNewlines)
        for i in laps.indices where lapIds.contains(laps[i].id) {
            laps[i].name = trimmed
        }
        saveLocked()
    }

    public func deleteLap(id: Int64) {
        lock.lock()
        defer { lock.unlock() }
        laps.removeAll { $0.id == id }
        saveLocked()
    }

    // MARK: - Photos

    public func photos(for sessionId: String) -> [SkiPhoto] {
        lock.lock()
        defer { lock.unlock() }
        return photos.filter { $0.sessionId == sessionId }.sorted { $0.takenAtMs < $1.takenAtMs }
    }

    public func addPhoto(_ photo: SkiPhoto) {
        lock.lock()
        defer { lock.unlock() }
        photos.removeAll { $0.id == photo.id }
        photos.append(photo)
        photos.sort { $0.takenAtMs < $1.takenAtMs }
        saveLocked()
    }

    public func updatePhotoCaption(id: Int64, caption: String) {
        lock.lock()
        defer { lock.unlock() }
        guard let idx = photos.firstIndex(where: { $0.id == id }) else { return }
        photos[idx].caption = caption.trimmingCharacters(in: .whitespacesAndNewlines)
        saveLocked()
    }

    public func deletePhoto(id: Int64) {
        lock.lock()
        defer { lock.unlock() }
        photos.removeAll { $0.id == id }
        saveLocked()
    }

    // MARK: - User Mountains

    public func addCustomMountain(name: String, lat: Double, lon: Double, radiusM: Double = 5_000.0, source: String = "CUSTOM") -> Mountain {
        lock.lock()
        defer { lock.unlock() }
        let m = Mountain(
            key: source == "OSM" ? "osm:\(UUID().uuidString.prefix(8))" : "my:\(UUID().uuidString.prefix(8))",
            name: name.trimmingCharacters(in: .whitespacesAndNewlines),
            lat: lat,
            lon: lon,
            radiusM: radiusM,
            source: source
        )
        userMountains.append(m)
        cachedCatalog = nil
        saveLocked()
        return m
    }

    public func upsertUserMountain(_ m: Mountain) {
        lock.lock()
        defer { lock.unlock() }
        userMountains.removeAll { $0.key == m.key }
        userMountains.append(m)
        cachedCatalog = nil
        saveLocked()
    }

    public func removeUserMountain(key: String) {
        lock.lock()
        defer { lock.unlock() }
        userMountains.removeAll { $0.key == key }
        cachedCatalog = nil
        saveLocked()
    }

    // MARK: - Settings & Recovery

    public func updateSettings(_ mutate: (inout AppSettings) -> Void) {
        lock.lock()
        defer { lock.unlock() }
        mutate(&settings)
        saveLocked()
    }

    public func updateBackupSettings(_ mutate: (inout BackupSettings) -> Void) {
        lock.lock()
        defer { lock.unlock() }
        mutate(&backupSettings)
        saveLocked()
    }

    public func saveInterrupted(_ snapshot: InterruptedSnapshot?, track: Track? = nil) {
        lock.lock()
        defer { lock.unlock() }
        self.interrupted = snapshot
        if let snapshot, let track {
            saveTrack(track, for: snapshot.sessionId)
        }
        saveLocked()
    }

    public func eraseAll() {
        lock.lock()
        defer { lock.unlock() }
        for s in sessions { deleteTrack(for: s.id) }
        if let inter = interrupted { deleteTrack(for: inter.sessionId) }
        sessions.removeAll()
        laps.removeAll()
        photos.removeAll()
        userMountains.removeAll()
        interrupted = nil
        cachedCatalog = nil
        saveLocked()
    }

    // MARK: - Sample Seed Sessions (explicit helper for previews/tests only)

    public static func sampleSeedSessions() -> [SkiSession] {
        let cal = Calendar.current
        let now = Date()
        let catalog = MountainCatalog(all: MountainCatalog.fallbackMountains)
        let whistler = catalog.all[0]
        let vail = catalog.all[1]
        let palisades = catalog.all[2]

        let s1Date = cal.date(byAdding: .day, value: -10, to: now)!
        let s1 = SkiSession(
            id: "seed-whistler",
            startTime: s1Date,
            endTime: s1Date.addingTimeInterval(5.5 * 3600),
            sport: Sport.ski.rawValue,
            title: "Peak to Creek Powder Day",
            mountain: whistler,
            notes: "14 inches of fresh blower powder overnight.",
            rating: 5,
            conditions: "Powder,Bluebird",
            stats: SessionStats(
                runCount: 16, liftCount: 16, climbCount: 0,
                distanceM: 42_500, verticalM: 7_820, liftVerticalM: 7_820,
                topSpeed: 24.5, avgSpeed: 11.2, maxAlt: 2_180, minAlt: 675,
                runMs: 7_200_000, liftMs: 6_800_000, restMs: 3_600_000, elapsedMs: 19_800_000,
                longestRunM: 5_200, biggestDropM: 1_100, steepestDeg: 38.0
            )
        )
        let s2Date = cal.date(byAdding: .day, value: -18, to: now)!
        let s2 = SkiSession(
            id: "seed-vail",
            startTime: s2Date,
            endTime: s2Date.addingTimeInterval(6.0 * 3600),
            sport: Sport.ski.rawValue,
            title: "Sun Up & China Bowl",
            mountain: vail,
            rating: 5,
            conditions: "Packed powder,Bluebird",
            stats: SessionStats(
                runCount: 18, liftCount: 18, climbCount: 0,
                distanceM: 48_200, verticalM: 8_450, liftVerticalM: 8_450,
                topSpeed: 26.2, avgSpeed: 12.4, maxAlt: 3_527, minAlt: 2_475,
                runMs: 8_100_000, liftMs: 7_500_000, restMs: 4_200_000, elapsedMs: 21_600_000,
                longestRunM: 6_100, biggestDropM: 920, steepestDeg: 34.0
            )
        )
        let s3Date = cal.date(byAdding: .day, value: -28, to: now)!
        let s3 = SkiSession(
            id: "seed-palisades",
            startTime: s3Date,
            endTime: s3Date.addingTimeInterval(4.5 * 3600),
            sport: Sport.snowboard.rawValue,
            title: "KT-22 & Granite Chief",
            mountain: palisades,
            rating: 4,
            conditions: "Spring snow,Bluebird",
            stats: SessionStats(
                runCount: 14, liftCount: 14, climbCount: 0,
                distanceM: 34_800, verticalM: 5_920, liftVerticalM: 5_920,
                topSpeed: 21.8, avgSpeed: 10.5, maxAlt: 2_758, minAlt: 1_890,
                runMs: 5_800_000, liftMs: 6_100_000, restMs: 3_100_000, elapsedMs: 16_200_000,
                longestRunM: 3_800, biggestDropM: 610, steepestDeg: 42.0
            )
        )
        return [s1, s2, s3]
    }
}
