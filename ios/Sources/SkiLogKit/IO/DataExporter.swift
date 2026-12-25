import Foundation

public enum ImportMode: String, CaseIterable, Sendable {
    case merge
    case replace
}

public struct ImportReport: Equatable, Sendable {
    public let added: Int
    public let skipped: Int
    public let warnings: [String]
    public let lastId: String?

    public var summary: String {
        if added == 0 && skipped == 0 { return "Nothing was imported." }
        let addedPart = added == 1 ? "1 day added" : "\(added) days added"
        let skipPart = skipped > 0 ? ", \(skipped) already here" : ""
        return "\(addedPart)\(skipPart)."
    }

    public init(added: Int, skipped: Int, warnings: [String] = [], lastId: String? = nil) {
        self.added = added
        self.skipped = skipped
        self.warnings = warnings
        self.lastId = lastId
    }
}

public enum ImportError: Error, LocalizedError {
    case invalidFile(String)

    public var errorDescription: String? {
        switch self {
        case .invalidFile(let msg): return msg
        }
    }
}

private struct BackupManifest: Codable {
    static let newestFormat = 1

    var app: String = "skilog"
    var formatVersion: Int = BackupManifest.newestFormat
    var createdAt: Int64
    var appVersion: String = Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    var sessions: Int

    init(sessions: Int) {
        createdAt = Int64(Date().timeIntervalSince1970 * 1000)
        self.sessions = sessions
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        app = try c.decode(String.self, forKey: .app)
        formatVersion = c.value(.formatVersion, or: 1)
        createdAt = c.value(.createdAt, or: 0)
        appVersion = c.value(.appVersion, or: "")
        sessions = c.value(.sessions, or: 0)
    }
}

/// Everything a backup holds, checked and ready to be put into the app.
public struct BackupContent: Sendable {
    public var sessions: [SkiSession] = []
    public var laps: [SkiLap] = []
    public var photos: [SkiPhoto] = []
    public var mountains: [Mountain] = []
    public var settings: AppSettings?
    /// The GPS points of each day as they are stored, by the id of the day.
    public var tracks: [String: Data] = [:]

    public init(
        sessions: [SkiSession] = [], laps: [SkiLap] = [], photos: [SkiPhoto] = [], mountains: [Mountain] = [],
        settings: AppSettings? = nil, tracks: [String: Data] = [:]
    ) {
        self.sessions = sessions
        self.laps = laps
        self.photos = photos
        self.mountains = mountains
        self.settings = settings
        self.tracks = tracks
    }
}

private struct IosBackupData: Codable {
    var sessions: [SkiSession]
    var laps: [SkiLap]
    var photos: [SkiPhoto]
    var mountains: [Mountain]
    var settings: AppSettings?

    init(sessions: [SkiSession], laps: [SkiLap], photos: [SkiPhoto], mountains: [Mountain], settings: AppSettings?) {
        self.sessions = sessions
        self.laps = laps
        self.photos = photos
        self.mountains = mountains
        self.settings = settings
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        sessions = try c.decode(Lossy<SkiSession>.self, forKey: .sessions).elements
        laps = c.optional(.laps, as: Lossy<SkiLap>.self)?.elements ?? []
        photos = c.optional(.photos, as: Lossy<SkiPhoto>.self)?.elements ?? []
        mountains = c.optional(.mountains, as: Lossy<Mountain>.self)?.elements ?? []
        settings = c.optional(.settings)
    }
}

/// Full backup ZIP, GPX ZIP, CSV exports, and auto-sniffing importer (`.gpx`, `.skiz`, `.zip`).
public enum DataManager {

    // MARK: - Full Backup ZIP

