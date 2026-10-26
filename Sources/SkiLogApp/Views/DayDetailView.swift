import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct DayDetailView: View {
    @EnvironmentObject var state: AppState
    let session: SkiSession

    public init(session: SkiSession) {
        self.session = session
    }

    private var unit: UnitSystem {
        state.unitSystem
    }

    public var body: some View {
        ScrollView {
            VStack(spacing: 20) {
                // Mountain Hero Banner
                ZStack(alignment: .bottomLeading) {
                    RoundedRectangle(cornerRadius: 18)
                        .fill(
                            LinearGradient(
                                colors: [Color.blue.opacity(0.85), Color.cyan.opacity(0.75)],
                                startPoint: .topLeading,
                                endPoint: .bottomTrailing
                            )
                        )
                        .frame(height: 180)

                    VStack(alignment: .leading, spacing: 6) {
                        HStack {
                            Image(systemName: "mountain.2.fill")
                                .font(.title2)
                                .foregroundColor(.white)
                            Spacer()
                            Text(session.sport)
                                .font(.caption)
                                .fontWeight(.bold)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 4)
                                .background(Color.white.opacity(0.25))
                                .foregroundColor(.white)
                                .cornerRadius(8)
                        }

                        Spacer()

                        Text(session.displayTitle)
                            .font(.title2)
                            .fontWeight(.bold)
                            .foregroundColor(.white)

                        if let m = session.mountain {
                            Text(m.subtitle)
                                .font(.caption)
                                .foregroundColor(.white.opacity(0.9))
                        }

                        Text(session.startTime.formatted(date: .abbreviated, time: .shortened))
                            .font(.caption2)
                            .foregroundColor(.white.opacity(0.8))
                    }
                    .padding()
                }
                .padding(.horizontal)

                // Big Stats Cards
                LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 12) {
                    StatCard(
                        title: "Vertical Descent",
                        value: Units.height(m: session.stats.verticalM, system: unit),
                        icon: "arrow.down.forward.circle.fill",
                        color: .blue
                    )

                    StatCard(
                        title: "Runs Skied",
                        value: "\(session.stats.runCount) runs",
                        icon: "figure.skiing.downhill",
                        color: .cyan
                    )

                    StatCard(
                        title: "Top Speed",
                        value: Units.speed(mps: session.stats.topSpeed, system: unit),
                        icon: "bolt.fill",
                        color: .orange
                    )

                    StatCard(
                        title: "Total Distance",
                        value: Units.distance(m: session.stats.distanceM, system: unit),
                        icon: "point.topleft.down.to.point.bottomright.curvepath.fill",
                        color: .green
                    )
                }
                .padding(.horizontal)

                // Additional Metrics Row
                HStack(spacing: 12) {
                    MiniStat(title: "Peak Alt", value: Units.height(m: session.stats.maxAlt, system: unit))
                    MiniStat(title: "Base Alt", value: Units.height(m: session.stats.minAlt, system: unit))
                    MiniStat(title: "Steepest", value: Units.slope(degrees: session.stats.steepestDeg))
                    MiniStat(title: "Duration", value: Units.duration(ms: session.stats.elapsedMs))
                }
                .padding(.horizontal)

                // Notes & Conditions Card
                if !session.notes.isEmpty || !session.conditions.isEmpty {
                    VStack(alignment: .leading, spacing: 10) {
                        Text("Conditions & Notes")
                            .font(.headline)

                        if !session.conditions.isEmpty {
                            HStack {
                                Image(systemName: "cloud.snow.fill")
                                    .foregroundColor(.cyan)
                                Text(session.conditions)
                                    .font(.subheadline)
                            }
                        }

                        if !session.notes.isEmpty {
                            Text(session.notes)
                                .font(.body)
                                .foregroundColor(.secondary)
                        }
                    }
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding()
                    .background(Color(uiColor: .secondarySystemBackground))
                    .cornerRadius(14)
                    .padding(.horizontal)
                }

                // Segments Breakdown
                if !session.segments.isEmpty {
                    VStack(alignment: .leading, spacing: 12) {
                        Text("Runs & Lifts (\(session.segments.count))")
                            .font(.headline)
                            .padding(.horizontal)

                        VStack(spacing: 8) {
                            ForEach(Array(session.segments.enumerated()), id: \.offset) { idx, seg in
                                HStack {
                                    Image(systemName: seg.type.systemIcon)
                                        .font(.title3)
                                        .foregroundColor(seg.type == .run ? .blue : .secondary)
                                        .frame(width: 36, height: 36)
                                        .background(Color(uiColor: .tertiarySystemBackground))
                                        .clipShape(Circle())

                                    VStack(alignment: .leading, spacing: 2) {
                                        Text("\(seg.type.rawValue) #\(idx + 1)")
                                            .font(.subheadline)
                                            .fontWeight(.medium)
                                        Text("\(Units.height(m: seg.verticalM, system: unit)) drop • \(Units.distance(m: seg.distanceM, system: unit))")
                                            .font(.caption)
                                            .foregroundColor(.secondary)
                                    }

                                    Spacer()

                                    if seg.type == .run {
                                        VStack(alignment: .trailing, spacing: 2) {
                                            Text(Units.speed(mps: seg.maxSpeed, system: unit))
                                                .font(.subheadline)
                                                .fontWeight(.bold)
                                            Text("max speed")
                                                .font(.caption2)
                                                .foregroundColor(.secondary)
                                        }
                                    }
                                }
                                .padding()
                                .background(Color(uiColor: .secondarySystemBackground))
                                .cornerRadius(12)
                            }
                        }
                        .padding(.horizontal)
                    }
                }
            }
            .padding(.vertical)
        }
        .navigationTitle(session.displayTitle)
        .navigationBarTitleDisplayMode(.inline)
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
                .font(.title3)
                .foregroundColor(color)
            Text(value)
                .font(.title2)
                .fontWeight(.bold)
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

private struct MiniStat: View {
    let title: String
    let value: String

    var body: some View {
        VStack(spacing: 2) {
            Text(value)
                .font(.subheadline)
                .fontWeight(.bold)
            Text(title)
                .font(.caption2)
                .foregroundColor(.secondary)
        }
        .frame(maxWidth: .infinity)
        .padding(.vertical, 8)
        .background(Color(uiColor: .secondarySystemBackground))
        .cornerRadius(10)
    }
}
