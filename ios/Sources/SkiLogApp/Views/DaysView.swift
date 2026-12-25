import SwiftUI
import UniformTypeIdentifiers
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct DaysView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    @State private var selectedMountainKey: String? = nil
    @State private var mergeMode = false
    @State private var selectedForMerge = Set<String>()
    @State private var confirmMerge = false
    @State private var refusalMessage: String? = nil
    @State private var undoToken: MergeUndoToken? = nil
    @State private var undoBannerText: String? = nil
    @State private var showingImporter = false
    @State private var importMessage: String? = nil
    @State private var openedDayId: String? = nil

    public init() {}

    public var body: some View {
        let u = appState.unitSystem
        let allSessions = appState.sessions.filter(\.isFinished)
        let mountains = SeasonAnalytics.byMountain(appState.days)
        let filtered = allSessions.filter { s in
            guard let mKey = selectedMountainKey else { return true }
            let key = s.mountainKey.isEmpty ? SeasonAnalytics.unknownMountainKey : s.mountainKey
            return key == mKey
        }
        let groupedBySeason: [(Season, [SkiSession])] = {
            let dict = Dictionary(grouping: filtered) { s in
                Season.of(date: s.startTime, timeZone: s.timeZone, startMonth: appState.settings.seasonStartMonth)
            }
            return dict.map { ($0.key, $0.value) }.sorted { $0.0 > $1.0 }
        }()

        NavigationStack {
            ZStack(alignment: .bottom) {
                VStack(spacing: 0) {
                    if allSessions.isEmpty {
                        EmptyStateView(
                            icon: "calendar",
                            title: "No ski days yet",
                            body: "Days you record appear here. You can also import days from another app (Ski Tracks .skiz files, or GPX files) using the import button above."
                        )
                        Spacer()
                    } else {
                        if mountains.count > 1 {
                            ScrollView(.horizontal, showsIndicators: false) {
                                HStack(spacing: 8) {
                                    FilterChipButton("All mountains", selected: selectedMountainKey == nil) {
                                        selectedMountainKey = nil
                                    }
                                    ForEach(mountains) { m in
                                        FilterChipButton(m.name, selected: selectedMountainKey == m.key) {
                                            selectedMountainKey = (selectedMountainKey == m.key) ? nil : m.key
                                        }
                                    }
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 8)
                            }
                        }

                        ScrollView {
                            LazyVStack(alignment: .leading, spacing: 8) {
                                ForEach(groupedBySeason, id: \.0) { season, list in
                                    let t = SeasonAnalytics.totals(list.map { $0.toDayStat() })
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("\(season.label) season")
                                            .font(.system(size: 16, weight: .bold))
                                            .foregroundColor(p.onSurface)
                                        Text("\(Fmt.count(t.days, "day")) · \(Fmt.count(t.runs, "run")) · \(Units.height(m: t.verticalM, system: u))")
                                            .font(.system(size: 12))
                                            .foregroundColor(p.onSurfaceVariant)
                                    }
                                    .padding(.top, 10)
                                    .padding(.bottom, 2)

                                    ForEach(list) { s in
                                        let isSel = selectedForMerge.contains(s.id)
                                        DayRowCard(
                                            session: s,
                                            units: u,
                                            selected: mergeMode && isSel,
                                            showTimeRange: mergeMode
                                        ) {
                                            if mergeMode {
                                                if isSel { selectedForMerge.remove(s.id) } else { selectedForMerge.insert(s.id) }
                                            } else {
                                                openedDayId = s.id
                                            }
                                        }
                                    }
                                }
                            }
                            .padding(.horizontal, 16)
                            .padding(.bottom, undoBannerText != nil ? 80 : 24)
                        }
                    }
                }
                .background(p.background.ignoresSafeArea())

                // Undo Merge Toast Banner
                if let banner = undoBannerText {
                    HStack(spacing: 12) {
                        Text(banner)
                            .font(.system(size: 13, weight: .medium))
                            .foregroundColor(p.inverseOnSurface)
                            .lineLimit(2)
                        Spacer()
                        if let token = undoToken {
                            Button("Undo") {
                                appState.undoMerge(token)
                                withAnimation {
                                    undoToken = nil
                                    undoBannerText = nil
                                }
                            }
                            .font(.system(size: 13, weight: .bold))
                            .foregroundColor(p.primary)
                        }
                        Button {
                            withAnimation {
                                undoToken = nil
                                undoBannerText = nil
                            }
                        } label: {
                            Image(systemName: "xmark")
                                .font(.system(size: 12, weight: .bold))
                                .foregroundColor(p.inverseOnSurface.opacity(0.75))
                        }
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 12)
                    .background(p.inverseSurface)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                    .padding(.horizontal, 16)
                    .padding(.bottom, 12)
                }
            }
            .navigationTitle(mergeMode ? (selectedForMerge.isEmpty ? "Select days" : "\(selectedForMerge.count) selected") : "Days")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                if mergeMode {
                    ToolbarItem(placement: .topBarLeading) {
                        Button("Cancel") {
                            mergeMode = false
                            selectedForMerge.removeAll()
                        }
                    }
                    ToolbarItem(placement: .topBarTrailing) {
                        Button("Merge") {
                            validateAndConfirmMerge()
                        }
                        .fontWeight(.semibold)
                        .disabled(selectedForMerge.count < 2)
                    }
                } else {
                    ToolbarItemGroup(placement: .topBarTrailing) {
                        if allSessions.count >= 2 {
                            Button {
                                mergeMode = true
                                selectedForMerge.removeAll()
                            } label: {
                                Image(systemName: "arrow.triangle.merge")
                            }
                            .accessibilityLabel("Merge days")
                        }
                        Button {
                            showingImporter = true
                        } label: {
                            Image(systemName: "square.and.arrow.down")
                        }
                        .accessibilityLabel("Import days")
                    }
                }
            }
            .compatNavigationDestination(item: $openedDayId) { dayId in
                DayDetailView(sessionId: dayId)
            }
            .fileImporter(
                isPresented: $showingImporter,
                allowedContentTypes: [.data, .zip, .xml],
                allowsMultipleSelection: true
            ) { result in
                handleImport(result)
            }
            .alert("Can't merge these", isPresented: Binding(get: { refusalMessage != nil }, set: { if !$0 { refusalMessage = nil } })) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(refusalMessage ?? "")
            }
            .alert("Merge \(selectedForMerge.count) recordings?", isPresented: $confirmMerge) {
                Button("Merge") { performMerge() }
                Button("Cancel", role: .cancel) {}
            } message: {
                let picked = appState.sessions.filter { selectedForMerge.contains($0.id) }.sorted { $0.startTimeMs < $1.startTimeMs }
                Text(MergeRules.mergeNotes(for: picked))
            }
            .alert("Import", isPresented: Binding(get: { importMessage != nil }, set: { if !$0 { importMessage = nil } })) {
                Button("OK", role: .cancel) {}
            } message: {
                Text(importMessage ?? "")
            }
        }
    }

    private func validateAndConfirmMerge() {
        let picked = appState.sessions.filter { selectedForMerge.contains($0.id) }
        if let reason = MergeRules.refusal(picked) {
            refusalMessage = reason
        } else {
            confirmMerge = true
        }
    }

    private func performMerge() {
        let picked = appState.sessions.filter { selectedForMerge.contains($0.id) }.sorted { $0.startTimeMs < $1.startTimeMs }
        guard picked.count >= 2 else { return }
        let outcome = appState.mergeSessions(keepId: picked[0].id, otherIds: picked.dropFirst().map(\.id))
        mergeMode = false
        selectedForMerge.removeAll()
        switch outcome {
        case .refused(let reason):
            refusalMessage = reason
        case .merged(let session, let undo, let lostEdits):
            let lost = lostEdits > 0 ? " \(Fmt.count(lostEdits, "hand correction")) no longer fitted." : ""
            withAnimation {
                undoToken = undo
                undoBannerText = "Merged into one day: \(Fmt.count(session.stats.runCount, "run")), \(Fmt.count(session.stats.liftCount, "lift")).\(lost)"
            }
        }
    }

    private func handleImport(_ result: Result<[URL], Error>) {
        switch result {
        case .failure(let err):
            importMessage = err.localizedDescription
        case .success(let urls):
            var totalAdded = 0
            var totalSkipped = 0
            var errors: [String] = []
            for url in urls {
                let secured = url.startAccessingSecurityScopedResource()
                defer { if secured { url.stopAccessingSecurityScopedResource() } }
                do {
                    let data = try Data(contentsOf: url)
                    let report = try DataManager.importData(data, fileName: url.lastPathComponent, mode: .merge, repository: appState.repository)
                    totalAdded += report.added
                    totalSkipped += report.skipped
                    errors.append(contentsOf: report.warnings)
                } catch {
                    errors.append("\(url.lastPathComponent): \(error.localizedDescription)")
                }
            }
            appState.refresh()
            let report = ImportReport(added: totalAdded, skipped: totalSkipped, warnings: errors)
            importMessage = report.summary + (errors.isEmpty ? "" : "\n\n" + errors.prefix(3).joined(separator: "\n"))
        }
    }
}

