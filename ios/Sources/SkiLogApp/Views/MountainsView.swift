import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct MountainsView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    @State private var openedMountainKey: String? = nil

    public init() {}

    public var body: some View {
        let u = appState.unitSystem
        let visited = SeasonAnalytics.byMountain(appState.days)

        NavigationStack {
            Group {
                if visited.isEmpty {
                    EmptyStateView(
                        icon: "mountain.2.fill",
                        title: "No mountains yet",
                        body: "SkiLog recognizes the mountain from where you ski across \(appState.catalog.all.count) built-in ski areas. The ones you've visited appear here with lifetime totals."
                    )
                } else {
                    ScrollView {
                        VStack(alignment: .leading, spacing: 10) {
                            let knownCount = visited.filter { $0.key != SeasonAnalytics.unknownMountainKey }.count
                            Text("\(knownCount) mountain\(knownCount == 1 ? "" : "s") skied")
                                .font(.system(size: 13))
                                .foregroundColor(p.onSurfaceVariant)

                            ForEach(visited) { m in
                                let region = appState.sessions.first { ($0.mountainKey.isEmpty ? SeasonAnalytics.unknownMountainKey : $0.mountainKey) == m.key }?.mountainRegion ?? ""
                                Button {
                                    if m.key != SeasonAnalytics.unknownMountainKey {
                                        openedMountainKey = m.key
                                    }
                                } label: {
                                    AppCard(radius: 18) {
                                        VStack(alignment: .leading, spacing: 5) {
                                            Text(m.name)
                                                .font(.system(size: 17, weight: .bold))
                                                .foregroundColor(p.onSurface)
                                                .lineLimit(1)
                                            if !region.isEmpty {
                                                Text(region)
                                                    .font(.system(size: 12))
                                                    .foregroundColor(p.onSurfaceVariant)
                                            }
                                            HStack {
                                                figure("\(m.totals.days)", m.totals.days == 1 ? "day" : "days")
                                                Spacer()
                                                figure("\(m.totals.runs)", "runs")
                                                Spacer()
                                                figure(Units.height(m: m.totals.verticalM, system: u), "vertical")
                                                Spacer()
                                                figure(Units.speed(mps: m.totals.topSpeed, system: u), "top speed")
                                            }
                                            .padding(.top, 6)

                                            Text("Last here \(Fmt.shortDay(m.lastDay)), \(Fmt.year(m.lastDay))")
                                                .font(.system(size: 11))
                                                .foregroundColor(p.onSurfaceVariant)
                                                .padding(.top, 2)
                                        }
                                        .padding(16)
                                    }
                                }
                                .buttonStyle(.plain)
                            }
                        }
                        .padding(16)
                    }
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(p.background.ignoresSafeArea())
            .navigationTitle("Mountains")
            .navigationBarTitleDisplayMode(.inline)
            .compatNavigationDestination(item: $openedMountainKey) { key in
                MountainDetailView(mountainKey: key)
            }
        }
    }

    private func figure(_ value: String, _ label: String) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(value)
                .font(.system(size: 14, weight: .bold).monospacedDigit())
                .foregroundColor(p.onSurface)
                .lineLimit(1)
            Text(label)
                .font(.system(size: 11))
                .foregroundColor(p.onSurfaceVariant)
        }
    }
}

// MARK: - MountainDetailView (6-tile stats, offline map card, multi-day heatmap, season table, days)

