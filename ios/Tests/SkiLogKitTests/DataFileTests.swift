import XCTest
@testable import SkiLogKit

final class DataFileTests: XCTestCase {
    private var folder: URL!
    private var url: URL { folder.appendingPathComponent("data.json") }

    override func setUpWithError() throws {
        folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDownWithError() throws { try FileManager.default.removeItem(at: folder) }

    private func decode(_ data: Data) throws -> [Int] { try JSONDecoder().decode([Int].self, from: data) }
    private func stored() throws -> [Int] { try decode(Data(contentsOf: url)) }
    private var damagedFiles: [String] {
        ((try? FileManager.default.contentsOfDirectory(atPath: folder.path)) ?? []).filter { $0.contains("damaged") }
    }

    func testNoFileIsAnEmptyStartAndNoProblem() {
        let file = DataFile(url: url)
        XCTAssertNil(file.load(decode))
        XCTAssertNil(file.problem)
        XCTAssertFalse(file.isBlocked)
    }

    func testDamagedFileIsKeptAndTheCopyIsUsed() throws {
        let first = DataFile(url: url)
        first.save { try JSONEncoder().encode([1, 2]) }
        XCTAssertEqual(DataFile(url: url).load(decode), [1, 2]) // A good start makes the copy.
        try Data("[1, 2".utf8).write(to: url)

        let file = DataFile(url: url)
        XCTAssertEqual(file.load(decode), [1, 2])
        XCTAssertEqual(damagedFiles.count, 1)
        XCTAssertEqual(file.problem, .restoredFromCopy(damagedFile: damagedFiles[0]))
        file.save { try JSONEncoder().encode([3]) }
        XCTAssertEqual(try stored(), [3])
    }

    func testDamagedFileWithoutCopyIsKept() throws {
        try Data("nonsense".utf8).write(to: url)
        let file = DataFile(url: url)
        XCTAssertNil(file.load(decode))
        XCTAssertEqual(damagedFiles.count, 1)
        XCTAssertEqual(try String(contentsOf: folder.appendingPathComponent(damagedFiles[0]), encoding: .utf8), "nonsense")
    }

    func testUnreadableFileIsNeverWrittenOver() throws {
        // A folder in place of the file is there, but cannot be read. It works for every user, root included.
        try FileManager.default.createDirectory(at: url, withIntermediateDirectories: false)
        let file = DataFile(url: url)
        XCTAssertNil(file.load(decode))
        XCTAssertEqual(file.problem, .unreadable)
        file.save { Data("[]".utf8) }
        file.flush()
        var isFolder: ObjCBool = false
        XCTAssertTrue(FileManager.default.fileExists(atPath: url.path, isDirectory: &isFolder) && isFolder.boolValue)
    }

    func testOnlyTheNewestStateIsWritten() throws {
        let file = DataFile(url: url, delay: 60)
        var made = 0
        for n in 1...50 {
            file.save {
                made += 1
                return try JSONEncoder().encode([n])
            }
        }
        XCTAssertFalse(FileManager.default.fileExists(atPath: url.path))
        file.flush()
        XCTAssertEqual(try stored(), [50])
        XCTAssertEqual(made, 1)
    }

    func testDelayedSaveHappensByItself() throws {
        let file = DataFile(url: url, delay: 0.05)
        file.save { try JSONEncoder().encode([7]) }
        let written = expectation(for: NSPredicate { _, _ in FileManager.default.fileExists(atPath: self.url.path) }, evaluatedWith: nil)
        wait(for: [written], timeout: 5)
        XCTAssertEqual(try stored(), [7])
    }

    func testFailedSaveIsReportedAndTriedAgain() throws {
        struct Full: Error {}
        let file = DataFile(url: url)
        var isFull = true
        file.save {
            if isFull { throw Full() }
            return Data("[4]".utf8)
        }
        guard case .saveFailed = file.problem else { return XCTFail("No problem was reported") }
        isFull = false
        file.flush()
        XCTAssertEqual(try stored(), [4])
        XCTAssertNil(file.problem)
    }
}
