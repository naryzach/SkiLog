import XCTest
@testable import SkiLogKit

final class StorageTests: XCTestCase {
    private var folder: URL!

    override func setUpWithError() throws {
        folder = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
    }

    override func tearDown() { try? FileManager.default.removeItem(at: folder) }

    // MARK: - Helpers

    private func repository(_ name: String = "data") -> SkiLogRepository {
        SkiLogRepository(baseDirectory: folder.appendingPathComponent(name))
    }

    /// Three times up by lift and down on skis.
    private func track(startMs: Int64 = 1_767_000_000_000) -> Track {
        let b = TrackBuilder()
        var lat = 50.1163, alt = 1_500.0, t = startMs
        for _ in 0..<3 {
            for _ in 0..<120 {
                lat += 0.0000315; alt += 2.5; t += 1_000
                b.add(time: t, lat: lat, lon: -122.9535, altitude: alt, speed: 3.5, accuracy: 5)
            }
            for _ in 0..<20 {
                t += 1_000
                b.add(time: t, lat: lat, lon: -122.9535, altitude: alt, speed: 0.1, accuracy: 5)
            }
            for _ in 0..<90 {
                lat -= 0.000042; alt -= 300.0 / 90; t += 1_000
                b.add(time: t, lat: lat, lon: -122.9535, altitude: alt, speed: 12, accuracy: 5)
            }
            for _ in 0..<20 {
                t += 1_000
                b.add(time: t, lat: lat, lon: -122.9535, altitude: alt, speed: 0.1, accuracy: 5)
            }
        }
        return b.build()
    }

    private func date(_ ms: Int64) -> Date { Date(timeIntervalSince1970: Double(ms) / 1000) }

    private func session(_ id: String, _ track: Track, title: String = "") -> SkiSession {
        let a = Segmenter.analyze(track: track)
        return SkiSession(
            id: id, startTime: date(track.startTime), endTime: date(track.endTime), title: title, stats: a.stats, segments: a.segments
        )
    }

    private func photo(_ id: String, _ file: String) -> SkiPhoto {
        SkiPhoto(sessionId: id, fileName: file, takenAtMs: 1_767_000_100_000, lat: 50.1163, lon: -122.9535, alt: 1_500, caption: "")
    }

    // MARK: - The data file

    func testOneUnreadableDayDoesNotTakeTheOthersWithIt() throws {
        let t = track()
        let first = repository()
        first.saveSession(session("a", t), track: t)
        first.saveSession(session("b", track(startMs: t.endTime + 86_400_000)))
        let url = first.file.url
        var json = try XCTUnwrap(JSONSerialization.jsonObject(with: Data(contentsOf: url)) as? [String: Any])
        var days = try XCTUnwrap(json["sessions"] as? [[String: Any]])
        XCTAssertEqual(days.count, 2)
        days[0] = ["id": 7]
        json["sessions"] = days
        try JSONSerialization.data(withJSONObject: json).write(to: url)

        let again = repository()
        XCTAssertEqual(again.sessions.count, 1)
        // The file with the damaged day is kept for a rescue.
        let kept = try FileManager.default.contentsOfDirectory(atPath: url.deletingLastPathComponent().path).filter { $0.contains("partial") }
        XCTAssertEqual(kept.count, 1)
    }

    func testSettingsStayWithinTheirLimits() {
        let repo = repository()
        repo.updateSettings { $0.goalVerticalM = 1e300; $0.goalDays = -4; $0.seasonStartMonth = 99 }
        XCTAssertTrue((1...12).contains(repo.settings.seasonStartMonth))
        XCTAssertGreaterThanOrEqual(repo.settings.goalDays, 0)
        XCTAssertFalse(Units.height(m: repo.settings.goalVerticalM, system: .imperial).isEmpty)
    }

    // MARK: - The day that is being recorded

    private func snapshot(_ id: String, _ t: Track) -> InterruptedSnapshot {
        let a = Segmenter.analyze(track: t)
        return InterruptedSnapshot(
            sessionId: id, startTimeMs: t.startTime, lastFixAtMs: t.endTime, pausedMs: 0, sport: .ski,
            mountain: nil, stats: a.stats, segments: a.segments, batteryStart: 80
        )
    }

