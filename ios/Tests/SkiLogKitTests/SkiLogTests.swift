import XCTest
@testable import SkiLogKit

final class SkiLogTests: XCTestCase {

    // MARK: - Helpers

    /// Builds a synthetic ski day with realistic lift rides, runs, and a rest.
    private func makeSyntheticDay(
        baseTimeMs: Int64 = 1_700_000_000_000,
        startLat: Double = 50.1163,
        startLon: Double = -122.9535,
        cycles: Int = 2,
        dropM: Double = 300.0
    ) -> Track {
        let b = TrackBuilder()
        var t = baseTimeMs
        var lat = startLat
        var lon = startLon
        var alt = 1500.0

        for c in 0..<cycles {
            // Brief stand at bottom (20s)
            for _ in 0..<20 {
                b.add(time: t, lat: lat, lon: lon, altitude: alt, speed: 0.1, accuracy: 5.0)
                t += 1000
            }
            // Lift ride up (120s at 3.5 m/s, climbing dropM)
            let liftSteps = 120
            for s in 0..<liftSteps {
                lat += 0.0000315
                alt = 1500.0 + dropM * Double(s + 1) / Double(liftSteps)
                b.add(time: t, lat: lat, lon: lon, altitude: alt, speed: 3.5, accuracy: 5.0)
                t += 1000
            }
            // Brief pause at top (20s)
            for _ in 0..<20 {
                b.add(time: t, lat: lat, lon: lon, altitude: alt, speed: 0.1, accuracy: 5.0)
                t += 1000
            }
            // Run down (90s weaving with varying speed 8..16 m/s)
            let runSteps = 90
            for s in 0..<runSteps {
                let frac = Double(s + 1) / Double(runSteps)
                let spd = 12.0 + 4.0 * sin(Double(s) * 0.35 + Double(c))
                lat -= 0.000042
                lon += 0.00006 * sin(Double(s) * 0.4)
                alt = (1500.0 + dropM) - dropM * frac
                b.add(time: t, lat: lat, lon: lon, altitude: alt, speed: spd, accuracy: 5.0, bearingDeg: 180.0, g: Float(1.1 + 0.5 * abs(sin(Double(s) * 0.3))), satellites: 11)
                t += 1000
            }
        }
        // Final rest (25s)
        for _ in 0..<25 {
            b.add(time: t, lat: lat, lon: lon, altitude: alt, speed: 0.0, accuracy: 5.0)
            t += 1000
        }
        return b.build()
    }

    // MARK: - Units & Geo

    func testUnitsFormattingAndConversions() {
        XCTAssertEqual(Units.speedValue(mps: 10.0, system: .imperial), 22.369, accuracy: 0.05)
        XCTAssertEqual(Units.speedValue(mps: 10.0, system: .metric), 36.0, accuracy: 0.01)
        XCTAssertEqual(Units.heightValue(m: 1000.0, system: .imperial), 3280.84, accuracy: 0.1)
        XCTAssertEqual(Units.distanceValue(m: 1609.344, system: .imperial), 1.0, accuracy: 0.001)
        XCTAssertEqual(Units.duration(ms: 3_661_000), "1h 01m")
        XCTAssertEqual(Units.clock(ms: 3_665_000), "1:01:05")
        XCTAssertEqual(Units.clock(ms: 309_000), "5:09")
        XCTAssertEqual(Units.lapTime(ms: 41_374), "41.37")
        XCTAssertEqual(Units.lapTime(ms: 72_370), "1:12.37")
        XCTAssertEqual(Units.lapDelta(ms: 420), "+0.42 s")
        XCTAssertEqual(Units.lapDelta(ms: -1300), "-1.30 s")
    }

    func testGeoDistance() {
        let d = Geo.distance(lat1: 50.1163, lon1: -122.9535, lat2: 49.2827, lon2: -123.1207)
        XCTAssertGreaterThan(d, 80_000)
        XCTAssertLessThan(d, 110_000)
    }

    // MARK: - AltitudeFuser

