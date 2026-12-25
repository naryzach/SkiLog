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
    var app: String = "skilog"
    var formatVersion: Int = 1
    var createdAt: Int64
    var appVersion: String = "1.1.6"
    var sessions: Int
}

private struct IosBackupData: Codable {
    var sessions: [SkiSession]
    var laps: [SkiLap]
    var photos: [SkiPhoto]
    var mountains: [Mountain]
    var settings: AppSettings?
}

/// Full backup ZIP, GPX ZIP, CSV exports, and auto-sniffing importer (`.gpx`, `.skiz`, `.zip`).
public enum DataManager {

    // MARK: - Full Backup ZIP

    public static func makeBackupZip(repository: SkiLogRepository) throws -> Data {
        let finished = repository.sessions.filter(\.isFinished)
        let idSet = Set(finished.map(\.id))
        let manifest = BackupManifest(
            createdAt: Int64(Date().timeIntervalSince1970 * 1000),
            sessions: finished.count
        )
        let dataObj = IosBackupData(
            sessions: finished,
            laps: repository.laps.filter { idSet.contains($0.sessionId) },
            photos: repository.photos.filter { idSet.contains($0.sessionId) },
            mountains: repository.userMountains,
            settings: repository.settings
        )

        let encoder = JSONEncoder()
        encoder.dateEncodingStrategy = .iso8601
        let manifestData = try encoder.encode(manifest)
        let jsonData = try encoder.encode(dataObj)

        var entries: [ZipEntry] = [
            ZipEntry(name: "manifest.json", data: manifestData),
            ZipEntry(name: "ios_data.json", data: jsonData)
        ]

        for s in finished {
            if let blob = repository.loadTrackBlob(for: s.id) {
                entries.append(ZipEntry(name: "tracks/\(s.id).skt", data: blob))
            }
        }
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
        if s.contains(",") || s.contains("\"") || s.contains("\n") {
            return "\"" + s.replacingOccurrences(of: "\"", with: "\"\"") + "\""
        }
        return s
    }

    // MARK: - Auto-sniffing Import (.gpx, .skiz, .zip backup or archive)

    public static func importData(
        _ data: Data,
        fileName: String = "",
        mode: ImportMode = .merge,
        repository: SkiLogRepository
    ) throws -> ImportReport {
        let cfg = SegmenterConfig.forSensitivity(repository.settings.sensitivity)
        if ZipArchive.isZip(data) {
            let entries = try ZipArchive.read(data: data)
            let names = entries.map(\.name)
            if names.contains("manifest.json") {
                return try importBackupZip(entries: entries, mode: mode, repository: repository)
            } else if Skiz.looksLikeSkiz(entryNames: names) {
                return try importSkiz(data: data, fileName: fileName, cfg: cfg, repository: repository)
            } else {
                // Archive of .gpx / .skiz files
                var added = 0
                var skipped = 0
                var warnings: [String] = []
                var lastId: String? = nil
                for e in entries {
                    let lower = e.name.lowercased()
                    if lower.hasSuffix(".gpx") {
                        do {
                            let r = try importGpx(data: e.data, fileName: e.name, cfg: cfg, repository: repository)
                            added += r.added; skipped += r.skipped; warnings.append(contentsOf: r.warnings)
                            if let lid = r.lastId { lastId = lid }
                        } catch {
                            warnings.append("\(e.name): \(error.localizedDescription)")
                        }
                    } else if lower.hasSuffix(".skiz") {
                        do {
                            let r = try importSkiz(data: e.data, fileName: e.name, cfg: cfg, repository: repository)
                            added += r.added; skipped += r.skipped; warnings.append(contentsOf: r.warnings)
                            if let lid = r.lastId { lastId = lid }
                        } catch {
                            warnings.append("\(e.name): \(error.localizedDescription)")
                        }
                    }
                }
                return ImportReport(added: added, skipped: skipped, warnings: warnings, lastId: lastId)
            }
        } else {
            return try importGpx(data: data, fileName: fileName, cfg: cfg, repository: repository)
        }
    }