    public static func makeBackupZip(repository: SkiLogRepository) throws -> Data {
        let finished = repository.sessions.filter(\.isFinished)
        let idSet = Set(finished.map(\.id))
        let laps = repository.laps.filter { idSet.contains($0.sessionId) }
        let mountains = repository.userMountains
        let settings = repository.settings
        let own = IosBackupData(
            sessions: finished,
            laps: laps,
            photos: repository.photos.filter { idSet.contains($0.sessionId) },
            mountains: mountains,
            settings: settings
        )
        let tracks = finished.compactMap { s in repository.loadTrackBlob(for: s.id).map { (id: s.id, data: $0) } }
        let counts = Dictionary(tracks.map { ($0.id, TrackCodec.pointCount($0.data)) }, uniquingKeysWith: { first, _ in first })
        let forAndroid = AndroidBackup(sessions: finished, laps: laps, mountains: mountains, settings: settings) { counts[$0] ?? 0 }

        var entries = [
            ZipEntry(name: "manifest.json", data: try JSONEncoder().encode(BackupManifest(sessions: finished.count))),
            ZipEntry(name: "ios_data.json", data: try SkiLogJson.encoder().encode(own)),
            ZipEntry(name: "data.json", data: try JSONEncoder().encode(forAndroid))
        ]
        for track in tracks { entries.append(ZipEntry(name: "tracks/\(track.id).skt", data: track.data)) }
        return try ZipArchive.write(entries: entries)
    }

    public static func makeAllGpxZip(repository: SkiLogRepository) throws -> Data {
        var entries: [ZipEntry] = []
        for s in repository.sessions where s.isFinished {
            guard let track = repository.loadTrack(for: s.id), !track.isEmpty else { continue }
            let safeName = (s.mountainName.isEmpty ? "ski-day" : s.mountainName)
                .replacingOccurrences(of: "[^A-Za-z0-9._ -]", with: "", options: .regularExpression)
                .replacingOccurrences(of: " ", with: "-")
            let fname = "\(s.localDateKey)-\(safeName)-\(s.id.prefix(6)).gpx"
            entries.append(ZipEntry(name: fname, data: Gpx.write(track: track, name: s.displayTitle)))
        }
        return try ZipArchive.write(entries: entries)
    }

    // MARK: - CSV Exports

    public static func daysCsv(repository: SkiLogRepository, units: UnitSystem) -> Data {
        let distU = Units.distanceLabel(system: units)
        let altU = Units.heightLabel(system: units)
        let spdU = Units.speedLabel(system: units)
        var lines: [String] = [
            "Date,Title,Mountain,Sport,Runs,Lifts,Vertical (\(altU)),Distance (\(distU)),Top Speed (\(spdU)),Avg Speed (\(spdU)),Max Altitude (\(altU)),Duration (min),Rating,Conditions,Notes"
        ]
        for s in repository.sessions where s.isFinished {
            let st = s.stats
            lines.append([
                csvCell(s.localDateKey),
                csvCell(s.displayTitle),
                csvCell(s.mountainName),
                csvCell(s.sport),
                "\(st.runCount)",
                "\(st.liftCount)",
                String(format: "%.0f", Units.heightValue(m: st.verticalM, system: units)),
                String(format: "%.2f", Units.distanceValue(m: st.distanceM, system: units)),
                String(format: "%.1f", Units.speedValue(mps: st.topSpeed, system: units)),
                String(format: "%.1f", Units.speedValue(mps: st.avgSpeed, system: units)),
                String(format: "%.0f", Units.heightValue(m: st.maxAlt, system: units)),
                String(format: "%.1f", Double(st.elapsedMs) / 60_000.0),
                "\(s.rating)",
                csvCell(s.conditions),
                csvCell(s.notes)
            ].joined(separator: ","))
        }
        return Data(lines.joined(separator: "\n").utf8)
    }

