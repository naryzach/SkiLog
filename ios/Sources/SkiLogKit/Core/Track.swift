import Foundation
import Compression

/// A recorded GPS track in column form. Unknown values are NaN (altitude, speed, accuracy, bearing, gForce) or -1 (sats).
public struct Track: Equatable, Sendable {
    public let t: [Int64]
    public let lat: [Double]
    public let lon: [Double]
    public let alt: [Double]
    public let speed: [Double]
    public let acc: [Float]
    public let bearing: [Float]?
    public let gForce: [Float]?
    public let sats: [Int8]?

    public static let empty = Track(t: [], lat: [], lon: [], alt: [], speed: [], acc: [])

    /// Fixes no further apart than this count as the recording running without a break.
    private static let coverGapMs: Int64 = 10_000

    public init(
        t: [Int64],
        lat: [Double],
        lon: [Double],
        alt: [Double],
        speed: [Double],
        acc: [Float],
        bearing: [Float]? = nil,
        gForce: [Float]? = nil,
        sats: [Int8]? = nil
    ) {
        precondition(t.count == lat.count && t.count == lon.count && t.count == alt.count && t.count == speed.count && t.count == acc.count, "Track columns differ in length")
        precondition((bearing == nil || bearing?.count == t.count) && (gForce == nil || gForce?.count == t.count) && (sats == nil || sats?.count == t.count), "Track extra columns differ in length")
        self.t = t
        self.lat = lat
        self.lon = lon
        self.alt = alt
        self.speed = speed
        self.acc = acc
        self.bearing = bearing
        self.gForce = gForce
        self.sats = sats
    }

    public var count: Int { t.count }
    public var isEmpty: Bool { t.isEmpty }
    public var startTime: Int64 { t.first ?? 0 }
    public var endTime: Int64 { t.last ?? 0 }
    public var hasExtras: Bool { bearing != nil || gForce != nil || sats != nil }

    /// A copy of the points with index in [from, to] (inclusive).
    public func slice(from: Int, to: Int) -> Track {
        guard !isEmpty else { return .empty }
        let a = max(0, from)
        let b = min(count - 1, to)
        guard a <= b else { return .empty }
        let range = a...b
        return Track(
            t: Array(t[range]),
            lat: Array(lat[range]),
            lon: Array(lon[range]),
            alt: Array(alt[range]),
            speed: Array(speed[range]),
            acc: Array(acc[range]),
            bearing: bearing.map { Array($0[range]) },
            gForce: gForce.map { Array($0[range]) },
            sats: sats.map { Array($0[range]) }
        )
    }

    /// Keeps only the points whose time is within [fromMs, toMs].
    /// How far and how fast it went from a moment until the end.
    public func travelled(sinceMs: Int64) -> (distanceM: Double, topSpeed: Double) {
        var distance = 0.0
        var top = 0.0
        var i = count - 1
        while i >= 0, t[i] >= sinceMs {
            if speed[i].isFinite { top = max(top, speed[i]) }
            if i + 1 < count { distance += Geo.distance(lat1: lat[i], lon1: lon[i], lat2: lat[i + 1], lon2: lon[i + 1]) }
            i -= 1
        }
        return (distance, top)
    }

    public func trimmedTo(fromMs: Int64, toMs: Int64) -> Track {
        var a = 0
        while a < count && t[a] < fromMs { a += 1 }
        var b = count - 1
        while b >= a && t[b] > toMs { b -= 1 }
        return a > b ? .empty : slice(from: a, to: b)
    }

    /// Combines recordings into one strictly increasing track, preserving any fast-lap extras.
    public static func merge(_ tracks: [Track]) -> Track {
        let nonEmpty = tracks.filter { !$0.isEmpty }
        guard !nonEmpty.isEmpty else { return .empty }
        if nonEmpty.count == 1 { return nonEmpty[0] }
        let sorted = nonEmpty.sorted { $0.startTime < $1.startTime }
        return sorted.dropFirst().reduce(sorted[0]) { mergeTwo($0, $1) }
    }

