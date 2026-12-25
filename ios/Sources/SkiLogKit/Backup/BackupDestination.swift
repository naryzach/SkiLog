import Foundation

public struct BackupFile: Identifiable, Equatable, Sendable {
    public var id: String { name }
    public let name: String
    public let sizeBytes: Int64

    public init(name: String, sizeBytes: Int64) {
        self.name = name
        self.sizeBytes = sizeBytes
    }

    public var label: String { BackupNames.label(for: name) }
}

public enum BackupError: LocalizedError, Equatable {
    case notSetUp
    case signIn(String)
    /// The server showed a certificate that nobody vouches for. The user can look at it and accept it.
    case certificate(String)
    case failed(String)

    public var errorDescription: String? {
        switch self {
        case .notSetUp: return "Choose where the backups should go first."
        case .signIn(let m), .certificate(let m), .failed(let m): return m
        }
    }
}

public protocol BackupDestination: Sendable {
    /// Where the backups go, as the user would say it.
    var label: String { get }
    /// Checks that backups can be written there.
    func check() async throws
    func upload(_ file: URL, as name: String) async throws
    func list() async throws -> [BackupFile]
    func download(_ backup: BackupFile, to file: URL) async throws
    func delete(_ backup: BackupFile) async throws
}

/// A folder from the Files app: on the phone, in iCloud Drive or on a file server.
public final class FolderDestination: BackupDestination, @unchecked Sendable {
    private let bookmark: Data?
    private let path: String
    public let label: String

    public init(bookmark: Data?, path: String, label: String) {
        self.bookmark = bookmark
        self.path = path
        self.label = label
    }

    public static func bookmark(for folder: URL) throws -> Data {
        let opened = folder.startAccessingSecurityScopedResource()
        defer { if opened { folder.stopAccessingSecurityScopedResource() } }
        return try folder.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil)
    }

    private func withFolder<T>(_ body: (URL) throws -> T) throws -> T {
        let folder: URL
        if let bookmark {
            var stale = false
            guard let url = try? URL(resolvingBookmarkData: bookmark, options: [], relativeTo: nil, bookmarkDataIsStale: &stale) else {
                throw BackupError.failed("The backup folder is gone. Choose it again.")
            }
            folder = url
        } else if !path.isEmpty {
            folder = URL(fileURLWithPath: path)
        } else {
            throw BackupError.notSetUp
        }
        let opened = folder.startAccessingSecurityScopedResource()
        defer { if opened { folder.stopAccessingSecurityScopedResource() } }
        var isFolder: ObjCBool = false
        guard FileManager.default.fileExists(atPath: folder.path, isDirectory: &isFolder), isFolder.boolValue else {
            throw BackupError.failed("The backup folder can't be reached. Choose it again.")
        }
        return try body(folder)
    }

    public func check() async throws {
        try withFolder { folder in
            let probe = folder.appendingPathComponent(".skilog-write-test")
            try Data("ok".utf8).write(to: probe)
            try? FileManager.default.removeItem(at: probe)
        }
    }

    public func upload(_ file: URL, as name: String) async throws {
        try withFolder { folder in
            let part = folder.appendingPathComponent(BackupNames.unfinished(name))
            let target = folder.appendingPathComponent(name)
            try? FileManager.default.removeItem(at: part)
            do {
                try FileManager.default.copyItem(at: file, to: part)
                try FileManager.default.moveItem(at: part, to: target)
            } catch {
                try? FileManager.default.removeItem(at: part)
                throw error
            }
        }
    }

    public func list() async throws -> [BackupFile] {
        try withFolder { folder in
            try FileManager.default.contentsOfDirectory(at: folder, includingPropertiesForKeys: [.fileSizeKey])
                .filter { BackupNames.isBackup($0.lastPathComponent) }
                .map {
                    BackupFile(name: $0.lastPathComponent, sizeBytes: Int64((try? $0.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0))
                }
                .sorted { $0.name > $1.name }
        }
    }

    public func download(_ backup: BackupFile, to file: URL) async throws {
        try withFolder { folder in
            try? FileManager.default.removeItem(at: file)
            try FileManager.default.copyItem(at: folder.appendingPathComponent(backup.name), to: file)
        }
    }

    public func delete(_ backup: BackupFile) async throws {
        try withFolder { folder in
            try FileManager.default.removeItem(at: folder.appendingPathComponent(backup.name))
        }
    }
}