    public static func runsCsv(repository: SkiLogRepository, units: UnitSystem) -> Data {
        let distU = Units.distanceLabel(system: units)
        let altU = Units.heightLabel(system: units)
        let spdU = Units.speedLabel(system: units)
        let iso = ISO8601DateFormatter()
        var lines: [String] = [
            "Date,Mountain,Type,Start,End,Duration (s),Vertical (\(altU)),Distance (\(distU)),Top Speed (\(spdU)),Avg Speed (\(spdU)),Avg Slope (deg),Max Slope (deg)"
        ]
        for s in repository.sessions where s.isFinished {
            for seg in s.segments where seg.type != .rest {
                lines.append([
                    csvCell(s.localDateKey),
                    csvCell(s.mountainName),
                    csvCell(seg.type.label),
                    csvCell(iso.string(from: seg.startTime)),
                    csvCell(iso.string(from: seg.endTime)),
                    String(format: "%.1f", Double(seg.durationMs) / 1000.0),
                    String(format: "%.0f", Units.heightValue(m: seg.verticalM, system: units)),
                    String(format: "%.2f", Units.distanceValue(m: seg.distanceM, system: units)),
                    String(format: "%.1f", Units.speedValue(mps: seg.maxSpeed, system: units)),
                    String(format: "%.1f", Units.speedValue(mps: seg.avgSpeed, system: units)),
                    String(format: "%.1f", seg.avgSlopeDeg),
                    String(format: "%.1f", seg.maxSlopeDeg)
                ].joined(separator: ","))
            }
        }
        return Data(lines.joined(separator: "\n").utf8)
    }

    public static func lapsCsv(repository: SkiLogRepository, units: UnitSystem) -> Data {
        let altU = Units.heightLabel(system: units)
        let spdU = Units.speedLabel(system: units)
        var lines: [String] = [
            "Lap ID,Course,Duration (s),Vertical (\(altU)),Distance (\(altU)),Top Speed (\(spdU)),Avg Speed (\(spdU)),Avg Slope (deg),Max Slope (deg),Peak G,GPS Hz,Min Sats,Split 25% (s),Split 50% (s),Split 75% (s)"
        ]
        for lap in repository.laps {
            let s25 = lap.splitsMs.count > 0 ? String(format: "%.2f", Double(lap.splitsMs[0]) / 1000.0) : ""
            let s50 = lap.splitsMs.count > 1 ? String(format: "%.2f", Double(lap.splitsMs[1]) / 1000.0) : ""
            let s75 = lap.splitsMs.count > 2 ? String(format: "%.2f", Double(lap.splitsMs[2]) / 1000.0) : ""
            lines.append([
                "\(lap.id)",
                csvCell(lap.name.isEmpty ? "Fast lap" : lap.name),
                String(format: "%.2f", Double(lap.durationMs) / 1000.0),
                String(format: "%.0f", Units.heightValue(m: lap.verticalM, system: units)),
                String(format: "%.0f", Units.heightValue(m: lap.distanceM, system: units)),
                String(format: "%.1f", Units.speedValue(mps: lap.topSpeed, system: units)),
                String(format: "%.1f", Units.speedValue(mps: lap.avgSpeed, system: units)),
                String(format: "%.1f", lap.avgSlopeDeg),
                String(format: "%.1f", lap.maxSlopeDeg),
                lap.maxG.map { String(format: "%.2f", $0) } ?? "",
                String(format: "%.1f", lap.fixHz),
                lap.minSats >= 0 ? "\(lap.minSats)" : "",
                s25, s50, s75
            ].joined(separator: ","))
        }
        return Data(lines.joined(separator: "\n").utf8)
    }

    private static func csvCell(_ s: String) -> String {
        // A spreadsheet runs a cell that begins with one of these as a formula. With the quote it stays text.
        let text = "=+-@".contains(s.first ?? " ") ? "'" + s : s
        guard text.contains(where: { $0 == "," || $0 == "\"" || $0.isNewline }) else { return text }
        return "\"" + text.replacingOccurrences(of: "\"", with: "\"\"") + "\""
    }

    // MARK: - Import (.gpx, .skiz, a backup, or a zip of those)

    /// A shorter recording than this isn't a ski day.
    private static let minImportPoints = 30
    private static let minImportMs: Int64 = 2 * 60_000

