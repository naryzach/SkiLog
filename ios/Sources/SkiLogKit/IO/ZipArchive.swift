import Foundation

public enum ZipError: Error, LocalizedError {
    case invalidArchive
    case unsupportedCompression(UInt16)
    case corruptedEntry

    public var errorDescription: String? {
        switch self {
        case .invalidArchive: return "That isn't a complete zip file."
        case .unsupportedCompression(let m): return "Unsupported ZIP compression method (\(m))."
        case .corruptedEntry: return "The zip file is damaged or incomplete."
        }
    }
}

public struct ZipEntry: Sendable {
    public let name: String
    public let data: Data

    public init(name: String, data: Data) {
        self.name = name
        self.data = data
    }
}

/// Pure Swift zero-dependency ZIP reader & writer supporting STORED (0) and DEFLATE (8) via Apple Compression.
public enum ZipArchive {
    private static let crcTable: [UInt32] = {
        (0..<256).map { i -> UInt32 in
            var c = UInt32(i)
            for _ in 0..<8 {
                c = (c & 1) != 0 ? (0xEDB88320 ^ (c >> 1)) : (c >> 1)
            }
            return c
        }
    }()

    public static func crc32(_ data: Data) -> UInt32 {
        var crc: UInt32 = 0xFFFFFFFF
        crcTable.withUnsafeBufferPointer { table in
            data.withUnsafeBytes { bytes in
                for byte in bytes { crc = table[Int((crc ^ UInt32(byte)) & 0xFF)] ^ (crc >> 8) }
            }
        }
        return crc ^ 0xFFFFFFFF
    }

    public static func isZip(_ data: Data) -> Bool {
        data.count >= 4 && data[data.startIndex] == 0x50 && data[data.startIndex + 1] == 0x4B
    }

    public static func write(entries: [ZipEntry]) throws -> Data {
        var output = Data()
        var centralDir = Data()
        var count: UInt16 = 0

        for entry in entries {
            let nameData = Data(entry.name.utf8)
            let uncompressed = entry.data
            let crc = crc32(uncompressed)

            var method: UInt16 = 0
            var payload = uncompressed
            if uncompressed.count >= 32, let deflated = try? TrackCodec.rawDeflate(uncompressed), deflated.count < uncompressed.count {
                method = 8
                payload = deflated
            }

            let localHeaderOffset = UInt32(output.count)

            // Local file header
            appendUInt32(0x04034B50, to: &output)
            appendUInt16(20, to: &output) // version needed
            appendUInt16(0, to: &output)  // flags
            appendUInt16(method, to: &output)
            appendUInt16(0, to: &output)  // mod time
            appendUInt16(0, to: &output)  // mod date
            appendUInt32(crc, to: &output)
            appendUInt32(UInt32(payload.count), to: &output)
            appendUInt32(UInt32(uncompressed.count), to: &output)
            appendUInt16(UInt16(nameData.count), to: &output)
            appendUInt16(0, to: &output) // extra len
            output.append(nameData)
            output.append(payload)

            // Central directory header
            appendUInt32(0x02014B50, to: &centralDir)
            appendUInt16(20, to: &centralDir) // version made by
            appendUInt16(20, to: &centralDir) // version needed
            appendUInt16(0, to: &centralDir)  // flags
            appendUInt16(method, to: &centralDir)
            appendUInt16(0, to: &centralDir)  // mod time
            appendUInt16(0, to: &centralDir)  // mod date
            appendUInt32(crc, to: &centralDir)
            appendUInt32(UInt32(payload.count), to: &centralDir)
            appendUInt32(UInt32(uncompressed.count), to: &centralDir)
            appendUInt16(UInt16(nameData.count), to: &centralDir)
            appendUInt16(0, to: &centralDir) // extra len
            appendUInt16(0, to: &centralDir) // comment len
            appendUInt16(0, to: &centralDir) // disk number
            appendUInt16(0, to: &centralDir) // internal attr
            appendUInt32(0, to: &centralDir) // external attr
            appendUInt32(localHeaderOffset, to: &centralDir)
            centralDir.append(nameData)

            count &+= 1
        }

        let centralOffset = UInt32(output.count)
        output.append(centralDir)

        // End of central directory record
        appendUInt32(0x06054B50, to: &output)
        appendUInt16(0, to: &output)
        appendUInt16(0, to: &output)
        appendUInt16(count, to: &output)
        appendUInt16(count, to: &output)
        appendUInt32(UInt32(centralDir.count), to: &output)
        appendUInt32(centralOffset, to: &output)
        appendUInt16(0, to: &output)
        return output
    }

