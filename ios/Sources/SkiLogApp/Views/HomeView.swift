import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct HomeView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    @State private var openMap = false
    @State private var openSettings = false
    @State private var openedDayId: String? = nil
    @State private var openedLapId: Int64? = nil
    @State private var toastMessage: String? = nil

    public init() {}

    public var body: some View {
        NavigationStack {
            ZStack(alignment: .bottom) {
                Group {
                    if appState.tracker.status == .interrupted {
                        InterruptedRecoveryView(tracker: appState.tracker, settings: appState.settings)
                    } else if appState.tracker.isActive || appState.tracker.status == .finishing {
                        LiveHomeContent(
                            tracker: appState.tracker,
                            onOpenLap: { openedLapId = $0 },
                            onToast: showToast
                        )
                    } else {
                        IdleHomeContent(
                            tracker: appState.tracker,
                            onOpenDay: { openedDayId = $0 },
                            onOpenAllDays: { appState.selectedTab = 1 }
                        )
                    }
                }
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(p.background.ignoresSafeArea())

                if let msg = toastMessage {
                    Text(msg)
                        .font(.system(size: 13, weight: .medium))
                        .foregroundColor(p.inverseOnSurface)
                        .padding(.horizontal, 14)
                        .padding(.vertical, 10)
                        .background(p.inverseSurface)
                        .clipShape(RoundedRectangle(cornerRadius: 18, style: .continuous))
                        .padding(.horizontal, 16)
                        .padding(.bottom, 16)
                        .transition(.move(edge: .bottom).combined(with: .opacity))
                }
            }
            .navigationTitle("SkiLog")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    Button { openMap = true } label: {
                        Image(systemName: "map.fill")
                            .foregroundColor(p.onSurface)
                    }
                    .accessibilityLabel("Trail map")

                    Button { openSettings = true } label: {
                        Image(systemName: "gearshape.fill")
                            .foregroundColor(p.onSurface)
                    }
                    .accessibilityLabel("Settings")
                }
            }
            .navigationDestination(isPresented: $openMap) {
                MapView(initialMountainKey: appState.tracker.mountain?.key)
            }
            .navigationDestination(isPresented: $openSettings) {
                SettingsView()
            }
            .compatNavigationDestination(item: $openedDayId) { dayId in
                DayDetailView(sessionId: dayId)
            }
            .compatNavigationDestination(item: $openedLapId) { lapId in
                LapDetailView(lapId: lapId)
            }
        }
        .onAppear {
            appState.tracker.checkNearbyMountain()
        }
        .onChange(of: appState.notice) { notice in
            guard let notice else { return }
            showToast(notice)
            appState.notice = nil
        }
    }

    private func showToast(_ msg: String) {
        withAnimation { toastMessage = msg }
        UIAccessibility.post(notification: .announcement, argument: msg)
        DispatchQueue.main.asyncAfter(deadline: .now() + (msg.count > 40 ? 5 : 2.8)) {
            withAnimation {
                if toastMessage == msg { toastMessage = nil }
            }
        }
    }
}

// MARK: - Idle Home Screen