    private static func mergeTwo(_ a: Track, _ b: Track) -> Track {
        let aSpeeds = a.speed.reduce(0) { $0 + ($1.isNaN ? 0 : 1) }
        let bSpeeds = b.speed.reduce(0) { $0 + ($1.isNaN ? 0 : 1) }
        let aIsMain = aSpeeds > bSpeeds || (aSpeeds == bSpeeds && a.count >= b.count)
        let main = aIsMain ? a : b
        let other = aIsMain ? b : a
        let out = TrackBuilder(capacity: a.count + b.count)
        var i = 0
        var j = 0

        func brg(_ tr: Track, _ k: Int) -> Float { tr.bearing?[k] ?? .nan }
        func g(_ tr: Track, _ k: Int) -> Float { tr.gForce?[k] ?? .nan }
        func sat(_ tr: Track, _ k: Int) -> Int { Int(tr.sats?[k] ?? -1) }
        func addFrom(_ tr: Track, _ k: Int) {
            out.add(time: tr.t[k], lat: tr.lat[k], lon: tr.lon[k], altitude: tr.alt[k], speed: tr.speed[k], accuracy: tr.acc[k], bearingDeg: brg(tr, k), g: g(tr, k), satellites: sat(tr, k))
        }

        while i < main.count && j < other.count {
            if main.t[i] < other.t[j] {
                addFrom(main, i)
                i += 1
            } else if other.t[j] < main.t[i] {
                if i == 0 || main.t[i] - main.t[i - 1] > coverGapMs {
                    addFrom(other, j)
                }
                j += 1
            } else {
                let inside = i > 0 && i < main.count - 1 &&
                    main.t[i] - main.t[i - 1] <= coverGapMs &&
                    main.t[i + 1] - main.t[i] <= coverGapMs
                let otherBetter = !other.acc[j].isNaN && (main.acc[i].isNaN || other.acc[j] < main.acc[i])
                let useOther = !inside && otherBetter
                let p = useOther ? other : main
                let s = useOther ? main : other
                let pi = useOther ? j : i
                let si = useOther ? i : j
                let pBrg = brg(p, pi)
                let pG = g(p, pi)
                let pSat = sat(p, pi)
                out.add(
                    time: p.t[pi],
                    lat: p.lat[pi],
                    lon: p.lon[pi],
                    altitude: p.alt[pi],
                    speed: p.speed[pi],
                    accuracy: p.acc[pi],
                    bearingDeg: pBrg.isNaN ? brg(s, si) : pBrg,
                    g: pG.isNaN ? g(s, si) : pG,
                    satellites: pSat >= 0 ? pSat : sat(s, si)
                )
                i += 1
                j += 1
            }
        }
        while i < main.count { addFrom(main, i); i += 1 }
        while j < other.count { addFrom(other, j); j += 1 }
        return out.build()
    }
}

/// Grows as fixes arrive; `build()` copies out an immutable `Track`.
public final class TrackBuilder {
    private var t: [Int64] = []
    private var lat: [Double] = []
    private var lon: [Double] = []
    private var alt: [Double] = []
    private var speed: [Double] = []
    private var acc: [Float] = []
    private var bearing: [Float]? = nil
    private var gForce: [Float]? = nil
    private var sats: [Int8]? = nil

    public var count: Int { t.count }
    public var lastTime: Int64 { t.last ?? Int64.min }

    public init(capacity: Int = 4096) {
        t.reserveCapacity(capacity)
        lat.reserveCapacity(capacity)
        lon.reserveCapacity(capacity)
        alt.reserveCapacity(capacity)
        speed.reserveCapacity(capacity)
        acc.reserveCapacity(capacity)
    }

    public func add(
        time: Int64,
        lat la: Double,
        lon lo: Double,
        altitude: Double = .nan,
        speed spd: Double = .nan,
        accuracy: Float = .nan,
        bearingDeg: Float = .nan,
        g: Float = .nan,
        satellites: Int = -1
    ) {
        if let last = t.last, time <= last { return }
        let idx = t.count
        t.append(time)
        lat.append(la)
        lon.append(lo)
        alt.append(altitude)
        speed.append(spd)
        acc.append(accuracy)

        if !bearingDeg.isNaN && bearing == nil {
            bearing = Array(repeating: .nan, count: idx)
        }
        if !g.isNaN && gForce == nil {
            gForce = Array(repeating: .nan, count: idx)
        }
        if satellites >= 0 && sats == nil {
            sats = Array(repeating: -1, count: idx)
        }

        if bearing != nil { bearing?.append(bearingDeg) }
        if gForce != nil { gForce?.append(g) }
        if sats != nil { sats?.append(Int8(clamping: min(127, max(-1, satellites)))) }
    }

