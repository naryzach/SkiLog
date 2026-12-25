import Foundation

public struct TerrainBounds: Equatable, Hashable, Codable, Sendable {
    public let minLat: Double
    public let maxLat: Double
    public let minLon: Double
    public let maxLon: Double

    public init(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double) {
        self.minLat = minLat
        self.maxLat = maxLat
        self.minLon = minLon
        self.maxLon = maxLon
    }

    public var centerLat: Double { (minLat + maxLat) / 2.0 }
    public var centerLon: Double { (minLon + maxLon) / 2.0 }

    public static func overview(minLat: Double, maxLat: Double, minLon: Double, maxLon: Double) -> TerrainBounds {
        let latMargin = max(0.005, (maxLat - minLat) * 0.10)
        let lonMargin = max(0.008, (maxLon - minLon) * 0.10)
        return TerrainBounds(
            minLat: minLat - latMargin,
            maxLat: maxLat + latMargin,
            minLon: minLon - lonMargin,
            maxLon: maxLon + lonMargin
        )
    }

    public static func around(mountain m: Mountain) -> TerrainBounds {
        let dLat = m.radiusM / Geo.metersPerDegreeLat
        let dLon = m.radiusM / max(1000.0, Geo.metersPerDegreeLon(lat: m.lat))
        return overview(minLat: m.lat - dLat, maxLat: m.lat + dLat, minLon: m.lon - dLon, maxLon: m.lon + dLon)
    }
}

public struct TileRange: Equatable, Sendable {
    public let z: Int
    public let minX: Int
    public let maxX: Int
    public let minY: Int
    public let maxY: Int

    public var count: Int64 {
        Int64(maxX - minX + 1) * Int64(maxY - minY + 1)
    }
}

public enum TileMath {
    public static func rangeCovering(
        minLat: Double,
        maxLat: Double,
        minLon: Double,
        maxLon: Double,
        zoom: Int,
        maxTiles: Int,
        minZoom: Int = 10
    ) -> TileRange {
        var z = zoom
        while true {
            let r = TileRange(
                z: z,
                minX: lonToTileX(lon: minLon, z: z),
                maxX: lonToTileX(lon: maxLon, z: z),
                minY: latToTileY(lat: maxLat, z: z),
                maxY: latToTileY(lat: minLat, z: z)
            )
            if r.count <= Int64(maxTiles) || z <= minZoom { return r }
            z -= 1
        }
    }

    public static func lonToTileX(lon: Double, z: Int) -> Int {
        let n = 1 << z
        let raw = Int(floor((lon + 180.0) / 360.0 * Double(n)))
        return max(0, min(n - 1, raw))
    }

    public static func latToTileY(lat: Double, z: Int) -> Int {
        let clampedLat = max(-85.05112878, min(85.05112878, lat))
        let rad = clampedLat * .pi / 180.0
        let n = 1 << z
        let y = (1.0 - log(tan(rad) + 1.0 / cos(rad)) / .pi) / 2.0 * Double(n)
        return max(0, min(n - 1, Int(floor(y))))
    }

    public static func tileXToLon(x: Int, z: Int) -> Double {
        let n = Double(1 << z)
        return Double(x) / n * 360.0 - 180.0
    }

    public static func tileYToLat(y: Int, z: Int) -> Double {
        let n = Double(1 << z)
        let sinhVal = sinh(.pi * (1.0 - 2.0 * Double(y) / n))
        return atan(sinhVal) * 180.0 / .pi
    }

    public static func zoomForScale(screenMetersPerPx: Double, lat: Double) -> Int {
        guard screenMetersPerPx > 0 else { return 14 }
        let latRad = lat * .pi / 180.0
        let factor = max(1.0, 156543.034 * cos(latRad) / screenMetersPerPx)
        let z = Int((log(factor) / log(2.0)).rounded())
        return max(12, min(16, z))
    }

    public static func selectZoom(widthM: Double) -> Int {
        if widthM < 6_000.0 { return 15 }
        if widthM < 16_000.0 { return 14 }
        if widthM < 35_000.0 { return 13 }
        return 12
    }
}
