import Foundation

/// The file names of the Android app, so both apps can use the same folder.
public enum BackupNames {
    private static let prefix = "skilog-backup-"
    private static let ending = ".zip"

    private static func stampFormatter() -> DateFormatter {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.calendar = Calendar(identifier: .gregorian)
        f.dateFormat = "yyyyMMdd-HHmmss"
        return f
    }

    public static func forDate(_ date: Date = Date()) -> String {
        prefix + stampFormatter().string(from: date) + ending
    }

    public static func isBackup(_ name: String) -> Bool {
        name.hasPrefix(prefix) && name.hasSuffix(ending) && !name.contains("/") && !name.contains("\\")
    }

    /// The name while the file is still on its way. It never counts as a backup.
    /// Not `.part`: Nextcloud refuses names that end like that.
    public static func unfinished(_ name: String) -> String { ".\(name).tmp" }

    public static func isUnfinished(_ name: String) -> Bool {
        name.hasPrefix(".\(prefix)") && name.hasSuffix(".tmp") && !name.contains("/")
    }

    /// When a backup was made, from its name.
    public static func date(of name: String) -> Date? {
        guard isBackup(name) else { return nil }
        return stampFormatter().date(from: String(name.dropFirst(prefix.count).dropLast(ending.count)))
    }

    /// What the user reads instead of the file name.
    public static func label(for name: String) -> String {
        date(of: name)?.formatted(date: .abbreviated, time: .shortened) ?? name
    }
}
