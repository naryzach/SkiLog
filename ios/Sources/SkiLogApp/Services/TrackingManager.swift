import Foundation
import CoreLocation
import CoreMotion
import Combine
#if canImport(UIKit)
import UIKit
#endif
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public enum TrackStatus: String, Equatable, Sendable {
    case idle
    case waitingForGps
    case recording
    case paused
    case finishing
    case interrupted
}

public enum LapPhase: Equatable, Sendable {
    case none
    case armed
    case active
}

public struct LiveLapState: Equatable, Sendable {
    public var phase: LapPhase = .none
    public var trigger: LapDetector.Trigger = .speed
    public var waitingForLift: Bool = false
    public var dropLeftM: Double = LapDetector.confirmDropM
    public var startTimeMs: Int64 = 0
    public var speedMps: Double = 0
    public var topSpeedMps: Double = 0
    public var distanceM: Double = 0
    public var maxG: Double = .nan
    public var fixHz: Double = 0
    public var satellites: Int = -1
    public var lastLapId: Int64 = 0
    public var lastLapAtMs: Int64 = 0
    public var message: String? = nil
}

/// Real CoreLocation + CoreMotion (Barometer + Accelerometer) tracking engine with AltitudeFuser,
/// Segmenter, AutoStopPolicy, LapDetector, crash recovery (`INTERRUPTED`), and graceful simulator fallback.
public final class TrackingManager: NSObject, ObservableObject, CLLocationManagerDelegate {
    @Published public private(set) var status: TrackStatus = .idle
    @Published public private(set) var sessionId: String? = nil
    @Published public private(set) var startTimeMs: Int64 = 0
    @Published public private(set) var lastFixAtMs: Int64 = 0
    @Published public private(set) var pausedMs: Int64 = 0
    @Published public private(set) var pausedSinceMs: Int64 = 0
    @Published public private(set) var sport: Sport = .ski
    @Published public private(set) var mountain: Mountain? = nil
    @Published public private(set) var activity: Activity = .resting
    @Published public private(set) var speedMps: Double = 0.0
    @Published public private(set) var altM: Double = .nan
    @Published public private(set) var latitude: Double = .nan
    @Published public private(set) var longitude: Double = .nan
    @Published public private(set) var bearing: Float = .nan
    @Published public private(set) var gpsAccuracyM: Float = .nan
    @Published public private(set) var fixCount: Int = 0
    @Published public private(set) var stats: SessionStats = SessionStats()
    @Published public private(set) var segments: [SkiSegment] = []
    @Published public private(set) var lapState: LiveLapState = LiveLapState()
    @Published public private(set) var message: String? = nil
    @Published public private(set) var nearbyMountain: Mountain? = nil
    @Published public private(set) var locationAuthStatus: CLAuthorizationStatus = .notDetermined
    @Published public private(set) var isSimulatedMode: Bool = false

    public var isActive: Bool {
        status == .waitingForGps || status == .recording || status == .paused
    }

    public var lastRun: SkiSegment? {
        segments.last(where: { $0.type == .run })
    }

    public var lastFixLocation: PhotoLocation? {
        guard !latitude.isNaN, !longitude.isNaN else { return nil }
        return PhotoLocation(lat: latitude, lon: longitude, alt: altM.isNaN ? nil : altM)
    }

    public func elapsedMs(nowMs: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) -> Int64 {
        guard startTimeMs > 0 else { return 0 }
        let extraPause = (status == .paused && pausedSinceMs > 0) ? max(0, nowMs - pausedSinceMs) : 0
        return max(0, nowMs - startTimeMs - pausedMs - extraPause)
    }

    private let repository: SkiLogRepository
    private let onSessionSaved: (SkiSession) -> Void
    private let onLapSaved: (SkiLap) -> Void

    private let locationManager = CLLocationManager()
    private let altimeter = CMAltimeter()
    private let motionManager = CMMotionManager()
    private let fuser = AltitudeFuser()
    private let lapDetector = LapDetector()

