import Foundation

/// The one JSON file an app keeps its data in.
///
/// It never replaces data it could not read: an unreadable file blocks all saving, and a damaged one is moved aside
/// before the copy from the last good start is used. Saving happens off the main thread and keeps only the newest state.
public final class DataFile: @unchecked Sendable {
    public enum Problem: Equatable, Sendable {
        /// The file is there but could not be read. Nothing is saved until the app is started again.
        case unreadable
        /// The file was damaged. It was moved aside, and the copy from the last good start is in use.
        case restoredFromCopy(damagedFile: String)
        /// The file was damaged and there was no usable copy. It was moved aside.
        case damaged(damagedFile: String)
        case saveFailed(reason: String)

        public var title: String {
            switch self {
            case .unreadable: return "Your data could not be read"
            case .restoredFromCopy: return "Your data was restored"
            case .damaged: return "Your data file is damaged"
            case .saveFailed: return "Your changes are not saved"
            }
        }

        public var message: String {
            switch self {
            case .unreadable:
                return "Nothing was changed, and nothing you do now is saved. Close the app completely, unlock the phone and open it again."
            case .restoredFromCopy(let file):
                return "The data file was damaged, so the copy from the last time the app started is used. The damaged file is kept as \(file)."
            case .damaged(let file):
                return "The app had to start empty. The damaged file is kept as \(file), so do not delete the app if you want to repair it."
            case .saveFailed(let reason):
                return "Check that there is free space on the phone. The app tries again with your next change. (\(reason))"
            }
        }
    }

    public let url: URL
    private let backupURL: URL
    private let delay: TimeInterval
    private let queue = DispatchQueue(label: "DataFile", qos: .userInitiated)
    private let lock = NSLock()
    private var pending: (() throws -> Data)?
    private var isScheduled = false
    private var blocked = false
    private var lastProblem: Problem?
    private var problemHandler: ((Problem) -> Void)?

    /// - Parameter delay: how long to collect changes before writing. 0 writes at once, on the caller's thread.
    public init(url: URL, delay: TimeInterval = 0) {
        self.url = url
        self.backupURL = url.deletingPathExtension().appendingPathExtension("backup.json")
        self.delay = delay
        try? FileManager.default.createDirectory(at: url.deletingLastPathComponent(), withIntermediateDirectories: true)
    }

    public var isBlocked: Bool { locked { blocked } }
    public var problem: Problem? { locked { lastProblem } }

    /// Called on the main thread, also for a problem that was found before the handler was set.
    public func onProblem(_ handler: @escaping (Problem) -> Void) {
        let found: Problem? = locked {
            problemHandler = handler
            return lastProblem
        }
        if let found { DispatchQueue.main.async { handler(found) } }
    }

    // MARK: - Loading

    /// The stored value, or nil when the app has to start without one.
    public func load<T>(_ decode: (Data) throws -> T) -> T? {
        let files = FileManager.default
        guard files.fileExists(atPath: url.path) else { return loadCopy(decode) }
        guard let data = try? Data(contentsOf: url) else {
            locked { blocked = true }
            report(.unreadable)
            return nil
        }
        if let value = try? decode(data) {
            try? data.write(to: backupURL, options: .atomic)
            return value
        }

        let name = url.deletingPathExtension().lastPathComponent + "-damaged-\(Int(Date().timeIntervalSince1970)).json"
        let aside = url.deletingLastPathComponent().appendingPathComponent(name)
        do {
            try files.moveItem(at: url, to: aside)
        } catch {
            locked { blocked = true }
            report(.unreadable)
            return nil
        }
        let value = loadCopy(decode)
        report(value == nil ? .damaged(damagedFile: name) : .restoredFromCopy(damagedFile: name))
        return value
    }

    private func loadCopy<T>(_ decode: (Data) throws -> T) -> T? {
        guard let data = try? Data(contentsOf: backupURL) else { return nil }
        return try? decode(data)
    }

    // MARK: - Saving

    public func save(_ makeData: @escaping () throws -> Data) {
        let mustSchedule: Bool = locked {
            guard !blocked else { return false }
            pending = makeData
            guard delay > 0, !isScheduled else { return false }
            isScheduled = true
            return true
        }
        if delay <= 0 {
            writePending()
        } else if mustSchedule {
            queue.asyncAfter(deadline: .now() + delay) { [weak self] in
                guard let self else { return }
                self.locked { self.isScheduled = false }
                self.writePending()
            }
        }
    }

    /// Writes what is still waiting, and returns when it is on disk. Call it when the app leaves the screen.
    public func flush() {
        queue.sync { writePending() }
    }

    private func writePending() {
        let makeData: (() throws -> Data)? = locked {
            defer { pending = nil }
            return blocked ? nil : pending
        }
        guard let makeData else { return }
        do {
            try makeData().write(to: url, options: .atomic)
            saveWorked()
        } catch {
            // Keep it for the next try, unless something newer is waiting already.
            let isNew: Bool = locked {
                if pending == nil { pending = makeData }
                if case .saveFailed = lastProblem { return false }
                return true
            }
            if isNew { report(.saveFailed(reason: error.localizedDescription)) }
        }
    }

    private func saveWorked() {
        lock.lock()
        defer { lock.unlock() }
        if case .saveFailed = lastProblem { lastProblem = nil }
    }

    private func report(_ problem: Problem) {
        let handler: ((Problem) -> Void)? = locked {
            lastProblem = problem
            return problemHandler
        }
        if let handler { DispatchQueue.main.async { handler(problem) } }
    }

    private func locked<T>(_ body: () -> T) -> T {
        lock.lock()
        defer { lock.unlock() }
        return body()
    }
}
