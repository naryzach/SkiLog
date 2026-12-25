import Foundation
import SwiftUI
import Combine
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public final class AppState: ObservableObject {
    public let repository: SkiLogRepository
    public let tileStore: TerrainTileStore
    public let photoStore: PhotoStore
    public private(set) var tracker: TrackingManager!

    @Published public var selectedTab: Int = 0
    @Published public private(set) var revision: Int = 0

    private var cancellables = Set<AnyCancellable>()

    public init(repository: SkiLogRepository = SkiLogRepository(baseDirectory: SkiLogRepository.defaultLocation())) {
        self.repository = repository
        self.tileStore = TerrainTileStore(baseDirectory: repository.baseDirectory)
        self.photoStore = PhotoStore(photosDirectory: repository.photosDirectory)
        self.tracker = TrackingManager(
            repository: repository,
            onSessionSaved: { [weak self] _ in
                DispatchQueue.main.async { self?.refresh() }
            },
            onLapSaved: { [weak self] _ in
                DispatchQueue.main.async { self?.refresh() }
            }
        )
        self.tracker.objectWillChange
            .sink { [weak self] _ in
                DispatchQueue.main.async { self?.objectWillChange.send() }
            }
            .store(in: &cancellables)
    }

    public var sessions: [SkiSession] { repository.sessions }
    public var laps: [SkiLap] { repository.laps }
    public var photos: [SkiPhoto] { repository.photos }
    public var settings: AppSettings { repository.settings }
    public var backupSettings: BackupSettings { repository.backupSettings }
    public var unitSystem: UnitSystem { repository.settings.units }
    public var catalog: MountainCatalog { repository.catalog }
    public var userMountains: [Mountain] { repository.userMountains }

    public var days: [DayStat] {
        sessions.filter(\.isFinished).map { $0.toDayStat() }
    }

    public var currentSeason: Season {
        Season.current(startMonth: settings.seasonStartMonth)
    }

    public var seasons: [Season] {
        SeasonAnalytics.seasonsPresent(days, startMonth: settings.seasonStartMonth)
    }

    public var courses: [SkiCourse] {
        repository.courses()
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
        objectWillChange.send()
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