    func testAltitudeFuserSmoothBarometerAndGpsPull() {
        let fuser = AltitudeFuser()
        // At 1013.25 hPa, standard altitude = 0m. GPS says 2000m -> offset = 2000m
        let a0 = fuser.fuse(timeMs: 0, pressureHpa: 1013.25, gpsAlt: 2000.0, gpsVerticalAccuracy: 5.0)
        XCTAssertEqual(a0, 2000.0, accuracy: 0.5)

        // Pressure drops slightly (~8.3m climb); GPS noisy spike +6m should only gently pull offset
        let a1 = fuser.fuse(timeMs: 1_000, pressureHpa: 1012.25, gpsAlt: 2014.0, gpsVerticalAccuracy: 5.0)
        XCTAssertGreaterThan(a1, 2005.0)
        XCTAssertLessThan(a1, 2012.0)
        XCTAssertFalse(fuser.barometerIgnored)
    }

    func testAltitudeFuserDisagreementTriggersDistrust() {
        let fuser = AltitudeFuser()
        _ = fuser.fuse(timeMs: 0, pressureHpa: 900.0, gpsAlt: 1000.0, gpsVerticalAccuracy: 5.0)
        // Barometer stays stuck at 900 hPa while GPS climbs 60m three times within 10 minutes
        _ = fuser.fuse(timeMs: 60_000, pressureHpa: 900.0, gpsAlt: 1060.0, gpsVerticalAccuracy: 5.0)
        _ = fuser.fuse(timeMs: 120_000, pressureHpa: 900.0, gpsAlt: 1120.0, gpsVerticalAccuracy: 5.0)
        let a3 = fuser.fuse(timeMs: 180_000, pressureHpa: 900.0, gpsAlt: 1180.0, gpsVerticalAccuracy: 5.0)
        XCTAssertEqual(a3, 1180.0, accuracy: 0.01)
        XCTAssertTrue(fuser.barometerIgnored)
    }

    // MARK: - Segmenter

    func testSegmenterDetectsRunsLiftsAndRests() {
        let track = makeSyntheticDay(cycles: 2, dropM: 300.0)
        let analysis = Segmenter.analyze(track: track, cfg: .forSensitivity(.normal))
        XCTAssertEqual(analysis.stats.runCount, 2)
        XCTAssertEqual(analysis.stats.liftCount, 2)
        XCTAssertEqual(analysis.stats.verticalM, 600.0, accuracy: 45.0)
        XCTAssertGreaterThan(analysis.stats.topSpeed, 12.0)
        XCTAssertTrue(analysis.hasAltitude)
    }

    func testSegmenterSensitivityLevels() {
        // A small 15m run should count under HIGH, not LOW
        let smallTrack = makeSyntheticDay(cycles: 1, dropM: 15.0)
        let high = Segmenter.analyze(track: smallTrack, cfg: .forSensitivity(.high))
        let low = Segmenter.analyze(track: smallTrack, cfg: .forSensitivity(.low))
        XCTAssertGreaterThanOrEqual(high.stats.runCount, 1)
        XCTAssertEqual(low.stats.runCount, 0)
    }

    func testSegmenterDetectsRideDownGondola() {
        let b = TrackBuilder()
        var t: Int64 = 1_700_000_000_000
        var lat = 50.12
        let lon = -122.95
        // Dead straight, very steady 4.5 m/s descent of 250m -> ride-down gondola
        for i in 0..<100 {
            lat -= 0.0000405
            let alt = 2000.0 - 2.5 * Double(i)
            b.add(time: t, lat: lat, lon: lon, altitude: alt, speed: 4.5, accuracy: 4.0)
            t += 1000
        }
        let analysis = Segmenter.analyze(track: b.build())
        XCTAssertEqual(analysis.stats.runCount, 0)
        XCTAssertEqual(analysis.stats.liftCount, 1)
        XCTAssertTrue(analysis.segments.first(where: { $0.type == .lift })?.isRideDown ?? false)
    }

    // MARK: - LapDetector (including Lift-Exit Fast Laps)

