import Foundation
import XCTest

/// The WebDAV server of `Tests/webdav_server.py`, on this computer only, with a certificate that nobody vouches for.
final class TestServer {
    static let username = "test"
    static let password = "test-only"

    let port: Int
    let root: URL
    private let process = Process()

    var address: String { "https://127.0.0.1:\(port)" }

    init(file: String = #filePath) throws {
        let script = URL(fileURLWithPath: file).deletingLastPathComponent().deletingLastPathComponent()
            .appendingPathComponent("webdav_server.py")
        root = FileManager.default.temporaryDirectory.appendingPathComponent("webdav-\(UUID().uuidString)", isDirectory: true)
        process.executableURL = URL(fileURLWithPath: "/usr/bin/env")
        process.arguments = ["python3", script.path, root.path]
        let output = Pipe()
        process.standardOutput = output
        process.standardError = FileHandle.nullDevice
        try process.run()
        // It prints its port as soon as it listens.
        let line = String(decoding: output.fileHandleForReading.availableData, as: UTF8.self)
        port = try XCTUnwrap(Int(line.trimmingCharacters(in: .whitespacesAndNewlines)), "The test server did not start")
    }

    func stop() {
        process.terminate()
        process.waitUntilExit()
        try? FileManager.default.removeItem(at: root)
    }

    func files(in folder: String) -> [String] {
        ((try? FileManager.default.contentsOfDirectory(atPath: root.appendingPathComponent(folder).path)) ?? []).sorted()
    }
}