    func testARecordingSurvivesTheAppBeingClosed() {
        let t = track()
        let repo = repository()
        repo.saveInterrupted(snapshot("live", t), track: t)
        repo.flush()

        let again = repository()
        XCTAssertEqual(again.interrupted?.sessionId, "live")
        XCTAssertEqual(again.loadTrack(for: "live")?.count, t.count)
        again.finishDay(session("live", t), track: t)
        again.flush()

        let last = repository()
        XCTAssertNil(last.interrupted)
        XCTAssertEqual(last.sessions.map(\.id), ["live"])
        XCTAssertEqual(last.loadTrack(for: "live")?.count, t.count)
    }

    func testADroppedDayLeavesNothingBehind() {
        let t = track()
        let repo = repository()
        repo.saveInterrupted(snapshot("live", t), track: t)
        repo.flush()
        repo.discardDay(id: "live")
        repo.flush()

        let again = repository()
        XCTAssertNil(again.interrupted)
        XCTAssertTrue(again.sessions.isEmpty)
        XCTAssertNil(again.loadTrack(for: "live"))
    }

    func testDayCheck() {
        let none = SessionStats()
        XCTAssertFalse(DayCheck.isWorthKeeping(points: 5, stats: none, durationMs: 3_600_000, photos: 0, laps: 0))
        XCTAssertFalse(DayCheck.isWorthKeeping(points: 100, stats: none, durationMs: 100_000, photos: 0, laps: 0))
        XCTAssertTrue(DayCheck.isWorthKeeping(points: 700, stats: none, durationMs: 700_000, photos: 0, laps: 0))
        XCTAssertTrue(DayCheck.isWorthKeeping(points: 0, stats: none, durationMs: 0, photos: 1, laps: 0))
        XCTAssertTrue(DayCheck.isWorthKeeping(points: 100, stats: Segmenter.analyze(track: track()).stats, durationMs: 100_000, photos: 0, laps: 0))
    }

    // MARK: - Pictures

    func testPicturesGoWithTheirDay() throws {
        let t = track()
        let repo = repository()
        repo.saveSession(session("a", t), track: t)
        for name in ["one.jpg", "two.jpg"] {
            try Data("x".utf8).write(to: repo.photosDirectory.appendingPathComponent(name))
            repo.addPhoto(photo("a", name))
        }
        let files = { (try? FileManager.default.contentsOfDirectory(atPath: repo.photosDirectory.path))?.sorted() ?? [] }
        XCTAssertEqual(files(), ["one.jpg", "two.jpg"])
        repo.deletePhoto(id: try XCTUnwrap(repo.photos(for: "a").first { $0.fileName == "one.jpg" }).id)
        XCTAssertEqual(files(), ["two.jpg"])
        repo.deleteSession(id: "a")
        XCTAssertEqual(files(), [])
    }

    // MARK: - Backups

    func testRestoringTwiceAddsNothingTwice() throws {
        let t = track()
        let here = repository()
        here.saveSession(session("a", t, title: "First"), track: t)
        let zip = try DataManager.makeBackupZip(repository: here)

        let there = repository("other")
        let later = track(startMs: t.endTime + 86_400_000)
        there.saveSession(session("b", later, title: "Second"), track: later)
        XCTAssertEqual(try DataManager.importData(zip, fileName: "b.zip", mode: .merge, repository: there).added, 1)
        XCTAssertEqual(try DataManager.importData(zip, fileName: "b.zip", mode: .merge, repository: there).added, 0)
        XCTAssertEqual(Set(there.sessions.map(\.title)), ["First", "Second"])
        XCTAssertEqual(there.loadTrack(for: "a")?.count, t.count)

        _ = try DataManager.importData(zip, fileName: "b.zip", mode: .replace, repository: there)
        XCTAssertEqual(there.sessions.map(\.title), ["First"])
        XCTAssertNil(there.loadTrack(for: "b"))
    }

    func testADamagedBackupChangesNothing() throws {
        let t = track()
        let here = repository()
        here.saveSession(session("a", t), track: t)
        var zip = try DataManager.makeBackupZip(repository: here)
        // The first mention of the name is followed by the track itself. Damage elsewhere can hit a byte that nobody reads.
        let name = try XCTUnwrap(zip.range(of: Data("tracks/a.skt".utf8)))
        zip[name.upperBound + 12] ^= 0xFF
        let there = repository("other")
        there.saveSession(session("mine", t), track: t)
        XCTAssertThrowsError(try DataManager.importData(zip, fileName: "b.zip", mode: .replace, repository: there))
        XCTAssertThrowsError(try DataManager.importData(zip.prefix(zip.count / 2), fileName: "b.zip", mode: .replace, repository: there))
        XCTAssertEqual(there.sessions.map(\.id), ["mine"])
        XCTAssertNotNil(there.loadTrack(for: "mine"))
    }