    private var trackBuilder = TrackBuilder()
    private var latestPressureHpa: Float = .nan
    private var latestPressureAtMs: Int64 = 0
    private var peakGSinceFix: Float = .nan
    private var batteryStart: Int = -1
    private var fastSinceMs: Int64 = 0
    private var lastAnalysisAtMs: Int64 = 0
    private var lastSnapshotAtMs: Int64 = 0
    private var lastAcceptedFixMs: Int64 = 0
    private var recentFixIntervals: [Int64] = []
    private var simTimer: Timer? = nil
    private var simTick: Int = 0
    private var simLat: Double = 50.1163
    private var simLon: Double = -122.9535
    private var simAlt: Double = 2150.0

    public init(
        repository: SkiLogRepository,
        onSessionSaved: @escaping (SkiSession) -> Void,
        onLapSaved: @escaping (SkiLap) -> Void
    ) {
        self.repository = repository
        self.onSessionSaved = onSessionSaved
        self.onLapSaved = onLapSaved
        super.init()

        locationManager.delegate = self
        locationManager.activityType = .otherNavigation
        locationManager.pausesLocationUpdatesAutomatically = false
        locationAuthStatus = locationManager.authorizationStatus

        // Check for crash/kill recovery snapshot
        if let inter = repository.interrupted {
            self.sessionId = inter.sessionId
            self.startTimeMs = inter.startTimeMs
            self.lastFixAtMs = inter.lastFixAtMs
            self.pausedMs = inter.pausedMs
            self.sport = inter.sport
            self.mountain = inter.mountain
            self.stats = inter.stats
            self.segments = inter.segments
            self.batteryStart = inter.batteryStart
            self.status = .interrupted
        }
    }

    public func requestLocationPermission() {
        locationManager.requestWhenInUseAuthorization()
    }

    public func checkNearbyMountain() {
        if let loc = locationManager.location {
            let cat = repository.catalog
            nearbyMountain = cat.nearest(lat: loc.coordinate.latitude, lon: loc.coordinate.longitude)
                ?? cat.closest(lat: loc.coordinate.latitude, lon: loc.coordinate.longitude, count: 1, maxM: 25_000.0).first?.0
        }
    }

    public func snapshotTrack() -> Track {
        trackBuilder.build()
    }

    // MARK: - Start / Pause / Resume / Stop

    public func start(simulatedFallback: Bool = false) {
        let settings = repository.settings
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        fuser.reset()
        trackBuilder = TrackBuilder()
        lapDetector.cancel()
        lapDetector.setAuto(start: settings.lapAutoStart, end: settings.lapAutoEnd)

        self.sessionId = UUID().uuidString
        self.startTimeMs = nowMs
        self.lastFixAtMs = nowMs
        self.pausedMs = 0
        self.pausedSinceMs = 0
        self.sport = settings.sport
        self.mountain = nearbyMountain
        self.activity = .resting
        self.speedMps = 0
        self.altM = .nan
        self.fixCount = 0
        self.stats = SessionStats()
        self.segments = []
        self.lapState = LiveLapState()
        self.message = nil
        self.fastSinceMs = 0
        self.lastAnalysisAtMs = 0
        self.lastSnapshotAtMs = nowMs
        self.lastAcceptedFixMs = 0
        self.recentFixIntervals.removeAll()
        self.batteryStart = currentBatteryPercent()

        updateIdleTimer(active: true)

        let canUseRealGPS: Bool = {
            #if targetEnvironment(simulator)
            return !simulatedFallback && (locationAuthStatus == .authorizedWhenInUse || locationAuthStatus == .authorizedAlways)
            #else
            return !simulatedFallback
            #endif
        }()

        if canUseRealGPS {
            isSimulatedMode = false
            status = .waitingForGps
            startSensors(highRate: false)
        } else {
            startSimulatedFeed()
        }
    }

