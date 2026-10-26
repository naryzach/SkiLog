import XCTest
@testable import SkiLogKit

final class SkiLogTests: XCTestCase {
    func testUnitConversionsImperial() {
        // 10 m/s ~ 22.37 mph
        let speedVal = Units.speedValue(mps: 10.0, system: .imperial)
        XCTAssertEqual(speedVal, 22.369, accuracy: 0.05)

        // 1000 m ~ 3280.84 ft
        let heightVal = Units.heightValue(m: 1000.0, system: .imperial)
        XCTAssertEqual(heightVal, 3280.84, accuracy: 0.1)

        // 1609.344 m = 1.0 mile
        let distVal = Units.distanceValue(m: 1609.344, system: .imperial)
        XCTAssertEqual(distVal, 1.0, accuracy: 0.001)

        // Duration 3661000 ms = 1h 01m
        let durationStr = Units.duration(ms: 3_661_000)
        XCTAssertEqual(durationStr, "1h 01m")
    }

    func testUnitConversionsMetric() {
        // 10 m/s = 36 km/h
        let speedVal = Units.speedValue(mps: 10.0, system: .metric)
        XCTAssertEqual(speedVal, 36.0, accuracy: 0.01)

        // 1000 m = 1000 m
        let heightVal = Units.heightValue(m: 1000.0, system: .metric)
        XCTAssertEqual(heightVal, 1000.0, accuracy: 0.01)

        // 5000 m = 5.0 km
        let distVal = Units.distanceValue(m: 5000.0, system: .metric)
        XCTAssertEqual(distVal, 5.0, accuracy: 0.01)
    }

    func testGeoDistance() {
        // Whistler lat/lon to Vancouver approx 90 km
        let d = Geo.distance(lat1: 50.1163, lon1: -122.9535, lat2: 49.2827, lon2: -123.1207)
        XCTAssertGreaterThan(d, 80_000)
        XCTAssertLessThan(d, 110_000)
    }

    func testSeasonAnalyticsSummary() {
        let sessions = SkiLogRepository.seedSessions()
        let summary = SeasonAnalytics.computeSummary(sessions: sessions)

        XCTAssertEqual(summary.totalDays, 3)
        XCTAssertGreaterThan(summary.totalVerticalM, 20_000)
        XCTAssertGreaterThan(summary.totalRuns, 40)
        XCTAssertEqual(summary.mountainsVisited, 3)

        let breakdown = SeasonAnalytics.mountainBreakdown(sessions: sessions)
        XCTAssertEqual(breakdown.count, 3)
    }

    func testRepositoryCRUD() {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let repo = SkiLogRepository(baseDirectory: tempDir)

        XCTAssertFalse(repo.sessions.isEmpty)
        let initialCount = repo.sessions.count

        let newSession = SkiSession(
            startTime: Date(),
            title: "Test Afternoon Laps",
            notes: "Testing session"
        )
        repo.saveSession(newSession)
        XCTAssertEqual(repo.sessions.count, initialCount + 1)

        repo.deleteSession(id: newSession.id)
        XCTAssertEqual(repo.sessions.count, initialCount)

        try? FileManager.default.removeItem(at: tempDir)
    }
}
