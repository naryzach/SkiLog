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
    /// The user only shares a rough position (kilometres). No run can be found in that.
    @Published public private(set) var isPreciseLocationOff: Bool = false

    /// Without permission nothing will ever be recorded, so the screens must not promise that it will.
    public var isLocationBlocked: Bool {
        !isSimulatedMode && (locationAuthStatus == .denied || locationAuthStatus == .restricted || isPreciseLocationOff)
    }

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
    /// A day that was too short to keep, with the sentence to show for it.
    private let onDayDropped: (String) -> Void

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
    /// iOS first hands out the last position it knew, which can be hours old and from the drive to the mountain.
    private var ignoreFixesBeforeMs: Int64 = 0
    private var analysisIntervalMs: Int64 = 3_000
    private var recentFixIntervals: [Int64] = []
    private var simTimer: Timer? = nil
    private var simTick: Int = 0
    private var simLat: Double = 50.1163
    private var simLon: Double = -122.9535
    private var simAlt: Double = 2150.0

    public init(
        repository: SkiLogRepository,
        onSessionSaved: @escaping (SkiSession) -> Void,
        onLapSaved: @escaping (SkiLap) -> Void,
        onDayDropped: @escaping (String) -> Void
    ) {
        self.repository = repository
        self.onSessionSaved = onSessionSaved
        self.onLapSaved = onLapSaved
        self.onDayDropped = onDayDropped
        super.init()

        locationManager.delegate = self
        locationManager.activityType = .otherNavigation
        locationManager.pausesLocationUpdatesAutomatically = false
        readAuthorization()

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
        if let loc = locationManager.location, loc.timestamp.timeIntervalSinceNow > -6 * 3600 {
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
        self.ignoreFixesBeforeMs = nowMs - 1_000
        self.analysisIntervalMs = 3_000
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
        if lapState.phase == .active { endLapNow() } else if lapState.phase == .armed { cancelLap() }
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
        ignoreFixesBeforeMs = nowMs - 1_000
        status = fixCount > 0 ? .recording : .waitingForGps
        if isSimulatedMode {
            startSimulatedFeed(continuing: true)
        } else {
            startSensors(highRate: lapState.phase != .none)
        }
    }

    public func stop(trimAfterMs: Int64? = nil, autoStopReason: String? = nil) {
        guard isActive || status == .interrupted else { return }
        let wasInterrupted = status == .interrupted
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

        // A day that was closed in between and has no points ended when it was last seen, not now.
        let endedMs = wasInterrupted ? max(lastFixAtMs, startTimeMs) : Int64(Date().timeIntervalSince1970 * 1000)
        let startMs = track.isEmpty ? startTimeMs : track.startTime
        let endMs = track.isEmpty ? endedMs : track.endTime
        let photoCount = repository.photos(for: sid).count
        let lapCount = repository.laps(for: sid).count
        guard DayCheck.isWorthKeeping(
            points: track.count,
            stats: analysis.stats,
            durationMs: endMs - startMs,
            photos: photoCount,
            laps: lapCount
        ) else {
            repository.discardDay(id: sid)
            resetToIdle()
            onDayDropped(track.isEmpty
                ? "No GPS position came in, so there was no day to save."
                : "That was too short to be a ski day, so it was not saved.")
            return
        }

        let notes = autoStopReason.map { "Stopped automatically because \($0)." } ?? ""
        let finalSession = SkiSession(
            id: sid,
            startTime: Date(timeIntervalSince1970: Double(startMs) / 1000.0),
            endTime: Date(timeIntervalSince1970: Double(endMs) / 1000.0),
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
        repository.finishDay(finalSession, track: track.isEmpty ? nil : track)

        // Ask OpenStreetMap when the mountain isn't in the list that comes with the app.
        if detectedMtn == nil && repository.settings.onlineMountainLookup && !track.isEmpty {
            let mid = track.count / 2
            let lat = track.lat[mid], lon = track.lon[mid]
            Task { @MainActor [repository, onSessionSaved] in
                guard let osm = await OverpassClient.lookup(lat: lat, lon: lon),
                      let saved = repository.session(id: sid), saved.mountain == nil else { return }
                repository.upsertUserMountain(osm)
                repository.updateSessionMountain(id: sid, mountain: osm)
                if let updated = repository.session(id: sid) { onSessionSaved(updated) }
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
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        let settings = repository.settings
        fuser.reset()
        lapDetector.cancel()
        lapDetector.setAuto(start: settings.lapAutoStart, end: settings.lapAutoEnd)
        lapState = LiveLapState()
        // The time the app was closed doesn't count as time on the mountain.
        pausedMs = inter.pausedMs + max(0, nowMs - max(inter.lastFixAtMs, inter.startTimeMs))
        pausedSinceMs = 0
        lastAcceptedFixMs = 0
        ignoreFixesBeforeMs = nowMs - 1_000
        lastAnalysisAtMs = 0
        analysisIntervalMs = 3_000
        lastSnapshotAtMs = nowMs
        fastSinceMs = 0
        recentFixIntervals.removeAll()
        message = nil
        isSimulatedMode = false
        status = .waitingForGps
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
        allowRecordingInPocket()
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

    /// "While using the app" is enough to go on with the screen off, as long as recording was started on the screen. iOS
    /// shows its blue mark meanwhile. Setting this in an app without the background mode would crash.
    private func allowRecordingInPocket() {
        let modes = Bundle.main.object(forInfoDictionaryKey: "UIBackgroundModes") as? [String] ?? []
        guard modes.contains("location") else { return }
        locationManager.allowsBackgroundLocationUpdates = true
        locationManager.showsBackgroundLocationIndicator = true
    }

    private func readAuthorization() {
        locationAuthStatus = locationManager.authorizationStatus
        let allowed = locationAuthStatus == .authorizedWhenInUse || locationAuthStatus == .authorizedAlways
        isPreciseLocationOff = allowed && locationManager.accuracyAuthorization == .reducedAccuracy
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
        if locationManager.allowsBackgroundLocationUpdates { locationManager.allowsBackgroundLocationUpdates = false }
        altimeter.stopRelativeAltitudeUpdates()
        motionManager.stopAccelerometerUpdates()
    }

    public func locationManagerDidChangeAuthorization(_ manager: CLLocationManager) {
        DispatchQueue.main.async {
            self.readAuthorization()
            self.checkNearbyMountain()
        }
    }

    public func locationManager(_ manager: CLLocationManager, didUpdateLocations locations: [CLLocation]) {
        for loc in locations {
            // One of the positions may end the day by itself, the ones after it no longer belong to it.
            guard status == .recording || status == .waitingForGps else { return }
            // A negative accuracy means that the position is not valid.
            guard loc.horizontalAccuracy >= 0 else { continue }
            processFix(
                timeMs: Int64(loc.timestamp.timeIntervalSince1970 * 1000),
                lat: loc.coordinate.latitude,
                lon: loc.coordinate.longitude,
                gpsAlt: loc.verticalAccuracy >= 0 ? loc.altitude : .nan,
                vAcc: loc.verticalAccuracy >= 0 ? Float(loc.verticalAccuracy) : .nan,
                speed: loc.speed >= 0 ? loc.speed : .nan,
                hAcc: Float(loc.horizontalAccuracy),
                course: loc.course >= 0 ? Float(loc.course) : .nan
            )
        }
    }

    public func locationManager(_ manager: CLLocationManager, didFailWithError error: Error) {
        // "Not known yet" is normal in the first seconds. iOS keeps trying by itself.
        guard status == .waitingForGps, (error as? CLError)?.code != .locationUnknown else { return }
        DispatchQueue.main.async {
            if (error as? CLError)?.code == .denied {
                self.readAuthorization()
            } else {
                self.message = "Waiting for a GPS signal (\(error.localizedDescription))"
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
        guard timeMs >= ignoreFixesBeforeMs else { return }
        // Respect user GPS interval unless a fast lap is armed or active
        let minIntervalMs: Int64 = lapState.phase != .none ? 100 : Int64(max(1, repository.settings.gpsIntervalSec)) * 1000 - 150
        if lastAcceptedFixMs > 0 && (timeMs - lastAcceptedFixMs) < minIntervalMs {
            return
        }
        if !hAcc.isNaN && hAcc > 60 {
            if status == .waitingForGps {
                message = "The position is still too rough (±\(Units.height(m: Double(hAcc), system: repository.settings.units))). It gets better in the open."
            }
            return
        }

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
                    // The lap began at the push-off, a few seconds before it was sure to be one.
                    let sofar = trackBuilder.build().travelled(sinceMs: startMs)
                    lapState.topSpeedMps = max(sofar.topSpeed, lapState.speedMps)
                    lapState.distanceM = sofar.distanceM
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

        // Works out the runs and lifts every 3 seconds, and less often once a long day takes longer to go through.
        if timeMs - lastAnalysisAtMs >= analysisIntervalMs {
            lastAnalysisAtMs = timeMs
            let began = ProcessInfo.processInfo.systemUptime
            defer {
                let took = (ProcessInfo.processInfo.systemUptime - began) * 1000
                analysisIntervalMs = min(15_000, max(3_000, Int64(took * 60)))
            }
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

        // What can be recovered if the app is closed: at most 20 seconds are lost, 50 at the end of a long day.
        if timeMs - lastSnapshotAtMs >= 20_000 + Int64(min(30_000, fixCount)) {
            lastSnapshotAtMs = timeMs
            persistInterruptedSnapshot()
        }
    }

    /// Notes everything recorded so far, for example when the screen is left.
    public func keepWhatIsRecorded() {
        guard isActive else { return }
        lastSnapshotAtMs = lastFixAtMs
        persistInterruptedSnapshot()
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
            simulateDaySoFar()
        }
        simTimer?.invalidate()
        simTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            guard let self, self.status == .recording else { return }
            self.simulateStep(timeMs: Int64(Date().timeIntervalSince1970 * 1000))
        }
    }

    /// The simulated day began a while ago, so that there are runs and lifts to look at right away.
    private func simulateDaySoFar() {
        let nowMs = startTimeMs
        let seconds: Int64 = 1_480
        startTimeMs = nowMs - seconds * 1_000
        ignoreFixesBeforeMs = startTimeMs
        analysisIntervalMs = seconds * 1_000
        lastAnalysisAtMs = startTimeMs + 1_000
        for second in 0..<seconds { simulateStep(timeMs: startTimeMs + second * 1_000) }
        analysisIntervalMs = 3_000
    }

    private func simulateStep(timeMs: Int64) {
        simTick += 1
        let phase = simTick % 160
        let spd: Double
        let course: Float
        if phase < 70 {
            // Skiing downhill
            spd = 13.0 + 4.5 * sin(Double(phase) * 0.3)
            simAlt -= 3.8
            simLat -= 0.000045
            simLon += 0.00005 * sin(Double(phase) * 0.45)
            course = 180
        } else if phase < 85 {
            // Resting at base
            spd = 0.2
            course = 0
        } else {
            // Chairlift up
            spd = 3.8
            simAlt += 3.55
            simLat += 0.000042
            course = 0
        }
        processFix(timeMs: timeMs, lat: simLat, lon: simLon, gpsAlt: simAlt, vAcc: 4.0, speed: spd, hAcc: 5.0, course: course)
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
