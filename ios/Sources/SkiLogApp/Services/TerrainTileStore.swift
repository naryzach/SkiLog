import Foundation
import SwiftUI
#if canImport(UIKit)
import UIKit
#endif
#if canImport(SkiLogKit)
import SkiLogKit
#endif

/// Part of a cached map tile to draw (the whole 256×256 tile, or a quadrant of a coarser parent tile while loading).
public struct TilePiece {
    #if canImport(UIKit)
    public let image: UIImage
    #endif
    public let srcRect: CGRect
}

/// Async cached terrain tile provider supporting Clean, Trails (Esri World Topo + OpenSnowMap pistes), Topo, and Satellite.
public final class TerrainTileStore: ObservableObject {
    public static let tilePx: CGFloat = 256
    private static let maxFallbackLevels = 3
    private static let retryAfterSec: TimeInterval = 45.0
    private static let prefetchZooms = 13...15

    @Published public private(set) var tileVersion: Int = 0

    private let tilesBaseDir: URL
    private let session: URLSession
    private let lock = NSLock()
    private var pending: Set<String> = []
    private var failedAt: [String: Date] = [:]

    #if canImport(UIKit)
    private let memoryCache = NSCache<NSString, UIImage>()
    #endif

    public init(baseDirectory: URL = SkiLogRepository.defaultLocation()) {
        self.tilesBaseDir = baseDirectory.appendingPathComponent("tiles", isDirectory: true)
        try? FileManager.default.createDirectory(at: tilesBaseDir, withIntermediateDirectories: true)
        // Map pictures can be loaded again, so they need no room in the phone's backup.
        var folder = tilesBaseDir
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? folder.setResourceValues(values)
        let config = URLSessionConfiguration.default
        config.timeoutIntervalForRequest = 12
        config.timeoutIntervalForResource = 25
        config.httpMaximumConnectionsPerHost = 6
        self.session = URLSession(configuration: config)
        #if canImport(UIKit)
        memoryCache.totalCostLimit = 64 * 1024 * 1024
        #endif
    }

    private func memKey(_ style: TerrainStyle, _ z: Int, _ x: Int, _ y: Int) -> String {
        "\(style.rawValue)-\(z)-\(x)-\(y)"
    }

    private func tileFile(_ style: TerrainStyle, _ z: Int, _ x: Int, _ y: Int) -> URL {
        tilesBaseDir
            .appendingPathComponent(style.rawValue.lowercased(), isDirectory: true)
            .appendingPathComponent("\(z)", isDirectory: true)
            .appendingPathComponent("\(x)", isDirectory: true)
            .appendingPathComponent("\(y).png")
    }

    private func safeKey(_ key: String) -> String {
        let cleaned = key.replacingOccurrences(of: "[^a-zA-Z0-9_-]", with: "_", options: .regularExpression)
        return cleaned.isEmpty ? "unknown" : cleaned
    }

    public func isMountainCached(_ key: String) -> Bool {
        FileManager.default.fileExists(atPath: tilesBaseDir.appendingPathComponent("cached_\(safeKey(key)).flag").path)
    }

    #if canImport(UIKit)
    public func tilePiece(style: TerrainStyle, z: Int, x: Int, y: Int) -> TilePiece? {
        guard style != .none else { return nil }
        let key = memKey(style, z, x, y)
        if let img = memoryCache.object(forKey: key as NSString) {
            return TilePiece(image: img, srcRect: CGRect(x: 0, y: 0, width: Self.tilePx, height: Self.tilePx))
        }
        schedule(style: style, z: z, x: x, y: y, allowNetwork: true)

        for k in 1...Self.maxFallbackLevels {
            let pz = z - k
            if pz < 0 { break }
            let px = x >> k
            let py = y >> k
            if let parent = memoryCache.object(forKey: memKey(style, pz, px, py) as NSString) {
                let sz = Self.tilePx / CGFloat(1 << k)
                let sx = CGFloat(x - (px << k)) * sz
                let sy = CGFloat(y - (py << k)) * sz
                return TilePiece(image: parent, srcRect: CGRect(x: sx, y: sy, width: sz, height: sz))
            }
        }
        if z > 0 {
            schedule(style: style, z: z - 1, x: x >> 1, y: y >> 1, allowNetwork: false)
        }
        return nil
    }

    private func schedule(style: TerrainStyle, z: Int, x: Int, y: Int, allowNetwork: Bool) {
        let key = memKey(style, z, x, y)
        lock.lock()
        if let failed = failedAt[key], Date().timeIntervalSince(failed) < Self.retryAfterSec {
            lock.unlock()
            return
        }
        if pending.contains(key) {
            lock.unlock()
            return
        }
        pending.insert(key)
        lock.unlock()

        Task.detached(priority: .utility) { [weak self] in
            guard let self else { return }
            let img = await self.fetchTile(style: style, z: z, x: x, y: y, allowNetwork: allowNetwork)
            self.lock.lock()
            self.pending.remove(key)
            if let img {
                let cost = (img.cgImage?.width ?? 256) * (img.cgImage?.height ?? 256) * 4
                self.memoryCache.setObject(img, forKey: key as NSString, cost: cost)
                self.failedAt.removeValue(forKey: key)
                self.lock.unlock()
                await MainActor.run { self.tileVersion += 1 }
            } else {
                if self.failedAt.count > 4_000 { self.failedAt.removeAll() }
                self.failedAt[key] = Date()
                self.lock.unlock()
            }
        }
    }