// MARK: - Compact DayRowCard (54pt primaryContainer date badge)

public struct DayRowCard: View {
    @Environment(\.skiPalette) private var p
    let session: SkiSession
    let units: UnitSystem
    let selected: Bool
    let showTimeRange: Bool
    let action: () -> Void

    public init(
        session: SkiSession,
        units: UnitSystem,
        selected: Bool = false,
        showTimeRange: Bool = false,
        action: @escaping () -> Void
    ) {
        self.session = session
        self.units = units
        self.selected = selected
        self.showTimeRange = showTimeRange
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            AppCard(radius: 16, color: selected ? p.primaryContainer : p.surfaceContainer) {
                HStack(spacing: 12) {
                    VStack(spacing: 0) {
                        if selected {
                            Image(systemName: "checkmark")
                                .font(.system(size: 18, weight: .bold))
                                .foregroundColor(p.onPrimary)
                        } else {
                            Text(Fmt.dayOfMonth(session.startTime, timeZone: session.timeZone))
                                .font(.system(size: 20, weight: .bold).monospacedDigit())
                                .foregroundColor(p.onPrimaryContainer)
                            Text(Fmt.month(session.startTime, timeZone: session.timeZone))
                                .font(.system(size: 10, weight: .semibold))
                                .foregroundColor(p.onPrimaryContainer)
                        }
                    }
                    .frame(width: 54, height: 54)
                    .background(selected ? p.primary : p.primaryContainer)
                    .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))

                    VStack(alignment: .leading, spacing: 2) {
                        Text(session.displayTitle)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(p.onSurface)
                            .lineLimit(1)
                        Text("\(Fmt.count(session.stats.runCount, "run")) · \(Units.height(m: session.stats.verticalM, system: units)) · \(Units.distance(m: session.stats.distanceM, system: units))")
                            .font(.system(size: 12).monospacedDigit())
                            .foregroundColor(p.onSurfaceVariant)
                            .lineLimit(1)
                        let sub: String = {
                            if showTimeRange {
                                let endStr = session.endTimeMs.map { Fmt.time($0, timeZone: session.timeZone) } ?? "…"
                                return "\(Fmt.time(session.startTimeMs, timeZone: session.timeZone)) – \(endStr) · \(Units.duration(ms: session.stats.elapsedMs))"
                            }
                            return "\(Fmt.relativeDay(session.startTime, timeZone: session.timeZone)) · \(Units.duration(ms: session.stats.elapsedMs))"
                        }()
                        Text(sub)
                            .font(.system(size: 11))
                            .foregroundColor(p.onSurfaceVariant)
                            .lineLimit(1)
                    }
                    Spacer(minLength: 4)

                    VStack(alignment: .trailing, spacing: 1) {
                        Text(Units.num(Units.speedValue(mps: session.stats.topSpeed, system: units), decimals: 0))
                            .font(.system(size: 16, weight: .bold).monospacedDigit())
                            .foregroundColor(p.onSurface)
                        Text("top \(Units.speedLabel(system: units))")
                            .font(.system(size: 10))
                            .foregroundColor(p.onSurfaceVariant)
                    }
                }
                .padding(12)
            }
        }
        .buttonStyle(.plain)
    }
}