    public func pause() {
        guard status == .recording || status == .waitingForGps else { return }
        pausedSinceMs = Int64(Date().timeIntervalSince1970 * 1000)
        status = .paused
        stopSensors()
        simTimer?.invalidate()
        simTimer = nil
        persistInterruptedSnapshot()
    }

    public func resume() {
        guard status == .paused else { return }
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if pausedSinceMs > 0 {
            pausedMs += max(0, nowMs - pausedSinceMs)
            pausedSinceMs = 0
        }
        status = fixCount > 0 ? .recording : .waitingForGps
        if isSimulatedMode {
            startSimulatedFeed(continuing: true)
        } else {
            startSensors(highRate: lapState.phase != .none)
        }
    }

    public func stop(trimAfterMs: Int64? = nil, autoStopReason: String? = nil) {
        guard isActive || status == .interrupted else { return }
        status = .finishing
        stopSensors()
        simTimer?.invalidate()
        simTimer = nil
        updateIdleTimer(active: false)

        if lapState.phase == .active {
            endLapNow()
        } else if lapState.phase == .armed {
            cancelLap()
        }

        var track = trackBuilder.build()
        if let trim = trimAfterMs, !track.isEmpty {
            track = track.trimmedTo(fromMs: track.startTime, toMs: trim)
        }

        let sid = sessionId ?? UUID().uuidString
        let cfg = SegmenterConfig.forSensitivity(repository.settings.sensitivity)
        let analysis = Segmenter.analyze(track: track, cfg: cfg)
        let detectedMtn = mountain ?? repository.catalog.detect(track: track)

        let startDate = Date(timeIntervalSince1970: Double(track.isEmpty ? startTimeMs : track.startTime) / 1000.0)
        let endDate = Date(timeIntervalSince1970: Double(track.isEmpty ? Int64(Date().timeIntervalSince1970 * 1000) : track.endTime) / 1000.0)
        let notes = autoStopReason.map { "Stopped automatically because \($0)." } ?? ""

        let finalSession = SkiSession(
            id: sid,
            startTime: startDate,
            endTime: endDate,
            timeZoneId: TimeZone.current.identifier,
            sport: sport.rawValue,
            title: "",
            mountain: detectedMtn,
            notes: notes,
            rating: 0,
            conditions: "",
            source: .recorded,
            batteryStart: batteryStart,
            batteryEnd: currentBatteryPercent(),
            stats: analysis.stats,
            segments: analysis.segments
        )

        repository.saveSession(finalSession, track: track.isEmpty ? nil : track)
        repository.saveInterrupted(nil)

        // Optional online OpenStreetMap lookup if mountain wasn't in the bundled 1,549 list
        if detectedMtn == nil && repository.settings.onlineMountainLookup && !track.isEmpty {
            let mid = track.count / 2
            let lat = track.lat[mid], lon = track.lon[mid]
            Task {
                if let osm = await OverpassClient.lookup(lat: lat, lon: lon) {
                    self.repository.upsertUserMountain(osm)
                    self.repository.updateSessionMountain(id: sid, mountain: osm)
                    await MainActor.run {
                        var updated = finalSession
                        updated.mountain = osm
                        self.onSessionSaved(updated)
                    }
                }
            }
        }

        resetToIdle()
        onSessionSaved(finalSession)
    }

    // MARK: - Interrupted Recovery

    public func resumeInterrupted() {
        guard status == .interrupted, let inter = repository.interrupted else { return }
        if let savedTrack = repository.loadTrack(for: inter.sessionId) {
            trackBuilder = TrackBuilder.from(savedTrack)
            fixCount = savedTrack.count
        } else {
            trackBuilder = TrackBuilder()
            fixCount = 0
        }
        status = fixCount > 0 ? .recording : .waitingForGps
        updateIdleTimer(active: true)
        startSensors(highRate: false)
    }

    public func saveInterruptedAsIs() {
        guard status == .interrupted, let inter = repository.interrupted else { return }
        if let savedTrack = repository.loadTrack(for: inter.sessionId) {
            trackBuilder = TrackBuilder.from(savedTrack)
        }
        stop()
    }