private struct IdleHomeContent: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p
    @ObservedObject var tracker: TrackingManager
    let onOpenDay: (String) -> Void
    let onOpenAllDays: () -> Void
    @State private var askForLocation = false

    var body: some View {
        let settings = appState.settings
        let u = settings.units
        let season = appState.currentSeason
        let totals = SeasonAnalytics.totals(appState.daysIn(season: season))
        let isBoard = settings.sport == .snowboard

        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                // Hero Card (24pt primaryContainer, no gradient)
                AppCard(radius: 24, color: p.primaryContainer) {
                    VStack(alignment: .leading, spacing: 8) {
                        HStack(spacing: 10) {
                            Image(systemName: isBoard ? "figure.snowboarding" : "figure.skiing.downhill")
                                .font(.system(size: 26, weight: .bold))
                                .foregroundColor(p.onPrimaryContainer)
                            Text("Ready to \(isBoard ? "ride" : "ski")?")
                                .font(.system(size: 24, weight: .bold))
                                .foregroundColor(p.onPrimaryContainer)
                        }
                        Text(
                            tracker.nearbyMountain.map { "You're near \($0.name)." }
                            ?? "Start when you reach the mountain. Runs, lifts and your mountain are worked out for you."
                        )
                        .font(.system(size: 14))
                        .foregroundColor(p.onPrimaryContainer.opacity(0.85))

                        Button {
                            if tracker.isLocationBlocked {
                                askForLocation = true
                            } else {
                                tracker.start(simulatedFallback: false)
                            }
                        } label: {
                            HStack(spacing: 8) {
                                Image(systemName: "play.fill")
                                Text("Start tracking")
                                    .font(.system(size: 16, weight: .semibold))
                            }
                            .foregroundColor(p.onPrimary)
                            .frame(maxWidth: .infinity)
                            .frame(height: 54)
                            .background(p.primary)
                            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .padding(.top, 8)

                        #if targetEnvironment(simulator)
                        Button {
                            tracker.start(simulatedFallback: true)
                        } label: {
                            Text("Run with simulated mountain GPS")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundColor(p.onPrimaryContainer)
                                .frame(maxWidth: .infinity)
                                .padding(.vertical, 6)
                        }
                        #endif

                    }
                    .padding(20)
                }
                if tracker.isLocationBlocked { LocationBlockedCard(tracker: tracker) }

                // Current Season 2x2 Equal-Height StatGrid + Goals
                SectionTitle("\(season.label) season")
                StatGrid(columns: 2, spacing: 10) {
                    StatTile("Days", value: "\(totals.days)")
                    StatTile("Runs", value: "\(totals.runs)", accent: p.run)
                    StatTile("Vertical", value: Units.height(m: totals.verticalM, system: u))
                    StatTile("Distance", value: Units.distance(m: totals.distanceM, system: u))
                }

                if settings.goalVerticalM > 0 {
                    GoalBar(
                        title: "Vertical goal",
                        fraction: totals.verticalM / settings.goalVerticalM,
                        caption: "\(Units.height(m: totals.verticalM, system: u)) of \(Units.height(m: settings.goalVerticalM, system: u))"
                    )
                    .padding(.top, 4)
                }
                if settings.goalDays > 0 {
                    GoalBar(
                        title: "Days goal",
                        fraction: Double(totals.days) / Double(settings.goalDays),
                        caption: "\(totals.days) of \(settings.goalDays) days"
                    )
                    .padding(.top, 4)
                }

                // Recent 3 Days
                SectionTitle("Recent days")
                let finished = appState.sessions.filter(\.isFinished)
                let recent = Array(finished.prefix(3))
                if recent.isEmpty {
                    AppCard {
                        VStack(alignment: .leading, spacing: 4) {
                            Text("No days yet")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(p.onSurface)
                            Text("Tap Start tracking when you get to the mountain, and put your phone in your pocket. Or bring in days from another app in Settings → Import & export.")
                                .font(.system(size: 14))
                                .foregroundColor(p.onSurfaceVariant)
                        }
                        .padding(16)
                    }
                } else {
                    VStack(spacing: 8) {
                        ForEach(recent) { session in
                            DayRowCard(session: session, units: u) {
                                onOpenDay(session.id)
                            }
                        }
                    }
                    if finished.count > 3 {
                        Button("All \(finished.count) days") {
                            onOpenAllDays()
                        }
                        .font(.system(size: 14, weight: .semibold))
                        .foregroundColor(p.primary)
                        .frame(maxWidth: .infinity, alignment: .trailing)
                        .padding(.top, 2)
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 10)
        }
        .alert("SkiLog can't see where you are", isPresented: $askForLocation) {
            Button("Open Settings") { LocationBlockedCard.openSettings() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(LocationBlockedCard.reason(tracker))
        }
    }
}

/// Says why nothing can be recorded, and leads to the switch for it.
private struct LocationBlockedCard: View {
    @Environment(\.skiPalette) private var p
    @ObservedObject var tracker: TrackingManager

    static func reason(_ tracker: TrackingManager) -> String {
        tracker.isPreciseLocationOff
            ? "Precise Location is off for SkiLog. Without it no run or lift can be found. Turn it on in Settings under Location."
            : "Location is off for SkiLog. Without it nothing can be recorded. Allow it in Settings under Location."
    }

    static func openSettings() {
        if let url = URL(string: UIApplication.openSettingsURLString) { UIApplication.shared.open(url) }
    }

    var body: some View {
        AppCard(radius: 14, color: p.errorContainer) {
            HStack(spacing: 10) {
                Text(Self.reason(tracker))
                    .font(.system(size: 13))
                    .foregroundColor(p.onErrorContainer)
                Spacer(minLength: 0)
                Button("Settings") { Self.openSettings() }
                    .font(.system(size: 14, weight: .semibold))
                    .foregroundColor(p.onErrorContainer)
            }
            .padding(12)
        }
    }
}

// MARK: - Interrupted Crash Recovery View

private struct InterruptedRecoveryView: View {
    @Environment(\.skiPalette) private var p
    @ObservedObject var tracker: TrackingManager
    let settings: AppSettings

    var body: some View {
        let u = settings.units
        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                AppCard(radius: 20, color: p.tertiaryContainer) {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack(spacing: 8) {
                            Image(systemName: "exclamationmark.triangle.fill")
                                .foregroundColor(p.onTertiaryContainer)
                            Text("Your last day was interrupted")
                                .font(.system(size: 17, weight: .bold))
                                .foregroundColor(p.onTertiaryContainer)
                        }
                        Text(tracker.stats.runCount == 0 && tracker.stats.liftCount == 0 ? "SkiLog was closed while recording. Everything up to \(Fmt.time(tracker.lastFixAtMs)) was kept." : "SkiLog was closed while recording, but everything up to \(Fmt.time(tracker.lastFixAtMs)) was kept: \(Fmt.count(tracker.stats.runCount, "run")), \(Units.distance(m: tracker.stats.distanceM, system: u)) and \(Units.height(m: tracker.stats.verticalM, system: u)) of vertical so far.")
                            .font(.system(size: 14))
                            .foregroundColor(p.onTertiaryContainer)

                        Button {
                            tracker.resumeInterrupted()
                        } label: {
                            Text("Carry on recording")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(p.onPrimary)
                                .frame(maxWidth: .infinity)
                                .frame(height: 46)
                                .background(p.primary)
                                .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                        }
                        .buttonStyle(.plain)

                        Button {
                            tracker.saveInterruptedAsIs()
                        } label: {
                            Text("Save the day as it is")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(p.onTertiaryContainer)
                                .frame(maxWidth: .infinity)
                                .frame(height: 46)
                                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(p.onTertiaryContainer.opacity(0.4), lineWidth: 1))
                        }
                        .buttonStyle(.plain)
                    }
                    .padding(18)
                }
            }
            .padding(16)
        }
    }
}

