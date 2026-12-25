import Foundation

public enum SkizError: Error, LocalizedError {
    case invalidArchive
    case noPoints

    public var errorDescription: String? {
        switch self {
        case .invalidArchive: return "That doesn't look like a Ski Tracks file."
        case .noPoints: return "That Ski Tracks file has no usable GPS points in it."
        }
    }
}

public struct SkizDay: Sendable {
    public let track: Track
    public let name: String
    public let description: String
    public let activity: String
    public let timeZoneId: String?
    public let rating: Int
    public let conditions: String
    public let device: String

    public var isSnowboard: Bool {
        let lower = activity.lowercased()
        return lower.contains("snowboard") || lower == "board"
    }

    public var isSnowSport: Bool {
        if activity.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return true }
        let lower = activity.lowercased()
        return ["ski", "snow", "board", "tele", "alpine"].contains { lower.contains($0) }
    }
}

/// Reads Ski Tracks `.skiz` exports (`Track.xml` + `Nodes.csv`).
public enum Skiz {
    public static func looksLikeSkiz(entryNames: [String]) -> Bool {
        let names = Set(entryNames.map { ($0 as NSString).lastPathComponent.lowercased() })
        return names.contains("track.xml") && names.contains("nodes.csv")
    }

    public static func read(data: Data) throws -> SkizDay {
        let entries: [ZipEntry]
        do {
            entries = try ZipArchive.read(data: data)
        } catch {
            throw SkizError.invalidArchive
        }
        var xmlData: Data?
        var csvData: Data?
        for e in entries {
            let base = (e.name as NSString).lastPathComponent.lowercased()
            if base == "track.xml" { xmlData = e.data }
            else if base == "nodes.csv" { csvData = e.data }
        }
        guard let csvData else { throw SkizError.noPoints }
        let meta = xmlData.map(parseTrackXmlAttributes) ?? [:]

        struct Row { let t: Double; let lat: Double; let lon: Double; let alt: Double; let spd: Double; let acc: Float }
        var rows: [Row] = []
        let text = String(decoding: csvData, as: UTF8.self)
        text.enumerateLines { line, _ in
            let trimmed = line.trimmingCharacters(in: .whitespacesAndNewlines)
            guard !trimmed.isEmpty else { return }
            let f = trimmed.split(separator: ",", omittingEmptySubsequences: false).map { $0.trimmingCharacters(in: .whitespaces) }
            guard f.count >= 4,
                  let time = Double(f[0]), time > 0, time < 1e11,
                  let lat = Double(f[1]),
                  let lon = Double(f[2]),
                  lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0 && !(lat == 0.0 && lon == 0.0) else { return }
            let alt = Double(f[3]).flatMap { ($0 > -1_000 && $0 < 10_000) ? $0 : nil } ?? .nan
            let rawSpd = f.count > 5 ? Double(f[5]) : nil
            let spd = (rawSpd.flatMap { ($0 >= 0 && $0 < 150) ? $0 : nil }) ?? .nan
            let rawAcc = f.count > 6 ? Double(f[6]) : nil
            let acc = (rawAcc.flatMap { ($0 > 0 && $0 < 1000) ? Float($0) : nil }) ?? .nan
            rows.append(Row(t: time, lat: lat, lon: lon, alt: alt, spd: spd, acc: acc))
        }
        guard rows.count >= 2 else { throw SkizError.noPoints }
        rows.sort { $0.t < $1.t }
        let b = TrackBuilder(capacity: rows.count + 16)
        for r in rows {
            b.add(time: Int64((r.t * 1000.0).rounded()), lat: r.lat, lon: r.lon, altitude: r.alt, speed: r.spd, accuracy: r.acc)
        }

        let rawCond = (meta["conditions"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        let cond = (rawCond.lowercased() == "unknown" || rawCond.lowercased() == "none") ? "" : rawCond
        let rawRating = Double((meta["rating"] ?? "").trimmingCharacters(in: .whitespaces)) ?? 0
        let rating = rawRating.isFinite ? Int(min(5, max(0, rawRating))) : 0

        return SkizDay(
            track: b.build(),
            name: (meta["name"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
            description: (meta["description"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
            activity: (meta["activity"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines),
            timeZoneId: parseOffsetZoneId(meta["tz"]),
            rating: rating,
            conditions: cond,
            device: (meta["device"] ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
        )
    }

    private static func parseOffsetZoneId(_ raw: String?) -> String? {
        guard let s = raw?.trimmingCharacters(in: .whitespacesAndNewlines), !s.isEmpty else { return nil }
        if TimeZone(identifier: s) != nil { return s }
        // Parse "+HH:MM" / "-HH:MM"
        let sign = s.hasPrefix("-") ? -1 : 1
        let clean = s.trimmingCharacters(in: CharacterSet(charactersIn: "+-"))
        let parts = clean.split(separator: ":")
        if parts.count == 2, let h = Int(parts[0]), let m = Int(parts[1]) {
            return TimeZone(secondsFromGMT: sign * (h * 3600 + m * 60))?.identifier
        }
        return nil
    }

    private static func parseTrackXmlAttributes(_ data: Data) -> [String: String] {
        final class Delegate: NSObject, XMLParserDelegate {
            var attrs: [String: String] = [:]
            func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
                if elementName == "track" && attrs.isEmpty {
                    attrs = attributeDict
                }
            }
        }
        let d = Delegate()
        let p = XMLParser(data: data)
        p.shouldResolveExternalEntities = false
        p.delegate = d
        p.parse()
        return d.attrs
    }
}
