import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct StatsView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    @State private var selectedSeasonYear: Int? = nil
    @State private var didInitSeason = false
    @State private var selectedMountainKey: String? = nil
    @State private var openedDayId: String? = nil
    @State private var openedMountainKey: String? = nil
    @State private var openLaps = false

    public init() {}

    public var body: some View {
        let u = appState.unitSystem
        let allDays = appState.days

        NavigationStack {
            Group {
                if allDays.isEmpty {
                    EmptyStateView(
                        icon: "chart.bar.fill",
                        title: "Nothing to analyze yet",
                        body: "Once you've recorded or imported a ski day, your seasons, mountains and records show up here."
                    )
                } else {
                    statsBody(units: u)
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity)
            .background(p.background.ignoresSafeArea())
            .navigationTitle("Stats")
            .navigationBarTitleDisplayMode(.inline)
            .compatNavigationDestination(item: $openedDayId) { dayId in
                DayDetailView(sessionId: dayId)
            }
            .compatNavigationDestination(item: $openedMountainKey) { key in
                MountainDetailView(mountainKey: key)
            }
            .navigationDestination(isPresented: $openLaps) {
                LapsView()
            }
            .onAppear {
                if !didInitSeason, !appState.days.isEmpty {
                    didInitSeason = true
                    if appState.seasons.contains(appState.currentSeason) {
                        selectedSeasonYear = appState.currentSeason.startYear
                    } else {
                        selectedSeasonYear = appState.seasons.first?.startYear
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func statsBody(units u: UnitSystem) -> some View {
        let season = selectedSeasonYear.map { Season(startYear: $0, startMonth: appState.settings.seasonStartMonth) }
        let days = appState.daysIn(season: season, mountainKey: selectedMountainKey)
        let totals = SeasonAnalytics.totals(days)
        let mountainsInScope = SeasonAnalytics.byMountain(appState.daysIn(season: season))

        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                // Season & Mountain filter menus
                HStack(spacing: 8) {
                    Menu {
                        Button("All time") { selectedSeasonYear = nil; selectedMountainKey = nil }
                        ForEach(appState.seasons, id: \.self) { s in
                            Button("\(s.label) season") { selectedSeasonYear = s.startYear; selectedMountainKey = nil }
                        }
                    } label: {
                        filterPill(season?.label ?? "All time")
                    }

                    if mountainsInScope.count > 1 || selectedMountainKey != nil {
                        let mLabel = mountainsInScope.first { $0.key == selectedMountainKey }?.name ?? "All mountains"
                        Menu {
                            Button("All mountains") { selectedMountainKey = nil }
                            ForEach(mountainsInScope) { m in
                                Button("\(m.name) (\(m.totals.days))") { selectedMountainKey = m.key }
                            }
                        } label: {
                            filterPill(mLabel)
                        }
                    }
                    Spacer()
                }

                if days.isEmpty {
                    Text("No days match.")
                        .foregroundColor(p.onSurfaceVariant)
                        .padding(.top, 24)
                } else {
                    // 10-Tile Equal-Height StatGrid
                    SectionTitle(season.map { "\($0.label) season" } ?? "All time")
                    StatGrid(columns: 2, spacing: 10) {
                        StatTile("Days", value: "\(totals.days)")
                        StatTile("Runs", value: "\(totals.runs)", sub: "\(Units.num(totals.avgRunsPerDay, decimals: 1)) a day", accent: p.run)
                        StatTile("Vertical", value: Units.height(m: totals.verticalM, system: u), sub: "\(Units.height(m: totals.avgVerticalPerDay, system: u)) a day")
                        StatTile("Distance", value: Units.distance(m: totals.distanceM, system: u))
                        StatTile("Top speed", value: Units.speed(mps: totals.topSpeed, system: u))
                        StatTile("Average speed", value: Units.speed(mps: totals.avgSpeed, system: u), sub: "on runs")
                        StatTile("Lifts", value: "\(totals.lifts)", sub: "\(Units.height(m: totals.liftVerticalM, system: u)) up", accent: p.lift)
                        StatTile("Time on snow", value: Units.duration(ms: totals.elapsedMs), sub: "skiing \(Units.duration(ms: totals.runMs))")
                        StatTile("Longest run", value: Units.distanceShort(m: totals.longestRunM, system: u))
                        StatTile("Biggest drop", value: Units.height(m: totals.biggestDropM, system: u))
                    }

                    // Season Goals Card
                    if let s = season, s == appState.currentSeason, (appState.settings.goalVerticalM > 0 || appState.settings.goalDays > 0) {
                        SectionTitle("Goals")
                        AppCard {
                            VStack(spacing: 12) {
                                if appState.settings.goalVerticalM > 0 {
                                    GoalBar(
                                        title: "Vertical",
                                        fraction: totals.verticalM / appState.settings.goalVerticalM,
                                        caption: "\(Units.height(m: totals.verticalM, system: u)) of \(Units.height(m: appState.settings.goalVerticalM, system: u))"
                                    )
                                }
                                if appState.settings.goalDays > 0 {
                                    GoalBar(
                                        title: "Days on snow",
                                        fraction: Double(totals.days) / Double(appState.settings.goalDays),
                                        caption: "\(totals.days) of \(appState.settings.goalDays)"
                                    )
                                }
                            }
                            .padding(14)
                        }
                    }

                    // Charts (Vertical BarChart & Cumulative LineChart)
                    if season != nil {
                        let ordered = days.sorted { $0.startTimeMs < $1.startTimeMs }
                        SectionTitle("Vertical by day")
                        BarChartView(
                            points: ordered.map { d in
                                BarPoint(
                                    label: Fmt.shortDay(d.date, timeZone: d.timeZone),
                                    value: Units.heightValue(m: d.stats.verticalM, system: u),
                                    detail: "\(Fmt.shortDay(d.date, timeZone: d.timeZone)) · \(Units.height(m: d.stats.verticalM, system: u)) · \(Fmt.count(d.stats.runCount, "run"))"
                                )
                            },
                            labelEvery: max(1, ordered.count / 6)
                        )

                        if ordered.count >= 2 {
                            SectionTitle("Season so far")
                            let cum = SeasonAnalytics.cumulativeVertical(days)
                            LineChartView(
                                points: cum.map { date, val in
                                    LinePoint(
                                        x: date.timeIntervalSince1970 / 86400.0,
                                        y: Units.heightValue(m: val, system: u),
                                        label: Fmt.shortDay(date)
                                    )
                                }
                            )
                        }
                    } else {
                        let bySeasons = SeasonAnalytics.bySeason(days, startMonth: appState.settings.seasonStartMonth).reversed()
                        if bySeasons.count > 1 {
                            SectionTitle("Vertical by season")
                            BarChartView(
                                points: bySeasons.map { s, t in
                                    BarPoint(
                                        label: s.label,
                                        value: Units.heightValue(m: t.verticalM, system: u),
                                        detail: "\(s.label) · \(Units.height(m: t.verticalM, system: u)) · \(Fmt.count(t.days, "day"))"
                                    )
                                }
                            )
                        }
                    }

                    // 7 Clickable Personal Records
                    let recs = SeasonAnalytics.records(days)
                    SectionTitle("Records")
                    AppCard {
                        VStack(spacing: 0) {
                            recordRow("Top speed", day: recs.topSpeed, value: { Units.speed(mps: $0.stats.topSpeed, system: u) })
                            recordRow("Most vertical in a day", day: recs.mostVertical, value: { Units.height(m: $0.stats.verticalM, system: u) })
                            recordRow("Most runs in a day", day: recs.mostRuns, value: { Fmt.count($0.stats.runCount, "run") })
                            recordRow("Longest run", day: recs.longestRun, value: { Units.distanceShort(m: $0.stats.longestRunM, system: u) })
                            recordRow("Biggest single drop", day: recs.biggestDrop, value: { Units.height(m: $0.stats.biggestDropM, system: u) })
                            recordRow("Steepest pitch", day: recs.steepest, value: { Units.slope(degrees: $0.stats.steepestDeg) })
                            recordRow("Longest day", day: recs.longestDay, value: { Units.duration(ms: $0.stats.elapsedMs) }, last: true)
                        }
                    }

                    // Top 5 Fastest Runs
                    let fastest = Array(appState.runsIn(season: season, mountainKey: selectedMountainKey).sorted { $0.0.maxSpeed > $1.0.maxSpeed }.prefix(5))
                    if !fastest.isEmpty {
                        SectionTitle("Fastest runs")
                        AppCard {
                            VStack(spacing: 0) {
                                ForEach(Array(fastest.enumerated()), id: \.element.0.id) { idx, item in
                                    let (run, s) = item
                                    Button { openedDayId = s.id } label: {
                                        HStack(spacing: 12) {
                                            Text("\(idx + 1)")
                                                .font(.system(size: 14, weight: .bold))
                                                .foregroundColor(p.onSurfaceVariant)
                                                .frame(width: 18)
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(s.displayTitle)
                                                    .font(.system(size: 14, weight: .medium))
                                                    .foregroundColor(p.onSurface)
                                                    .lineLimit(1)
                                                Text("\(Fmt.shortDay(s.startTime, timeZone: s.timeZone)), \(Fmt.year(s.startTime, timeZone: s.timeZone)) · \(Units.height(m: run.verticalM, system: u)) drop")
                                                    .font(.system(size: 12))
                                                    .foregroundColor(p.onSurfaceVariant)
                                            }
                                            Spacer()
                                            Text(Units.speed(mps: run.maxSpeed, system: u))
                                                .font(.system(size: 14, weight: .bold).monospacedDigit())
                                                .foregroundColor(p.onSurface)
                                        }
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 10)
                                    }
                                    .buttonStyle(.plain)
                                    if idx < fastest.count - 1 {
                                        Divider().padding(.horizontal, 14)
                                    }
                                }
                            }
                        }
                    }

                    // Fast Laps Summary
                    if !appState.laps.isEmpty {
                        SectionTitle("Fast laps")
                        Button { openLaps = true } label: {
                            AppCard {
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("\(Fmt.count(appState.laps.count, "lap")) on \(Fmt.count(appState.courses.count, "course"))")
                                            .font(.system(size: 15, weight: .semibold))
                                            .foregroundColor(p.onSurface)
                                        Text("Best times, splits and how each lap compares")
                                            .font(.system(size: 12))
                                            .foregroundColor(p.onSurfaceVariant)
                                    }
                                    Spacer()
                                    Image(systemName: "timer")
                                        .font(.system(size: 20))
                                        .foregroundColor(p.primary)
                                }
                                .padding(14)
                            }
                        }
                        .buttonStyle(.plain)
                    }

                    // By Mountain Bars
                    if selectedMountainKey == nil && mountainsInScope.count > 1 {
                        let maxVert = max(1.0, mountainsInScope.map(\.totals.verticalM).max() ?? 1.0)
                        SectionTitle("By mountain")
                        AppCard {
                            VStack(spacing: 0) {
                                ForEach(mountainsInScope) { m in
                                    Button {
                                        if m.key != SeasonAnalytics.unknownMountainKey { openedMountainKey = m.key }
                                    } label: {
                                        VStack(alignment: .leading, spacing: 5) {
                                            HStack {
                                                Text(m.name)
                                                    .font(.system(size: 14, weight: .semibold))
                                                    .foregroundColor(p.onSurface)
                                                    .lineLimit(1)
                                                Spacer()
                                                Text(Units.height(m: m.totals.verticalM, system: u))
                                                    .font(.system(size: 14, weight: .bold).monospacedDigit())
                                                    .foregroundColor(p.onSurface)
                                            }
                                            GeometryReader { geo in
                                                ZStack(alignment: .leading) {
                                                    Capsule().fill(p.surfaceVariant)
                                                    Capsule()
                                                        .fill(p.primary)
                                                        .frame(width: geo.size.width * max(0.02, min(1.0, m.totals.verticalM / maxVert)))
                                                }
                                            }
                                            .frame(height: 6)
                                            Text("\(Fmt.count(m.totals.days, "day")) · \(Fmt.count(m.totals.runs, "run")) · top \(Units.speed(mps: m.totals.topSpeed, system: u))")
                                                .font(.system(size: 12))
                                                .foregroundColor(p.onSurfaceVariant)
                                        }
                                        .padding(.horizontal, 14)
                                        .padding(.vertical, 10)
                                    }
                                    .buttonStyle(.plain)
                                }
                            }
                        }
                    }

                    // Seasons Compared Table (when viewing All time)
                    if season == nil {
                        let bySeasons = SeasonAnalytics.bySeason(days, startMonth: appState.settings.seasonStartMonth)
                        if bySeasons.count > 1 {
                            SectionTitle("Seasons compared")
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

                                    ForEach(bySeasons, id: \.0) { s, t in
                                        HStack {
                                            Text(s.label).fontWeight(.medium).frame(maxWidth: .infinity, alignment: .leading)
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
                    }
                }
            }
            .padding(16)
        }
    }

    private func filterPill(_ text: String) -> some View {
        HStack(spacing: 4) {
            Text(text)
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(p.onPrimaryContainer)
            Image(systemName: "chevron.down")
                .font(.system(size: 10, weight: .bold))
                .foregroundColor(p.onPrimaryContainer)
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 7)
        .background(p.primaryContainer)
        .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
    }

    @ViewBuilder
    private func recordRow(_ label: String, day: DayStat?, value: (DayStat) -> String, last: Bool = false) -> some View {
        if let day {
            Button { openedDayId = day.id } label: {
                HStack {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(label)
                            .font(.system(size: 14))
                            .foregroundColor(p.onSurface)
                        let mPart = day.mountainName.isEmpty ? "" : " · \(day.mountainName)"
                        Text("\(Fmt.shortDay(day.date, timeZone: day.timeZone)), \(Fmt.year(day.date, timeZone: day.timeZone))\(mPart)")
                            .font(.system(size: 12))
                            .foregroundColor(p.onSurfaceVariant)
                            .lineLimit(1)
                    }
                    Spacer()
                    Text(value(day))
                        .font(.system(size: 14, weight: .bold).monospacedDigit())
                        .foregroundColor(p.onSurface)
                }
                .padding(.horizontal, 14)
                .padding(.vertical, 10)
            }
            .buttonStyle(.plain)
            if !last {
                Divider().padding(.horizontal, 14)
            }
        }
    }
}