    func testABackupOfTheAndroidAppIsRead() throws {
        let t = track()
        let here = repository()
        here.updateSettings { $0.units = .metric; $0.goalDays = 21 }
        here.saveSession(session("a", t, title: "Powder"), track: t)
        // The Android app writes the same file without the part that only this app reads.
        let entries = try ZipArchive.read(data: DataManager.makeBackupZip(repository: here)).filter { $0.name != "ios_data.json" }
        XCTAssertTrue(entries.contains { $0.name == "data.json" })
        let zip = try ZipArchive.write(entries: entries)

        let there = repository("other")
        let report = try DataManager.importData(zip, fileName: "skilog-backup.zip", mode: .replace, repository: there)
        XCTAssertEqual(report.added, 1)
        let day = try XCTUnwrap(there.sessions.first)
        XCTAssertEqual(day.title, "Powder")
        XCTAssertEqual(day.startTimeMs, t.startTime)
        XCTAssertEqual(day.stats.runCount, here.sessions[0].stats.runCount)
        XCTAssertEqual(day.segments.map(\.type), here.sessions[0].segments.map(\.type))
        XCTAssertEqual(there.loadTrack(for: day.id)?.count, t.count)
        XCTAssertEqual(there.settings.units, .metric)
        XCTAssertEqual(there.settings.goalDays, 21)
    }

    func testNamesOfBackups() throws {
        let day = Date(timeIntervalSince1970: 1_767_000_000)
        let name = BackupNames.forDate(day)
        XCTAssertTrue(BackupNames.isBackup(name))
        XCTAssertEqual(BackupNames.date(of: name), day)
        XCTAssertFalse(BackupNames.isBackup(BackupNames.unfinished(name)))
        XCTAssertTrue(BackupNames.isUnfinished(BackupNames.unfinished(name)))
        XCTAssertFalse(BackupNames.isBackup("notes.zip"))
    }

    func testTheListOfAWebDavServer() {
        let xml = """
        <?xml version="1.0"?><d:multistatus xmlns:d="DAV:">
        <d:response><d:href>/skilog/</d:href><d:propstat><d:prop><d:resourcetype><d:collection/></d:resourcetype></d:prop></d:propstat></d:response>
        <d:response><d:href>/skilog/skilog-backup-20260102-030405.zip</d:href><d:propstat><d:prop><d:getcontentlength>1234</d:getcontentlength><d:resourcetype/></d:prop></d:propstat></d:response>
        <d:response><d:href>/skilog/my%20file.txt</d:href><d:propstat><d:prop><d:getcontentlength>5</d:getcontentlength></d:prop></d:propstat></d:response>
        </d:multistatus>
        """
        XCTAssertEqual(WebDavList.parse(Data(xml.utf8)), [
            BackupFile(name: "skilog-backup-20260102-030405.zip", sizeBytes: 1234), BackupFile(name: "my file.txt", sizeBytes: 5)
        ])
    }

    func testOnlyEncryptedServersAreAccepted() throws {
        XCTAssertThrowsError(try WebDavDestination.parse("http://nas.local/backups"))
        XCTAssertThrowsError(try WebDavDestination.parse("  "))
        XCTAssertEqual(try WebDavDestination.parse("nas.local:5006/backups/").absoluteString, "https://nas.local:5006/backups")
    }