    func testLapDetectorInstantSpeedStartAndAutoEnd() {
        let det = LapDetector(autoStart: true, autoEnd: true)
        det.arm(now: 0, onLift: false, atBottom: false)
        XCTAssertEqual(det.phase, .armed)
        XCTAssertEqual(det.trigger, .speed)

        XCTAssertNil(det.onSample(t: 1000, speed: 0.2, activity: .resting, altitude: 2000))
        XCTAssertNil(det.onSample(t: 2000, speed: 3.0, activity: .skiing, altitude: 1998))
        let ev = det.onSample(t: 3000, speed: 4.0, activity: .skiing, altitude: 1995)
        if case .started(let startMs) = ev {
            XCTAssertLessThan(startMs, 3000) // back-dated to push-off
        } else {
            XCTFail("Expected .started event, got \(String(describing: ev))")
        }
        XCTAssertEqual(det.phase, .active)

        // Ski 10s fast downhill
        for s in 4...13 {
            XCTAssertNil(det.onSample(t: Int64(s * 1000), speed: 12.0, activity: .skiing, altitude: 1995 - Double(s) * 3))
        }
        // Come to a stop for 4s
        XCTAssertNil(det.onSample(t: 14_000, speed: 0.4, activity: .resting, altitude: 1950))
        XCTAssertNil(det.onSample(t: 15_000, speed: 0.2, activity: .resting, altitude: 1950))
        XCTAssertNil(det.onSample(t: 16_000, speed: 0.1, activity: .resting, altitude: 1950))
        let endEv = det.onSample(t: 18_000, speed: 0.1, activity: .resting, altitude: 1950)
        if case .ended(let endMs, _) = endEv {
            XCTAssertGreaterThan(endMs, 13_000)
            XCTAssertLessThanOrEqual(endMs, 15_000)
        } else {
            XCTFail("Expected .ended event, got \(String(describing: endEv))")
        }
        XCTAssertEqual(det.phase, .idle)
    }

    func testLapDetectorWaitsForLiftExitAndDownhillConfirm() {
        let det = LapDetector(autoStart: true, autoEnd: true)
        det.arm(now: 0, onLift: true, atBottom: false)
        XCTAssertTrue(det.waitingForLift)
        XCTAssertEqual(det.trigger, .lift)

        // Still on lift going up
        XCTAssertNil(det.onSample(t: 1000, speed: 4.0, activity: .onLift, altitude: 1800))
        XCTAssertNil(det.onSample(t: 2000, speed: 4.0, activity: .onLift, altitude: 1805))
        XCTAssertTrue(det.waitingForLift)

        // Get off lift and stop at top for 2.5s
        XCTAssertNil(det.onSample(t: 5000, speed: 0.2, activity: .resting, altitude: 1820))
        XCTAssertNil(det.onSample(t: 7500, speed: 0.1, activity: .resting, altitude: 1820))
        XCTAssertFalse(det.waitingForLift)
        XCTAssertEqual(det.trigger, .downhill)

        // Start moving -> provisional confirming state until dropped 5m
        XCTAssertNil(det.onSample(t: 8500, speed: 6.0, activity: .skiing, altitude: 1819))
        XCTAssertEqual(det.trigger, .confirming)
        XCTAssertEqual(det.phase, .armed)

        // Drop past 5m confirmation (3s moving average height) -> fires Started back-dated to push-off!
        XCTAssertNil(det.onSample(t: 9500, speed: 9.0, activity: .skiing, altitude: 1816))
        _ = det.onSample(t: 11_500, speed: 11.0, activity: .skiing, altitude: 1812)
        let startEv = det.onSample(t: 12_500, speed: 12.0, activity: .skiing, altitude: 1808)
        if case .started(let st) = startEv {
            XCTAssertLessThan(st, 9500)
        } else {
            XCTFail("Expected confirmed downhill start, got \(String(describing: startEv))")
        }
        XCTAssertEqual(det.phase, .active)
    }

