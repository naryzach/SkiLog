import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct DayDetailView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p
    @Environment(\.dismiss) private var dismiss

    let sessionId: String

    @State private var track: Track? = nil
    @State private var trackLoaded = false
    @State private var terrainStyle: TerrainStyle = .trails
    @State private var mapBySpeed = true
    @State private var profileSpeed = false
    @State private var showRests = false
    @State private var scrubTimeMs: Int64? = nil

    /// One sheet at a time. Two of them can't take turns: iOS drops the second one while the first still closes.
    private enum DaySheet: Identifiable {
        case segment(SkiSegment, Int)
        case photo(SkiPhoto)
        case details
        case mountain
        case merge
        case share(URL)

        var id: String {
            switch self {
            case .segment(let seg, _): return seg.id.uuidString
            case .photo(let photo): return "photo \(photo.id)"
            case .details: return "details"
            case .mountain: return "mountain"
            case .merge: return "merge"
            case .share(let url): return url.path
            }
        }
    }

    /// What the map and the chart show. Working it out takes too long to do for each redraw.
    private struct Drawing {
        let lines: [MapLine]
        let bounds: TerrainBounds
    }

    private struct DrawingKey: Equatable {
        let segments: [SkiSegment]
        let points: Int
        let palette: SkiLogPalette
    }

    private struct SeriesKey: Equatable {
        let points: Int
        let start: Int64?
        let speed: Bool
        let units: UnitSystem
    }

    @State private var sheet: DaySheet? = nil
    @State private var drawing = Memo<DrawingKey, Drawing>()
    @State private var profile = Memo<SeriesKey, ProfileSeries>()
    @State private var confirmReanalyze = false
    @State private var confirmDelete = false
    @State private var openedMountainKey: String? = nil
    @State private var openedLapId: Int64? = nil
    @State private var problem: String? = nil
    @State private var undoToken: MergeUndoToken? = nil
    @State private var bannerText: String? = nil

    public init(sessionId: String) {
        self.sessionId = sessionId
    }

    private var session: SkiSession? {
        appState.repository.session(id: sessionId)
    }

    private var photos: [SkiPhoto] {
        appState.repository.photos(for: sessionId)
    }

    private var sessionLaps: [SkiLap] {
        appState.repository.laps(for: sessionId)
    }

    public var body: some View {
        let u = appState.unitSystem
        if let s = session {
            let zone = s.timeZone
            let st = s.stats
            let mergeCandidates = appState.sessions.filter { other in
                other.id != s.id && other.isFinished && MergeRules.refusal([s, other]) == nil
            }

            ZStack(alignment: .bottom) {
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        // 1. Clean Header (NO gradient!)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(Fmt.fullDate(s.startTime, timeZone: zone))
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundColor(p.onSurface)
                            let endStr = s.endTimeMs.map { Fmt.time($0, timeZone: zone) } ?? "…"
                            let impPart = s.source == .imported ? " · imported" : ""
                            Text("\(Fmt.time(s.startTimeMs, timeZone: zone)) – \(endStr) · \(Units.duration(ms: st.elapsedMs))\(impPart)")
                                .font(.system(size: 13))
                                .foregroundColor(p.onSurfaceVariant)

                            Button {
                                if !s.mountainKey.isEmpty {
                                    openedMountainKey = s.mountainKey
                                } else {
                                    sheet = .mountain
                                }
                            } label: {
                                HStack(spacing: 5) {
                                    Image(systemName: "mappin.and.ellipse")
                                        .font(.system(size: 14))
                                        .foregroundColor(p.primary)
                                    if !s.mountainName.isEmpty {
                                        Text(s.mountainName + (s.mountainRegion.isEmpty ? "" : " · \(s.mountainRegion)"))
                                            .font(.system(size: 14, weight: .medium))
                                            .foregroundColor(p.primary)
                                    } else {
                                        Text("Unknown mountain · tap to set")
                                            .font(.system(size: 14))
                                            .foregroundColor(p.onSurfaceVariant)
                                    }
                                }
                            }
                            .buttonStyle(.plain)

                            if s.rating > 0 {
                                RatingStars(rating: s.rating, size: 17)
                                    .padding(.top, 2)
                            }
                            let condList = s.conditions.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
                            if !condList.isEmpty {
                                FlowChipsLayout(spacing: 6) {
                                    ForEach(condList, id: \.self) { cnd in
                                        Pill(cnd, color: p.secondary)
                                    }
                                }
                                .padding(.top, 4)
                            }
                        }

                        // 2. 10-Tile Equal-Height StatGrid
                        StatGrid(columns: 2, spacing: 10) {
                            StatTile("Runs", value: "\(st.runCount)", accent: p.run)
                            StatTile("Vertical", value: Units.height(m: st.verticalM, system: u))
                            StatTile("Distance", value: Units.distance(m: st.distanceM, system: u))
                            StatTile("Top speed", value: Units.speed(mps: st.topSpeed, system: u))
                            StatTile("Average speed", value: Units.speed(mps: st.avgSpeed, system: u), sub: "on runs")
                            StatTile("Lifts", value: "\(st.liftCount)", sub: "\(Units.height(m: st.liftVerticalM, system: u)) up", accent: p.lift)
                            StatTile("Longest run", value: Units.distanceShort(m: st.longestRunM, system: u))
                            StatTile("Biggest drop", value: Units.height(m: st.biggestDropM, system: u))
                            StatTile("Steepest pitch", value: Units.slope(degrees: st.steepestDeg))
                            StatTile("Highest point", value: Units.height(m: st.maxAlt, system: u), sub: "lowest \(Units.height(m: st.minAlt, system: u))")
                        }

                        // 3. TimeSplit stacked bar
                        TimeSplitBar(runMs: st.runMs, liftMs: st.liftMs, restMs: st.restMs, elapsedMs: st.elapsedMs)
                            .padding(.top, 2)

                        if s.batteryStart >= 0 && s.batteryEnd >= 0 && st.elapsedMs > 0 {
                            Text("Battery: \(s.batteryStart)% → \(s.batteryEnd)%")
                                .font(.system(size: 12))
                                .foregroundColor(p.onSurfaceVariant)
                        }

                        // 4. Interactive Map + Speed Color Toggle + Chart-Synced Scrub Dot
                        if let t = track, !t.isEmpty {
                            let drawn = drawing(DrawingKey(segments: s.segments, points: t.count, palette: p)) {
                                Drawing(
                                    lines: buildMapLines(track: t, segments: s.segments, palette: p),
                                    bounds: TerrainBounds.overview(
                                        minLat: t.lat.min() ?? 0, maxLat: t.lat.max() ?? 0,
                                        minLon: t.lon.min() ?? 0, maxLon: t.lon.max() ?? 0
                                    )
                                )
                            }
                            let markers = [
                                MapMarker(lat: t.lat.first!, lon: t.lon.first!, color: p.mapStart),
                                MapMarker(lat: t.lat.last!, lon: t.lon.last!, color: p.mapEnd)
                            ]
                            let pins: [MapPhotoPin] = photos.map { ph in
                                #if canImport(UIKit)
                                MapPhotoPin(id: ph.id, lat: ph.lat, lon: ph.lon, thumbnail: appState.photoStore.thumbnail(for: ph, maxPixel: 128))
                                #else
                                MapPhotoPin(id: ph.id, lat: ph.lat, lon: ph.lon)
                                #endif
                            }
                            let cursorLoc: (Double, Double)? = scrubTimeMs.flatMap { at in
                                PhotoGeo.interpolateAt(track: t, timeMs: at).map { ($0.lat, $0.lon) }
                            }

                            SectionTitle("Map")
                            TrackMapView(
                                lines: drawn.lines,
                                tileStore: appState.tileStore,
                                height: 280,
                                markers: markers,
                                photoPins: pins,
                                onPhotoClick: { pid in sheet = photos.first { $0.id == pid }.map { .photo($0) } },
                                onLineClick: { segIdx in openSegmentByIdx(segIdx, in: s) },
                                cursorLocation: cursorLoc,
                                colorBySpeed: mapBySpeed,
                                topSpeed: max(st.topSpeed, 8.0),
                                terrainBounds: drawn.bounds,
                                terrainStyle: terrainStyle,
                                onStyleChange: { terrainStyle = $0 },
                                units: u
                            )

                            Toggle(isOn: $mapBySpeed) {
                                Text("Color runs by speed")
                                    .font(.system(size: 13))
                                    .foregroundColor(p.onSurfaceVariant)
                            }
                            .tint(p.primary)

                            HStack(spacing: 14) {
                                legendDot("Run", p.run)
                                legendDot("Lift", p.lift)
                                legendDot("Climb", p.climb)
                            }
                            Text("Tap a run or lift on the map, or in the list below, to see it up close.")
                                .font(.system(size: 11))
                                .foregroundColor(p.onSurfaceVariant)

                            // 5. "Through the day" ProfileChart (Altitude / Speed + shaded bands)
                            let series = profile(SeriesKey(points: t.count, start: t.t.first, speed: profileSpeed, units: u)) {
                                profileSpeed
                                    ? Profiles.speed(track: t) { Units.speedValue(mps: $0, system: u) }
                                    : Profiles.altitude(track: t) { Units.heightValue(m: $0, system: u) }
                            }
                            let bands = s.segments.filter { $0.type != .rest }.map {
                                ProfileBand(startTime: $0.startTimeMs, endTime: $0.endTimeMs, color: p.color(for: $0.type), id: $0.idx)
                            }

                            HStack {
                                Text("Through the day")
                                    .font(.system(size: 16, weight: .semibold))
                                    .foregroundColor(p.onSurface)
                                Spacer()
                                FilterChipButton("Altitude", selected: !profileSpeed) { profileSpeed = false }
                                FilterChipButton("Speed", selected: profileSpeed) { profileSpeed = true }
                            }
                            .padding(.top, 8)

                            ProfileChartView(
                                series: series,
                                bands: bands,
                                unit: profileSpeed ? Units.speedLabel(system: u) : Units.heightLabel(system: u),
                                lineColor: profileSpeed ? p.tertiary : p.onSurface,
                                timeLabel: { Fmt.time($0, timeZone: zone) },
                                onCursor: { scrubTimeMs = $0 }
                            )
                            Text("Drag along the chart to see where you were on the map.")
                                .font(.system(size: 11))
                                .foregroundColor(p.onSurfaceVariant)
                        } else if trackLoaded {
                            AppCard {
                                Text("The GPS points for this day aren't available, so the map and charts can't be drawn.")
                                    .font(.system(size: 13))
                                    .foregroundColor(p.onSurfaceVariant)
                                    .padding(16)
                            }
                        }

                        // 6. Photo Strip
                        if !photos.isEmpty {
                            Text("Photos · \(photos.count)")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundColor(p.onSurface)
                                .padding(.top, 6)
                            PhotoStripView(photos: photos, photoStore: appState.photoStore, timeZone: zone) { ph in
                                sheet = .photo(ph)
                            }
                        }

                        // 7. Runs & Lifts List ("Show rests" + manual reclassification)
                        HStack {
                            Text("Runs & lifts")
                                .font(.system(size: 16, weight: .semibold))
                                .foregroundColor(p.onSurface)
                            Spacer()
                            Text("Show rests")
                                .font(.system(size: 12))
                                .foregroundColor(p.onSurfaceVariant)
                                .accessibilityHidden(true)
                            Toggle("Show rests", isOn: $showRests)
                                .labelsHidden()
                                .tint(p.primary)
                        }
                        .padding(.top, 10)

                        let rows = s.segments.filter { showRests || $0.type != .rest }
                        if rows.isEmpty {
                            Text("No runs or lifts were found on this day.")
                                .font(.system(size: 14))
                                .foregroundColor(p.onSurfaceVariant)
                        } else {
                            let numbered = numberedSegments(rows)
                            ForEach(numbered, id: \.0.id) { seg, num in
                                segmentRow(seg, number: num, session: s, units: u, zone: zone)
                            }
                        }

                        // 8. Fast Laps on this day
                        if !sessionLaps.isEmpty {
                            SectionTitle("Fast laps")
                            ForEach(Array(sessionLaps.enumerated()), id: \.element.id) { idx, lap in
                                let course = appState.courses.first { c in c.laps.contains { $0.id == lap.id } }
                                let rank = course.flatMap { c in c.laps.firstIndex(where: { $0.id == lap.id }).map { $0 + 1 } }
                                LapRowView(
                                    rank: (course?.laps.count ?? 0) > 1 ? rank : nil,
                                    title: "Lap \(idx + 1) · \(Fmt.time(lap.startTimeMs, timeZone: zone))",
                                    subtitle: "\(course?.name ?? "Fast lap") · top \(Units.speed(mps: lap.topSpeed, system: u)) · \(Units.distanceShort(m: lap.distanceM, system: u))",
                                    timeMs: lap.durationMs,
                                    deltaMs: (course?.laps.count ?? 0) > 1 ? (lap.durationMs - (course?.best.durationMs ?? lap.durationMs)) : nil,
                                    action: { openedLapId = lap.id }
                                )
                            }
                        }

                        // 9. Notes
                        if !s.notes.isEmpty {
                            SectionTitle("Notes")
                            AppCard {
                                Text(s.notes)
                                    .font(.system(size: 14))
                                    .foregroundColor(p.onSurface)
                                    .padding(14)
                            }
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 10)
                    .padding(.bottom, bannerText != nil ? 72 : 24)
                }
                .background(p.background.ignoresSafeArea())

                if let banner = bannerText {
                    HStack(spacing: 12) {
                        Text(banner)
                            .font(.system(size: 13, weight: .medium))
                            .foregroundColor(p.inverseOnSurface)
                        Spacer()
                        if let tok = undoToken {
                            Button("Undo") {
                                appState.undoMerge(tok)
                                reloadTrack()
                                withAnimation { undoToken = nil; bannerText = nil }
                            }
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(p.inverseOnSurface)
                            .underline()
                        }
                        Button {
                            withAnimation { undoToken = nil; bannerText = nil }
                        } label: {
                            Image(systemName: "xmark")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(p.inverseOnSurface.opacity(0.75))
                                .frame(width: 32, height: 32)
                                .contentShape(Rectangle())
                        }
                        .accessibilityLabel("Close")
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                    .background(p.inverseSurface)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .padding(16)
                }
            }
            .navigationTitle(s.displayTitle)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItemGroup(placement: .topBarTrailing) {
                    ShareLink(item: summaryText(s, units: u)) {
                        Image(systemName: "square.and.arrow.up")
                    }
                    .accessibilityLabel("Share")
                    Menu {
                        Button { sheet = .details } label: {
                            Label("Edit notes & rating", systemImage: "pencil")
                        }
                        Button { sheet = .mountain } label: {
                            Label("Change mountain", systemImage: "mountain.2")
                        }
                        if let t = track, !t.isEmpty {
                            Button { exportGpxFile(session: s, track: t) } label: {
                                Label("Export GPX file", systemImage: "doc.text")
                            }
                        }
                        if !mergeCandidates.isEmpty {
                            Button { sheet = .merge } label: {
                                Label("Merge with another recording…", systemImage: "arrow.triangle.merge")
                            }
                        }
                        if track != nil {
                            Button { confirmReanalyze = true } label: {
                                Label("Re-analyze runs & lifts", systemImage: "arrow.clockwise")
                            }
                        }
                        Divider()
                        Button(role: .destructive) { confirmDelete = true } label: {
                            Label("Delete this day", systemImage: "trash")
                        }
                    } label: {
                        Image(systemName: "ellipsis.circle")
                    }
                    .accessibilityLabel("More")
                }
            }
            .onAppear { reloadTrack() }
            .compatNavigationDestination(item: $openedMountainKey) { key in
                MountainDetailView(mountainKey: key)
            }
            .compatNavigationDestination(item: $openedLapId) { lid in
                LapDetailView(lapId: lid)
            }
            .sheet(item: $sheet) { open in
                sheetContent(open, session: s, mergeCandidates: mergeCandidates)
            }
            .alert("That didn't work", isPresented: Binding(get: { problem != nil }, set: { if !$0 { problem = nil } })) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(problem ?? "")
            }
            .alert("Re-analyze this day?", isPresented: $confirmReanalyze) {
                Button("Re-analyze") {
                    if !appState.reanalyzeSession(id: s.id) {
                        problem = "The GPS points of this day could not be read, so it stays as it is."
                    }
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("SkiLog will work out the runs and lifts again from the GPS points using your current detection setting. Hand edits are reset.")
            }
            .alert("Delete this day?", isPresented: $confirmDelete) {
                Button("Delete", role: .destructive) {
                    appState.deleteSession(id: s.id)
                    dismiss()
                }
                Button("Cancel", role: .cancel) {}
            } message: {
                Text("The day, its GPS track, fast laps and photos are deleted from this phone.")
            }
        } else {
            Text("Day not found")
                .foregroundColor(p.onSurfaceVariant)
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .background(p.background.ignoresSafeArea())
        }
    }

    @ViewBuilder
    private func sheetContent(_ open: DaySheet, session s: SkiSession, mergeCandidates: [SkiSession]) -> some View {
        let u = appState.unitSystem
        switch open {
        case .segment(let seg, let num):
            SegmentDetailSheet(
                segment: seg,
                number: num,
                track: track,
                photos: photos,
                units: u,
                timeZone: s.timeZone,
                tileStore: appState.tileStore,
                photoStore: appState.photoStore,
                onPhotoClick: { sheet = .photo($0) }
            )
        case .photo(let photo):
            PhotoViewerSheet(
                photo: photo,
                photoStore: appState.photoStore,
                units: u,
                timeZone: s.timeZone,
                onUpdateCaption: { appState.updatePhotoCaption(id: photo.id, caption: $0) },
                onRemove: { appState.deletePhoto(id: photo.id) }
            )
        case .details:
            EditDayDetailsSheet(session: s) { title, notes, rating, cond in
                appState.updateSessionDetails(id: s.id, title: title, notes: notes, rating: rating, conditions: cond)
            }
        case .mountain:
            MountainPickerSheet(
                catalog: appState.catalog,
                nearLat: track.flatMap { $0.isEmpty ? nil : $0.lat[$0.count / 2] },
                nearLon: track.flatMap { $0.isEmpty ? nil : $0.lon[$0.count / 2] },
                allowNone: true,
                onAddCustom: { name, lat, lon in appState.addCustomMountain(name: name, lat: lat, lon: lon) },
                onPick: { m in appState.updateSessionMountain(id: s.id, mountain: m) }
            )
        case .merge:
            MergeCandidatesSheet(current: s, candidates: mergeCandidates, units: u) { merge(s, with: $0) }
        case .share(let url):
            ShareFileSheet(url: url)
        }
    }

    private func merge(_ s: SkiSession, with others: [String]) {
        switch appState.mergeSessions(keepId: s.id, otherIds: others) {
        case .refused(let reason):
            // The sheet has to be gone before the message can come up.
            DispatchQueue.main.asyncAfter(deadline: .now() + 0.6) { problem = reason }
        case .merged(let updated, let undo, _):
            reloadTrack()
            withAnimation {
                undoToken = undo
                bannerText = "Merged into one day: \(Fmt.count(updated.stats.runCount, "run")), \(Fmt.count(updated.stats.liftCount, "lift"))."
            }
        }
    }

    private func reloadTrack() {
        track = appState.repository.loadTrack(for: sessionId)
        trackLoaded = true
    }

    private func openSegmentByIdx(_ idx: Int, in session: SkiSession) {
        guard let seg = session.segments.first(where: { $0.idx == idx && $0.type != .rest }) else { return }
        let num = session.segments.filter { $0.type == seg.type && $0.idx <= seg.idx }.count
        sheet = .segment(seg, num)
    }

    private func numberedSegments(_ rows: [SkiSegment]) -> [(SkiSegment, Int)] {
        var counts: [SegmentType: Int] = [:]
        return rows.map { seg in
            let n = (counts[seg.type] ?? 0) + 1
            counts[seg.type] = n
            return (seg, n)
        }
    }

    private func legendDot(_ label: String, _ color: Color) -> some View {
        HStack(spacing: 4) {
            Circle().fill(color).frame(width: 9, height: 9)
            Text(label).font(.system(size: 11)).foregroundColor(p.onSurfaceVariant)
        }
    }

    private func segmentRow(_ seg: SkiSegment, number: Int, session s: SkiSession, units u: UnitSystem, zone: TimeZone) -> some View {
        let color = p.color(for: seg.type)
        let rideDown = seg.isRideDown
        return AppCard(radius: 14) {
            HStack(spacing: 10) {
                Button {
                    if seg.type != .rest { sheet = .segment(seg, number) }
                } label: {
                    HStack(spacing: 12) {
                        Text(seg.type == .rest ? "·" : "\(number)")
                            .font(.system(size: 14, weight: .bold))
                            .foregroundColor(color)
                            .frame(width: 34, height: 34)
                            .background(color.opacity(0.18))
                            .clipShape(Circle())

                        VStack(alignment: .leading, spacing: 2) {
                            let labelNum = seg.type == .rest ? "" : " \(number)"
                            let rd = rideDown ? " (ride down)" : ""
                            let ed = seg.edited ? " (edited)" : ""
                            Text("\(seg.type.label)\(labelNum)\(rd)\(ed)")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(p.onSurface)
                                .lineLimit(1)
                            let distPart = seg.type == .rest ? "" : " · \(Units.distanceShort(m: seg.distanceM, system: u))"
                            Text("\(Fmt.time(seg.startTimeMs, timeZone: zone)) · \(Units.duration(ms: seg.durationMs))\(distPart)")
                                .font(.system(size: 12))
                                .foregroundColor(p.onSurfaceVariant)
                                .lineLimit(1)
                        }
                        Spacer(minLength: 4)

                        if seg.type != .rest {
                            VStack(alignment: .trailing, spacing: 2) {
                                let arrow = (seg.type == .run || rideDown) ? "↓ " : "↑ "
                                let vert = rideDown ? (seg.startAlt - seg.endAlt) : seg.verticalM
                                Text(arrow + Units.height(m: vert, system: u))
                                    .font(.system(size: 14, weight: .bold).monospacedDigit())
                                    .foregroundColor(p.onSurface)
                                Text(seg.type == .run ? "max \(Units.speed(mps: seg.maxSpeed, system: u)) · \(Units.slope(degrees: seg.avgSlopeDeg))" : "avg \(Units.speed(mps: seg.avgSpeed, system: u))")
                                    .font(.system(size: 11).monospacedDigit())
                                    .foregroundColor(p.onSurfaceVariant)
                            }
                        }
                    }
                }
                .buttonStyle(.plain)

                Menu {
                    Text("Mark as…")
                    ForEach(SegmentType.allCases.filter { $0 != seg.type }, id: \.self) { targetType in
                        Button(targetType.label) {
                            appState.changeSegmentType(sessionId: s.id, segmentId: seg.id, newType: targetType)
                        }
                    }
                } label: {
                    Image(systemName: "ellipsis")
                        .font(.system(size: 14))
                        .foregroundColor(p.onSurfaceVariant)
                        .frame(width: 40, height: 44)
                        .contentShape(Rectangle())
                }
                .accessibilityLabel("Change \(seg.type.label) \(seg.type == .rest ? "" : "\(number)")")
            }
            .padding(.leading, 12)
            .padding(.trailing, 6)
            .padding(.vertical, 8)
        }
    }

    private func summaryText(_ s: SkiSession, units u: UnitSystem) -> String {
        var lines = [
            "\(s.displayTitle) · \(Fmt.fullDate(s.startTime, timeZone: s.timeZone))",
            "\(Fmt.count(s.stats.runCount, "run")) · \(Units.height(m: s.stats.verticalM, system: u)) vertical · \(Units.distance(m: s.stats.distanceM, system: u))",
            "Top speed \(Units.speed(mps: s.stats.topSpeed, system: u)) · average \(Units.speed(mps: s.stats.avgSpeed, system: u))",
            "\(Fmt.count(s.stats.liftCount, "lift")) · \(Units.duration(ms: s.stats.elapsedMs)) out"
        ]
        if !s.notes.isEmpty { lines.append(s.notes) }
        lines.append("Tracked with SkiLog")
        return lines.joined(separator: "\n")
    }

    private func exportGpxFile(session s: SkiSession, track t: Track) {
        let name = (s.mountainName.isEmpty ? "ski-day" : s.mountainName)
            .map { $0.isLetter || $0.isNumber ? String($0) : "-" }.joined()
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("\(s.localDateKey)-\(name).gpx")
        do {
            try Gpx.write(track: t, name: s.displayTitle).write(to: url, options: .atomic)
            sheet = .share(url)
        } catch {
            problem = error.localizedDescription
        }
    }
}

