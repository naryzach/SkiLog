import Foundation
import CryptoKit
import Security

/// Lets the user accept one certificate they looked at, for a home server with a self-made one. Nothing else is trusted.
public enum PinnedTls {
    public static func fingerprint(_ certificate: Data) -> String {
        SHA256.hash(data: certificate).map { String(format: "%02X", $0) }.joined(separator: ":")
    }

    static func leaf(of trust: SecTrust) -> Data? {
        guard let chain = SecTrustCopyCertificateChain(trust) as? [SecCertificate], let leaf = chain.first else { return nil }
        return SecCertificateCopyData(leaf) as Data
    }

    /// Reads the fingerprint of the server's certificate. The connection is always broken off before anything is sent.
    public static func fetchFingerprint(of address: URL) async throws -> String {
        let look = CertificateLook()
        let config = URLSessionConfiguration.ephemeral
        config.timeoutIntervalForRequest = 15
        let session = URLSession(configuration: config, delegate: look, delegateQueue: nil)
        defer { session.invalidateAndCancel() }
        var request = URLRequest(url: address)
        request.httpMethod = "HEAD"
        _ = try? await session.data(for: request)
        guard let found = look.found else { throw BackupError.failed("The server's certificate could not be read.") }
        return found
    }
}

final class PinnedTlsDelegate: NSObject, URLSessionTaskDelegate, @unchecked Sendable {
    private let pinned: String
    private let origin: URL
    private let lock = NSLock()
    private var refused = false

    /// The certificate was the reason why the last connection failed.
    var refusedCertificate: Bool {
        lock.lock()
        defer { lock.unlock() }
        return refused
    }

    init(pinned: String, origin: URL) {
        self.pinned = pinned
        self.origin = origin
    }

    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        guard challenge.protectionSpace.authenticationMethod == NSURLAuthenticationMethodServerTrust,
              let trust = challenge.protectionSpace.serverTrust else {
            return completionHandler(.performDefaultHandling, nil)
        }
        if SecTrustEvaluateWithError(trust, nil) {
            return completionHandler(.useCredential, URLCredential(trust: trust))
        }
        if !pinned.isEmpty, let leaf = PinnedTls.leaf(of: trust), PinnedTls.fingerprint(leaf) == pinned.uppercased() {
            return completionHandler(.useCredential, URLCredential(trust: trust))
        }
        lock.lock()
        refused = true
        lock.unlock()
        completionHandler(.cancelAuthenticationChallenge, nil)
    }

    /// The password only goes to the server the user typed in, so a redirect to another one is not followed.
    func urlSession(
        _ session: URLSession,
        task: URLSessionTask,
        willPerformHTTPRedirection response: HTTPURLResponse,
        newRequest request: URLRequest,
        completionHandler: @escaping (URLRequest?) -> Void
    ) {
        let same = request.url?.host == origin.host && request.url?.port == origin.port && request.url?.scheme == origin.scheme
        completionHandler(same ? request : nil)
    }
}

private final class CertificateLook: NSObject, URLSessionDelegate, @unchecked Sendable {
    private let lock = NSLock()
    private var fingerprint: String?

    var found: String? {
        lock.lock()
        defer { lock.unlock() }
        return fingerprint
    }

    func urlSession(
        _ session: URLSession,
        didReceive challenge: URLAuthenticationChallenge,
        completionHandler: @escaping (URLSession.AuthChallengeDisposition, URLCredential?) -> Void
    ) {
        if let trust = challenge.protectionSpace.serverTrust, let leaf = PinnedTls.leaf(of: trust) {
            lock.lock()
            fingerprint = PinnedTls.fingerprint(leaf)
            lock.unlock()
        }
        completionHandler(.cancelAuthenticationChallenge, nil)
    }
}