    public func build() -> Track {
        Track(t: t, lat: lat, lon: lon, alt: alt, speed: speed, acc: acc, bearing: bearing, gForce: gForce, sats: sats)
    }

    public static func from(_ track: Track) -> TrackBuilder {
        let b = TrackBuilder(capacity: max(track.count * 2, 4096))
        for i in 0..<track.count {
            b.add(
                time: track.t[i],
                lat: track.lat[i],
                lon: track.lon[i],
                altitude: track.alt[i],
                speed: track.speed[i],
                accuracy: track.acc[i],
                bearingDeg: track.bearing?[i] ?? .nan,
                g: track.gForce?[i] ?? .nan,
                satellites: Int(track.sats?[i] ?? -1)
            )
        }
        return b
    }
}

// MARK: - TrackCodec (Android-compatible SKT1 / SKT2 binary format)

public enum TrackCodecError: Error, LocalizedError {
    case invalidHeader
    case corrupted(String)
    case compressionFailed

    public var errorDescription: String? {
        switch self {
        case .invalidHeader: return "Not a SkiLog track"
        case .corrupted(let msg): return msg
        case .compressionFailed: return "Track compression failed"
        }
    }
}

public enum TrackCodec {
    private static let magic1: [UInt8] = [0x53, 0x4B, 0x54, 0x31] // "SKT1"
    private static let magic2: [UInt8] = [0x53, 0x4B, 0x54, 0x32] // "SKT2"
    private static let altNaN: Int64 = Int64.min / 4
    private static let hasBearing = 1
    private static let hasG = 2
    private static let hasSats = 4

    public static func isTrack(_ data: Data) -> Bool {
        guard data.count >= 4 else { return false }
        let head = Array(data.prefix(4))
        return head == magic1 || head == magic2
    }

    /// How many points a stored track has. 0 when it can't be read.
    public static func pointCount(_ data: Data) -> Int { (try? decode(data))?.count ?? 0 }

    /// A whole number of 1/scale steps. A value no GPS can give becomes 0, because converting it would crash.
    private static func fixed(_ value: Double, _ scale: Double) -> Int64 {
        let scaled = (value * scale).rounded()
        return scaled.isFinite && abs(scaled) < 1e15 ? Int64(scaled) : 0
    }

    /// 0 means "not known", so known values are stored one higher.
    private static func positive(_ value: Double, _ scale: Double) -> UInt64 {
        value.isFinite ? UInt64(max(0, fixed(value, scale))) + 1 : 0
    }

    public static func encode(_ track: Track) throws -> Data {
        var raw = Data()
        raw.reserveCapacity(track.count * 12 + 16)
        writeVarInt(UInt64(track.count), to: &raw)

        var prev: Int64 = 0
        for i in 0..<track.count {
            writeZigZag(track.t[i] &- prev, to: &raw)
            prev = track.t[i]
        }
        prev = 0
        for i in 0..<track.count {
            let v = fixed(track.lat[i], 1e7)
            writeZigZag(v &- prev, to: &raw)
            prev = v
        }
        prev = 0
        for i in 0..<track.count {
            let v = fixed(track.lon[i], 1e7)
            writeZigZag(v &- prev, to: &raw)
            prev = v
        }
        prev = 0
        for i in 0..<track.count {
            let v = track.alt[i].isFinite ? fixed(track.alt[i], 100) : altNaN
            writeZigZag(v &- prev, to: &raw)
            prev = v
        }
        for i in 0..<track.count {
            let v: UInt64 = positive(track.speed[i], 100)
            writeVarInt(v, to: &raw)
        }
        for i in 0..<track.count {
            let v: UInt64 = positive(Double(track.acc[i]), 10)
            writeVarInt(v, to: &raw)
        }

        let bearing = track.bearing.flatMap { col in col.contains(where: { !$0.isNaN }) ? col : nil }
        let g = track.gForce.flatMap { col in col.contains(where: { !$0.isNaN }) ? col : nil }
        let sats = track.sats.flatMap { col in col.contains(where: { $0 >= 0 }) ? col : nil }
        let extras = bearing != nil || g != nil || sats != nil
        if extras {
            let flags = (bearing != nil ? hasBearing : 0) | (g != nil ? hasG : 0) | (sats != nil ? hasSats : 0)
            writeVarInt(UInt64(flags), to: &raw)
            if let bearing {
                for v in bearing {
                    writeVarInt(positive(Double(v), 10), to: &raw)
                }
            }
            if let g {
                for v in g {
                    writeVarInt(positive(Double(v), 100), to: &raw)
                }
            }
            if let sats {
                for v in sats {
                    writeVarInt(UInt64(Int64(v) + 1), to: &raw)
                }
            }
        }

        let deflated = try zlibCompress(raw)
        var out = Data(extras ? magic2 : magic1)
        out.append(deflated)
        return out
    }

