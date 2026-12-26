import Foundation
import SwiftUI
import Combine
import Network
#if canImport(UIKit)
import UIKit
#endif
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public final class AppState: ObservableObject {
    public let repository: SkiLogRepository
    public let tileStore: TerrainTileStore
    public let photoStore: PhotoStore
    public private(set) var tracker: TrackingManager!

    public let backups: BackupService

    @Published public var selectedTab: Int = 0
    /// Goes up with every change of the data.
    @Published public private(set) var revision: Int = 0
    /// A backup, import or export that is running. Only one can.
    @Published public private(set) var job: String? = nil
    /// A sentence to show once.
    @Published public var notice: String? = nil
    /// Something is wrong with the data file.
    @Published public var dataProblem: DataFile.Problem? = nil

    private var cancellables = Set<AnyCancellable>()

    public init(repository: SkiLogRepository = SkiLogRepository(baseDirectory: SkiLogRepository.defaultLocation(), saveDelay: 0.4)) {
        self.repository = repository
        self.tileStore = TerrainTileStore(baseDirectory: repository.baseDirectory)
        self.photoStore = PhotoStore(photosDirectory: repository.photosDirectory)
        self.backups = BackupService(repository: repository)
        self.tracker = TrackingManager(
            repository: repository,
            onSessionSaved: { [weak self] _ in
                DispatchQueue.main.async {
                    self?.refresh()
                    self?.backUpIfDue()
                }
            },
            onLapSaved: { [weak self] _ in
                DispatchQueue.main.async { self?.refresh() }
            },
            onDayDropped: { [weak self] reason in
                DispatchQueue.main.async {
                    self?.notice = reason
                    self?.refresh()
                }
            }
        )
        self.tracker.objectWillChange
            .sink { [weak self] _ in
                DispatchQueue.main.async { self?.objectWillChange.send() }
            }
            .store(in: &cancellables)
        repository.file.onProblem { [weak self] problem in
            DispatchQueue.main.async { self?.dataProblem = problem }
        }
    }

    // MARK: - Coming and going

    public func cameToFront() {
        tracker.checkNearbyMountain()
        backUpIfDue()
    }

    /// iOS may close the app at any time once it is off the screen, so everything has to be on disk by then.
    public func leftScreen() {
        tracker.keepWhatIsRecorded()
        repository.flush()
    }

    // MARK: - Work that takes a while

    /// Runs beside the screens, and goes on for a while when the app is left.
    @MainActor
    public func run<T>(_ title: String, _ work: @escaping () async throws -> T) async throws -> T {
        guard job == nil else { throw BackupError.failed("Something else is still running. Wait until it is done.") }
        job = title
        defer {
            job = nil
            refresh()
        }
        let task = Task.detached(priority: .userInitiated) { try await work() }
        #if canImport(UIKit)
        let more = UIApplication.shared.beginBackgroundTask(withName: title) { task.cancel() }
        defer { if more != .invalid { UIApplication.shared.endBackgroundTask(more) } }
        #endif
        return try await task.value
    }

    /// Reads days and backups from files. What can't be read ends up in the report's warnings.
    @MainActor
    public func importFiles(_ urls: [URL], mode: ImportMode) async throws -> ImportReport {
        let repository = repository
        return try await run("Importing…") {
            var added = 0, skipped = 0
            var warnings: [String] = []
            for url in urls {
                let secured = url.startAccessingSecurityScopedResource()
                defer { if secured { url.stopAccessingSecurityScopedResource() } }
                do {
                    let one = try DataManager.importData(
                        Data(contentsOf: url), fileName: url.lastPathComponent, mode: mode, repository: repository
                    )
                    added += one.added
                    skipped += one.skipped
                    warnings += one.warnings
                } catch {
                    warnings.append("\(url.lastPathComponent): \(error.localizedDescription)")
                }
            }
            repository.flush()
            return ImportReport(added: added, skipped: skipped, warnings: warnings)
        }
    }

    /// The automatic backup. What came of it is shown on the backup screen.
    public func backUpIfDue() {
        let settings = backupSettings
        let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
        // Not in the middle of a day: the battery and the connection are needed for other things then.
        guard job == nil, !tracker.isActive,
              BackupService.isDue(settings, days: sessions.filter(\.isFinished), nowMs: nowMs) else { return }
        Task { @MainActor in
            if settings.target == .webdav {
                let network = await Self.network()
                guard network.online, !settings.wifiOnly || !network.costsMoney else { return }
            }
            _ = try? await run("Backing up…") { [backups] in try await backups.run(onlyIfChanged: true) }
        }
    }

    private static func network() async -> (online: Bool, costsMoney: Bool) {
        await withCheckedContinuation { done in
            let monitor = NWPathMonitor()
            monitor.pathUpdateHandler = { path in
                monitor.pathUpdateHandler = nil
                monitor.cancel()
                done.resume(returning: (path.status == .satisfied, path.isExpensive))
            }
            monitor.start(queue: DispatchQueue(label: "SkiLog.network"))
        }
    }

    // MARK: - Data

    public var sessions: [SkiSession] { repository.sessions }
    public var laps: [SkiLap] { repository.laps }
    public var photos: [SkiPhoto] { repository.photos }
    public var settings: AppSettings { repository.settings }
    public var backupSettings: BackupSettings { repository.backupSettings }
    public var unitSystem: UnitSystem { repository.settings.units }
    public var catalog: MountainCatalog { repository.catalog }
    public var userMountains: [Mountain] { repository.userMountains }

    // Worked out once per change. The live screen asks for these every second.
    private var workedOutFor = -1
    private var knownDays: [DayStat] = []
    private var knownSeasons: [Season] = []
    private var knownCourses: [SkiCourse] = []

    private func workOut() {
        guard workedOutFor != revision else { return }
        workedOutFor = revision
        knownDays = sessions.filter(\.isFinished).map { $0.toDayStat() }
        knownSeasons = SeasonAnalytics.seasonsPresent(knownDays, startMonth: settings.seasonStartMonth)
        knownCourses = repository.courses()
    }

    public var days: [DayStat] {
        workOut()
        return knownDays
    }

    public var currentSeason: Season {
        Season.current(startMonth: settings.seasonStartMonth)
    }

    public var seasons: [Season] {
        workOut()
        return knownSeasons
    }

    public var courses: [SkiCourse] {
        workOut()
        return knownCourses
    }

    public func daysIn(season: Season? = nil, mountainKey: String? = nil) -> [DayStat] {
        days.filter { d in
            let sOk = season == nil || Season.of(date: d.date, timeZone: d.timeZone, startMonth: settings.seasonStartMonth) == season
            let mKey = d.mountainKey.isEmpty ? SeasonAnalytics.unknownMountainKey : d.mountainKey
            let mOk = mountainKey == nil || mKey == mountainKey
            return sOk && mOk
        }
    }

    public func runsIn(season: Season? = nil, mountainKey: String? = nil) -> [(SkiSegment, SkiSession)] {
        sessions.filter(\.isFinished).flatMap { s -> [(SkiSegment, SkiSession)] in
            let sOk = season == nil || Season.of(date: s.startTime, timeZone: s.timeZone, startMonth: settings.seasonStartMonth) == season
            let mKey = s.mountainKey.isEmpty ? SeasonAnalytics.unknownMountainKey : s.mountainKey
            let mOk = mountainKey == nil || mKey == mountainKey
            guard sOk && mOk else { return [] }
            return s.segments.filter { $0.type == .run }.map { ($0, s) }
        }
    }

    public func refresh() {
        revision += 1
    }

    public func updateSettings(_ mutate: (inout AppSettings) -> Void) {
        repository.updateSettings(mutate)
        tracker.syncLapAutoOptions()
        tracker.syncKeepScreenOn()
        refresh()
    }

    public func updateBackupSettings(_ mutate: (inout BackupSettings) -> Void) {
        repository.updateBackupSettings(mutate)
        refresh()
    }

    public func saveSession(_ session: SkiSession, track: Track? = nil) {
        repository.saveSession(session, track: track)
        refresh()
    }

    public func deleteSession(id: String) {
        repository.deleteSession(id: id)
        refresh()
    }

    public func updateSessionDetails(id: String, title: String, notes: String, rating: Int, conditions: String) {
        repository.updateSessionDetails(id: id, title: title, notes: notes, rating: rating, conditions: conditions)
        refresh()
    }

    public func updateSessionMountain(id: String, mountain: Mountain?) {
        repository.updateSessionMountain(id: id, mountain: mountain)
        refresh()
    }

    public func changeSegmentType(sessionId: String, segmentId: UUID, newType: SegmentType) {
        repository.changeSegmentType(sessionId: sessionId, segmentId: segmentId, newType: newType)
        refresh()
    }

    public func reanalyzeSession(id: String) -> Bool {
        let ok = repository.reanalyzeSession(id: id)
        refresh()
        return ok
    }

    public func mergeSessions(keepId: String, otherIds: [String]) -> MergeOutcome {
        let res = repository.mergeSessions(keepId: keepId, otherIds: otherIds)
        refresh()
        return res
    }

    public func undoMerge(_ token: MergeUndoToken) {
        repository.undoMerge(token)
        refresh()
    }

    public func addPhoto(_ photo: SkiPhoto) {
        repository.addPhoto(photo)
        refresh()
    }

    public func updatePhotoCaption(id: Int64, caption: String) {
        repository.updatePhotoCaption(id: id, caption: caption)
        refresh()
    }

    public func deletePhoto(id: Int64) {
        repository.deletePhoto(id: id)
        refresh()
    }

    public func renameCourse(lapIds: Set<Int64>, name: String) {
        repository.renameCourse(lapIds: lapIds, name: name)
        refresh()
    }

    public func deleteLap(id: Int64) {
        repository.deleteLap(id: id)
        refresh()
    }

    public func addCustomMountain(name: String, lat: Double, lon: Double) -> Mountain {
        let m = repository.addCustomMountain(name: name, lat: lat, lon: lon)
        refresh()
        return m
    }

    public func removeUserMountain(key: String) {
        repository.removeUserMountain(key: key)
        refresh()
    }

    public func eraseAll() {
        repository.eraseAll()
        refresh()
    }
}
