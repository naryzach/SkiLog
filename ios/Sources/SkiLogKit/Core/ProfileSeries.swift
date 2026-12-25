import Foundation

public struct ProfileSeries: Equatable, Sendable {
    public let times: [Int64]
    public let values: [Double]

    public var count: Int { times.count }
    public var isEmpty: Bool { times.isEmpty }

    public init(times: [Int64], values: [Double]) {
        self.times = times
        self.values = values
    }
}

public enum Profiles {
    private static func bucket(
        track: Track,
        maxPoints: Int,
        value: (Int) -> Double,
        convert: (Double) -> Double
    ) -> ProfileSeries {
        let n = track.count
        guard n > 0 else { return ProfileSeries(times: [], values: []) }
        let stride = max(1, (n + maxPoints - 1) / maxPoints)
        let count = (n + stride - 1) / stride
        var times = [Int64](repeating: 0, count: count)
        var values = [Double](repeating: 0, count: count)
        for k in 0..<count {
            let from = k * stride
            let to = min(n, from + stride)
            var sumT = 0.0
            var sumV = 0.0
            var c = 0
            for i in from..<to {
                let v = value(i)
                if v.isNaN { continue }
                sumT += Double(track.t[i])
                sumV += v
                c += 1
            }
            times[k] = c > 0 ? Int64(sumT / Double(c)) : track.t[from]
            values[k] = c > 0 ? convert(sumV / Double(c)) : (k > 0 ? values[k - 1] : 0.0)
        }
        return ProfileSeries(times: times, values: values)
    }

    public static func altitude(track: Track, maxPoints: Int = 500, convert: (Double) -> Double) -> ProfileSeries {
        bucket(track: track, maxPoints: maxPoints, value: { track.alt[$0] }, convert: convert)
    }

    public static func rawSpeeds(track: Track) -> [Double] {
        var out = [Double](repeating: .nan, count: track.count)
        for i in 0..<track.count {
            if !track.speed[i].isNaN {
                out[i] = track.speed[i]
            } else if i > 0 {
                let dt = Double(track.t[i] - track.t[i - 1]) / 1000.0
                if dt > 0 && dt <= 10.0 {
                    out[i] = Geo.distance(lat1: track.lat[i - 1], lon1: track.lon[i - 1], lat2: track.lat[i], lon2: track.lon[i]) / dt
                }
            }
        }
        return out
    }

    public static func speed(track: Track, maxPoints: Int = 500, convert: (Double) -> Double) -> ProfileSeries {
        let raw = rawSpeeds(track: track)
        return bucket(track: track, maxPoints: maxPoints, value: { raw[$0] }, convert: convert)
    }
}