    public static func decode(_ data: Data) throws -> Track {
        guard isTrack(data) else { throw TrackCodecError.invalidHeader }
        let isV2 = data[data.startIndex + 3] == magic2[3]
        let payload = try zlibDecompress(Data(data.dropFirst(4)))
        var offset = 0

        let n64 = try readVarInt(from: payload, offset: &offset)
        guard n64 <= 20_000_000 else { throw TrackCodecError.corrupted("Track looks corrupted") }
        let n = Int(n64)

        var t = [Int64](repeating: 0, count: n)
        var lat = [Double](repeating: 0, count: n)
        var lon = [Double](repeating: 0, count: n)
        var alt = [Double](repeating: 0, count: n)
        var spd = [Double](repeating: 0, count: n)
        var acc = [Float](repeating: 0, count: n)

        var prev: Int64 = 0
        for i in 0..<n { prev &+= try readZigZag(from: payload, offset: &offset); t[i] = prev }
        prev = 0
        for i in 0..<n { prev &+= try readZigZag(from: payload, offset: &offset); lat[i] = Double(prev) / 1e7 }
        prev = 0
        for i in 0..<n { prev &+= try readZigZag(from: payload, offset: &offset); lon[i] = Double(prev) / 1e7 }
        prev = 0
        for i in 0..<n {
            prev &+= try readZigZag(from: payload, offset: &offset)
            alt[i] = (prev == altNaN) ? .nan : Double(prev) / 100.0
        }
        for i in 0..<n {
            let v = try readVarInt(from: payload, offset: &offset)
            spd[i] = (v == 0) ? .nan : Double(v - 1) / 100.0
        }
        for i in 0..<n {
            let v = try readVarInt(from: payload, offset: &offset)
            acc[i] = (v == 0) ? .nan : Float(v - 1) / 10.0
        }

        var bearing: [Float]? = nil
        var g: [Float]? = nil
        var sats: [Int8]? = nil

        if isV2 {
            let flags = Int(try readVarInt(from: payload, offset: &offset))
            if (flags & hasBearing) != 0 {
                var col = [Float](repeating: .nan, count: n)
                for i in 0..<n {
                    let v = try readVarInt(from: payload, offset: &offset)
                    col[i] = (v == 0) ? .nan : Float(v - 1) / 10.0
                }
                bearing = col
            }
            if (flags & hasG) != 0 {
                var col = [Float](repeating: .nan, count: n)
                for i in 0..<n {
                    let v = try readVarInt(from: payload, offset: &offset)
                    col[i] = (v == 0) ? .nan : Float(v - 1) / 100.0
                }
                g = col
            }
            if (flags & hasSats) != 0 {
                var col = [Int8](repeating: -1, count: n)
                for i in 0..<n {
                    let v = Int64(bitPattern: try readVarInt(from: payload, offset: &offset)) - 1
                    col[i] = Int8(clamping: min(127, max(-1, v)))
                }
                sats = col
            }
        }

        return Track(t: t, lat: lat, lon: lon, alt: alt, speed: spd, acc: acc, bearing: bearing, gForce: g, sats: sats)
    }

    // MARK: - VarInt / ZigZag

    private static func writeVarInt(_ value: UInt64, to data: inout Data) {
        var v = value
        while (v & ~0x7F) != 0 {
            data.append(UInt8((v & 0x7F) | 0x80))
            v >>= 7
        }
        data.append(UInt8(v))
    }