    public static func read(data: Data) throws -> [ZipEntry] {
        guard isZip(data) else { throw ZipError.invalidArchive }
        let bytes = [UInt8](data)
        let n = bytes.count

        // Locate End of Central Directory (EOCD) scanning backwards
        var eocd = -1
        let minPos = max(0, n - 65557)
        if n >= 22 {
            for i in stride(from: n - 22, through: minPos, by: -1) {
                if bytes[i] == 0x50 && bytes[i + 1] == 0x4B && bytes[i + 2] == 0x05 && bytes[i + 3] == 0x06 {
                    eocd = i
                    break
                }
            }
        }
        guard eocd >= 0 else { throw ZipError.invalidArchive }

        let totalEntries = Int(readUInt16(bytes, eocd + 10))
        let cdOffset = Int(readUInt32(bytes, eocd + 16))
        guard cdOffset >= 0 && cdOffset <= n else { throw ZipError.invalidArchive }

        var entries: [ZipEntry] = []
        entries.reserveCapacity(totalEntries)
        var pos = cdOffset

        for _ in 0..<totalEntries {
            guard pos + 46 <= n, readUInt32(bytes, pos) == 0x02014B50 else { throw ZipError.corruptedEntry }
            let method = readUInt16(bytes, pos + 10)
            let crc = readUInt32(bytes, pos + 16)
            let compSize = Int(readUInt32(bytes, pos + 20))
            let uncompSize = Int(readUInt32(bytes, pos + 24))
            let nameLen = Int(readUInt16(bytes, pos + 28))
            let extraLen = Int(readUInt16(bytes, pos + 30))
            let commentLen = Int(readUInt16(bytes, pos + 32))
            let localOffset = Int(readUInt32(bytes, pos + 42))

            guard pos + 46 + nameLen <= n else { throw ZipError.corruptedEntry }
            let name = String(decoding: bytes[(pos + 46)..<(pos + 46 + nameLen)], as: UTF8.self)
            pos += 46 + nameLen + extraLen + commentLen

            if name.hasSuffix("/") { continue } // skip directory entries

            guard localOffset + 30 <= n, readUInt32(bytes, localOffset) == 0x04034B50 else {
                throw ZipError.corruptedEntry
            }
            let localNameLen = Int(readUInt16(bytes, localOffset + 26))
            let localExtraLen = Int(readUInt16(bytes, localOffset + 28))
            let dataStart = localOffset + 30 + localNameLen + localExtraLen
            let dataEnd = dataStart + compSize
            guard dataEnd <= n else { throw ZipError.corruptedEntry }

            let rawSlice = Data(bytes[dataStart..<dataEnd])
            let fileData: Data
            if method == 0 {
                fileData = rawSlice
            } else if method == 8 {
                if uncompSize == 0 {
                    fileData = Data()
                } else {
                    fileData = try TrackCodec.rawInflate(rawSlice)
                }
            } else {
                throw ZipError.unsupportedCompression(method)
            }
            // A file that was cut off or damaged on its way must not count as a good backup.
            guard fileData.count == uncompSize, crc32(fileData) == crc else { throw ZipError.corruptedEntry }
            entries.append(ZipEntry(name: name, data: fileData))
        }

        return entries
    }

    private static func appendUInt16(_ v: UInt16, to data: inout Data) {
        var le = v.littleEndian
        withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
    }

    private static func appendUInt32(_ v: UInt32, to data: inout Data) {
        var le = v.littleEndian
        withUnsafeBytes(of: &le) { data.append(contentsOf: $0) }
    }

    private static func readUInt16(_ b: [UInt8], _ o: Int) -> UInt16 {
        UInt16(b[o]) | (UInt16(b[o + 1]) << 8)
    }

    private static func readUInt32(_ b: [UInt8], _ o: Int) -> UInt32 {
        UInt32(b[o]) | (UInt32(b[o + 1]) << 8) | (UInt32(b[o + 2]) << 16) | (UInt32(b[o + 3]) << 24)
    }
}
