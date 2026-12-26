import Foundation
import Security

public protocol SecretStore: Sendable {
    func read(_ key: String) -> String?
    /// Nil removes it. Returns whether it worked.
    @discardableResult func write(_ key: String, _ value: String?) -> Bool
}

public enum SecretKeys {
    public static let webDavPassword = "webdav_password"
}

/// Keeps passwords in the keychain, on this phone only.
public struct Keychain: SecretStore {
    private let service: String

    public init(service: String = "com.ryangustafson.SkiLog.secrets") { self.service = service }

    private func query(_ key: String) -> [String: Any] {
        [kSecClass as String: kSecClassGenericPassword, kSecAttrService as String: service, kSecAttrAccount as String: key]
    }

    public func read(_ key: String) -> String? {
        var ask = query(key)
        ask[kSecReturnData as String] = true
        ask[kSecMatchLimit as String] = kSecMatchLimitOne
        var found: AnyObject?
        guard SecItemCopyMatching(ask as CFDictionary, &found) == errSecSuccess, let data = found as? Data else { return nil }
        return String(data: data, encoding: .utf8)
    }

    @discardableResult
    public func write(_ key: String, _ value: String?) -> Bool {
        guard let value, !value.isEmpty else {
            let status = SecItemDelete(query(key) as CFDictionary)
            return status == errSecSuccess || status == errSecItemNotFound
        }
        let data = Data(value.utf8)
        let changed = SecItemUpdate(query(key) as CFDictionary, [kSecValueData as String: data] as CFDictionary)
        if changed == errSecSuccess { return true }
        guard changed == errSecItemNotFound else { return false }
        var add = query(key)
        add[kSecValueData as String] = data
        // Automatic backups may run while the phone is locked.
        add[kSecAttrAccessible as String] = kSecAttrAccessibleAfterFirstUnlockThisDeviceOnly
        return SecItemAdd(add as CFDictionary, nil) == errSecSuccess
    }
}

/// For tests.
public final class MemorySecrets: SecretStore, @unchecked Sendable {
    private let lock = NSLock()
    private var values: [String: String] = [:]

    public init() {}

    public func read(_ key: String) -> String? {
        lock.lock()
        defer { lock.unlock() }
        return values[key]
    }

    @discardableResult
    public func write(_ key: String, _ value: String?) -> Bool {
        lock.lock()
        defer { lock.unlock() }
        values[key] = value
        return true
    }
}
