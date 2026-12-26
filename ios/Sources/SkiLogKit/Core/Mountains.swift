import Foundation

/// Spatial index over the bundled 1,549 ski resorts plus user-added / OSM-discovered mountains.
public final class MountainCatalog: @unchecked Sendable {
    private static let cellDeg: Double = 0.25

    public let all: [Mountain]
    private let grid: [Int64: [Mountain]]
    private let byKeyMap: [String: Mountain]

    public init(all: [Mountain]) {
        self.all = all
        var g: [Int64: [Mountain]] = [:]
        var map: [String: Mountain] = [:]
        map.reserveCapacity(all.count)
        for m in all {
            let key = Self.cell(lat: m.lat, lon: m.lon)
            g[key, default: []].append(m)
            map[m.key] = m
        }
        self.grid = g
        self.byKeyMap = map
    }

    private static func cellOf(_ deg: Double) -> Int64 {
        Int64(floor(deg / cellDeg))
    }

    private static func cell(lat: Double, lon: Double) -> Int64 {
        cellOf(lat) * 100_000 + cellOf(lon)
    }

    public func byKey(_ key: String) -> Mountain? {
        byKeyMap[key]
    }

    /// Closest mountain whose own radius covers this spot, or nil.
    public func nearest(lat: Double, lon: Double) -> Mountain? {
        var best: Mountain? = nil
        var bestDistance = Double.greatestFiniteMagnitude
        let cy = Self.cellOf(lat)
        let cx = Self.cellOf(lon)
        for dy in Int64(-1)...Int64(1) {
            for dx in Int64(-1)...Int64(1) {
                guard let list = grid[(cy + dy) * 100_000 + (cx + dx)] else { continue }
                for m in list {
                    let d = Geo.distance(lat1: lat, lon1: lon, lat2: m.lat, lon2: m.lon)
                    if d <= m.radiusM && d < bestDistance {
                        best = m
                        bestDistance = d
                    }
                }
            }
        }
        return best
    }

    /// The mountain most of the track was spent near.
    public func detect(track: Track) -> Mountain? {
        guard !track.isEmpty else { return nil }
        let stride = max(1, track.count / 400)
        var votes: [String: Int] = [:]
        var foundByKey: [String: Mountain] = [:]
        var samples = 0
        var i = 0
        while i < track.count {
            samples += 1
            if let m = nearest(lat: track.lat[i], lon: track.lon[i]) {
                votes[m.key, default: 0] += 1
                foundByKey[m.key] = m
            }
            i += stride
        }
        guard let top = votes.max(by: { $0.value < $1.value }) else { return nil }
        if top.value >= max(3, samples / 20) || samples < 3 {
            return foundByKey[top.key]
        }
        return nil
    }

    /// Name search: prefix matches rank above substring/region matches.
    public func search(query: String, limit: Int = 40) -> [Mountain] {
        // "Kitzbuhel" finds Kitzbühel, too.
        func plain(_ text: String) -> String { text.folding(options: [.caseInsensitive, .diacriticInsensitive], locale: nil) }
        let q = plain(query.trimmingCharacters(in: .whitespacesAndNewlines))
        guard !q.isEmpty else { return [] }
        var starts: [Mountain] = []
        var contains: [Mountain] = []
        for m in all {
            let n = plain(m.name)
            if n.hasPrefix(q) {
                starts.append(m)
            } else if n.contains(q) || plain(m.region).contains(q) || plain(m.country).contains(q) {
                contains.append(m)
            }
        }
        starts.sort { $0.name < $1.name }
        contains.sort { $0.name < $1.name }
        return Array((starts + contains).prefix(limit))
    }

    /// Mountains sorted by distance from a point.
    public func closest(lat: Double, lon: Double, count: Int = 5, maxM: Double = 60_000.0) -> [(Mountain, Double)] {
        all.compactMap { m in
            let d = Geo.distance(lat1: lat, lon1: lon, lat2: m.lat, lon2: m.lon)
            return d <= maxM ? (m, d) : nil
        }
        .sorted { $0.1 < $1.1 }
        .prefix(count)
        .map { $0 }
    }