    func testLapDetectorAbortsWhenChairPullsAway() {
        let det = LapDetector(autoStart: true, autoEnd: true)
        det.arm(now: 0, onLift: false, atBottom: false)
        _ = det.onSample(t: 1000, speed: 0.2, activity: .resting, altitude: 1500)
        let started = det.onSample(t: 2000, speed: 5.5, activity: .moving, altitude: 1501)
        XCTAssertNotNil(started)
        XCTAssertEqual(det.phase, .active)

        // Climbing 8m -> aborted and put back into waiting-for-lift armed state
        _ = det.onSample(t: 5000, speed: 4.0, activity: .onLift, altitude: 1506)
        let abortEv = det.onSample(t: 8000, speed: 4.0, activity: .onLift, altitude: 1510)
        XCTAssertEqual(abortEv, .aborted)
        XCTAssertEqual(det.phase, .armed)
        XCTAssertTrue(det.waitingForLift)
    }

    func testLapsMeasureProfileAndCourseGrouping() {
        let track = makeSyntheticDay(cycles: 1, dropM: 250.0)
        // Run starts around t0 + 160s and ends around t0 + 250s
        let startMs = track.startTime + 162_000
        let endMs = track.startTime + 248_000
        let stats = Laps.measure(track: track, startMs: startMs, endMs: endMs)
        XCTAssertNotNil(stats)
        XCTAssertEqual(stats?.splitsMs.count, 4)
        XCTAssertEqual(stats?.splitsMs.last, endMs - startMs)
        XCTAssertNotNil(stats?.maxG)

        let prof = Laps.profile(track: track, startMs: startMs, endMs: endMs, stepM: 10.0)
        XCTAssertNotNil(prof)
        XCTAssertGreaterThan(prof?.count ?? 0, 10)

        let l1 = CourseLap(id: 1, startTime: 1000, durationMs: 42_000, startLat: 50.12, startLon: -122.95, endLat: 50.11, endLon: -122.95, verticalM: 250)
        let l2 = CourseLap(id: 2, startTime: 2000, durationMs: 39_500, startLat: 50.1201, startLon: -122.9501, endLat: 50.1101, endLon: -122.9501, verticalM: 255)
        let l3 = CourseLap(id: 3, startTime: 3000, durationMs: 50_000, startLat: 50.20, startLon: -122.90, endLat: 50.19, endLon: -122.90, verticalM: 300)
        let groups = Courses.group([l1, l2, l3])
        XCTAssertEqual(groups.count, 2)
        XCTAssertEqual(groups[0].count, 2)
        XCTAssertEqual(groups[0][0].id, 2) // fastest first
    }

    // MARK: - PhotoGeo.interpolateAt

    func testPhotoGeoInterpolateAt() {
        let b = TrackBuilder()
        b.add(time: 10_000, lat: 50.0, lon: -122.0, altitude: 2000.0)
        b.add(time: 20_000, lat: 50.01, lon: -122.02, altitude: 1900.0)
        b.add(time: 100_000, lat: 50.05, lon: -122.05, altitude: 1500.0) // >30s gap
        let track = b.build()

        // Midpoint interpolation
        let mid = PhotoGeo.interpolateAt(track: track, timeMs: 15_000)
        XCTAssertEqual(mid?.lat ?? 0, 50.005, accuracy: 1e-6)
        XCTAssertEqual(mid?.lon ?? 0, -122.01, accuracy: 1e-6)
        XCTAssertEqual(mid?.alt ?? 0, 1950.0, accuracy: 0.1)

        // Large gap snaps to nearer endpoint instead of straight-line interpolation
        let gapSnap = PhotoGeo.interpolateAt(track: track, timeMs: 30_000)
        XCTAssertEqual(gapSnap?.lat ?? 0, 50.01, accuracy: 1e-6)

        // Too far outside track (> 15 min) returns nil
        XCTAssertNil(PhotoGeo.interpolateAt(track: track, timeMs: 100_000 + 20 * 60_000))
    }

    // MARK: - MergeRules & Track.merge & TrackCodec

