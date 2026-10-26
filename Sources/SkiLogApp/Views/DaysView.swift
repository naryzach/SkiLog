import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct DaysView: View {
    @EnvironmentObject var state: AppState
    @State private var showingMountainSelector: Bool = false

    public init() {}

    private var summary: SeasonSummary {
        SeasonAnalytics.computeSummary(sessions: state.sessions)
    }

    private var unit: UnitSystem {
        state.unitSystem
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 16) {
                    // Season Overview Banner
                    ZStack {
                        RoundedRectangle(cornerRadius: 18)
                            .fill(
                                LinearGradient(
                                    colors: [Color.blue, Color.cyan],
                                    startPoint: .topLeading,
                                    endPoint: .bottomTrailing
                                )
                            )

                        VStack(spacing: 12) {
                            HStack {
                                Text("Season Overview")
                                    .font(.subheadline)
                                    .fontWeight(.semibold)
                                    .foregroundColor(.white.opacity(0.85))
                                Spacer()
                                Image(systemName: "snow")
                                    .foregroundColor(.white.opacity(0.85))
                            }

                            HStack(spacing: 20) {
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("\(summary.totalDays)")
                                        .font(.system(size: 32, weight: .bold, design: .rounded))
                                        .foregroundColor(.white)
                                    Text("Days on Snow")
                                        .font(.caption)
                                        .foregroundColor(.white.opacity(0.85))
                                }

                                Divider()
                                    .background(Color.white.opacity(0.3))
                                    .frame(height: 36)

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(Units.height(m: summary.totalVerticalM, system: unit))
                                        .font(.system(size: 24, weight: .bold, design: .rounded))
                                        .foregroundColor(.white)
                                    Text("Total Vertical")
                                        .font(.caption)
                                        .foregroundColor(.white.opacity(0.85))
                                }

                                Divider()
                                    .background(Color.white.opacity(0.3))
                                    .frame(height: 36)

                                VStack(alignment: .leading, spacing: 2) {
                                    Text(Units.speed(mps: summary.topSpeedMps, system: unit))
                                        .font(.system(size: 24, weight: .bold, design: .rounded))
                                        .foregroundColor(.white)
                                    Text("Top Speed")
                                        .font(.caption)
                                        .foregroundColor(.white.opacity(0.85))
                                }
                            }
                        }
                        .padding()
                    }
                    .padding(.horizontal)

                    // Sessions List
                    VStack(alignment: .leading, spacing: 10) {
                        Text("Recorded Outings")
                            .font(.headline)
                            .padding(.horizontal)

                        if state.sessions.isEmpty {
                            VStack(spacing: 12) {
                                Image(systemName: "figure.skiing.downhill")
                                    .font(.system(size: 48))
                                    .foregroundColor(.secondary)
                                Text("No Ski Days Yet")
                                    .font(.headline)
                                Text("Start a live tracking session from the Tracker tab.")
                                    .font(.subheadline)
                                    .foregroundColor(.secondary)
                            }
                            .frame(maxWidth: .infinity)
                            .padding(40)
                        } else {
                            VStack(spacing: 10) {
                                ForEach(state.sessions) { session in
                                    NavigationLink(destination: DayDetailView(session: session)) {
                                        SessionRowCard(session: session, unit: unit)
                                    }
                                    .buttonStyle(.plain)
                                    .contextMenu {
                                        Button(role: .destructive) {
                                            state.deleteSession(id: session.id)
                                        } label: {
                                            Label("Delete Session", systemImage: "trash")
                                        }
                                    }
                                }
                            }
                            .padding(.horizontal)
                        }
                    }
                }
                .padding(.vertical)
            }
            .navigationTitle("SkiLog")
            .toolbar {
                ToolbarItem(placement: .primaryAction) {
                    Button(action: { showingMountainSelector = true }) {
                        Label("New Session", systemImage: "plus")
                    }
                }
            }
            .sheet(isPresented: $showingMountainSelector) {
                NavigationStack {
                    List {
                        Section("Select Mountain for New Session") {
                            ForEach(SkiLogRepository.bundledMountains) { mountain in
                                Button(action: {
                                    state.startTracking(mountain: mountain)
                                    showingMountainSelector = false
                                }) {
                                    HStack {
                                        VStack(alignment: .leading, spacing: 2) {
                                            Text(mountain.name)
                                                .font(.headline)
                                                .foregroundColor(.primary)
                                            Text(mountain.subtitle)
                                                .font(.caption)
                                                .foregroundColor(.secondary)
                                        }
                                        Spacer()
                                        Image(systemName: "chevron.right")
                                            .foregroundColor(.secondary)
                                    }
                                    .padding(.vertical, 4)
                                }
                            }
                        }
                    }
                    .navigationTitle("Choose Resort")
                    .navigationBarTitleDisplayMode(.inline)
                    .toolbar {
                        ToolbarItem(placement: .cancellationAction) {
                            Button("Cancel") { showingMountainSelector = false }
                        }
                    }
                }
            }
        }
    }
}

private struct SessionRowCard: View {
    let session: SkiSession
    let unit: UnitSystem

    var body: some View {
        HStack(spacing: 14) {
            ZStack {
                RoundedRectangle(cornerRadius: 12)
                    .fill(Color.blue.opacity(0.12))
                    .frame(width: 52, height: 52)

                Image(systemName: "figure.skiing.downhill")
                    .font(.title2)
                    .foregroundColor(.blue)
            }

            VStack(alignment: .leading, spacing: 4) {
                HStack {
                    Text(session.displayTitle)
                        .font(.headline)
                    Spacer()
                    Text(session.startTime.formatted(date: .abbreviated, time: .omitted))
                        .font(.caption2)
                        .foregroundColor(.secondary)
                }

                HStack(spacing: 8) {
                    Text(Units.height(m: session.stats.verticalM, system: unit))
                        .font(.subheadline)
                        .fontWeight(.bold)
                        .foregroundColor(.blue)

                    Text("•")
                        .foregroundColor(.secondary)

                    Text("\(session.stats.runCount) runs")
                        .font(.subheadline)
                        .foregroundColor(.secondary)

                    Text("•")
                        .foregroundColor(.secondary)

                    Text(Units.speed(mps: session.stats.topSpeed, system: unit))
                        .font(.subheadline)
                        .foregroundColor(.orange)
                }

                if !session.conditions.isEmpty {
                    Text(session.conditions)
                        .font(.caption2)
                        .foregroundColor(.secondary)
                        .lineLimit(1)
                }
            }

            Spacer()

            Image(systemName: "chevron.right")
                .font(.caption)
                .foregroundColor(.secondary)
        }
        .padding()
        .background(Color(uiColor: .secondarySystemBackground))
        .cornerRadius(14)
    }
}