    private static func writeZigZag(_ value: Int64, to data: inout Data) {
        let encoded = UInt64(bitPattern: (value << 1) ^ (value >> 63))
        writeVarInt(encoded, to: &data)
    }

    private static func readVarInt(from data: Data, offset: inout Int) throws -> UInt64 {
        var result: UInt64 = 0
        var shift: UInt64 = 0
        while true {
            guard offset < data.count else { throw TrackCodecError.corrupted("Track ended early") }
            let b = data[data.startIndex + offset]
            offset += 1
            result |= UInt64(b & 0x7F) << shift
            if (b & 0x80) == 0 { return result }
            shift += 7
            if shift > 63 { throw TrackCodecError.corrupted("Bad number in track") }
        }
    }

    private static func readZigZag(from data: Data, offset: inout Int) throws -> Int64 {
        let v = try readVarInt(from: data, offset: &offset)
        let shifted = Int64(bitPattern: v >> 1)
        let sign = -Int64(bitPattern: v & 1)
        return shifted ^ sign
    }

    // MARK: - RFC 1950 Zlib wrapper around Apple Compression raw deflate

    private static func adler32(_ data: Data) -> UInt32 {
        var s1: UInt32 = 1
        var s2: UInt32 = 0
        for byte in data {
            s1 = (s1 + UInt32(byte)) % 65521
            s2 = (s2 + s1) % 65521
        }
        return (s2 << 16) | s1
    }

    public static func rawDeflate(_ data: Data) throws -> Data {
        if data.isEmpty { return Data([0x03, 0x00]) }
        let dstSize = max(data.count + 512, 4096)
        var dst = Data(count: dstSize)
        let compressedSize: Int = data.withUnsafeBytes { srcPtr in
            dst.withUnsafeMutableBytes { dstPtr in
                guard let srcBase = srcPtr.baseAddress?.assumingMemoryBound(to: UInt8.self),
                      let dstBase = dstPtr.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return 0 }
                return compression_encode_buffer(dstBase, dstSize, srcBase, data.count, nil, COMPRESSION_ZLIB)
            }
        }
        guard compressedSize > 0 else { throw TrackCodecError.compressionFailed }
        return dst.prefix(compressedSize)
    }

    public static func rawInflate(_ data: Data) throws -> Data {
        if data.isEmpty { return Data() }
        var dstSize = max(data.count * 4, 4096)
        for _ in 0..<12 {
            var dst = Data(count: dstSize)
            let decodedSize: Int = data.withUnsafeBytes { srcPtr in
                dst.withUnsafeMutableBytes { dstPtr in
                    guard let srcBase = srcPtr.baseAddress?.assumingMemoryBound(to: UInt8.self),
                          let dstBase = dstPtr.baseAddress?.assumingMemoryBound(to: UInt8.self) else { return 0 }
                    return compression_decode_buffer(dstBase, dstSize, srcBase, data.count, nil, COMPRESSION_ZLIB)
                }
            }
            if decodedSize > 0 && decodedSize < dstSize {
                return dst.prefix(decodedSize)
            }
            dstSize *= 2
        }
        throw TrackCodecError.corrupted("Could not decompress track")
    }

    private static func zlibCompress(_ data: Data) throws -> Data {
        let raw = try rawDeflate(data)
        var out = Data([0x78, 0x9C]) // standard zlib header
        out.append(raw)
        var checksum = adler32(data).bigEndian
        withUnsafeBytes(of: &checksum) { out.append(contentsOf: $0) }
        return out
    }

    private static func zlibDecompress(_ data: Data) throws -> Data {
        // Strip 2-byte RFC 1950 zlib header & 4-byte Adler32 trailer if present
        guard data.count >= 6 else { throw TrackCodecError.corrupted("Truncated zlib stream") }
        let cmf = data[data.startIndex]
        let flg = data[data.startIndex + 1]
        let hasZlibHeader = (cmf & 0x0F) == 8 && ((UInt16(cmf) * 256 + UInt16(flg)) % 31 == 0)
        if hasZlibHeader {
            let raw = Data(data.dropFirst(2).dropLast(4))
            return try rawInflate(raw)
        } else {
            return try rawInflate(data)
        }
    }
}