// MARK: - Single-Page Live HUD (fits without scrolling; bottom controls pinned)

private struct LiveHomeContent: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p
    @ObservedObject var tracker: TrackingManager
    let onOpenLap: (Int64) -> Void
    let onToast: (String) -> Void

    @State private var confirmStop = false
    /// One sheet at a time. Two of them can't take turns: iOS drops the second one while the first still closes.
    private enum LiveSheet: Identifiable {
        case runs
        case segment(SkiSegment, Int)
        case photo(SkiPhoto)

        var id: String {
            switch self {
            case .runs: return "runs"
            case .segment(let s, _): return s.id.uuidString
            case .photo(let photo): return "photo \(photo.id)"
            }
        }
    }

    @State private var sheet: LiveSheet? = nil
    @State private var sheetShowAll = false
    @State private var showingCamera = false
    @State private var cameraLaunchedAtMs: Int64 = 0

    private var livePhotos: [SkiPhoto] {
        guard let sid = tracker.sessionId else { return [] }
        return appState.repository.photos(for: sid)
    }

    var body: some View {
        let settings = appState.settings
        let u = settings.units
        let st = tracker.stats
        let finishing = tracker.status == .finishing
        let paused = tracker.status == .paused
        let waiting = tracker.status == .waitingForGps

        TimelineView(.periodic(from: .now, by: 1.0)) { ctx in
            let nowMs = Int64(ctx.date.timeIntervalSince1970 * 1000)

            let page = VStack(spacing: 8) {
                // 1. Top status row: Activity pill, GPS signal chip, mountain name, tabular elapsed clock
                HStack(spacing: 8) {
                    let actLabel: String = {
                        if finishing { return "Saving…" }
                        if paused { return "Paused" }
                        if waiting { return tracker.isLocationBlocked ? "No location" : "Looking for GPS…" }
                        return tracker.activity.label(for: tracker.sport)
                    }()
                    let actColor: Color = {
                        if paused || waiting || finishing { return p.outline }
                        switch tracker.activity {
                        case .skiing: return p.run
                        case .onLift: return p.lift
                        case .climbing: return p.climb
                        default: return p.onSurfaceVariant
                        }
                    }()
                    Pill(actLabel, color: actColor)
                    gpsChip(nowMs: nowMs)
                    if let mName = tracker.mountain?.name, !mName.isEmpty {
                        HStack(spacing: 3) {
                            Image(systemName: "mappin.and.ellipse")
                                .font(.system(size: 11))
                                .foregroundColor(p.primary)
                            Text(mName)
                                .font(.system(size: 12))
                                .foregroundColor(p.onSurfaceVariant)
                                .lineLimit(1)
                        }
                    }
                    Spacer(minLength: 4)
                    Text(Units.clock(ms: tracker.elapsedMs(nowMs: nowMs)))
                        .font(.system(size: 20, weight: .bold).monospacedDigit())
                        .foregroundColor(p.onSurface)
                }

                if finishing {
                    ProgressView().frame(maxWidth: .infinity)
                }

                // 2. Flexible Center: Large 80pt responsive speedometer OR LapPanel
                if tracker.lapState.phase != .none {
                    LapPanelView(
                        tracker: tracker,
                        settings: settings,
                        courses: appState.courses,
                        laps: appState.laps,
                        onToggleAutoStart: { on in appState.updateSettings { $0.lapAutoStart = on } },
                        onOpenLap: onOpenLap
                    )
                    .frame(maxHeight: .infinity)
                } else {
                    AppCard(radius: 22) {
                        VStack(spacing: 2) {
                            let spd = (paused || waiting) ? 0.0 : tracker.speedMps
                            Text(Units.num(Units.speedValue(mps: spd, system: u), decimals: 0))
                                .font(.system(size: 80, weight: .black).monospacedDigit())
                                .foregroundColor(p.onSurface)
                                .lineLimit(1)
                                .minimumScaleFactor(0.55)
                            Text(Units.speedLabel(system: u))
                                .font(.system(size: 16, weight: .medium))
                                .foregroundColor(p.onSurfaceVariant)
                            if !tracker.altM.isNaN {
                                Text("Altitude \(Units.height(m: tracker.altM, system: u))")
                                    .font(.system(size: 14).monospacedDigit())
                                    .foregroundColor(p.onSurfaceVariant)
                                    .padding(.top, 2)
                            }
                        }
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 8)
                    }
                    .frame(minHeight: 120, maxHeight: .infinity)
                }

                if tracker.isLocationBlocked {
                    LocationBlockedCard(tracker: tracker)
                } else if let msg = tracker.message {
                    AppCard(radius: 12, color: p.errorContainer) {
                        Text(msg)
                            .font(.system(size: 12))
                            .foregroundColor(p.onErrorContainer)
                            .padding(10)
                    }
                }

                // 3. Compact 3x2 Equal-Height StatGrid
                StatGrid(columns: 3, spacing: 8) {
                    StatTile("Runs", value: "\(st.runCount)", accent: p.run, compact: true) {
                        sheetShowAll = false; sheet = .runs
                    }
                    StatTile("Vertical", value: Units.height(m: st.verticalM, system: u), compact: true)
                    StatTile("Distance", value: Units.distance(m: st.distanceM, system: u), compact: true)
                    StatTile("Top speed", value: st.topSpeed > 0 ? Units.speed(mps: st.topSpeed, system: u) : "–", compact: true)
                    StatTile("Lifts", value: "\(st.liftCount)", accent: p.lift, compact: true) {
                        sheetShowAll = true; sheet = .runs
                    }
                    StatTile("Avg speed", value: st.avgSpeed > 0 ? Units.speed(mps: st.avgSpeed, system: u) : "–", compact: true)
                }

                // 4. Tappable Last Run Summary Card
                if let lastRun = tracker.lastRun {
                    Button {
                        sheetShowAll = false
                        sheet = .runs
                    } label: {
                        AppCard(radius: 14) {
                            HStack(spacing: 8) {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("Last run")
                                        .font(.system(size: 11, weight: .medium))
                                        .foregroundColor(p.onSurfaceVariant)
                                    Text("\(Units.height(m: lastRun.verticalM, system: u)) down · \(Units.distanceShort(m: lastRun.distanceM, system: u)) · \(Units.duration(ms: lastRun.durationMs))")
                                        .font(.system(size: 14, weight: .semibold).monospacedDigit())
                                        .foregroundColor(p.onSurface)
                                        .lineLimit(1)
                                }
                                Spacer(minLength: 4)
                                Text("Top \(Units.speed(mps: lastRun.maxSpeed, system: u))")
                                    .font(.system(size: 12).monospacedDigit())
                                    .foregroundColor(p.onSurfaceVariant)
                                Image(systemName: "chevron.right")
                                    .font(.system(size: 12, weight: .semibold))
                                    .foregroundColor(p.onSurfaceVariant)
                            }
                            .padding(.horizontal, 14)
                            .padding(.vertical, 9)
                        }
                    }
                    .buttonStyle(.plain)
                }

                // 5. Fast Lap Bar (when not armed/active)
                if tracker.lapState.phase == .none && !finishing && !paused && !waiting {
                    LapPanelView(
                        tracker: tracker,
                        settings: settings,
                        courses: appState.courses,
                        laps: appState.laps,
                        onToggleAutoStart: { on in appState.updateSettings { $0.lapAutoStart = on } },
                        onOpenLap: onOpenLap
                    )
                }

                // 6. Pinned Bottom Controls: Camera (+ badge), Pause/Resume, Stop
                HStack(spacing: 10) {
                    Button {
                        cameraLaunchedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
                        showingCamera = true
                    } label: {
                        ZStack(alignment: .topTrailing) {
                            Image(systemName: "camera.fill")
                                .font(.system(size: 18))
                                .foregroundColor((!finishing && !waiting && tracker.sessionId != nil) ? p.onSurface : p.outline)
                                .frame(width: 52, height: 48)
                                .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(p.outlineVariant, lineWidth: 1.2))
                            if !livePhotos.isEmpty {
                                Text("\(livePhotos.count)")
                                    .font(.system(size: 10, weight: .bold))
                                    .foregroundColor(p.onPrimary)
                                    .padding(.horizontal, 5)
                                    .padding(.vertical, 2)
                                    .background(p.primary)
                                    .clipShape(Capsule())
                                    .offset(x: 4, y: -4)
                            }
                        }
                    }
                    .buttonStyle(.plain)
                    .disabled(finishing || waiting || tracker.sessionId == nil)
                    .accessibilityLabel(livePhotos.isEmpty ? "Take a photo" : "Take a photo, \(livePhotos.count) so far")

                    Button {
                        if paused { tracker.resume() } else { tracker.pause() }
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: paused ? "play.fill" : "pause.fill")
                            Text(paused ? "Resume" : "Pause")
                                .font(.system(size: 15, weight: .semibold))
                        }
                        .foregroundColor(p.onSurface)
                        .frame(maxWidth: .infinity)
                        .frame(height: 48)
                        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(p.outlineVariant, lineWidth: 1.2))
                    }
                    .buttonStyle(.plain)
                    .disabled(finishing)

                    Button {
                        confirmStop = true
                    } label: {
                        HStack(spacing: 6) {
                            Image(systemName: "stop.fill")
                            Text("Stop")
                                .font(.system(size: 15, weight: .semibold))
                        }
                        .foregroundColor(p.onError)
                        .frame(maxWidth: .infinity)
                        .frame(height: 48)
                        .background(p.error)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    }
                    .buttonStyle(.plain)
                    .disabled(finishing)
                }
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 8)

            // Turned on its side, the phone is not high enough for everything.
            ViewThatFits(in: .vertical) {
                page
                ScrollView { page }
            }
        }
        .alert("Finish this day?", isPresented: $confirmStop) {
            Button("Finish and save", role: .destructive) { tracker.stop() }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("SkiLog will work out your runs and lifts and save the day. This can't be resumed afterward.")
        }
        .sheet(item: $sheet) { open in
            switch open {
            case .runs:
                LiveRunsSheet(
                    tracker: tracker,
                    photos: livePhotos,
                    showAll: $sheetShowAll,
                    onOpenLap: { id in sheet = nil; onOpenLap(id) },
                    onOpenSegment: { seg, num in sheet = .segment(seg, num) },
                    onOpenPhoto: { sheet = .photo($0) }
                )
            case .segment(let seg, let num):
                SegmentDetailSheet(
                    segment: seg,
                    number: num,
                    track: tracker.snapshotTrack(),
                    photos: livePhotos,
                    units: u,
                    tileStore: appState.tileStore,
                    photoStore: appState.photoStore,
                    onPhotoClick: { sheet = .photo($0) }
                )
            case .photo(let photo):
                PhotoViewerSheet(
                    photo: photo,
                    photoStore: appState.photoStore,
                    units: u,
                    onUpdateCaption: { txt in appState.updatePhotoCaption(id: photo.id, caption: txt) },
                    onRemove: { appState.deletePhoto(id: photo.id) }
                )
            }
        }
        #if canImport(UIKit)
        .fullScreenCover(isPresented: $showingCamera) {
            CameraCaptureSheet(
                onImage: { img in
                    showingCamera = false
                    if let sid = tracker.sessionId,
                       let pinned = appState.photoStore.pinImage(
                        img,
                        sessionId: sid,
                        launchedAtMs: cameraLaunchedAtMs,
                        track: tracker.snapshotTrack(),
                        lastFix: tracker.lastFixLocation
                       ) {
                        appState.addPhoto(pinned)
                        onToast("Photo added to the map")
                    } else {
                        onToast("The photo could not be added.")
                    }
                },
                onCancel: { showingCamera = false }
            )
            .ignoresSafeArea()
        }
        #endif
    }

    @ViewBuilder
    private func gpsChip(nowMs: Int64) -> some View {
        let fresh = tracker.lastFixAtMs > 0 && (nowMs - tracker.lastFixAtMs) < 15_000
        let acc = tracker.gpsAccuracyM
        let good = fresh && !acc.isNaN && acc <= 15
        let color = good ? p.good : (fresh ? p.warn : p.outline)
        HStack(spacing: 3) {
            Image(systemName: fresh ? "location.fill" : "location.slash")
                .font(.system(size: 10))
            if tracker.isSimulatedMode {
                Text("Sim")
            } else if fresh && !acc.isNaN {
                Text("±\(Units.height(m: Double(acc), system: appState.unitSystem))")
            } else {
                Text("GPS")
            }
        }
        .font(.system(size: 11, weight: .semibold).monospacedDigit())
        .foregroundColor(color)
        .padding(.horizontal, 7)
        .padding(.vertical, 3)
        .background(color.opacity(0.14))
        .clipShape(Capsule())
        .fixedSize()
        .accessibilityElement(children: .combine)
        .accessibilityLabel(fresh ? "GPS signal is \(good ? "good" : "weak")" : "No GPS signal")
    }
}