// MARK: - Edit Day Details Sheet (14 Condition Pills + Rating + Title + Notes)

private struct EditDayDetailsSheet: View {
    @Environment(\.skiPalette) private var p
    @Environment(\.dismiss) private var dismiss

    let session: SkiSession
    let onSave: (String, String, Int, String) -> Void

    @State private var title: String
    @State private var notes: String
    @State private var rating: Int
    @State private var selectedConditions: Set<String>

    init(session: SkiSession, onSave: @escaping (String, String, Int, String) -> Void) {
        self.session = session
        self.onSave = onSave
        self._title = State(initialValue: session.title)
        self._notes = State(initialValue: session.notes)
        self._rating = State(initialValue: session.rating)
        let parsed = session.conditions.split(separator: ",").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
        self._selectedConditions = State(initialValue: Set(parsed))
    }

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 14) {
                    Text("Title (optional)")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(p.onSurfaceVariant)
                    TextField(session.mountainName.isEmpty ? "Ski day" : session.mountainName, text: $title)
                        .textFieldStyle(.roundedBorder)

                    Text("How was it?")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(p.onSurfaceVariant)
                    RatingStars(rating: rating, size: 28) { rating = $0 }

                    Text("Conditions")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(p.onSurfaceVariant)
                    FlowChipsLayout(spacing: 6) {
                        ForEach(SkiConditions.all, id: \.self) { cnd in
                            FilterChipButton(cnd, selected: selectedConditions.contains(cnd)) {
                                if selectedConditions.contains(cnd) { selectedConditions.remove(cnd) }
                                else { selectedConditions.insert(cnd) }
                            }
                        }
                    }

                    Text("Notes")
                        .font(.system(size: 13, weight: .semibold))
                        .foregroundColor(p.onSurfaceVariant)
                    TextEditor(text: $notes)
                        .frame(minHeight: 110)
                        .scrollContentBackground(.hidden)
                        .accessibilityLabel("Notes")
                        .padding(6)
                        .background(p.surfaceContainer)
                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                }
                .padding(16)
            }
            .scrollDismissesKeyboard(.interactively)
            .background(p.background.ignoresSafeArea())
            .navigationTitle("Day details")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Save") {
                        // Conditions this version doesn't know, from a backup, are kept.
                        let known = SkiConditions.all.filter { selectedConditions.contains($0) }
                        let others = selectedConditions.subtracting(SkiConditions.all).sorted()
                        onSave(title, notes, rating, (known + others).joined(separator: ","))
                        dismiss()
                    }
                    .fontWeight(.semibold)
                }
            }
        }
    }
}