    private func resetToIdle() {
        status = .idle
        sessionId = nil
        startTimeMs = 0
        lastFixAtMs = 0
        pausedMs = 0
        pausedSinceMs = 0
        activity = .resting
        speedMps = 0
        altM = .nan
        fixCount = 0
        stats = SessionStats()
        segments = []
        lapState = LiveLapState()
        message = nil
        isSimulatedMode = false
        trackBuilder = TrackBuilder()
    }

    // MARK: - Fast Laps

    public func syncLapAutoOptions() {
        let s = repository.settings
        lapDetector.setAuto(start: s.lapAutoStart, end: s.lapAutoEnd)
        lapState.trigger = lapDetector.trigger
    }

    public func armLap() {
        guard status == .recording else { return }
        let s = repository.settings
        lapDetector.setAuto(start: s.lapAutoStart, end: s.lapAutoEnd)
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)

        if !s.lapAutoStart {
            startLapNow()
            return
        }

        let track = trackBuilder.build()
        let onLift = activity == .onLift && LapDetector.isClimbing(track: track)
        let atBottom = LapDetector.justSkiedDown(segments: segments, altitude: altM)
        lapDetector.arm(now: nowMs, onLift: onLift, atBottom: atBottom)
        lapState.phase = .armed
        lapState.trigger = lapDetector.trigger
        lapState.waitingForLift = lapDetector.waitingForLift
        lapState.dropLeftM = lapDetector.dropLeftM
        lapState.message = nil
        triggerHaptic(.light)
        if !isSimulatedMode { configureSensorsForLap(active: true) }
    }

    public func startLapNow() {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        lapDetector.startNow(now: nowMs)
        lapState.phase = .active
        lapState.startTimeMs = nowMs
        lapState.topSpeedMps = speedMps
        lapState.distanceM = 0
        lapState.maxG = .nan
        lapState.message = nil
        triggerHaptic(.medium)
        if !isSimulatedMode { configureSensorsForLap(active: true) }
    }

    public func cancelLap() {
        lapDetector.cancel()
        lapState.phase = .none
        lapState.message = nil
        if !isSimulatedMode { configureSensorsForLap(active: false) }
    }

    public func endLapNow() {
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        if case .ended(let endMs, _) = lapDetector.finishNow(now: nowMs) {
            completeLap(startMs: lapState.startTimeMs, endMs: endMs)
        }
    }

    private func completeLap(startMs: Int64, endMs: Int64) {
        lapState.phase = .none
        if !isSimulatedMode { configureSensorsForLap(active: false) }
        triggerHaptic(.heavy)

        let track = trackBuilder.build()
        let cfg = SegmenterConfig.forSensitivity(repository.settings.sensitivity)
        guard let sid = sessionId,
              let measured = Laps.measure(track: track, startMs: startMs, endMs: endMs, cfg: cfg) else {
            lapState.message = "Lap was too short to measure."
            return
        }

        let lap = SkiLap(
            sessionId: sid,
            startTimeMs: measured.startTime,
            endTimeMs: measured.endTime,
            distanceM: measured.distanceM,
            verticalM: measured.verticalM,
            avgSpeed: measured.avgSpeed,
            topSpeed: measured.topSpeed,
            avgSlopeDeg: measured.avgSlopeDeg,
            maxSlopeDeg: measured.maxSlopeDeg,
            maxG: measured.maxG,
            fixHz: measured.fixHz,
            minSats: measured.minSats,
            startLat: measured.startLat,
            startLon: measured.startLon,
            endLat: measured.endLat,
            endLon: measured.endLon,
            startAlt: measured.startAlt,
            endAlt: measured.endAlt,
            splitsMs: measured.splitsMs
        )
        repository.addLap(lap)
        lapState.lastLapId = lap.id
        lapState.lastLapAtMs = Int64(Date().timeIntervalSince1970 * 1000)
        lapState.message = nil
        onLapSaved(lap)
    }

    // MARK: - CoreLocation & CoreMotion Sensors

    private func startSensors(highRate: Bool) {
        locationManager.desiredAccuracy = kCLLocationAccuracyBestForNavigation
        locationManager.distanceFilter = kCLDistanceFilterNone
        if locationManager.authorizationStatus == .authorizedAlways {
            locationManager.allowsBackgroundLocationUpdates = true
            locationManager.showsBackgroundLocationIndicator = true
        }
        if locationManager.authorizationStatus == .notDetermined {
            locationManager.requestWhenInUseAuthorization()
        }
        locationManager.startUpdatingLocation()

        if CMAltimeter.isRelativeAltitudeAvailable() {
            altimeter.startRelativeAltitudeUpdates(to: .main) { [weak self] data, _ in
                guard let self, let data else { return }
                // CoreMotion pressure is in kPa -> multiply by 10 for hPa
                self.latestPressureHpa = Float(data.pressure.doubleValue * 10.0)
                self.latestPressureAtMs = Int64(Date().timeIntervalSince1970 * 1000)
            }
        }
        configureSensorsForLap(active: highRate)
    }

    private func configureSensorsForLap(active: Bool) {
        if active && repository.settings.lapSensors && motionManager.isAccelerometerAvailable {
            motionManager.accelerometerUpdateInterval = 0.05 // 20 Hz
            motionManager.startAccelerometerUpdates(to: .main) { [weak self] data, _ in
                guard let self, let a = data?.acceleration else { return }
                let mag = Float(sqrt(a.x * a.x + a.y * a.y + a.z * a.z))
                if self.peakGSinceFix.isNaN || mag > self.peakGSinceFix {
                    self.peakGSinceFix = mag
                }
            }
        } else {
            motionManager.stopAccelerometerUpdates()
            peakGSinceFix = .nan
        }
    }

    private func stopSensors() {
        locationManager.stopUpdatingLocation()
        locationManager.allowsBackgroundLocationUpdates = false
        altimeter.stopRelativeAltitudeUpdates()
        motionManager.stopAccelerometerUpdates()
    }

    public func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        DispatchQueue.main.async {
            self.locationAuthStatus = manager.authorizationStatus
            if self.isActive && (manager.authorizationStatus == .authorizedAlways) {
                manager.allowsBackgroundLocationUpdates = true
                manager.showsBackgroundLocationIndicator = true
            }
            self.checkNearbyMountain()
        }
    }

    public func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        guard status == .recording || status == .waitingForGps else { return }
        for loc in locations {
            processFix(
                timeMs: Int64(loc.timestamp.timeIntervalSince1970 * 1000),
                lat: loc.coordinate.latitude,
                lon: loc.coordinate.longitude,
                gpsAlt: loc.verticalAccuracy >= 0 ? loc.altitude : .nan,
                vAcc: loc.verticalAccuracy >= 0 ? Float(loc.verticalAccuracy) : .nan,
                speed: loc.speed >= 0 ? loc.speed : .nan,
                hAcc: loc.horizontalAccuracy >= 0 ? Float(loc.horizontalAccuracy) : .nan,
                course: loc.course >= 0 ? Float(loc.course) : .nan
            )
        }
    }

    public func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        if status == .waitingForGps {
            DispatchQueue.main.async {
                self.message = "Waiting for GPS signal (\(error.localizedDescription))"
            }
        }
    }

    // MARK: - Fix Ingestion Pipeline

    private func processFix(
        timeMs: Int64,
        lat: Double,
        lon: Double,
        gpsAlt: Double,
        vAcc: Float,
        speed: Double,
        hAcc: Float,
        course: Float
    ) {
        // Respect user GPS interval unless a fast lap is armed or active
        let minIntervalMs: Int64 = lapState.phase != .none ? 100 : Int64(max(1, repository.settings.gpsIntervalSec)) * 1000 - 150
        if lastAcceptedFixMs > 0 && (timeMs - lastAcceptedFixMs) < minIntervalMs {
            return
        }
        if !hAcc.isNaN && hAcc > 60 { return }

        if lastAcceptedFixMs > 0 {
            recentFixIntervals.append(max(50, timeMs - lastAcceptedFixMs))
            if recentFixIntervals.count > 12 { recentFixIntervals.removeFirst() }
        }
        lastAcceptedFixMs = timeMs

        let pressureFresh = (timeMs - latestPressureAtMs) < 10_000 ? latestPressureHpa : .nan
        let fusedAlt = fuser.fuse(timeMs: timeMs, pressureHpa: pressureFresh, gpsAlt: gpsAlt, gpsVerticalAccuracy: vAcc)

        let gSample: Float = (lapState.phase != .none && !peakGSinceFix.isNaN) ? peakGSinceFix : .nan
        peakGSinceFix = .nan

        trackBuilder.add(
            time: timeMs,
            lat: lat,
            lon: lon,
            altitude: fusedAlt,
            speed: speed,
            accuracy: hAcc,
            bearingDeg: lapState.phase != .none ? course : .nan,
            g: gSample,
            satellites: -1
        )

        if status == .waitingForGps { status = .recording; message = nil }
        lastFixAtMs = timeMs
        latitude = lat
        longitude = lon
        bearing = course
        gpsAccuracyM = hAcc
        if !fusedAlt.isNaN { altM = fusedAlt }
        if !speed.isNaN { speedMps = speed }
        fixCount = trackBuilder.count

        // Update Fast Lap Detector
        if lapState.phase != .none {
            let hz: Double = recentFixIntervals.isEmpty ? 0 : 1000.0 / Double(recentFixIntervals.reduce(0, +) / Int64(recentFixIntervals.count))
            lapState.fixHz = hz
            lapState.speedMps = speed.isNaN ? speedMps : speed
            if lapState.phase == .active {
                lapState.topSpeedMps = max(lapState.topSpeedMps, lapState.speedMps)
                if !gSample.isNaN {
                    lapState.maxG = lapState.maxG.isNaN ? Double(gSample) : max(lapState.maxG, Double(gSample))
                }
                if recentFixIntervals.last != nil {
                    lapState.distanceM += lapState.speedMps * Double(recentFixIntervals.last!) / 1000.0
                }
            }
            if let ev = lapDetector.onSample(t: timeMs, speed: lapState.speedMps, activity: activity, altitude: altM) {
                switch ev {
                case .started(let startMs):
                    lapState.phase = .active
                    lapState.startTimeMs = startMs
                    lapState.topSpeedMps = lapState.speedMps
                    lapState.distanceM = 0
                    lapState.maxG = .nan
                    lapState.message = nil
                    triggerHaptic(.medium)
                case .ended(let endMs, _):
                    completeLap(startMs: lapState.startTimeMs, endMs: endMs)
                case .armTimedOut:
                    lapState.phase = .none
                    lapState.message = "Fast lap timed out waiting to start."
                    if !isSimulatedMode { configureSensorsForLap(active: false) }
                case .aborted:
                    lapState.phase = .armed
                    lapState.message = "Looked like a lift — still armed for your next run."
                }
            }
            if lapState.phase == .armed {
                lapState.trigger = lapDetector.trigger
                lapState.waitingForLift = lapDetector.waitingForLift
                lapState.dropLeftM = lapDetector.dropLeftM
            }
        }

        // Periodic Segmenter analysis every 3 seconds
        if timeMs - lastAnalysisAtMs >= 3_000 {
            lastAnalysisAtMs = timeMs
            let track = trackBuilder.build()
            let cfg = SegmenterConfig.forSensitivity(repository.settings.sensitivity)
            let analysis = Segmenter.analyze(track: track, cfg: cfg)
            segments = analysis.segments
            stats = analysis.stats
            activity = analysis.activity
            if speed.isNaN { speedMps = analysis.currentSpeed }
            if mountain == nil {
                mountain = repository.catalog.detect(track: track) ?? repository.catalog.nearest(lat: lat, lon: lon)
            }

            // Auto-Stop Policy check
            let lastActiveEnd = segments.last(where: { $0.type != .rest })?.endTimeMs
            let autoRes = AutoStopPolicy.evaluate(
                enabled: repository.settings.autoStop,
                idleMinutes: repository.settings.autoStopMinutes,
                startTime: startTimeMs,
                lastFixTime: timeMs,
                currentSpeed: analysis.currentSpeed,
                activity: analysis.activity,
                lastActiveEnd: lastActiveEnd,
                fastSince: fastSinceMs
            )
            fastSinceMs = autoRes.fastSince
            if let stopReq = autoRes.stop {
                stop(trimAfterMs: stopReq.trimAfter, autoStopReason: stopReq.reason)
                return
            }
        }

        // Incremental crash-recovery snapshot every 20 seconds
        if timeMs - lastSnapshotAtMs >= 20_000 {
            lastSnapshotAtMs = timeMs
            persistInterruptedSnapshot()
        }
    }

    private func persistInterruptedSnapshot() {
        guard let sid = sessionId else { return }
        let snap = InterruptedSnapshot(
            sessionId: sid,
            startTimeMs: startTimeMs,
            lastFixAtMs: lastFixAtMs,
            pausedMs: pausedMs,
            sport: sport,
            mountain: mountain,
            stats: stats,
            segments: segments,
            batteryStart: batteryStart
        )
        repository.saveInterrupted(snap, track: trackBuilder.build())
    }

    // MARK: - Simulator / Demo Fallback Mode

    private func startSimulatedFeed(continuing: Bool = false) {
        isSimulatedMode = true
        status = .recording
        if !continuing {
            let m = nearbyMountain ?? repository.catalog.search(query: "Whistler", limit: 1).first ?? MountainCatalog.fallbackMountains[0]
            mountain = m
            simLat = m.lat
            simLon = m.lon
            simAlt = 2180.0
            simTick = 0
        }
        simTimer?.invalidate()
        simTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            guard let self, self.status == .recording else { return }
            self.simTick += 1
            let phase = self.simTick % 160
            let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
            let spd: Double
            let course: Float
            if phase < 70 {
                // Skiing downhill
                spd = 13.0 + 4.5 * sin(Double(phase) * 0.3)
                self.simAlt -= 3.8
                self.simLat -= 0.000045
                self.simLon += 0.00005 * sin(Double(phase) * 0.45)
                course = 180
            } else if phase < 85 {
                // Resting at base
                spd = 0.2
                course = 0
            } else {
                // Chairlift up
                spd = 3.8
                self.simAlt += 3.55
                self.simLat += 0.000042
                course = 0
            }
            self.processFix(timeMs: nowMs, lat: self.simLat, lon: self.simLon, gpsAlt: self.simAlt, vAcc: 4.0, speed: spd, hAcc: 5.0, course: course)
        }
    }

    // MARK: - Device Helpers

    private func updateIdleTimer(active: Bool) {
        #if canImport(UIKit)
        DispatchQueue.main.async {
            UIApplication.shared.isIdleTimerDisabled = active && self.repository.settings.keepScreenOn
        }
        #endif
    }

    public func syncKeepScreenOn() {
        updateIdleTimer(active: isActive)
    }

    private func currentBatteryPercent() -> Int {
        #if canImport(UIKit)
        UIDevice.current.isBatteryMonitoringEnabled = true
        let lvl = UIDevice.current.batteryLevel
        return lvl >= 0 ? Int((lvl * 100).rounded()) : -1
        #else
        return -1
        #endif
    }

    private enum HapticKind { case light, medium, heavy }
    private func triggerHaptic(_ kind: HapticKind) {
        guard repository.settings.lapVibrate else { return }
        #if canImport(UIKit)
        let style: UIImpactFeedbackGenerator.FeedbackStyle
        switch kind {
        case .light: style = .light
        case .medium: style = .medium
        case .heavy: style = .heavy
        }
        UIImpactFeedbackGenerator(style: style).impactOccurred()
        #endif
    }
}
