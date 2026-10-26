import Foundation
import SwiftUI
import Combine
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public final class AppState: ObservableObject {
    @Published public var repository: SkiLogRepository
    @Published public var activeSession: SkiSession? = nil
    @Published public var isRecording: Bool = false
    @Published public var liveActivity: Activity = .resting
    @Published public var liveSpeedMps: Double = 0.0
    @Published public var liveAltM: Double = 2200.0
    @Published public var liveVerticalM: Double = 0.0
    @Published public var liveRunCount: Int = 0
    @Published public var liveDistanceM: Double = 0.0
    @Published public var liveElapsedSeconds: Int = 0
    @Published public var showingNewSessionSheet: Bool = false

    private var simulationTimer: Timer? = nil

    public init(repository: SkiLogRepository = SkiLogRepository(baseDirectory: SkiLogRepository.defaultLocation())) {
        self.repository = repository
    }

    public var sessions: [SkiSession] {
        repository.sessions
    }

    public var unitSystem: UnitSystem {
        repository.unitSystem
    }

    public var defaultSport: String {
        repository.defaultSport
    }

    public func refresh() {
        objectWillChange.send()
    }

    public func saveSession(_ session: SkiSession) {
        repository.saveSession(session)
        refresh()
    }

    public func deleteSession(id: String) {
        repository.deleteSession(id: id)
        refresh()
    }

    public func updateUnitSystem(_ unit: UnitSystem) {
        repository.updateUnitSystem(unit)
        refresh()
    }

    public func updateDefaultSport(_ sport: String) {
        repository.updateDefaultSport(sport)
        refresh()
    }

    public func resetToDefaults() {
        stopTracking()
        repository.resetToDefaults()
        refresh()
    }

    // MARK: - Live GPS / Simulated Tracking

    public func startTracking(mountain: Mountain? = nil) {
        let newSession = SkiSession(
            startTime: Date(),
            sport: defaultSport,
            title: mountain?.name ?? "Ski Session",
            mountain: mountain ?? SkiLogRepository.bundledMountains.first,
            conditions: "Packed Powder"
        )
        self.activeSession = newSession
        self.isRecording = true
        self.liveActivity = .skiing
        self.liveSpeedMps = 14.5
        self.liveAltM = mountain?.lat != nil ? 2450.0 : 2100.0
        self.liveVerticalM = 0.0
        self.liveRunCount = 1
        self.liveDistanceM = 0.0
        self.liveElapsedSeconds = 0

        simulationTimer?.invalidate()
        simulationTimer = Timer.scheduledTimer(withTimeInterval: 1.0, repeats: true) { [weak self] _ in
            guard let self = self, self.isRecording else { return }
            self.liveElapsedSeconds += 1
            if self.liveActivity == .skiing {
                self.liveVerticalM += 3.5
                self.liveDistanceM += 15.0
                self.liveAltM = max(1000.0, self.liveAltM - 3.5)
                self.liveSpeedMps = Double.random(in: 12.0...22.0)
                if self.liveVerticalM > Double(self.liveRunCount) * 500.0 {
                    self.liveActivity = .onLift
                    self.liveSpeedMps = 4.5
                }
            } else if self.liveActivity == .onLift {
                self.liveAltM += 4.0
                self.liveDistanceM += 4.5
                self.liveSpeedMps = 4.5
                if self.liveAltM >= 2400.0 {
                    self.liveActivity = .skiing
                    self.liveRunCount += 1
                }
            }
        }
        refresh()
    }

    public func stopTracking() {
        simulationTimer?.invalidate()
        simulationTimer = nil
        isRecording = false

        if var session = activeSession {
            session.endTime = Date()
            session.stats = SessionStats(
                runCount: max(1, liveRunCount),
                liftCount: max(1, liveRunCount),
                climbCount: 0,
                distanceM: liveDistanceM,
                verticalM: liveVerticalM,
                liftVerticalM: liveVerticalM,
                topSpeed: 23.5,
                avgSpeed: 11.8,
                maxAlt: 2450.0,
                minAlt: max(1000.0, liveAltM),
                runMs: Int64(liveElapsedSeconds) * 600,
                liftMs: Int64(liveElapsedSeconds) * 400,
                restMs: 0,
                elapsedMs: Int64(liveElapsedSeconds) * 1000,
                longestRunM: liveDistanceM / Double(max(1, liveRunCount)),
                biggestDropM: liveVerticalM / Double(max(1, liveRunCount)),
                steepestDeg: 32.0
            )
            repository.saveSession(session)
            activeSession = nil
        }
        refresh()
    }
}
