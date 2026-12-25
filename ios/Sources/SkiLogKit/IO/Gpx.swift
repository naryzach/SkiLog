import Foundation

public enum GpxError: Error, LocalizedError {
    case invalidXml(String)
    case noTimestamps
    case noTrackPoints

    public var errorDescription: String? {
        switch self {
        case .invalidXml(let msg): return "That doesn't look like a GPX file (\(msg))."
        case .noTimestamps: return "This GPX file has no timestamps, so speeds and runs can't be worked out."
        case .noTrackPoints: return "No track points were found in that file."
        }
    }
}

public struct GpxTrack: Equatable, Sendable {
    public let name: String
    public let track: Track

    public init(name: String, track: Track) {
        self.name = name
        self.track = track
    }
}

public enum Gpx {
    public static func read(data: Data) throws -> [GpxTrack] {
        let delegate = GpxParserDelegate()
        let parser = XMLParser(data: data)
        parser.shouldResolveExternalEntities = false
        parser.delegate = delegate
        guard parser.parse() else {
            let reason = parser.parserError?.localizedDescription.prefix(80) ?? "unreadable"
            throw GpxError.invalidXml(String(reason))
        }
        let result = delegate.tracks.filter { $0.track.count > 1 }
        if result.isEmpty {
            if delegate.pointsWithoutTime > 0 { throw GpxError.noTimestamps }
            throw GpxError.noTrackPoints
        }
        return result
    }

    public static func splitOnGaps(track: Track, gapMs: Int64 = 4 * 3_600_000) -> [Track] {
        guard track.count >= 2 else { return [track] }
        var out: [Track] = []
        var from = 0
        for i in 1..<track.count {
            if track.t[i] - track.t[i - 1] > gapMs {
                out.append(track.slice(from: from, to: i - 1))
                from = i
            }
        }
        out.append(track.slice(from: from, to: track.count - 1))
        return out
    }

    public static func write(track: Track, name: String, creator: String = "SkiLog") -> Data {
        let iso = ISO8601DateFormatter()
        iso.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        var s = "<?xml version=\"1.0\" encoding=\"UTF-8\"?>\n"
        s += "<gpx version=\"1.1\" creator=\"\(escape(creator))\" xmlns=\"http://www.topografix.com/GPX/1/1\">\n"
        s += "  <metadata><name>\(escape(name))</name>"
        if !track.isEmpty {
            s += "<time>\(iso.string(from: Date(timeIntervalSince1970: Double(track.startTime) / 1000.0)))</time>"
        }
        s += "</metadata>\n  <trk>\n    <name>\(escape(name))</name>\n    <type>skiing</type>\n    <trkseg>\n"
        for i in 0..<track.count {
            s += String(format: "      <trkpt lat=\"%.7f\" lon=\"%.7f\">", track.lat[i], track.lon[i])
            if !track.alt[i].isNaN {
                s += String(format: "<ele>%.2f</ele>", track.alt[i])
            }
            let dt = Date(timeIntervalSince1970: Double(track.t[i]) / 1000.0)
            s += "<time>\(iso.string(from: dt))</time>"
            let sat = Int(track.sats?[i] ?? -1)
            if sat > 0 { s += "<sat>\(sat)</sat>" }
            let course = track.bearing?[i] ?? .nan
            let g = track.gForce?[i] ?? .nan
            if !track.speed[i].isNaN || !course.isNaN || !g.isNaN {
                s += "<extensions>"
                if !track.speed[i].isNaN { s += String(format: "<speed>%.2f</speed>", track.speed[i]) }
                if !course.isNaN { s += String(format: "<course>%.1f</course>", course) }
                if !g.isNaN { s += String(format: "<gforce>%.2f</gforce>", g) }
                s += "</extensions>"
            }
            s += "</trkpt>\n"
        }
        s += "    </trkseg>\n  </trk>\n</gpx>\n"
        return Data(s.utf8)
    }