    func testMergeRulesAndTrackMerge() {
        let t0: Int64 = 1_700_000_000_000
        let morning = SkiSession(id: "m", startTime: Date(timeIntervalSince1970: Double(t0) / 1000.0), endTime: Date(timeIntervalSince1970: Double(t0 + 7_200_000) / 1000.0))
        let afternoon = SkiSession(id: "a", startTime: Date(timeIntervalSince1970: Double(t0 + 9_000_000) / 1000.0), endTime: Date(timeIntervalSince1970: Double(t0 + 14_400_000) / 1000.0))
        let nextDay = SkiSession(id: "n", startTime: Date(timeIntervalSince1970: Double(t0 + 90_000_000) / 1000.0), endTime: Date(timeIntervalSince1970: Double(t0 + 97_200_000) / 1000.0))

        XCTAssertNil(MergeRules.refusal([morning, afternoon]))
        XCTAssertFalse(MergeRules.overlaps([morning, afternoon]))
        XCTAssertNotNil(MergeRules.refusal([morning, nextDay]))

        // Overlap detection
        let overlap = SkiSession(id: "o", startTime: Date(timeIntervalSince1970: Double(t0 + 3_600_000) / 1000.0), endTime: Date(timeIntervalSince1970: Double(t0 + 10_000_000) / 1000.0))
        XCTAssertTrue(MergeRules.overlaps([morning, overlap]))

        // Track.merge suppresses zigzag during overlap
        let b1 = TrackBuilder()
        let b2 = TrackBuilder()
        for i in 0..<10 {
            b1.add(time: t0 + Int64(i * 1000), lat: 50.0, lon: -122.0, altitude: 2000.0, speed: 5.0, accuracy: 5.0)
        }
        for i in 5..<15 {
            b2.add(time: t0 + Int64(i * 1000) + 500, lat: 50.001, lon: -122.001, altitude: 1990.0, speed: .nan, accuracy: 10.0)
        }
        let merged = Track.merge([b1.build(), b2.build()])
        // During overlap (5500..8500), b1 is main (has speed), so those 4 interleaved b2 points are skipped;
        // after b1 ends at 9000, b2's remaining 6 points (9500..14500) append -> 10 + 6 = 16
        XCTAssertEqual(merged.count, 16)
        XCTAssertEqual(merged.t.first, t0)
        XCTAssertEqual(merged.t.last, t0 + 14_500)
    }

    func testAutoStopPolicyDrivingAndIdle() {
        let t0: Int64 = 1_700_000_000_000
        let r1 = AutoStopPolicy.evaluate(enabled: true, idleMinutes: 120, startTime: t0, lastFixTime: t0 + 10_000, currentSpeed: 15.0, activity: .moving, lastActiveEnd: t0, fastSince: 0)
        XCTAssertNil(r1.stop)
        XCTAssertEqual(r1.fastSince, t0 + 10_000)

        let r2 = AutoStopPolicy.evaluate(enabled: true, idleMinutes: 120, startTime: t0, lastFixTime: t0 + 170_000, currentSpeed: 16.0, activity: .moving, lastActiveEnd: t0, fastSince: r1.fastSince)
        XCTAssertNotNil(r2.stop)

        let rIdle = AutoStopPolicy.evaluate(enabled: true, idleMinutes: 60, startTime: t0, lastFixTime: t0 + 65 * 60_000, currentSpeed: 0.1, activity: .resting, lastActiveEnd: t0, fastSince: 0)
        XCTAssertNotNil(rIdle.stop)
    }