    private func fetchTile(style: TerrainStyle, z: Int, x: Int, y: Int, allowNetwork: Bool) async -> UIImage? {
        if let disk = readDiskTile(style, z, x, y) { return disk }
        guard allowNetwork else { return nil }
        return await downloadTile(style: style, z: z, x: x, y: y)
    }

    private func readDiskTile(_ style: TerrainStyle, _ z: Int, _ x: Int, _ y: Int) -> UIImage? {
        let f = tileFile(style, z, x, y)
        guard let data = try? Data(contentsOf: f), !data.isEmpty else { return nil }
        return UIImage(data: data)
    }

    private func writeDiskTile(_ style: TerrainStyle, _ z: Int, _ x: Int, _ y: Int, image: UIImage) {
        let f = tileFile(style, z, x, y)
        try? FileManager.default.createDirectory(at: f.deletingLastPathComponent(), withIntermediateDirectories: true)
        if let png = image.pngData() {
            try? png.write(to: f, options: .atomic)
        }
    }

    private func rawTile(_ urlString: String) async -> (image: UIImage?, notFound: Bool) {
        guard let url = URL(string: urlString) else { return (nil, false) }
        var req = URLRequest(url: url)
        req.setValue("SkiLog/1.1 (personal ski tracker)", forHTTPHeaderField: "User-Agent")
        do {
            let (data, resp) = try await session.data(for: req)
            guard let http = resp as? HTTPURLResponse else { return (nil, false) }
            if (200...299).contains(http.statusCode) {
                return (UIImage(data: data), false)
            } else if http.statusCode == 404 {
                return (nil, true)
            }
            return (nil, false)
        } catch {
            return (nil, false)
        }
    }

    private func topoBase(z: Int, x: Int, y: Int) async -> UIImage? {
        if let cached = readDiskTile(.topo, z, x, y) { return cached }
        let res = await rawTile("https://server.arcgisonline.com/ArcGIS/rest/services/World_Topo_Map/MapServer/tile/\(z)/\(y)/\(x)")
        if let img = res.image {
            writeDiskTile(.topo, z, x, y, image: img)
        }
        return res.image
    }

    private func downloadTile(style: TerrainStyle, z: Int, x: Int, y: Int) async -> UIImage? {
        switch style {
        case .none:
            return nil
        case .topo:
            return await topoBase(z: z, x: x, y: y)
        case .satellite:
            let res = await rawTile("https://server.arcgisonline.com/ArcGIS/rest/services/World_Imagery/MapServer/tile/\(z)/\(y)/\(x)")
            if let img = res.image { writeDiskTile(.satellite, z, x, y, image: img) }
            return res.image
        case .trails:
            async let topoTask = topoBase(z: z, x: x, y: y)
            async let pistesTask = rawTile("https://tiles.opensnowmap.org/pistes/\(z)/\(x)/\(y).png")
            guard let topo = await topoTask else { return nil }
            let pistes = await pistesTask
            // The tiles have one pixel per point. At the screen's own scale each would take nine times the room.
            let format = UIGraphicsImageRendererFormat()
            format.scale = 1
            let renderer = UIGraphicsImageRenderer(size: CGSize(width: Self.tilePx, height: Self.tilePx), format: format)
            let composited = renderer.image { _ in
                topo.draw(in: CGRect(x: 0, y: 0, width: Self.tilePx, height: Self.tilePx))
                pistes.image?.draw(in: CGRect(x: 0, y: 0, width: Self.tilePx, height: Self.tilePx))
            }
            if pistes.image != nil || pistes.notFound {
                writeDiskTile(.trails, z, x, y, image: composited)
            }
            return composited
        }
    }

    public func prefetchMountain(_ m: Mountain) async -> Bool {
        let dLat = m.radiusM / Geo.metersPerDegreeLat
        let dLon = m.radiusM / max(1000.0, Geo.metersPerDegreeLon(lat: m.lat))
        var missing: [(style: TerrainStyle, z: Int, x: Int, y: Int)] = []
        for z in Self.prefetchZooms {
            let minX = TileMath.lonToTileX(lon: m.lon - dLon, z: z)
            let maxX = TileMath.lonToTileX(lon: m.lon + dLon, z: z)
            let minY = TileMath.latToTileY(lat: m.lat + dLat, z: z)
            let maxY = TileMath.latToTileY(lat: m.lat - dLat, z: z)
            guard minX <= maxX, minY <= maxY else { continue }
            // The trails are drawn on the topo tile, which is kept on the way.
            for ty in minY...maxY {
                for tx in minX...maxX where !FileManager.default.fileExists(atPath: tileFile(.trails, z, tx, ty).path) {
                    missing.append((.trails, z, tx, ty))
                }
            }
        }
        var failures = 0
        // A few at a time, to go easy on the map servers.
        for start in stride(from: 0, to: missing.count, by: 4) {
            if Task.isCancelled { return false }
            failures += await withTaskGroup(of: Bool.self) { group in
                for tile in missing[start..<min(start + 4, missing.count)] {
                    group.addTask {
                        _ = await self.fetchTile(style: tile.style, z: tile.z, x: tile.x, y: tile.y, allowNetwork: true)
                        return FileManager.default.fileExists(atPath: self.tileFile(tile.style, tile.z, tile.x, tile.y).path)
                    }
                }
                var failed = 0
                for await isThere in group where !isThere { failed += 1 }
                return failed
            }
        }
        if failures == 0 {
            let flag = tilesBaseDir.appendingPathComponent("cached_\(safeKey(m.key)).flag")
            FileManager.default.createFile(atPath: flag.path, contents: Data())
        }
        await MainActor.run { self.tileVersion += 1 }
        return failures == 0
    }
    #endif
}