    private static func escape(_ str: String) -> String {
        str.replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\"", with: "&quot;")
    }

    // Made once: a day has tens of thousands of points, and making a formatter takes longer than using it.
    private static let isoFraction: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        return f
    }()
    private static let isoWhole: ISO8601DateFormatter = {
        let f = ISO8601DateFormatter()
        f.formatOptions = [.withInternetDateTime]
        return f
    }()
    private static let withoutZone: [DateFormatter] = ["yyyy-MM-dd'T'HH:mm:ss.SSS", "yyyy-MM-dd'T'HH:mm:ss"].map {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(secondsFromGMT: 0)
        f.dateFormat = $0
        return f
    }

    static func parseTime(_ text: String) -> Int64? {
        let s = text.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !s.isEmpty else { return nil }
        if let d = isoFraction.date(from: s) {
            return Int64((d.timeIntervalSince1970 * 1000.0).rounded())
        }
        if let d = isoWhole.date(from: s) {
            return Int64((d.timeIntervalSince1970 * 1000.0).rounded())
        }
        for formatter in withoutZone {
            if let d = formatter.date(from: s) {
                return Int64((d.timeIntervalSince1970 * 1000.0).rounded())
            }
        }
        return nil
    }
}

private final class GpxParserDelegate: NSObject, XMLParserDelegate {
    var tracks: [GpxTrack] = []
    var pointsWithoutTime = 0

    private var builder: TrackBuilder?
    private var trackName = ""
    private var inTrk = false
    private var inPoint = false
    private var lat = Double.nan
    private var lon = Double.nan
    private var ele = Double.nan
    private var time: Int64?
    private var speed = Double.nan
    private var course = Float.nan
    private var gForce = Float.nan
    private var sats: Int = -1
    private var text = ""
    private var capture = false
    private var depthInTrkName = false

    func parser(_ parser: XMLParser, didStartElement elementName: String, namespaceURI: String?, qualifiedName qName: String?, attributes attributeDict: [String: String] = [:]) {
        let name = elementName.split(separator: ":").last.map(String.init) ?? elementName
        text = ""
        switch name {
        case "trk":
            inTrk = true
            builder = TrackBuilder()
            trackName = ""
        case "trkpt":
            inPoint = true
            lat = attributeDict["lat"].flatMap(Double.init) ?? .nan
            lon = attributeDict["lon"].flatMap(Double.init) ?? .nan
            ele = .nan; time = nil; speed = .nan; course = .nan; gForce = .nan; sats = -1
        case "name":
            capture = inTrk && !inPoint
            depthInTrkName = capture
        case "ele", "time", "speed", "course", "gforce", "sat":
            capture = true
        default:
            capture = false
        }
    }

    /// Anything that can't be a real reading counts as "not known".
    private func number(_ text: String, in range: ClosedRange<Double>) -> Double {
        guard let value = Double(text), range.contains(value) else { return .nan }
        return value
    }

    func parser(_ parser: XMLParser, foundCharacters string: String) {
        if capture { text += string }
    }

    func parser(_ parser: XMLParser, didEndElement elementName: String, namespaceURI: String?, qualifiedName qName: String?) {
        let name = elementName.split(separator: ":").last.map(String.init) ?? elementName
        let trimmed = text.trimmingCharacters(in: .whitespacesAndNewlines)
        switch name {
        case "name":
            if depthInTrkName && trackName.isEmpty {
                trackName = trimmed
                depthInTrkName = false
            }
        case "ele":
            if inPoint { ele = number(trimmed, in: -1_000...10_000) }
        case "time":
            if inPoint { time = Gpx.parseTime(trimmed) }
        case "speed":
            if inPoint { speed = number(trimmed, in: 0...150) }
        case "course":
            if inPoint { course = Float(number(trimmed, in: 0...360)) }
        case "gforce":
            if inPoint { gForce = Float(number(trimmed, in: 0...100)) }
        case "sat":
            if inPoint { sats = Int(trimmed) ?? -1 }
        case "trkpt":
            inPoint = false
            if let t = time {
                if !lat.isNaN && !lon.isNaN && lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0 {
                    builder?.add(time: t, lat: lat, lon: lon, altitude: ele, speed: speed, bearingDeg: course, g: gForce, satellites: sats)
                }
            } else {
                pointsWithoutTime += 1
            }
        case "trk":
            inTrk = false
            if let b = builder {
                tracks.append(GpxTrack(name: trackName, track: b.build()))
            }
            builder = nil
        default:
            break
        }
        capture = false
    }
}
