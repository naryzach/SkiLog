import Foundation

/// A WebDAV server such as SFTPGo, Nextcloud or a NAS. Only over https, because the password goes with every request.
public final class WebDavDestination: BackupDestination, @unchecked Sendable {
    public let address: URL
    private let folder: [String]
    private let authorization: String
    private let tls: PinnedTlsDelegate
    private let session: URLSession

    public init(address: String, user: String, password: String, folder: String, trustedCertSha256: String = "") throws {
        self.address = try Self.parse(address)
        self.folder = folder.split(separator: "/")
            .map { $0.trimmingCharacters(in: .whitespaces) }
            .filter { !$0.isEmpty && $0 != "." && $0 != ".." }
        authorization = "Basic " + Data("\(user):\(password)".utf8).base64EncodedString()
        tls = PinnedTlsDelegate(pinned: trustedCertSha256, origin: self.address)
        let config = URLSessionConfiguration.ephemeral
        // Without an answer for a minute it gives up. A big backup over a slow line may still take as long as it needs.
        config.timeoutIntervalForRequest = 60
        config.timeoutIntervalForResource = 6 * 3600
        config.httpCookieStorage = nil
        session = URLSession(configuration: config, delegate: tls, delegateQueue: nil)
    }

    deinit { session.finishTasksAndInvalidate() }

    public var label: String { ([address.host ?? address.absoluteString] + folder).joined(separator: "/") }

    public static func parse(_ raw: String) throws -> URL {
        let text = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        guard !text.isEmpty else { throw BackupError.failed("Enter the address of the server.") }
        let full = text.contains("://") ? text : "https://\(text)"
        guard var parts = URLComponents(string: full), let host = parts.host, !host.isEmpty else {
            throw BackupError.failed("That isn't a server address. It looks like https://nas.example.com:8443.")
        }
        guard parts.scheme?.lowercased() == "https" else {
            throw BackupError.failed("The address must start with https://, so that your password can't be read on the way.")
        }
        parts.scheme = "https"
        parts.user = nil
        parts.password = nil
        parts.query = nil
        parts.fragment = nil
        while parts.path.hasSuffix("/") { parts.path.removeLast() }
        guard let url = parts.url else { throw BackupError.failed("That isn't a server address.") }
        return url
    }

    // MARK: - Requests

    private func url(_ path: [String], isFolder: Bool) -> URL {
        var url = address
        for part in path { url.appendPathComponent(part, isDirectory: false) }
        guard isFolder else { return url }
        return URL(string: url.absoluteString + "/") ?? url
    }

    private func request(_ method: String, _ url: URL) -> URLRequest {
        var request = URLRequest(url: url)
        request.httpMethod = method
        request.setValue(authorization, forHTTPHeaderField: "Authorization")
        return request
    }

    private func readable(_ error: Error) -> Error {
        if error is BackupError || error is CancellationError { return error }
        if tls.refusedCertificate {
            return BackupError.certificate("Nobody vouches for the certificate of \(address.host ?? "the server").")
        }
        guard let problem = error as? URLError else { return BackupError.failed(error.localizedDescription) }
        let host = address.host ?? "the server"
        switch problem.code {
        case .cancelled: return CancellationError()
        case .notConnectedToInternet: return BackupError.failed("The phone is offline.")
        case .cannotFindHost, .dnsLookupFailed: return BackupError.failed("There is no server called \(host). Check the address, and the VPN if it needs one.")
        case .cannotConnectToHost: return BackupError.failed("\(host) doesn't answer. Check the port, and the VPN if it needs one.")
        case .timedOut: return BackupError.failed("\(host) took too long to answer.")
        case .networkConnectionLost: return BackupError.failed("The connection to \(host) broke off.")
        default: return BackupError.failed(problem.localizedDescription)
        }
    }

    private func check(_ response: URLResponse, ok: Set<Int>) throws {
        guard let code = (response as? HTTPURLResponse)?.statusCode else { throw BackupError.failed("The server gave no proper answer.") }
        if ok.contains(code) { return }
        switch code {
        case 401: throw BackupError.signIn("The server didn't accept the user name or password.")
        case 403: throw BackupError.signIn("This user may not write to that folder.")
        case 404, 409: throw BackupError.failed("The server doesn't know that address. Check the part after the server name.")
        case 405: throw BackupError.failed("There is no WebDAV at that address.")
        case 413: throw BackupError.failed("The backup is bigger than the server allows.")
        case 507: throw BackupError.failed("The server is full.")
        default: throw BackupError.failed("The server answered with error \(code).")
        }
    }

    private static let written: Set<Int> = [200, 201, 204]
    private static let refused = Set(400..<500)
    private static let anyAnswer = Set(200..<600)

    @discardableResult
    private func send(_ request: URLRequest, ok: Set<Int>) async throws -> (data: Data, code: Int) {
        do {
            let (data, response) = try await session.data(for: request)
            try check(response, ok: ok)
            return (data, (response as? HTTPURLResponse)?.statusCode ?? 0)
        } catch { throw readable(error) }
    }

    @discardableResult
    private func put(_ file: URL, _ target: URL, ok: Set<Int>) async throws -> Int {
        do {
            var message = request("PUT", target)
            message.setValue("application/zip", forHTTPHeaderField: "Content-Type")
            let (_, response) = try await session.upload(for: message, fromFile: file)
            try check(response, ok: ok)
            return (response as? HTTPURLResponse)?.statusCode ?? 0
        } catch { throw readable(error) }
    }