// MARK: - Merge Candidates Sheet (from DayDetail overflow menu)

private struct MergeCandidatesSheet: View {
    @Environment(\.skiPalette) private var p
    @Environment(\.dismiss) private var dismiss

    let current: SkiSession
    let candidates: [SkiSession]
    let units: UnitSystem
    let onMerge: ([String]) -> Void

    @State private var picked = Set<String>()

    var body: some View {
        NavigationStack {
            List {
                Section {
                    let chosen = [current] + candidates.filter { picked.contains($0.id) }
                    Text("Only recordings from this ski day are listed. " + MergeRules.mergeNotes(for: chosen))
                        .font(.system(size: 13))
                        .foregroundColor(p.onSurfaceVariant)
                }
                Section {
                    ForEach(candidates) { other in
                        let checked = picked.contains(other.id)
                        Button {
                            if checked { picked.remove(other.id) } else { picked.insert(other.id) }
                        } label: {
                            HStack(spacing: 12) {
                                Image(systemName: checked ? "checkmark.circle.fill" : "circle")
                                    .foregroundColor(checked ? p.primary : p.outline)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text(other.displayTitle)
                                        .font(.system(size: 15, weight: .semibold))
                                        .foregroundColor(p.onSurface)
                                    let endStr = other.endTimeMs.map { Fmt.time($0, timeZone: other.timeZone) } ?? "…"
                                    Text("\(Fmt.shortDay(other.startTime, timeZone: other.timeZone)) · \(Fmt.time(other.startTimeMs, timeZone: other.timeZone)) – \(endStr)")
                                        .font(.system(size: 12))
                                        .foregroundColor(p.onSurfaceVariant)
                                    Text("\(Fmt.count(other.stats.runCount, "run")) · \(Units.height(m: other.stats.verticalM, system: units))")
                                        .font(.system(size: 11))
                                        .foregroundColor(p.onSurfaceVariant)
                                }
                            }
                        }
                    }
                }
            }
            .navigationTitle("Merge recordings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) { Button("Cancel") { dismiss() } }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Merge") {
                        onMerge(Array(picked))
                        dismiss()
                    }
                    .disabled(picked.isEmpty)
                    .fontWeight(.semibold)
                }
            }
        }
    }
}

#if canImport(UIKit)
public struct ShareFileSheet: UIViewControllerRepresentable {
    let url: URL
    public init(url: URL) { self.url = url }
    public func makeUIViewController(context: Context) -> UIActivityViewController {
        UIActivityViewController(activityItems: [url], applicationActivities: nil)
    }
    public func updateUIViewController(_ uiViewController: UIActivityViewController, context: Context) {}
}
#else
public struct ShareFileSheet: View {
    let url: URL
    public init(url: URL) { self.url = url }
    public var body: some View { Text(url.lastPathComponent) }
}
#endif
