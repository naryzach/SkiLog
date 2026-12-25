import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct LapsView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    @State private var openedLapId: Int64? = nil

    public init() {}

    public var body: some View {
        let u = appState.unitSystem
        let laps = appState.laps
        let courses = appState.courses

        Group {
            if laps.isEmpty {
                EmptyStateView(
                    icon: "timer",
                    title: "No fast laps yet",
                    body: "While you're recording, tap Fast lap on the Ski screen, then ski a run. SkiLog times it to the hundredth, saves a detailed track, and compares it with your other laps on the same course."
                )
            } else {
                ScrollView {
                    VStack(alignment: .leading, spacing: 12) {
                        let fastest = laps.max(by: { $0.topSpeed < $1.topSpeed })
                        let peakG = laps.compactMap(\.maxG).max()

                        StatGrid(columns: 2, spacing: 10) {
                            StatTile("Laps timed", value: "\(laps.count)")
                            StatTile("Courses", value: "\(courses.count)")
                            StatTile("Top speed", value: fastest.map { Units.speed(mps: $0.topSpeed, system: u) } ?? "–")
                            StatTile("Peak G-force", value: peakG.map { "\(Units.num($0, decimals: 1)) g" } ?? "–")
                        }

                        ForEach(courses) { course in
                            let newest = course.laps.max(by: { $0.startTimeMs < $1.startTimeMs }) ?? course.best
                            Button { openedLapId = course.best.id } label: {
                                AppCard(radius: 18) {
                                    VStack(alignment: .leading, spacing: 8) {
                                        HStack(alignment: .top) {
                                            VStack(alignment: .leading, spacing: 2) {
                                                Text(course.name)
                                                    .font(.system(size: 16, weight: .semibold))
                                                    .foregroundColor(p.onSurface)
                                                    .lineLimit(2)
                                                Text("\(Fmt.count(course.laps.count, "lap")) · \(Units.distanceShort(m: course.best.distanceM, system: u)) · \(Units.height(m: course.best.verticalM, system: u)) down")
                                                    .font(.system(size: 12))
                                                    .foregroundColor(p.onSurfaceVariant)
                                            }
                                            Spacer()
                                            VStack(alignment: .trailing, spacing: 1) {
                                                Text("\(Units.lapTime(ms: course.best.durationMs)) s")
                                                    .font(.system(size: 20, weight: .black).monospacedDigit())
                                                    .foregroundColor(p.good)
                                                Text("best")
                                                    .font(.system(size: 11))
                                                    .foregroundColor(p.onSurfaceVariant)
                                            }
                                        }

                                        if course.laps.count > 1 {
                                            let dayDate = appState.repository.session(id: newest.sessionId)?.startTime ?? Date()
                                            let ago = Fmt.relativeDay(dayDate)
                                            let suffix = newest.id == course.best.id
                                                ? " · your best"
                                                : " · \(Units.lapDelta(ms: newest.durationMs - course.best.durationMs)) off the best"
                                            Text("Latest (\(ago)): \(Units.lapTime(ms: newest.durationMs)) s\(suffix)")
                                                .font(.system(size: 12))
                                                .foregroundColor(p.onSurfaceVariant)

                                            FlowChipsLayout(spacing: 6) {
                                                ForEach(Array(course.laps.prefix(6).enumerated()), id: \.element.id) { idx, lap in
                                                    Button { openedLapId = lap.id } label: {
                                                        Text(Units.lapTime(ms: lap.durationMs))
                                                            .font(.system(size: 12, weight: idx == 0 ? .bold : .regular).monospacedDigit())
                                                            .foregroundColor(idx == 0 ? p.good : p.onSurface)
                                                            .padding(.horizontal, 10)
                                                            .padding(.vertical, 4)
                                                            .background(idx == 0 ? p.good.opacity(0.16) : p.surfaceContainerHighest)
                                                            .clipShape(Capsule())
                                                    }
                                                    .buttonStyle(.plain)
                                                }
                                            }
                                        }
                                    }
                                    .padding(14)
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
        .navigationTitle("Fast laps")
        .navigationBarTitleDisplayMode(.inline)
        .compatNavigationDestination(item: $openedLapId) { lid in
            LapDetailView(lapId: lid)
        }
    }
}
