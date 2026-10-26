import SwiftUI
import Charts
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct SeasonStatsView: View {
    @EnvironmentObject var state: AppState

    public init() {}

    private var summary: SeasonSummary {
        SeasonAnalytics.computeSummary(sessions: state.sessions)
    }

    private var mountainStats: [MountainStat] {
        SeasonAnalytics.mountainBreakdown(sessions: state.sessions)
    }

    private var unit: UnitSystem {
        state.unitSystem
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 20) {
                    // Season Metric Cards Grid
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) {
                        StatCard(
                            title: "Days on Snow",
                            value: "\(summary.totalDays)",
                            icon: "calendar",
                            color: .blue
                        )

                        StatCard(
                            title: "Total Vertical",
                            value: Units.height(m: summary.totalVerticalM, system: unit),
                            icon: "arrow.down.forward.circle.fill",
                            color: .cyan
                        )

                        StatCard(
                            title: "Season Top Speed",
                            value: Units.speed(mps: summary.topSpeedMps, system: unit),
                            icon: "bolt.fill",
                            color: .orange
                        )

                        StatCard(
                            title: "Total Runs",
                            value: "\(summary.totalRuns) runs",
                            icon: "figure.skiing.downhill",
                            color: .indigo
                        )

                        StatCard(
                            title: "Total Distance",
                            value: Units.distance(m: summary.totalDistanceM, system: unit),
                            icon: "point.topleft.down.to.point.bottomright.curvepath.fill",
                            color: .green
                        )

                        StatCard(
                            title: "Resorts Visited",
                            value: "\(summary.mountainsVisited)",
                            icon: "mountain.2.fill",
                            color: .purple
                        )
                    }
                    .padding(.horizontal)

                    // Vertical by Mountain Chart
                    VStack(alignment: .leading, spacing: 12) {
                        Text("Vertical by Resort")
                            .font(.headline)
                            .padding(.horizontal)

                        if mountainStats.isEmpty {
                            Text("No session data available.")
                                .foregroundColor(.secondary)
                                .padding()
                        } else {
                            Chart(mountainStats) { item in
                                BarMark(
                                    x: .value("Vertical", Units.heightValue(m: item.verticalM, system: unit)),
                                    y: .value("Mountain", item.name)
                                )
                                .foregroundStyle(by: .value("Mountain", item.name))
                            }
                            .frame(height: 200)
                            .chartLegend(.hidden)
                            .padding()
                            .background(Color(uiColor: .secondarySystemBackground))
                            .cornerRadius(14)
                            .padding(.horizontal)
                        }
                    }

                    // Season Milestones & Badges
                    VStack(alignment: .leading, spacing: 12) {
                        Text("Season Milestones")
                            .font(.headline)
                            .padding(.horizontal)

                        VStack(spacing: 10) {
                            MilestoneRow(
                                title: "10,000 Vertical Drop Club",
                                achieved: summary.totalVerticalM >= 3048.0,
                                icon: "trophy.fill",
                                color: .yellow
                            )

                            MilestoneRow(
                                title: "50+ mph Speed Demon",
                                achieved: summary.topSpeedMps >= 22.35,
                                icon: "bolt.circle.fill",
                                color: .orange
                            )

                            MilestoneRow(
                                title: "10 Days on Snow",
                                achieved: summary.totalDays >= 10,
                                icon: "star.circle.fill",
                                color: .blue
                            )

                            MilestoneRow(
                                title: "Multi-Resort Explorer (3+ Resorts)",
                                achieved: summary.mountainsVisited >= 3,
                                icon: "map.circle.fill",
                                color: .green
                            )
                        }
                        .padding(.horizontal)
                    }
                }
                .padding(.vertical)
            }
            .navigationTitle("Season Stats")
        }
    }
}

private struct StatCard: View {
    let title: String
    let value: String
    let icon: String
    let color: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            Image(systemName: icon)
                .foregroundColor(color)
                .font(.title3)
            Text(value)
                .font(.title2)
                .fontWeight(.bold)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
            Text(title)
                .font(.caption)
                .foregroundColor(.secondary)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding()
        .background(Color(uiColor: .secondarySystemBackground))
        .cornerRadius(14)
    }
}

private struct MilestoneRow: View {
    let title: String
    let achieved: Bool
    let icon: String
    let color: Color

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: icon)
                .font(.title2)
                .foregroundColor(achieved ? color : .secondary.opacity(0.4))

            Text(title)
                .font(.subheadline)
                .fontWeight(.medium)
                .foregroundColor(achieved ? .primary : .secondary)

            Spacer()

            if achieved {
                Text("Unlocked")
                    .font(.caption2)
                    .fontWeight(.bold)
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .background(Color.green.opacity(0.15))
                    .foregroundColor(.green)
                    .cornerRadius(6)
            } else {
                Text("Locked")
                    .font(.caption2)
                    .foregroundColor(.secondary)
            }
        }
        .padding()
        .background(Color(uiColor: .secondarySystemBackground))
        .cornerRadius(12)
    }
}
