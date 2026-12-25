import Foundation

/// Follows the barometer for smooth height changes and lets GPS slowly pull the curve to true altitude.
/// Detects stuck/broken barometers via 45m disagreement resync tracking.
public final class AltitudeFuser {
    private static let disagreeM: Double = 45.0

    private var offset: Double = .nan
    private var firstT: Int64 = 0
    private var lastT: Int64 = 0
    private var resyncs: [Int64] = []
    private var distrustUntil: Int64 = 0
    private var lastSeen: Int64 = 0

    public var barometerIgnored: Bool { distrustUntil > lastSeen }

    public init() {}

    public func reset() {
        offset = .nan
        resyncs.removeAll()
        distrustUntil = 0
        lastSeen = 0
    }

    public func fuse(timeMs: Int64, pressureHpa: Float, gpsAlt: Double, gpsVerticalAccuracy: Float) -> Double {
        lastSeen = timeMs
        if pressureHpa.isNaN || pressureHpa < 300.0 || pressureHpa > 1100.0 { return gpsAlt }
        if timeMs < distrustUntil { return gpsAlt }
        let baro = Self.altitudeFromPressure(hPa: Double(pressureHpa))
        if !gpsAlt.isNaN && (gpsVerticalAccuracy.isNaN || gpsVerticalAccuracy <= 25.0) {
            let diff = gpsAlt - baro
            if offset.isNaN {
                offset = diff
                firstT = timeMs
                lastT = timeMs
            } else if abs(diff - offset) > Self.disagreeM {
                offset = diff
                lastT = timeMs
                resyncs.append(timeMs)
                resyncs.removeAll { timeMs - $0 > 10 * 60_000 }
                if resyncs.count >= 3 {
                    distrustUntil = timeMs + 30 * 60_000
                    resyncs.removeAll()
                    return gpsAlt
                }
            } else {
                let dt = max(0.0, min(30.0, Double(timeMs - lastT) / 1000.0))
                lastT = timeMs
                let tau = min(600.0, 30.0 + Double(timeMs - firstT) / 1000.0 * 0.5)
                offset += (1.0 - exp(-dt / tau)) * (diff - offset)
            }
        }
        return offset.isNaN ? .nan : baro + offset
    }

    /// Standard-atmosphere pressure to altitude formula (reference 1013.25 hPa).
    public static func altitudeFromPressure(hPa: Double) -> Double {
        44330.0 * (1.0 - pow(hPa / 1013.25, 1.0 / 5.255))
    }
}