    func testBackupServiceSavesPrunesAndRestores() async throws {
        let place = folder.appendingPathComponent("nas")
        try FileManager.default.createDirectory(at: place, withIntermediateDirectories: true)
        let t = track()
        let repo = repository()
        repo.saveSession(session("a", t), track: t)
        repo.updateBackupSettings { $0.target = .folder; $0.folderPath = place.path; $0.folderLabel = "NAS"; $0.keepLast = 2; $0.auto = .daily }
        let service = BackupService(repository: repo, secrets: MemorySecrets())
        let start = Date(timeIntervalSince1970: 1_767_100_000)
        for hour in 0..<3 { _ = try await service.run(now: start.addingTimeInterval(Double(hour) * 3_600)) }
        let names = try await service.list().map(\.name)
        XCTAssertEqual(names, [2, 1].map { BackupNames.forDate(start.addingTimeInterval(Double($0) * 3_600)) })
        XCTAssertTrue(repo.backupSettings.lastBackupOk)

        // Nothing is new, so the automatic one has nothing to do. After a change it does.
        let same = try await service.run(onlyIfChanged: true, now: start.addingTimeInterval(90_000))
        XCTAssertEqual(same, .unchanged)
        repo.updateSessionDetails(id: "a", title: "New", notes: "", rating: 3, conditions: "")
        let changed = try await service.run(onlyIfChanged: true, now: start.addingTimeInterval(95_000))
        XCTAssertNotEqual(changed, .unchanged)

        repo.deleteSession(id: "a")
        let backups = try await service.list()
        let report = try await service.restore(try XCTUnwrap(backups.first), mode: .merge)
        XCTAssertEqual(report.added, 1)
        XCTAssertEqual(repo.sessions.first?.title, "New")
        XCTAssertNotNil(repo.loadTrack(for: "a"))

        try FileManager.default.removeItem(at: place)
        do {
            _ = try await service.run()
            XCTFail("There is no folder any more")
        } catch {}
        XCTAssertFalse(repo.backupSettings.lastBackupOk)
        XCTAssertFalse(repo.backupSettings.lastBackupMessage.isEmpty)
    }

    func testWhenAnAutomaticBackupIsDue() {
        let t = track()
        let days = [session("a", t)]
        var s = BackupSettings()
        let now = t.endTime + 10_000
        XCTAssertFalse(BackupService.isDue(s, days: days, nowMs: now))
        s.target = .folder
        s.folderPath = "/x"
        XCTAssertFalse(BackupService.isDue(s, days: days, nowMs: now))
        s.auto = .afterDay
        XCTAssertTrue(BackupService.isDue(s, days: days, nowMs: now))
        XCTAssertFalse(BackupService.isDue(s, days: [], nowMs: now))
        s.lastBackupAt = now
        s.lastBackupOk = true
        XCTAssertFalse(BackupService.isDue(s, days: days, nowMs: now + 1_000))
        s.lastBackupOk = false
        XCTAssertFalse(BackupService.isDue(s, days: days, nowMs: now + 60_000))
        XCTAssertTrue(BackupService.isDue(s, days: days, nowMs: now + 3_600_000))
        s.lastBackupOk = true
        s.auto = .daily
        XCTAssertFalse(BackupService.isDue(s, days: days, nowMs: now + 3_600_000))
        XCTAssertTrue(BackupService.isDue(s, days: days, nowMs: now + 86_400_000))
        // The clock was set back.
        XCTAssertTrue(BackupService.isDue(s, days: days, nowMs: now - 1_000))
    }

    func testAnOldPasswordMovesToTheKeychain() throws {
        let repo = repository()
        repo.updateBackupSettings { $0.webDavPassword = "pretend" }
        let secrets = MemorySecrets()
        let service = BackupService(repository: repo, secrets: secrets)
        XCTAssertEqual(service.password, "pretend")
        repo.flush()
        XCTAssertFalse(try String(contentsOf: repo.file.url, encoding: .utf8).contains("pretend"))
    }

    // MARK: - Files from elsewhere

    func testStrangeNumbersInAGpxFileDoNoHarm() throws {
        let points = (0..<40).map { i in
            "<trkpt lat=\"\(i == 5 ? "1e400" : "50.\(1000 + i)")\" lon=\"-122.9\"><ele>\(i == 7 ? "nan" : i == 8 ? "1e300" : "1500")</ele><time>2026-01-02T03:\(String(format: "%02d", i)):00Z</time></trkpt>"
        }.joined()
        let gpx = "<gpx><trk><name>=1+1</name><trkseg>\(points)</trkseg></trk></gpx>"
        let repo = repository()
        _ = try? DataManager.importData(Data(gpx.utf8), fileName: "x.gpx", mode: .merge, repository: repo)
        for day in repo.sessions {
            XCTAssertTrue(day.stats.verticalM.isFinite)
            XCTAssertNotNil(repo.loadTrack(for: day.id))
        }
        XCTAssertFalse(String(decoding: DataManager.daysCsv(repository: repo, units: .metric), as: UTF8.self).contains("\n=1+1"))
    }
}