// MARK: - LiveRunsSheet

private struct LiveRunsSheet: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p
    @Environment(\.dismiss) private var dismiss

    @ObservedObject var tracker: TrackingManager
    let photos: [SkiPhoto]
    @Binding var showAll: Bool
    let onOpenLap: (Int64) -> Void
    let onOpenSegment: (SkiSegment, Int) -> Void
    let onOpenPhoto: (SkiPhoto) -> Void

    var body: some View {
        let u = appState.unitSystem
        let st = tracker.stats
        let numbered: [(SkiSegment, Int)] = {
            var counters: [SegmentType: Int] = [:]
            return tracker.segments.compactMap { seg in
                guard seg.type != .rest else { return nil }
                let n = (counters[seg.type] ?? 0) + 1
                counters[seg.type] = n
                return (seg, n)
            }
        }()
        let visible = numbered.filter { showAll || $0.0.type == .run }.reversed()
        let sessionLaps = tracker.sessionId.map { appState.repository.laps(for: $0) } ?? []

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    HStack {
                        VStack(alignment: .leading, spacing: 2) {
                            Text("Today's runs")
                                .font(.system(size: 20, weight: .bold))
                                .foregroundColor(p.onSurface)
                            Text("\(Fmt.count(st.runCount, "run")) · \(Fmt.count(st.liftCount, "lift")) · \(Units.height(m: st.verticalM, system: u)) vertical")
                                .font(.system(size: 12))
                                .foregroundColor(p.onSurfaceVariant)
                        }
                        Spacer()
                        FilterChipButton("Runs", selected: !showAll) { showAll = false }
                        FilterChipButton("All", selected: showAll) { showAll = true }
                    }

                    if st.runCount > 0 {
                        StatGrid(columns: 3, spacing: 8) {
                            StatTile("Longest", value: Units.distanceShort(m: st.longestRunM, system: u), compact: true)
                            StatTile("Biggest drop", value: Units.height(m: st.biggestDropM, system: u), compact: true)
                            StatTile("Steepest", value: Units.slope(degrees: st.steepestDeg), compact: true)
                        }
                        if st.maxAlt > 0 {
                            let liftPart = st.liftVerticalM > 0 ? " · \(Units.height(m: st.liftVerticalM, system: u)) up on lifts" : ""
                            Text("Altitude \(Units.height(m: st.minAlt, system: u)) – \(Units.height(m: st.maxAlt, system: u))\(liftPart)")
                                .font(.system(size: 11))
                                .foregroundColor(p.onSurfaceVariant)
                        }
                    }

                    if !photos.isEmpty {
                        Text("Photos · \(photos.count)")
                            .font(.system(size: 14, weight: .semibold))
                            .foregroundColor(p.onSurface)
                        PhotoStripView(photos: photos, photoStore: appState.photoStore, onSelect: onOpenPhoto)
                    }

                    if visible.isEmpty && sessionLaps.isEmpty {
                        AppCard(radius: 14) {
                            Text(showAll ? "No completed runs or lifts yet." : "No completed runs yet. They'll appear here as soon as you finish one.")
                                .font(.system(size: 14))
                                .foregroundColor(p.onSurfaceVariant)
                                .padding(16)
                        }
                    } else {
                        if !visible.isEmpty {
                            Text("Tap a run or lift to see it on the map.")
                                .font(.system(size: 11))
                                .foregroundColor(p.onSurfaceVariant)
                        }
                        ForEach(Array(visible), id: \.0.id) { seg, n in
                            let color = p.color(for: seg.type)
                            let rideDown = seg.isRideDown
                            Button { onOpenSegment(seg, n) } label: {
                                AppCard(radius: 14) {
                                    HStack(spacing: 12) {
                                        Text("\(n)")
                                            .font(.system(size: 14, weight: .bold))
                                            .foregroundColor(color)
                                            .frame(width: 34, height: 34)
                                            .background(color.opacity(0.18))
                                            .clipShape(Circle())

                                        VStack(alignment: .leading, spacing: 2) {
                                            Text("\(seg.type.label) \(n)\(rideDown ? " (ride down)" : "")")
                                                .font(.system(size: 14, weight: .semibold))
                                                .foregroundColor(p.onSurface)
                                            Text("\(Fmt.time(seg.startTimeMs)) · \(Units.duration(ms: seg.durationMs)) · \(Units.distanceShort(m: seg.distanceM, system: u))")
                                                .font(.system(size: 12))
                                                .foregroundColor(p.onSurfaceVariant)
                                        }
                                        Spacer(minLength: 4)
                                        VStack(alignment: .trailing, spacing: 2) {
                                            let arrow = (seg.type == .run || rideDown) ? "↓ " : "↑ "
                                            let vert = rideDown ? (seg.startAlt - seg.endAlt) : seg.verticalM
                                            Text(arrow + Units.height(m: vert, system: u))
                                                .font(.system(size: 14, weight: .bold).monospacedDigit())
                                                .foregroundColor(p.onSurface)
                                            Text(seg.type == .run ? "top \(Units.speed(mps: seg.maxSpeed, system: u))" : "avg \(Units.speed(mps: seg.avgSpeed, system: u))")
                                                .font(.system(size: 11).monospacedDigit())
                                                .foregroundColor(p.onSurfaceVariant)
                                        }
                                    }
                                    .padding(.horizontal, 12)
                                    .padding(.vertical, 10)
                                }
                            }
                            .buttonStyle(.plain)
                        }

                        if !sessionLaps.isEmpty {
                            SectionTitle("Fast laps today")
                            ForEach(Array(sessionLaps.enumerated()), id: \.element.id) { idx, lap in
                                let course = appState.courses.first { c in c.laps.contains { $0.id == lap.id } }
                                let rank = course.flatMap { c in c.laps.firstIndex(where: { $0.id == lap.id }).map { $0 + 1 } }
                                LapRowView(
                                    rank: (course?.laps.count ?? 0) > 1 ? rank : nil,
                                    title: "Lap \(idx + 1) · \(Fmt.time(lap.startTimeMs))",
                                    subtitle: "\(course?.name ?? "Fast lap") · top \(Units.speed(mps: lap.topSpeed, system: u))",
                                    timeMs: lap.durationMs,
                                    deltaMs: (course?.laps.count ?? 0) > 1 ? (lap.durationMs - (course?.best.durationMs ?? lap.durationMs)) : nil,
                                    action: { onOpenLap(lap.id) }
                                )
                            }
                        }
                    }
                }
                .padding(16)
            }
            .background(p.background.ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}
