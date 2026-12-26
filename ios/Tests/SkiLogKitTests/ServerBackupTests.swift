import XCTest
@testable import SkiLogKit

/// Backups to a real WebDAV server on this computer.
final class ServerBackupTests: XCTestCase {
    private static var server: TestServer?
    private var file = URL(fileURLWithPath: "/")

    override func setUpWithError() throws {
        if Self.server == nil { Self.server = try TestServer() }
        file = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString + ".zip")
        try Data(repeating: 7, count: 3_000_000).write(to: file)
    }

    override func tearDown() { try? FileManager.default.removeItem(at: file) }

    override class func tearDown() {
        server?.stop()
        server = nil
    }

    private func server() throws -> TestServer { try XCTUnwrap(Self.server) }

    private func place(_ folder: String, password: String = TestServer.password, trusted: String? = nil) async throws -> WebDavDestination {
        let address = try server().address
        let seen: String
        if let trusted { seen = trusted } else { seen = try await PinnedTls.fetchFingerprint(of: try WebDavDestination.parse(address)) }
        return try WebDavDestination(address: address, user: TestServer.username, password: password, folder: folder, trustedCertSha256: seen)
    }

    private func problem(_ work: () async throws -> Void) async -> BackupError? {
        do {
            try await work()
            return nil
        } catch {
            return error as? BackupError
        }
    }

    func testABackupThereAndBackAgain() async throws {
        let nas = try await place("apps/Ski Log")
        try await nas.check()
        XCTAssertEqual(try server().files(in: "apps/Ski Log"), [])
        let name = BackupNames.forDate(Date())
        try await nas.upload(file, as: name)
        XCTAssertEqual(try server().files(in: "apps/Ski Log"), [name])
        let list = try await nas.list()
        XCTAssertEqual(list.map(\.name), [name])
        XCTAssertEqual(list.first?.sizeBytes, 3_000_000)
        try await nas.delete(try XCTUnwrap(list.first))
        XCTAssertEqual(try server().files(in: "apps/Ski Log"), [])
    }

    func testServersThatCanNotRenameOrTakeNoHiddenNames() async throws {
        for folder in ["no-move", "no-hidden"] {
            let name = BackupNames.forDate(Date())
            try await place(folder).upload(file, as: name)
            XCTAssertEqual(try server().files(in: folder), [name], folder)
        }
    }

    func testWhatBrokeOffEarlierIsClearedAway() async throws {
        let folder = try server().root.appendingPathComponent("left", isDirectory: true)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        let old = BackupNames.unfinished(BackupNames.forDate(Date(timeIntervalSince1970: 1_700_000_000)))
        for name in [old, "holiday.zip"] { try Data("x".utf8).write(to: folder.appendingPathComponent(name)) }
        let name = BackupNames.forDate(Date())
        try await place("left").upload(file, as: name)
        XCTAssertEqual(try server().files(in: "left"), ["holiday.zip", name].sorted())
    }

    func testWhoIsNotTrusted() async throws {
        let stranger = try await place("a", trusted: "")
        let certificate = await problem { try await stranger.check() }
        guard case .certificate? = certificate else { return XCTFail("\(String(describing: certificate))") }
        let guest = try await place("a", password: "no")
        let password = await problem { try await guest.check() }
        guard case .signIn? = password else { return XCTFail("\(String(describing: password))") }
        XCTAssertEqual(try server().files(in: "a"), [])
    }
}
