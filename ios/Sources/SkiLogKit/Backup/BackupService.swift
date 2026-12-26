import Foundation
import CryptoKit

/// Makes full backups in the chosen place and brings them back.
public final class BackupService: @unchecked Sendable {
    public enum Outcome: Equatable, Sendable {
        case saved(name: String)
        /// Nothing is new since the last backup.
        case unchanged
    }

    private let repository: SkiLogRepository
    private let secrets: SecretStore
    private let connect: ((BackupSettings, String) throws -> BackupDestination)?

    /// - Parameter connect: takes the place of the real destinations in tests.
    public init(
        repository: SkiLogRepository,
        secrets: SecretStore = Keychain(),
        connect: ((BackupSettings, String) throws -> BackupDestination)? = nil
    ) {
        self.repository = repository
        self.secrets = secrets
        self.connect = connect
        movePasswordToKeychain()
    }

    // MARK: - Where

    public var password: String { secrets.read(SecretKeys.webDavPassword) ?? "" }

    @discardableResult
    public func setPassword(_ password: String) -> Bool { secrets.write(SecretKeys.webDavPassword, password) }

    /// Earlier versions kept the password in the data file, where every copy of it could be read.
    private func movePasswordToKeychain() {
        let old = repository.backupSettings.webDavPassword
        guard !old.isEmpty, setPassword(old) else { return }
        repository.updateBackupSettings { $0.webDavPassword = "" }
    }

    public func destination(for settings: BackupSettings, password: String? = nil) throws -> BackupDestination {
        let password = password ?? self.password
        if let connect { return try connect(settings, password) }
        switch settings.target {
        case .none: throw BackupError.notSetUp
        case .folder: return FolderDestination(bookmark: settings.folderBookmark, path: settings.folderPath, label: settings.folderLabel)
        case .webdav:
            return try WebDavDestination(
                address: settings.webDavUrl, user: settings.webDavUser, password: password, folder: settings.webDavFolder,
                trustedCertSha256: settings.trustedCertSha256
            )
        }
    }

    // MARK: - When

    private static let hour: Int64 = 3_600_000
    /// How long to wait before a backup that failed is tried again by itself.
    private static let retryMs: Int64 = 15 * 60_000

    /// Whether an automatic backup should be made now. It is asked when the app opens and when a day was saved.
    public static func isDue(_ settings: BackupSettings, days: [SkiSession], nowMs: Int64) -> Bool {
        guard settings.isConfigured, settings.auto != .off, !days.isEmpty else { return false }
        // A clock that was set back must not hold off the backups for ever.
        let since = nowMs >= settings.lastBackupAt ? nowMs - settings.lastBackupAt : Int64.max
        if settings.lastBackupAt > 0, !settings.lastBackupOk { return since >= retryMs }
        switch settings.auto {
        case .off: return false
        case .afterDay: return settings.lastBackupAt == 0 || days.contains { ($0.endTimeMs ?? 0) > settings.lastBackupAt }
        case .daily: return since >= 20 * hour
        case .weekly: return since >= (7 * 24 - 4) * hour
        }
    }

    // MARK: - Doing it

    /// Tells whether a backup would contain anything new.
    private func fingerprint() -> String {
        struct Content: Encodable {
            var sessions: [SkiSession]
            var laps: [SkiLap]
            var photos: [SkiPhoto]
            var mountains: [Mountain]
            var settings: AppSettings
        }
        let encoder = SkiLogJson.encoder()
        encoder.outputFormatting = .sortedKeys
        let content = Content(
            sessions: repository.sessions.filter(\.isFinished), laps: repository.laps, photos: repository.photos,
            mountains: repository.userMountains, settings: repository.settings
        )
        guard let data = try? encoder.encode(content) else { return "" }
        return SHA256.hash(data: data).map { String(format: "%02x", $0) }.joined()
    }

    /// Makes a backup, checks that all of it arrived, and removes the oldest ones. What happened is noted in the settings.
    public func run(onlyIfChanged: Bool = false, now: Date = Date()) async throws -> Outcome {
        let settings = repository.backupSettings
        let print = fingerprint()
        if onlyIfChanged, settings.lastBackupOk, !print.isEmpty, print == settings.lastFingerprint {
            note(at: now) { _ in }
            return .unchanged
        }
        let name = BackupNames.forDate(now)
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".zip")
        defer { try? FileManager.default.removeItem(at: file) }
        do {
            let place = try destination(for: settings)
            let zip = try DataManager.makeBackupZip(repository: repository)
            try zip.write(to: file)
            try Task.checkCancellation()
            try await place.upload(file, as: name)
            let there = try await place.list()
            guard let arrived = there.first(where: { $0.name == name }) else {
                throw BackupError.failed("The backup was sent, but it isn't there.")
            }
            // Some servers don't tell the size.
            if arrived.sizeBytes > 0, arrived.sizeBytes != Int64(zip.count) {
                try? await place.delete(arrived)
                throw BackupError.failed("Only a part of the backup arrived.")
            }
            for old in there.sorted(by: { $0.name > $1.name }).dropFirst(max(1, settings.keepLast)) where old.name != name {
                try? await place.delete(old)
            }
            note(at: now) {
                $0.lastBackupOk = true
                $0.lastBackupMessage = "Saved to \(place.label)"
                $0.lastFingerprint = print
            }
            return .saved(name: name)
        } catch {
            note(at: now) {
                $0.lastBackupOk = false
                $0.lastBackupMessage = Self.reason(error)
            }
            throw error
        }
    }

    private func note(at now: Date, _ change: (inout BackupSettings) -> Void) {
        repository.updateBackupSettings {
            $0.lastBackupAt = Int64(now.timeIntervalSince1970 * 1000)
            change(&$0)
        }
        repository.flush()
    }

    public static func reason(_ error: Error) -> String {
        error is CancellationError
            ? "The backup broke off. Keep SkiLog open until it is done."
            : error.localizedDescription
    }

    public func list() async throws -> [BackupFile] {
        try await destination(for: repository.backupSettings).list()
    }

    public func restore(_ backup: BackupFile, mode: ImportMode) async throws -> ImportReport {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".zip")
        defer { try? FileManager.default.removeItem(at: file) }
        try await destination(for: repository.backupSettings).download(backup, to: file)
        let report = try DataManager.importData(Data(contentsOf: file), fileName: backup.name, mode: mode, repository: repository)
        repository.flush()
        return report
    }
}