    private func makeFolder() async throws {
        guard !folder.isEmpty else { return }
        for depth in 1...folder.count {
            // 405 means that it is there already. Some servers answer with 409 or a redirect for that.
            try await send(request("MKCOL", url(Array(folder.prefix(depth)), isFolder: true)), ok: [200, 201, 204, 301, 302, 405])
        }
    }

    // MARK: - BackupDestination

    public func check() async throws {
        _ = try await files(in: [], depth: "0")
        try await makeFolder()
        let probe = url(folder + [".skilog-write-test"], isFolder: false)
        var write = request("PUT", probe)
        write.httpBody = Data("ok".utf8)
        try await send(write, ok: [200, 201, 204])
        _ = try? await send(request("DELETE", probe), ok: [200, 202, 204, 404])
    }

    public func upload(_ file: URL, as name: String) async throws {
        try await makeFolder()
        let part = url(folder + [BackupNames.unfinished(name)], isFolder: false)
        let target = url(folder + [name], isFolder: false)
        // The backup gets its real name only when all of it has arrived. An upload that breaks off ends here.
        var isDone = false
        if Self.written.contains(try await put(file, part, ok: Self.written.union(Self.refused))) {
            var move = request("MOVE", part)
            move.setValue(target.absoluteString, forHTTPHeaderField: "Destination")
            move.setValue("T", forHTTPHeaderField: "Overwrite")
            isDone = Self.written.contains(try await send(move, ok: Self.anyAnswer).code)
        }
        if !isDone {
            // Some servers don't take such a name, and some can't rename, for example behind a proxy that changes their address.
            _ = try? await send(request("DELETE", part), ok: [200, 202, 204, 404])
            try await put(file, target, ok: Self.written)
        }
        // What broke off earlier is of no use to anyone.
        for old in (try? await files(in: folder, depth: "1")) ?? [] where BackupNames.isUnfinished(old.name) {
            _ = try? await send(request("DELETE", url(folder + [old.name], isFolder: false)), ok: [200, 202, 204, 404])
        }
    }

    public func list() async throws -> [BackupFile] {
        try await files(in: folder, depth: "1").filter { BackupNames.isBackup($0.name) }.sorted { $0.name > $1.name }
    }

    private func files(in path: [String], depth: String) async throws -> [BackupFile] {
        var ask = request("PROPFIND", url(path, isFolder: true))
        ask.setValue(depth, forHTTPHeaderField: "Depth")
        ask.setValue("application/xml", forHTTPHeaderField: "Content-Type")
        ask.httpBody = Data("""
        <?xml version="1.0" encoding="utf-8"?><d:propfind xmlns:d="DAV:"><d:prop><d:getcontentlength/><d:resourcetype/></d:prop></d:propfind>
        """.utf8)
        do {
            let (data, response) = try await session.data(for: ask)
            // Before the first backup the folder isn't there yet.
            if !path.isEmpty, (response as? HTTPURLResponse)?.statusCode == 404 { return [] }
            try check(response, ok: [207])
            return WebDavList.parse(data)
        } catch { throw readable(error) }
    }

    public func download(_ backup: BackupFile, to file: URL) async throws {
        guard BackupNames.isBackup(backup.name) else { throw BackupError.failed("That is not a backup.") }
        do {
            let (temporary, response) = try await session.download(for: request("GET", url(folder + [backup.name], isFolder: false)))
            defer { try? FileManager.default.removeItem(at: temporary) }
            try check(response, ok: [200])
            try? FileManager.default.removeItem(at: file)
            try FileManager.default.moveItem(at: temporary, to: file)
        } catch { throw readable(error) }
    }

    public func delete(_ backup: BackupFile) async throws {
        guard BackupNames.isBackup(backup.name) else { return }
        try await send(request("DELETE", url(folder + [backup.name], isFolder: false)), ok: [200, 202, 204, 404])
    }
}

/// Reads the list of files a WebDAV server answers with.
enum WebDavList {
    static func parse(_ data: Data) -> [BackupFile] {
        let reader = Reader()
        let xml = XMLParser(data: data)
        xml.shouldProcessNamespaces = true
        xml.delegate = reader
        xml.parse()
        return reader.files
    }

    private final class Reader: NSObject, XMLParserDelegate {
        var files: [BackupFile] = []
        private var text = ""
        private var href = ""
        private var size: Int64 = 0
        private var isFolder = false

        func parser(_ parser: XMLParser, didStartElement name: String, namespaceURI: String?, qualifiedName: String?, attributes: [String: String]) {
            text = ""
            if name == "response" { href = ""; size = 0; isFolder = false }
            if name == "collection" { isFolder = true }
        }

        func parser(_ parser: XMLParser, foundCharacters string: String) { text += string }

        func parser(_ parser: XMLParser, didEndElement name: String, namespaceURI: String?, qualifiedName: String?) {
            let value = text.trimmingCharacters(in: .whitespacesAndNewlines)
            text = ""
            switch name {
            case "href": href = value
            case "getcontentlength": size = Int64(value) ?? 0
            case "response":
                let last = href.split(separator: "/").last.map(String.init) ?? ""
                let file = last.removingPercentEncoding ?? last
                if !isFolder, !file.isEmpty, !file.contains("/") { files.append(BackupFile(name: file, sizeBytes: size)) }
            default: break
            }
        }
    }
}