    func testRepositoryMergeAndUndo() {
        let dir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: dir) }
        let repo = SkiLogRepository(baseDirectory: dir)

        let t0: Int64 = 1_700_000_000_000
        let tr1 = makeSyntheticDay(baseTimeMs: t0, cycles: 1, dropM: 250.0)
        let tr2 = makeSyntheticDay(baseTimeMs: tr1.endTime + 600_000, cycles: 1, dropM: 250.0)
        let a1 = Segmenter.analyze(track: tr1)
        let a2 = Segmenter.analyze(track: tr2)

        let s1 = SkiSession(id: "s1", startTime: Date(timeIntervalSince1970: Double(tr1.startTime) / 1000.0), endTime: Date(timeIntervalSince1970: Double(tr1.endTime) / 1000.0), stats: a1.stats, segments: a1.segments)
        let s2 = SkiSession(id: "s2", startTime: Date(timeIntervalSince1970: Double(tr2.startTime) / 1000.0), endTime: Date(timeIntervalSince1970: Double(tr2.endTime) / 1000.0), stats: a2.stats, segments: a2.segments)
        repo.saveSession(s1, track: tr1)
        repo.saveSession(s2, track: tr2)
        XCTAssertEqual(repo.sessions.count, 2)

        let outcome = repo.mergeSessions(keepId: "s1", otherIds: ["s2"])
        if case .merged(let merged, let undo, _) = outcome {
            XCTAssertEqual(repo.sessions.count, 1)
            XCTAssertEqual(merged.stats.runCount, 2)
            repo.undoMerge(undo)
            XCTAssertEqual(repo.sessions.count, 2)
        } else {
            XCTFail("Expected successful merge")
        }
    }

    func testSkizImport() throws {
        let csv = """
        1700000000.0,50.1163,-122.9535,1800.0,180.0,0.0,5.0,5.0
        1700000001.0,50.1162,-122.9535,1796.0,180.0,10.0,5.0,5.0
        1700000002.0,50.1161,-122.9535,1792.0,180.0,12.0,5.0,5.0
        """
        let xml = """
        <?xml version="1.0"?><track name="Day 1" description="Whistler" activity="snowboarding" tz="-08:00" rating="5" conditions="Powder"/>
        """
        let zip = try ZipArchive.write(entries: [
            ZipEntry(name: "Track.xml", data: Data(xml.utf8)),
            ZipEntry(name: "Nodes.csv", data: Data(csv.utf8))
        ])
        let day = try Skiz.read(data: zip)
        XCTAssertEqual(day.name, "Day 1")
        XCTAssertEqual(day.description, "Whistler")
        XCTAssertTrue(day.isSnowboard)
        XCTAssertEqual(day.rating, 5)
        XCTAssertEqual(day.track.count, 3)
    }

    func testTrackCodecRoundTripV1AndV2() throws {
        let track = makeSyntheticDay(cycles: 1, dropM: 200.0)
        let encoded = try TrackCodec.encode(track)
        XCTAssertTrue(TrackCodec.isTrack(encoded))
        let decoded = try TrackCodec.decode(encoded)
        XCTAssertEqual(decoded.count, track.count)
        XCTAssertEqual(decoded.t, track.t)
        XCTAssertEqual(decoded.lat[0], track.lat[0], accuracy: 1e-6)
        XCTAssertEqual(decoded.alt[50], track.alt[50], accuracy: 0.05)
        XCTAssertNotNil(decoded.gForce)
        XCTAssertNotNil(decoded.sats)
    }

    // MARK: - MountainCatalog (Real 1,547 bundled resorts)

    func testBundledMountainCatalogLoadsAllResorts() {
        let resorts = MountainCatalog.loadBundledMountains()
        XCTAssertGreaterThan(resorts.count, 1500, "Expected 1,547 bundled resorts from resorts.tsv")
        let catalog = MountainCatalog(all: resorts)

        XCTAssertEqual(catalog.search(query: " kitzbuhel ").first?.name, "Kitzbühel Alps")
        XCTAssertTrue(catalog.search(query: "LA FLEGERE").contains { $0.name == "La Flégère" })
        let results = catalog.search(query: "Whistler")
        XCTAssertFalse(results.isEmpty)

        // Spatial lookup near Whistler Blackcomb
        let nearest = catalog.nearest(lat: 50.1163, lon: -122.9535)
        XCTAssertNotNil(nearest)

        // Rothorn, Gornergrat and the way up to the Klein Matterhorn, then the Italian side
        for (lat, lon) in [(46.019, 7.792), (45.983, 7.785), (45.955, 7.726)] {
            XCTAssertEqual(catalog.nearest(lat: lat, lon: lon)?.name, "Zermatt")
        }
        XCTAssertEqual(catalog.nearest(lat: 45.934, lon: 7.709)?.name, "Plan Maison")
        XCTAssertEqual(catalog.search(query: "zermatt").first?.name, "Zermatt")

        // Detect mountain from track
        let track = makeSyntheticDay(cycles: 1, dropM: 100.0)
        let detected = catalog.detect(track: track)
        XCTAssertNotNil(detected)
    }

    // MARK: - GPX Import / Export & Backup ZIP

    func testGpxRoundTrip() throws {
        let track = makeSyntheticDay(cycles: 1, dropM: 200.0)
        let data = Gpx.write(track: track, name: "Whistler Powder")
        let parsed = try Gpx.read(data: data)
        XCTAssertEqual(parsed.count, 1)
        XCTAssertEqual(parsed[0].name, "Whistler Powder")
        XCTAssertEqual(parsed[0].track.count, track.count)
        XCTAssertEqual(parsed[0].track.t.first, track.t.first)
        XCTAssertEqual(parsed[0].track.lat.last ?? 0, track.lat.last ?? 0, accuracy: 1e-6)
    }

    func testRepositoryDoesNotResurrectDemoDaysWhenEmpty() throws {
        let tempDir = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer { try? FileManager.default.removeItem(at: tempDir) }

        let repo = SkiLogRepository(baseDirectory: tempDir)
        XCTAssertTrue(repo.sessions.isEmpty)

        let session = SkiSession(startTime: Date(), endTime: Date().addingTimeInterval(3600), title: "Test Day")
        repo.saveSession(session)
        XCTAssertEqual(repo.sessions.count, 1)

        repo.deleteSession(id: session.id)
        XCTAssertTrue(repo.sessions.isEmpty)

        // Reload from disk — must stay empty, never resurrecting demo sessions
        let reloaded = SkiLogRepository(baseDirectory: tempDir)
        XCTAssertTrue(reloaded.sessions.isEmpty)
    }

    func testBackupZipExportAndRestore() throws {
        let dir1 = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        let dir2 = FileManager.default.temporaryDirectory.appendingPathComponent(UUID().uuidString)
        defer {
            try? FileManager.default.removeItem(at: dir1)
            try? FileManager.default.removeItem(at: dir2)
        }

        let repo1 = SkiLogRepository(baseDirectory: dir1)
        let track = makeSyntheticDay(cycles: 1, dropM: 250.0)
        let analysis = Segmenter.analyze(track: track)
        let session = SkiSession(
            startTime: Date(timeIntervalSince1970: Double(track.startTime) / 1000.0),
            endTime: Date(timeIntervalSince1970: Double(track.endTime) / 1000.0),
            title: "Backup Test",
            stats: analysis.stats,
            segments: analysis.segments
        )
        repo1.saveSession(session, track: track)

        let zipData = try DataManager.makeBackupZip(repository: repo1)
        let repo2 = SkiLogRepository(baseDirectory: dir2)
        let report = try DataManager.importData(zipData, fileName: "backup.zip", mode: .replace, repository: repo2)
        XCTAssertEqual(report.added, 1)
        XCTAssertEqual(repo2.sessions.count, 1)
        XCTAssertNotNil(repo2.loadTrack(for: session.id))
    }

    // MARK: - SeasonAnalytics

    func testSeasonAnalyticsTotalsRecordsAndSeasons() {
        let sessions = SkiLogRepository.sampleSeedSessions()
        let days = sessions.map { $0.toDayStat() }
        let totals = SeasonAnalytics.totals(days)
        XCTAssertEqual(totals.days, 3)
        XCTAssertEqual(totals.runs, 48)
        XCTAssertGreaterThan(totals.verticalM, 20_000)

        let records = SeasonAnalytics.records(days)
        XCTAssertEqual(records.topSpeed?.id, "seed-vail")
        XCTAssertEqual(records.steepest?.id, "seed-palisades")

        let byMtn = SeasonAnalytics.byMountain(days)
        XCTAssertEqual(byMtn.count, 3)

        let cum = SeasonAnalytics.cumulativeVertical(days)
        XCTAssertEqual(cum.count, 3)
        XCTAssertEqual(cum.last?.1 ?? 0, totals.verticalM, accuracy: 0.1)

        // Season boundary check (July start)
        let dec = ISO8601DateFormatter().date(from: "2026-12-15T12:00:00Z")!
        let feb = ISO8601DateFormatter().date(from: "2027-02-10T12:00:00Z")!
        XCTAssertEqual(Season.of(date: dec, startMonth: 7).label, "2026/27")
        XCTAssertEqual(Season.of(date: feb, startMonth: 7).label, "2026/27")
    }
}