public struct MountainDetailView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    let mountainKey: String

    @State private var terrainStyle: TerrainStyle = .trails
    @State private var heatmapLines: [MapLine] = []
    @State private var bounds: TerrainBounds? = nil
    @State private var loadingLines = true
    @State private var isCached = false
    @State private var caching = false
    @State private var savingFailed = false
    @State private var openedDayId: String? = nil

    public init(mountainKey: String) {
        self.mountainKey = mountainKey
    }

    public var body: some View {
        let u = appState.unitSystem
        let sessions = appState.sessions.filter { $0.isFinished && ($0.mountainKey.isEmpty ? SeasonAnalytics.unknownMountainKey : $0.mountainKey) == mountainKey }
        let days = sessions.map { $0.toDayStat() }
        let totals = SeasonAnalytics.totals(days)
        let seasons = SeasonAnalytics.bySeason(days, startMonth: appState.settings.seasonStartMonth)
        let mountain = appState.catalog.byKey(mountainKey) ?? sessions.first?.mountain
        let title = mountain?.name ?? sessions.first?.mountainName ?? "Mountain"
        let region = mountain?.subtitle ?? sessions.first?.mountainRegion ?? ""

        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if !region.isEmpty {
                    Text(region)
                        .font(.system(size: 13))
                        .foregroundColor(p.onSurfaceVariant)
                }

                // 6-tile Equal-Height StatGrid
                StatGrid(columns: 2, spacing: 10) {
                    StatTile("Days", value: "\(totals.days)", sub: "\(seasons.count) season\(seasons.count == 1 ? "" : "s")")
                    StatTile("Runs", value: "\(totals.runs)", sub: "\(Units.num(totals.avgRunsPerDay, decimals: 1)) a day", accent: p.run)
                    StatTile("Vertical", value: Units.height(m: totals.verticalM, system: u), sub: "best day \(Units.height(m: totals.bestDayVerticalM, system: u))")
                    StatTile("Distance", value: Units.distance(m: totals.distanceM, system: u))
                    StatTile("Top speed", value: Units.speed(mps: totals.topSpeed, system: u))
                    StatTile("Highest point", value: Units.height(m: totals.maxAlt, system: u))
                }

                // Offline Map Card
                if let m = mountain {
                    SectionTitle("Resort trail & terrain map")
                    AppCard {
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(m.name)
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundColor(p.onSurface)
                                Text(isCached ? "Saved for offline use on the mountain" : savingFailed ? "Some of it could not be loaded. Try again on Wi-Fi." : "Save for offline ski days")
                                    .font(.system(size: 12))
                                    .foregroundColor(isCached ? p.good : savingFailed ? p.error : p.onSurfaceVariant)
                            }
                            Spacer()
                            if isCached {
                                Image(systemName: "checkmark.circle.fill")
                                    .foregroundColor(p.good)
                            } else if caching {
                                ProgressView()
                            } else {
                                Button("Save offline") { saveOffline(m) }
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundColor(p.primary)
                            }
                        }
                        .padding(14)
                    }
                }

                // Multi-day Heatmap
                SectionTitle("Everywhere you've skied")
                TrackMapView(
                    lines: heatmapLines,
                    tileStore: appState.tileStore,
                    height: 300,
                    terrainBounds: bounds,
                    terrainStyle: terrainStyle,
                    onStyleChange: { terrainStyle = $0 },
                    units: u
                )
                if loadingLines {
                    ProgressView().frame(maxWidth: .infinity)
                } else {
                    Text("Every run you've done here\(sessions.count > 40 ? " (latest 40 days)" : ""). Use the toggle on the map to switch between Clean, Trails, Topo, or Satellite.")
                        .font(.system(size: 11))
                        .foregroundColor(p.onSurfaceVariant)
                }

                // Season-by-season Table
                if !seasons.isEmpty {
                    SectionTitle("Season by season")
                    AppCard {
                        VStack(spacing: 8) {
                            HStack {
                                Text("Season").frame(maxWidth: .infinity, alignment: .leading)
                                Text("Days").frame(width: 48, alignment: .trailing)
                                Text("Runs").frame(width: 56, alignment: .trailing)
                                Text("Vertical").frame(width: 88, alignment: .trailing)
                            }
                            .font(.system(size: 12, weight: .medium))
                            .foregroundColor(p.onSurfaceVariant)

                            ForEach(seasons, id: \.0) { season, t in
                                HStack {
                                    Text(season.label).fontWeight(.medium).frame(maxWidth: .infinity, alignment: .leading)
                                    Text("\(t.days)").monospacedDigit().frame(width: 48, alignment: .trailing)
                                    Text("\(t.runs)").monospacedDigit().frame(width: 56, alignment: .trailing)
                                    Text(Units.height(m: t.verticalM, system: u)).monospacedDigit().frame(width: 88, alignment: .trailing)
                                }
                                .font(.system(size: 14))
                                .foregroundColor(p.onSurface)
                            }
                        }
                        .padding(14)
                    }
                }

                // Days Here
                SectionTitle("Days here")
                ForEach(sessions) { s in
                    DayRowCard(session: s, units: u) {
                        openedDayId = s.id
                    }
                }
            }
            .padding(16)
        }
        .background(p.background.ignoresSafeArea())
        .navigationTitle(title)
        .navigationBarTitleDisplayMode(.inline)
        .compatNavigationDestination(item: $openedDayId) { dayId in
            DayDetailView(sessionId: dayId)
        }
        .onAppear { loadHeatmap(sessions: sessions, mountain: mountain) }
    }

    private func loadHeatmap(sessions: [SkiSession], mountain: Mountain?) {
        if let m = mountain {
            isCached = appState.tileStore.isMountainCached(m.key)
            bounds = TerrainBounds.around(mountain: m)
        }
        let target = Array(sessions.prefix(40))
        let repo = appState.repository
        let runColor = Color(hex: 0x2F7DE1, alpha: 0.35)
        Task.detached(priority: .userInitiated) {
            var out: [MapLine] = []
            var minLat = 90.0, maxLat = -90.0, minLon = 180.0, maxLon = -180.0
            var hasCoords = false
            for s in target {
                guard let track = repo.loadTrack(for: s.id), !track.isEmpty else { continue }
                for seg in s.segments where seg.type == .run {
                    let a = max(0, min(track.count - 1, seg.startIdx))
                    let b = max(a, min(track.count - 1, seg.endIdx))
                    let strideVal = max(1, (b - a + 1) / 120)
                    var idx = Array(Swift.stride(from: a, through: b, by: strideVal))
                    if idx.last != b { idx.append(b) }
                    out.append(MapLine(lat: idx.map { track.lat[$0] }, lon: idx.map { track.lon[$0] }, color: runColor, widthPt: 2.5, tappable: false))
                    for i in idx {
                        hasCoords = true
                        minLat = min(minLat, track.lat[i]); maxLat = max(maxLat, track.lat[i])
                        minLon = min(minLon, track.lon[i]); maxLon = max(maxLon, track.lon[i])
                    }
                }
            }
            let finalBounds = hasCoords ? TerrainBounds.overview(minLat: minLat, maxLat: maxLat, minLon: minLon, maxLon: maxLon) : nil
            let lines = out
            await MainActor.run {
                self.heatmapLines = lines
                if let fb = finalBounds { self.bounds = fb }
                self.loadingLines = false
            }
        }
    }

    private func saveOffline(_ m: Mountain) {
        #if canImport(UIKit)
        caching = true
        Task {
            let ok = await appState.tileStore.prefetchMountain(m)
            await MainActor.run {
                caching = false
                savingFailed = !ok
                isCached = appState.tileStore.isMountainCached(m.key)
            }
        }
        #endif
    }
}