    public static func importData(
        _ data: Data,
        fileName: String = "",
        mode: ImportMode = .merge,
        repository: SkiLogRepository
    ) throws -> ImportReport {
        let cfg = SegmenterConfig.forSensitivity(repository.settings.sensitivity)
        guard ZipArchive.isZip(data) else {
            return try importGpx(data: data, fileName: fileName, cfg: cfg, repository: repository)
        }
        let entries = try ZipArchive.read(data: data)
        let names = entries.map(\.name)
        if names.contains("manifest.json") {
            return try importBackupZip(entries: entries, mode: mode, repository: repository)
        }
        if Skiz.looksLikeSkiz(entryNames: names) {
            return try importSkiz(data: data, fileName: fileName, cfg: cfg, repository: repository)
        }
        return importArchive(entries, cfg: cfg, repository: repository)
    }

    private static func importArchive(_ entries: [ZipEntry], cfg: SegmenterConfig, repository: SkiLogRepository) -> ImportReport {
        var added = 0
        var skipped = 0
        var warnings: [String] = []
        var lastId: String?
        var usable = 0
        for entry in entries {
            // A Mac adds a hidden "._" file next to each real one.
            let name = (entry.name as NSString).lastPathComponent
            let ending = (name as NSString).pathExtension.lowercased()
            guard !name.hasPrefix("."), ending == "gpx" || ending == "skiz" else { continue }
            usable += 1
            do {
                let read = ending == "gpx" ? importGpx : importSkiz
                let r = try read(entry.data, name, cfg, repository)
                added += r.added
                skipped += r.skipped
                warnings += r.warnings
                lastId = r.lastId ?? lastId
            } catch {
                warnings.append("\(name): \(error.localizedDescription)")
            }
        }
        if usable == 0 { warnings.append("There are no GPX or Ski Tracks files in that zip.") }
        return ImportReport(added: added, skipped: skipped, warnings: warnings, lastId: lastId)
    }

    private static func importBackupZip(entries: [ZipEntry], mode: ImportMode, repository: SkiLogRepository) throws -> ImportReport {
        let byName = Dictionary(entries.map { ($0.name, $0.data) }, uniquingKeysWith: { first, _ in first })
        guard let manifestData = byName["manifest.json"],
              let manifest = try? JSONDecoder().decode(BackupManifest.self, from: manifestData),
              manifest.app == "skilog" else {
            throw ImportError.invalidFile("That zip isn't a SkiLog backup.")
        }
        guard manifest.formatVersion <= BackupManifest.newestFormat else {
            throw ImportError.invalidFile("That backup was made by a newer version of SkiLog. Update the app first.")
        }

        // Everything is read and checked before anything here is touched.
        var content: BackupContent
        if let own = byName["ios_data.json"].flatMap({ try? SkiLogJson.decoder().decode(IosBackupData.self, from: $0) }) {
            content = BackupContent(sessions: own.sessions, laps: own.laps, photos: own.photos, mountains: own.mountains, settings: own.settings)
        } else if let android = byName["data.json"].flatMap({ try? JSONDecoder().decode(AndroidBackup.self, from: $0) }) {
            content = android.content(catalog: repository.catalog)
        } else {
            throw ImportError.invalidFile("The data in that backup can't be read.")
        }
        guard !content.sessions.isEmpty || manifest.sessions == 0 else {
            throw ImportError.invalidFile("None of the days in that backup can be read.")
        }

        var warnings: [String] = []
        let unreadable = manifest.sessions - content.sessions.count
        if unreadable > 0 { warnings.append("\(unreadable) of the days in the backup can't be read.") }
        for session in content.sessions {
            if let track = byName["tracks/\(session.id).skt"], (try? TrackCodec.decode(track)) != nil {
                content.tracks[session.id] = track
            } else if session.source == .recorded || byName["tracks/\(session.id).skt"] != nil {
                warnings.append("\(session.displayTitle) (\(session.localDateKey)) has no GPS points in the backup.")
            }
        }
        let withPicture = content.photos.filter { repository.hasPicture($0) }
        if withPicture.count < content.photos.count {
            let missing = content.photos.count - withPicture.count
            warnings.append("\(missing == 1 ? "1 photo is" : "\(missing) photos are") not on this phone. A backup doesn't contain the pictures.")
            content.photos = withPicture
        }

        let result = repository.restore(content, replacing: mode == .replace)
        return ImportReport(added: result.added, skipped: result.skipped, warnings: warnings, lastId: content.sessions.last?.id)
    }