    private static func importBackupZip(entries: [ZipEntry], mode: ImportMode, repository: SkiLogRepository) throws -> ImportReport {
        let byName = Dictionary(uniqueKeysWithValues: entries.map { ($0.name, $0.data) })
        guard let manifestData = byName["manifest.json"] else {
            throw ImportError.invalidFile("That zip isn't a SkiLog backup.")
        }
        let decoder = JSONDecoder()
        decoder.dateDecodingStrategy = .iso8601
        guard let manifest = try? decoder.decode(BackupManifest.self, from: manifestData),
              manifest.app == "skilog" else {
            throw ImportError.invalidFile("That zip isn't a SkiLog backup.")
        }

        if mode == .replace {
            repository.eraseAll()
        }

        var added = 0
        var skipped = 0
        var warnings: [String] = []
        var lastId: String? = nil

        if let iosData = byName["ios_data.json"],
           let parsed = try? decoder.decode(IosBackupData.self, from: iosData) {
            let existing = Set(repository.sessions.map(\.id))
            for m in parsed.mountains { repository.upsertUserMountain(m) }
            for s in parsed.sessions {
                if existing.contains(s.id) { skipped += 1; continue }
                let trackBlob = byName["tracks/\(s.id).skt"]
                repository.saveSession(s)
                if let blob = trackBlob, TrackCodec.isTrack(blob) {
                    repository.saveTrackBlob(blob, for: s.id)
                }
                added += 1
                lastId = s.id
            }
            for lap in parsed.laps { repository.addLap(lap) }
            for photo in parsed.photos { repository.addPhoto(photo) }
            if mode == .replace, let restoredSettings = parsed.settings {
                repository.updateSettings { $0 = restoredSettings }
            }
            return ImportReport(added: added, skipped: skipped, warnings: warnings, lastId: lastId)
        }

        // Fallback: Android backup zip with tracks/*.skt — import each track cleanly via Segmenter
        let cfg = SegmenterConfig.forSensitivity(repository.settings.sensitivity)
        let trackEntries = entries.filter { $0.name.hasPrefix("tracks/") && $0.name.hasSuffix(".skt") }
        guard !trackEntries.isEmpty else {
            throw ImportError.invalidFile("The backup has no tracks in it.")
        }
        for te in trackEntries {
            if let track = try? TrackCodec.decode(te.data), track.count >= 2 {
                let res = importTrack(track, title: "", notes: "Imported from SkiLog backup", sport: repository.settings.sport.rawValue, rating: 0, conditions: "", timeZoneId: TimeZone.current.identifier, cfg: cfg, repository: repository)
                if res.added { added += 1; lastId = res.id } else { skipped += 1 }
            } else {
                warnings.append("Skipped unreadable track \(te.name).")
            }
        }
        return ImportReport(added: added, skipped: skipped, warnings: warnings, lastId: lastId)
    }

    public static func importGpx(data: Data, fileName: String, cfg: SegmenterConfig, repository: SkiLogRepository) throws -> ImportReport {
        let gpxTracks = try Gpx.read(data: data)
        var added = 0
        var skipped = 0
        var lastId: String? = nil
        let baseTitle = (fileName as NSString).deletingPathExtension
        for gt in gpxTracks {
            for dayTrack in Gpx.splitOnGaps(track: gt.track) where dayTrack.count >= 2 {
                let title = gt.name.isEmpty ? baseTitle : gt.name
                let res = importTrack(dayTrack, title: title, notes: "", sport: repository.settings.sport.rawValue, rating: 0, conditions: "", timeZoneId: TimeZone.current.identifier, cfg: cfg, repository: repository)
                if res.added { added += 1; lastId = res.id } else { skipped += 1 }
            }
        }
        return ImportReport(added: added, skipped: skipped, lastId: lastId)
    }

    public static func importSkiz(data: Data, fileName: String, cfg: SegmenterConfig, repository: SkiLogRepository) throws -> ImportReport {
        let day = try Skiz.read(data: data)
        let notes = day.name.isEmpty ? "" : "Imported from Ski Tracks: \(day.name)"
        let sport = day.isSnowboard ? Sport.snowboard.rawValue : Sport.ski.rawValue
        let res = importTrack(
            day.track,
            title: day.description.isEmpty ? day.name : day.description,
            notes: notes,
            sport: sport,
            rating: day.rating,
            conditions: day.conditions,
            timeZoneId: day.timeZoneId ?? TimeZone.current.identifier,
            cfg: cfg,
            repository: repository
        )
        return ImportReport(added: res.added ? 1 : 0, skipped: res.added ? 0 : 1, lastId: res.id)
    }

    private static func importTrack(
        _ track: Track,
        title: String,
        notes: String,
        sport: String,
        rating: Int,
        conditions: String,
        timeZoneId: String,
        cfg: SegmenterConfig,
        repository: SkiLogRepository
    ) -> (added: Bool, id: String?) {
        // Deduplicate: skip if a session already exists within 2 minutes of the same start & end time
        let dup = repository.sessions.contains { existing in
            abs(existing.startTimeMs - track.startTime) < 120_000 &&
            abs((existing.endTimeMs ?? existing.startTimeMs) - track.endTime) < 120_000
        }
        if dup { return (false, nil) }

        let analysis = Segmenter.analyze(track: track, cfg: cfg)
        let mountain = repository.catalog.detect(track: track)
        let session = SkiSession(
            startTime: Date(timeIntervalSince1970: Double(track.startTime) / 1000.0),
            endTime: Date(timeIntervalSince1970: Double(track.endTime) / 1000.0),
            timeZoneId: timeZoneId,
            sport: sport,
            title: title == mountain?.name ? "" : title,
            mountain: mountain,
            notes: notes,
            rating: rating,
            conditions: conditions,
            source: .imported,
            stats: analysis.stats,
            segments: analysis.segments
        )
        repository.saveSession(session, track: track)
        return (true, session.id)
    }
}
