import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

private enum LapCompareMode: String, CaseIterable {
    case speed = "Speed"
    case gap = "Time gap"
    case gForce = "G-force"
    case alt = "Altitude"
}

public struct LapDetailView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p
    @Environment(\.dismiss) private var dismiss

    let lapId: Int64

    @State private var compareMode: LapCompareMode = .speed
    @State private var chosenRefId: Int64? = nil
    @State private var renaming = false
    @State private var draftCourseName = ""
    @State private var confirmDelete = false
    @State private var shareGpxURL: URL? = nil
    @State private var openedDayId: String? = nil
    @State private var openedLapId: Int64? = nil

    /// The two laps to draw and compare. Reading and measuring them takes too long to do for each redraw.
    private struct Measured {
        var track: Track?
        var refTrack: Track?
        var profile: LapProfile?
        var refProfile: LapProfile?
    }

    private struct MeasuredKey: Equatable {
        let lap: SkiLap
        let ref: SkiLap?
        let sensitivity: Sensitivity
    }

    @State private var measured = Memo<MeasuredKey, Measured>()

    private func measure(_ l: SkiLap, _ ref: SkiLap?) -> Measured {
        measured(MeasuredKey(lap: l, ref: ref, sensitivity: appState.settings.sensitivity)) {
            let cfg = SegmenterConfig.forSensitivity(appState.settings.sensitivity)
            func one(_ lap: SkiLap) -> (Track?, LapProfile?) {
                guard let track = appState.repository.loadTrack(for: lap.sessionId) else { return (nil, nil) }
                return (
                    track.trimmedTo(fromMs: lap.startTimeMs, toMs: lap.endTimeMs),
                    Laps.profile(track: track, startMs: lap.startTimeMs, endMs: lap.endTimeMs, cfg: cfg)
                )
            }
            let mine = one(l)
            let theirs = ref.map(one)
            return Measured(track: mine.0, refTrack: theirs?.0, profile: mine.1, refProfile: theirs?.1)
        }
    }

    public init(lapId: Int64) {
        self.lapId = lapId
    }

    private var lap: SkiLap? {
        appState.laps.first { $0.id == lapId }
    }

    public var body: some View {
        let u = appState.unitSystem
        if let l = lap {
            let course = appState.courses.first { c in c.laps.contains { $0.id == l.id } }
            let day = appState.repository.session(id: l.sessionId)
            let zone = day?.timeZone ?? .current
            let title = course?.name ?? (l.name.isEmpty ? "Fast lap" : l.name)
            let rank = course.flatMap { c in c.laps.firstIndex(where: { $0.id == l.id }).map { $0 + 1 } }
            let field = course?.laps.count ?? 1

            let candidates = (course?.laps ?? []).filter { $0.id != l.id }
            let ref: SkiLap? = {
                if let cid = chosenRefId, let found = candidates.first(where: { $0.id == cid }) { return found }
                return candidates.first
            }()

            let both = measure(l, ref)
            let lapTrack = both.track
            let refTrack = both.refTrack
            let profile = both.profile
            let refProfile = both.refProfile

            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    // 1. Hero Time Card
                    AppCard(radius: 24, color: p.primaryContainer) {
                        VStack(spacing: 6) {
                            Text(Units.lapTime(ms: l.durationMs))
                                .font(.system(size: 62, weight: .black).monospacedDigit())
                                .foregroundColor(p.onPrimaryContainer)
                                .lineLimit(1)
                                .minimumScaleFactor(0.5)

                            if field <= 1 || rank == nil {
                                Pill("First lap on this course", color: p.onPrimaryContainer)
                            } else if rank == 1 {
                                Pill("Best on this course", color: p.good)
                            } else {
                                Pill("#\(rank!) of \(field)", color: p.onPrimaryContainer)
                            }

                            if let ref {
                                let diff = l.durationMs - ref.durationMs
                                let refName = course?.best.id == ref.id ? "the best" : "the compared lap"
                                Text("\(Units.lapDelta(ms: diff)) \(diff <= 0 ? "faster than" : "behind") \(refName) (\(Units.lapTime(ms: ref.durationMs)) s)")
                                    .font(.system(size: 13, weight: .medium).monospacedDigit())
                                    .foregroundColor(p.onPrimaryContainer)
                                    .multilineTextAlignment(.center)
                            }

                            let dayPrefix = day.map { Fmt.fullDate($0.startTime, timeZone: zone) + " · " } ?? ""
                            let mSuffix = (day?.mountainName.isEmpty == false) ? " · \(day!.mountainName)" : ""
                            Text("\(dayPrefix)\(Fmt.time(l.startTimeMs, timeZone: zone))\(mSuffix)")
                                .font(.system(size: 12))
                                .foregroundColor(p.onPrimaryContainer.opacity(0.8))
                        }
                        .frame(maxWidth: .infinity)
                        .padding(20)
                    }

                    // 2. Equal-Height Stats Grid
                    StatGrid(columns: 2, spacing: 10) {
                        StatTile("Top speed", value: Units.speed(mps: l.topSpeed, system: u))
                        StatTile("Average speed", value: Units.speed(mps: l.avgSpeed, system: u))
                        StatTile("Distance", value: Units.distanceShort(m: l.distanceM, system: u))
                        StatTile("Vertical", value: Units.height(m: l.verticalM, system: u))
                        StatTile("Average slope", value: Units.slope(degrees: l.avgSlopeDeg))
                        StatTile("Steepest pitch", value: Units.slope(degrees: l.maxSlopeDeg))
                        if let maxG = l.maxG {
                            StatTile("Peak G-force", value: "\(Units.num(maxG, decimals: 1)) g")
                        }
                        StatTile("GPS rate", value: "\(Units.num(l.fixHz, decimals: 1)) Hz" + (l.minSats > 0 ? " · \(l.minSats)+ sats" : ""))
                    }

                    // 3. 25/50/75/100% Splits Table
                    SectionTitle("Splits")
                    splitsCard(lap: l, ref: ref)

                    // 4. Map Line (with dashed compared lap)
                    SectionTitle("Line")
                    if let lt = lapTrack, lt.count >= 2 {
                        let sp = Profiles.rawSpeeds(track: lt).map { $0.isNaN ? 0.0 : $0 }
                        var lines: [MapLine] = [
                            MapLine(lat: lt.lat, lon: lt.lon, color: p.primary, id: 0, widthPt: 4.5, speeds: sp)
                        ]
                        let _ = {
                            if let rt = refTrack, rt.count >= 2 {
                                lines.append(MapLine(lat: rt.lat, lon: rt.lon, color: p.tertiary, id: 1, dashed: true, widthPt: 2.0))
                            }
                        }()
                        let markers = [
                            MapMarker(lat: lt.lat.first!, lon: lt.lon.first!, color: p.mapStart),
                            MapMarker(lat: lt.lat.last!, lon: lt.lon.last!, color: p.mapEnd)
                        ]
                        TrackMapView(
                            lines: lines,
                            tileStore: appState.tileStore,
                            height: 240,
                            markers: markers,
                            colorBySpeed: true,
                            topSpeed: max(l.topSpeed, 8.0),
                            terrainStyle: .trails,
                            units: u
                        )
                        Text(refTrack != nil ? "Colored by speed. The dashed line is the lap you are comparing with." : "Colored by speed, slow to fast.")
                            .font(.system(size: 12))
                            .foregroundColor(p.onSurfaceVariant)
                    } else {
                        AppCard {
                            Text("The GPS points for this lap aren't available.")
                                .font(.system(size: 13))
                                .foregroundColor(p.onSurfaceVariant)
                                .padding(14)
                        }
                    }

                    // 5. Along the Course Comparison Chart
                    HStack {
                        Text("Along the course")
                            .font(.system(size: 16, weight: .semibold))
                            .foregroundColor(p.onSurface)
                        Spacer()
                        if !candidates.isEmpty {
                            Menu {
                                ForEach(candidates) { other in
                                    let idx = (course?.laps.firstIndex(where: { $0.id == other.id }) ?? 0) + 1
                                    let d = appState.repository.session(id: other.sessionId)
                                    Button("\(Units.lapTime(ms: other.durationMs)) s · \(d.map { Fmt.shortDay($0.startTime) } ?? "")\(idx == 1 ? " · best" : "")") {
                                        chosenRefId = other.id
                                    }
                                }
                            } label: {
                                HStack(spacing: 4) {
                                    Text("vs \(ref.map { Units.lapTime(ms: $0.durationMs) } ?? "—") s")
                                    Image(systemName: "chevron.down").font(.system(size: 11))
                                }
                                .font(.system(size: 13, weight: .semibold))
                                .foregroundColor(p.primary)
                            }
                        }
                    }
                    .padding(.top, 8)

                    let hasG = (profile?.g.contains(where: { !$0.isNaN }) ?? false) || (refProfile?.g.contains(where: { !$0.isNaN }) ?? false)
                    let modes = LapCompareMode.allCases.filter { m in
                        (m != .gap || refProfile != nil) && (m != .gForce || hasG)
                    }
                    ScrollView(.horizontal, showsIndicators: false) {
                        HStack(spacing: 6) {
                            ForEach(modes, id: \.self) { m in
                                FilterChipButton(m.rawValue, selected: compareMode == m) { compareMode = m }
                            }
                        }
                    }

                    if let prof = profile {
                        let activeMode = (compareMode == .gap && refProfile == nil) ? .speed : compareMode
                        let series = buildChartSeries(prof: prof, refProf: refProfile, mode: activeMode, units: u)
                        let yUnit: String = {
                            switch activeMode {
                            case .speed: return Units.speedLabel(system: u)
                            case .gap: return "s"
                            case .gForce: return "g"
                            case .alt: return Units.heightLabel(system: u)
                            }
                        }()
                        AppCard {
                            VStack(alignment: .leading, spacing: 6) {
                                SeriesChartView(
                                    series: series,
                                    xUnit: Units.heightLabel(system: u),
                                    yUnit: yUnit,
                                    zeroLine: activeMode == .gap
                                )
                                Text(activeMode == .gap ? "Above zero you were behind the other lap; below, ahead." : "Drag along the chart to read both laps at once.")
                                    .font(.system(size: 11))
                                    .foregroundColor(p.onSurfaceVariant)
                            }
                            .padding(12)
                        }
                    }

                    // 6. Course Rankings
                    if let course, course.laps.count > 1 {
                        SectionTitle("This course")
                        ForEach(Array(course.laps.prefix(10).enumerated()), id: \.element.id) { idx, other in
                            let od = appState.repository.session(id: other.sessionId)
                            let oz = od?.timeZone ?? .current
                            let rowTitle = od.map { "\(Fmt.shortDay($0.startTime, timeZone: oz)) · \(Fmt.time(other.startTimeMs, timeZone: oz))" } ?? Fmt.dateTime(other.startTimeMs)
                            let gPart = other.maxG.map { " · \(Units.num($0, decimals: 1)) g" } ?? ""
                            LapRowView(
                                rank: idx + 1,
                                title: rowTitle,
                                subtitle: "Top \(Units.speed(mps: other.topSpeed, system: u))\(gPart)",
                                timeMs: other.durationMs,
                                deltaMs: other.durationMs - course.best.durationMs,
                                highlight: other.id == l.id,
                                action: other.id == l.id ? nil : { openedLapId = other.id }
                            )
                        }
                    }
                }
                .padding(16)
            }
            .background(p.background.ignoresSafeArea())
            .navigationTitle(title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    ShareLink(item: lapSummary(l, rank: rank, field: field, units: u)) {
                        Image(systemName: "square.and.arrow.up")
                    }
                    .accessibilityLabel("Share")
                    Menu {
                        Button {
                            draftCourseName = course?.laps.first(where: { !$0.name.isEmpty })?.name ?? ""
                            renaming = true
                        } label: {
                            Label("Name this course", systemImage: "pencil")
                        }
                        if let lt = lapTrack, !lt.isEmpty {
                            Button {
                                let url = FileManager.default.temporaryDirectory.appendingPathComponent("fast-lap-\(l.id).gpx")
                                try? Gpx.write(track: lt, name: title).write(to: url, options: .atomic)
                                shareGpxURL = url
                            } label: {
                                Label("Export GPX of this lap", systemImage: "doc.text")
                            }
                        }
                        if let day {
                            Button { openedDayId = day.id } label: {
                                Label("Open the day", systemImage: "calendar")
                            }
                        }
                        Divider()
                        Button(role: .destructive) { confirmDelete = true } label: {
                            Label("Delete this lap", systemImage: "trash")
                        }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                    }
                    .accessibilityLabel("More")
                }
            }
            .compatNavigationDestination(item: $openedDayId) { did in DayDetailView(sessionId: did) }
            .compatNavigationDestination(item: $openedLapId) { lid in LapDetailView(lapId: lid) }
            .sheet(isPresented: Binding(get: { shareGpxURL != nil }, set: { if !$0 { shareGpxURL = nil } })) {
                if let url = shareGpxURL { ShareFileSheet(url: url) }
            }
            .alert("Name this course", isPresented: $renaming) {
                TextField("Course name", text: $draftCourseName)
                Button("Save") {
                    let ids = Set(course?.laps.map(\.id) ?? [l.id])
                    appState.renameCourse(lapIds: ids, name: draftCourseName)
                }
                Button("Cancel", role: .cancel) {}
            }
            .alert("Delete this lap?", isPresented: $confirmDelete) {
                Button("Delete", role: .destructive) {
                    appState.deleteLap(id: l.id)
                    dismiss()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("The lap's time and stats are removed. The day's GPS track is kept.")
            }
        } else {
            Text("Lap not found")
                .foregroundColor(p.onSurfaceVariant)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(p.background.ignoresSafeArea())
        }
    }

    @ViewBuilder
    private func splitsCard(lap l: SkiLap, ref: SkiLap?) -> some View {
        let mine = l.splitsMs
        let theirs = ref?.splitsMs ?? []
        if mine.count < 4 {
            Text("No splits for this lap.")
                .font(.system(size: 13))
                .foregroundColor(p.onSurfaceVariant)
        } else {
            let names = ["25%", "50%", "75%", "Finish"]
            AppCard {
                VStack(spacing: 8) {
                    HStack {
                        Text(l.verticalM >= 15 ? "Vertical" : "Distance").frame(maxWidth: .infinity, alignment: .leading)
                        Text("Reached").frame(width: 64, alignment: .trailing)
                        Text("Split").frame(width: 64, alignment: .trailing)
                        if theirs.count >= 4 {
                            Text("vs lap").frame(width: 64, alignment: .trailing)
                        }
                    }
                    .font(.system(size: 11, weight: .medium))
                    .foregroundColor(p.onSurfaceVariant)

                    ForEach(0..<4, id: \.self) { i in
                        let part = mine[i] - (i == 0 ? 0 : mine[i - 1])
                        let refPart: Int64? = theirs.count >= 4 ? (theirs[i] - (i == 0 ? 0 : theirs[i - 1])) : nil
                        HStack {
                            Text(names[i])
                                .fontWeight(i == 3 ? .bold : .regular)
                                .frame(maxWidth: .infinity, alignment: .leading)
                            Text(Units.lapTime(ms: mine[i]))
                                .monospacedDigit()
                                .frame(width: 64, alignment: .trailing)
                            Text(Units.lapTime(ms: part))
                                .monospacedDigit()
                                .frame(width: 64, alignment: .trailing)
                            if let rp = refPart {
                                let diff = part - rp
                                Text(diff == 0 ? "–" : Units.lapDelta(ms: diff).replacingOccurrences(of: " s", with: ""))
                                    .monospacedDigit()
                                    .foregroundColor(diff < 0 ? p.good : (diff > 0 ? p.error : p.onSurfaceVariant))
                                    .frame(width: 64, alignment: .trailing)
                            }
                        }
                        .font(.system(size: 13))
                        .foregroundColor(p.onSurface)
                    }
                }
                .padding(14)
            }
        }
    }

    private func buildChartSeries(prof: LapProfile, refProf: LapProfile?, mode: LapCompareMode, units u: UnitSystem) -> [ChartSeries] {
        func xs(_ pr: LapProfile, count: Int? = nil) -> [Double] {
            let n = count ?? pr.count
            return (0..<n).map { Units.heightValue(m: pr.distance[$0], system: u) }
        }
        switch mode {
        case .speed:
            var out: [ChartSeries] = []
            if let r = refProf {
                out.append(ChartSeries(name: "Compared", x: xs(r), y: r.speed.map { Units.speedValue(mps: $0, system: u) }, color: p.tertiary, dashed: true))
            }
            out.append(ChartSeries(name: "This lap", x: xs(prof), y: prof.speed.map { Units.speedValue(mps: $0, system: u) }, color: p.primary))
            return out
        case .alt:
            var out: [ChartSeries] = []
            if let r = refProf {
                out.append(ChartSeries(name: "Compared", x: xs(r), y: r.alt.map { Units.heightValue(m: $0, system: u) }, color: p.tertiary, dashed: true))
            }
            out.append(ChartSeries(name: "This lap", x: xs(prof), y: prof.alt.map { Units.heightValue(m: $0, system: u) }, color: p.primary))
            return out
        case .gForce:
            var out: [ChartSeries] = []
            if let r = refProf {
                out.append(ChartSeries(name: "Compared", x: xs(r), y: r.g, color: p.tertiary, dashed: true))
            }
            out.append(ChartSeries(name: "This lap", x: xs(prof), y: prof.g, color: p.primary))
            return out
        case .gap:
            guard let r = refProf else { return [] }
            let g = Laps.gap(prof, r)
            return [ChartSeries(name: "Gap", x: xs(prof, count: g.count), y: g, color: p.primary)]
        }
    }

    private func lapSummary(_ l: SkiLap, rank: Int?, field: Int, units u: UnitSystem) -> String {
        var header = "Fast lap: \(Units.lapTime(ms: l.durationMs)) s"
        if let rank, field > 1 {
            header += rank == 1 ? " (best of \(field))" : " (#\(rank) of \(field))"
        }
        return "\(header)\nTop \(Units.speed(mps: l.topSpeed, system: u)) · \(Units.distanceShort(m: l.distanceM, system: u)) · \(Units.height(m: l.verticalM, system: u)) down\nTimed with SkiLog"
    }
}
