import Foundation

public struct PhotoLocation: Equatable, Sendable {
    public let lat: Double
    public let lon: Double
    public let alt: Double?

    public init(lat: Double, lon: Double, alt: Double? = nil) {
        self.lat = lat
        self.lon = lon
        self.alt = alt
    }

    public var isValid: Bool {
        !lat.isNaN && !lon.isNaN && lat >= -90.0 && lat <= 90.0 && lon >= -180.0 && lon <= 180.0 && !(lat == 0.0 && lon == 0.0)
    }
}

public struct PhotoExif: Equatable, Sendable {
    public let takenAtMs: Int64?
    public let modifiedAtMs: Int64?
    public let location: PhotoLocation?

    public init(takenAtMs: Int64?, modifiedAtMs: Int64?, location: PhotoLocation?) {
        self.takenAtMs = takenAtMs
        self.modifiedAtMs = modifiedAtMs
        self.location = location
    }
}

/// Pure functions for determining when and where a photo was taken along a ski track.
public enum PhotoGeo {
    private static let slackMs: Int64 = 5_000
    public static let maxInterpolateGapMs: Int64 = 30_000

    public static func captureTime(exifTimeMs: Int64?, modifiedAtMs: Int64?, launchedAtMs: Int64, nowMs: Int64) -> Int64 {
        let low = launchedAtMs - slackMs
        let high = nowMs + slackMs
        if let exif = exifTimeMs, exif >= low && exif <= high { return exif }
        if let mod = modifiedAtMs, mod >= low && mod <= high { return mod }
        return nowMs
    }

    public static func subSecondMs(_ fraction: String?) -> Int64 {
        guard let trimmed = fraction?.trimmingCharacters(in: .whitespacesAndNewlines),
              !trimmed.isEmpty,
              trimmed.allSatisfy({ $0.isNumber }) else { return 500 }
        let padded = String(trimmed.prefix(3)).padding(toLength: 3, withPad: "0", startingAt: 0)
        return Int64(padded) ?? 500
    }

    public static func resolve(
        track: Track?,
        takenAtMs: Int64,
        exif: PhotoLocation? = nil,
        lastFix: PhotoLocation? = nil
    ) -> PhotoLocation? {
        if let track, let loc = interpolateAt(track: track, timeMs: takenAtMs) {
            return loc
        }
        if let exif, exif.isValid { return exif }
        if let lastFix, lastFix.isValid { return lastFix }
        return nil
    }

    public static func interpolateAt(
        track: Track,
        timeMs: Int64,
        maxEdgeMarginMs: Int64 = 15 * 60_000
    ) -> PhotoLocation? {
        guard !track.isEmpty else { return nil }
        if timeMs < track.startTime - maxEdgeMarginMs || timeMs > track.endTime + maxEdgeMarginMs {
            return nil
        }
        if timeMs <= track.startTime { return at(track, 0) }
        if timeMs >= track.endTime { return at(track, track.count - 1) }

        var lo = 0
        var hi = track.count - 1
        while lo + 1 < hi {
            let mid = (lo + hi) >> 1
            if track.t[mid] <= timeMs { lo = mid } else { hi = mid }
        }
        let gap = track.t[hi] - track.t[lo]
        if gap > maxInterpolateGapMs {
            return at(track, (timeMs - track.t[lo] <= track.t[hi] - timeMs) ? lo : hi)
        }
        let f = Double(timeMs - track.t[lo]) / Double(max(1, gap))
        let a0 = track.alt[lo]
        let a1 = track.alt[hi]
        let alt: Double?
        if !a0.isNaN && !a1.isNaN {
            alt = a0 + (a1 - a0) * f
        } else if !a0.isNaN {
            alt = a0
        } else if !a1.isNaN {
            alt = a1
        } else {
            alt = nil
        }
        return PhotoLocation(
            lat: track.lat[lo] + (track.lat[hi] - track.lat[lo]) * f,
            lon: track.lon[lo] + (track.lon[hi] - track.lon[lo]) * f,
            alt: alt
        )
    }

    public static func forSegment(_ photos: [SkiPhoto], segment: SkiSegment, marginMs: Int64 = 30_000) -> [SkiPhoto] {
        let low = segment.startTimeMs - marginMs
        let high = segment.endTimeMs + marginMs
        return photos.filter { $0.takenAtMs >= low && $0.takenAtMs <= high }
    }

    private static func at(_ track: Track, _ i: Int) -> PhotoLocation {
        PhotoLocation(lat: track.lat[i], lon: track.lon[i], alt: track.alt[i].isNaN ? nil : track.alt[i])
    }
}