    /// Parses the bundled `resorts.tsv`: qid, name, lat, lon, country, region.
    public static func parseTsv(_ text: String) -> [Mountain] {
        var result: [Mountain] = []
        result.reserveCapacity(1600)
        text.enumerateLines { line, _ in
            guard !line.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return }
            let f = line.split(separator: "\t", omittingEmptySubsequences: false).map(String.init)
            guard f.count >= 4,
                  let lat = Double(f[2]),
                  let lon = Double(f[3]) else { return }
            result.append(Mountain(
                key: "wd:" + f[0],
                name: f[1],
                region: f.count > 5 ? f[5] : "",
                country: f.count > 4 ? f[4] : "",
                lat: lat,
                lon: lon,
                radiusM: Mountain.defaultRadiusM,
                source: "BUNDLED"
            ))
        }
        return result
    }

    /// Loads the bundled 1,549 ski areas from `resorts.tsv` (works in both SPM tests and the Xcode app bundle).
    public static func loadBundledMountains() -> [Mountain] {
        let candidateURLs: [URL?] = [
            bundledResourceURL(),
            Bundle.main.url(forResource: "resorts", withExtension: "tsv"),
            Bundle(for: MountainCatalog.self).url(forResource: "resorts", withExtension: "tsv"),
        ]
        for url in candidateURLs.compactMap({ $0 }) {
            if let text = try? String(contentsOf: url, encoding: .utf8) {
                let parsed = parseTsv(text)
                if !parsed.isEmpty { return parsed }
            }
        }
        return fallbackMountains
    }

    private static func bundledResourceURL() -> URL? {
        #if SWIFT_PACKAGE
        return Bundle.module.url(forResource: "resorts", withExtension: "tsv")
        #else
        return Bundle.main.url(forResource: "resorts", withExtension: "tsv")
        #endif
    }

    public static let fallbackMountains: [Mountain] = [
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
}

// MARK: - OpenStreetMap Overpass Lookup

public enum OverpassClient {
    public static let defaultEndpoint = "https://overpass-api.de/api/interpreter"

    public static func query(lat: Double, lon: Double, radiusM: Int = 3000) -> String {
        let la = (lat * 1000.0).rounded() / 1000.0
        let lo = (lon * 1000.0).rounded() / 1000.0
        let dLat = Double(radiusM) / Geo.metersPerDegreeLat
        let dLon = Double(radiusM) / max(1_000.0, Geo.metersPerDegreeLon(lat: la))
        let s = String(format: "%.4f", la - dLat)
        let w = String(format: "%.4f", lo - dLon)
        let n = String(format: "%.4f", la + dLat)
        let e = String(format: "%.4f", lo + dLon)
        return "[out:json][timeout:15][bbox:\(s),\(w),\(n),\(e)];nwr[\"landuse\"=\"winter_sports\"][\"name\"];out tags center 12;"
    }

    public static func parse(data: Data, lat: Double, lon: Double) -> Mountain? {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let elements = root["elements"] as? [[String: Any]] else { return nil }
        var best: Mountain? = nil
        var bestD = Double.greatestFiniteMagnitude
        for o in elements {
            guard let tags = o["tags"] as? [String: Any],
                  let name = (tags["name"] as? String)?.trimmingCharacters(in: .whitespacesAndNewlines),
                  !name.isEmpty else { continue }
            let center = o["center"] as? [String: Any]
            let eLat = (center?["lat"] as? Double) ?? (o["lat"] as? Double)
            let eLon = (center?["lon"] as? Double) ?? (o["lon"] as? Double)
            guard let eLat, let eLon else { continue }
            let d = Geo.distance(lat1: lat, lon1: lon, lat2: eLat, lon2: eLon)
            if d < bestD {
                bestD = d
                let idStr = (o["id"].map { "\($0)" }) ?? "?"
                let typeStr = (o["type"] as? String) ?? "x"
                best = Mountain(key: "osm:\(typeStr)/\(idStr)", name: name, lat: eLat, lon: eLon, radiusM: 4_000.0, source: "OSM")
            }
        }
        return best
    }

    public static func lookup(lat: Double, lon: Double, radiusM: Int = 3000, endpoint: String = defaultEndpoint) async -> Mountain? {
        guard let url = URL(string: endpoint) else { return nil }
        var req = URLRequest(url: url, timeoutInterval: 20)
        req.httpMethod = "POST"
        req.setValue("SkiLog/1.1 (personal ski tracker)", forHTTPHeaderField: "User-Agent")
        req.setValue("application/x-www-form-urlencoded", forHTTPHeaderField: "Content-Type")
        let q = query(lat: lat, lon: lon, radiusM: radiusM)
        let encoded = q.addingPercentEncoding(withAllowedCharacters: .urlQueryAllowed) ?? q
        req.httpBody = "data=\(encoded)".data(using: .utf8)
        do {
            let (data, resp) = try await URLSession.shared.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else { return nil }
            return parse(data: data, lat: lat, lon: lon)
        } catch {
            return nil
        }
    }
}