    public static func importGpx(data: Data, fileName: String, cfg: SegmenterConfig, repository: SkiLogRepository) throws -> ImportReport {
        var added = 0
        var skipped = 0
        var warnings: [String] = []
        var lastId: String?
        let label = fileName.isEmpty ? "That file" : fileName
        for gt in try Gpx.read(data: data) {
            for dayTrack in Gpx.splitOnGaps(track: gt.track) {
                let named = gt.name.lowercased() == "untitled" ? "" : gt.name
                switch importTrack(
                    dayTrack, title: named, titleWithoutMountain: (fileName as NSString).deletingPathExtension, notes: "",
                    sport: repository.settings.sport.rawValue, rating: 0, conditions: "",
                    timeZoneId: TimeZone.current.identifier, cfg: cfg, repository: repository
                ) {
                case .added(let id): added += 1; lastId = id
                case .alreadyHere: skipped += 1
                case .tooShort: warnings.append("\(label): a part too short to be a ski day was left out.")
                }
            }
        }
        return ImportReport(added: added, skipped: skipped, warnings: warnings, lastId: lastId)
    }

    public static func importSkiz(data: Data, fileName: String, cfg: SegmenterConfig, repository: SkiLogRepository) throws -> ImportReport {
        let day = try Skiz.read(data: data)
        let label = fileName.isEmpty ? (day.name.isEmpty ? "That file" : day.name) : fileName
        guard day.isSnowSport else {
            return ImportReport(added: 0, skipped: 0, warnings: ["\(label): \(day.activity) isn't skiing or snowboarding, so it was left out."])
        }
        switch importTrack(
            day.track,
            title: day.description.isEmpty ? day.name : day.description,
            titleWithoutMountain: "",
            notes: day.name.isEmpty ? "" : "Imported from Ski Tracks: \(day.name)",
            sport: day.isSnowboard ? Sport.snowboard.rawValue : Sport.ski.rawValue,
            rating: day.rating,
            conditions: day.conditions,
            timeZoneId: day.timeZoneId ?? TimeZone.current.identifier,
            cfg: cfg,
            repository: repository
        ) {
        case .added(let id): return ImportReport(added: 1, skipped: 0, lastId: id)
        case .alreadyHere: return ImportReport(added: 0, skipped: 1)
        case .tooShort: return ImportReport(added: 0, skipped: 0, warnings: ["\(label) is too short to be a ski day and was left out."])
        }
    }

    private enum TrackResult {
        case added(id: String)
        case alreadyHere
        case tooShort
    }

    private static func importTrack(
        _ track: Track,
        title: String,
        titleWithoutMountain: String,
        notes: String,
        sport: String,
        rating: Int,
        conditions: String,
        timeZoneId: String,
        cfg: SegmenterConfig,
        repository: SkiLogRepository
    ) -> TrackResult {
        guard track.count >= minImportPoints, track.endTime - track.startTime >= minImportMs else { return .tooShort }
        // Two apps that record the same day start within a minute or so of each other.
        if repository.sessions.contains(where: { abs($0.startTimeMs - track.startTime) < 90_000 }) { return .alreadyHere }

        let analysis = Segmenter.analyze(track: track, cfg: cfg)
        let mountain = repository.catalog.detect(track: track)
        let session = SkiSession(
            startTime: Date(timeIntervalSince1970: Double(track.startTime) / 1000.0),
            endTime: Date(timeIntervalSince1970: Double(track.endTime) / 1000.0),
            timeZoneId: timeZoneId,
            sport: sport,
            title: mountain == nil && title.isEmpty ? titleWithoutMountain : (title == mountain?.name ? "" : title),
            mountain: mountain,
            notes: notes,
            rating: rating,
            conditions: conditions,
            source: .imported,
            stats: analysis.stats,
            segments: analysis.segments
        )
        repository.saveSession(session, track: track)
        return .added(id: session.id)
    }
}
