import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct ActiveTrackerView: View {
    @EnvironmentObject var state: AppState
    @State private var showingStopConfirm: Bool = false

    public init() {}

    private var unit: UnitSystem {
        state.unitSystem
    }

    public var body: some View {
        NavigationStack {
            ScrollView {
                VStack(spacing: 24) {
                    // Recording Status & Activity Pill
                    HStack {
                        HStack(spacing: 6) {
                            Circle()
                                .fill(state.isRecording ? Color.green : Color.orange)
                                .frame(width: 10, height: 10)
                            Text(state.isRecording ? "Live GPS Recording" : "Tracker Idle")
                                .font(.caption)
                                .fontWeight(.semibold)
                                .foregroundColor(state.isRecording ? .green : .orange)
                        }
                        .padding(.horizontal, 10)
                        .padding(.vertical, 5)
                        .background(Color(uiColor: .secondarySystemBackground))
                        .cornerRadius(12)

                        Spacer()

                        if state.isRecording {
                            Text(state.liveActivity.rawValue)
                                .font(.caption)
                                .fontWeight(.bold)
                                .padding(.horizontal, 10)
                                .padding(.vertical, 5)
                                .background(Color.blue.opacity(0.15))
                                .foregroundColor(.blue)
                                .cornerRadius(12)
                        }
                    }
                    .padding(.horizontal)

                    // Big Speedometer Card
                    VStack(spacing: 8) {
                        Text(Units.speedValue(mps: state.isRecording ? state.liveSpeedMps : 0.0, system: unit), format: .number.precision(.fractionLength(1)))
                            .font(.system(size: 80, weight: .bold, design: .rounded))
                            .foregroundColor(.primary)

                        Text(Units.speedLabel(system: unit).uppercased())
                            .font(.headline)
                            .fontWeight(.bold)
                            .foregroundColor(.secondary)

                        if let session = state.activeSession, let mountain = session.mountain {
                            Text(mountain.name)
                                .font(.subheadline)
                                .foregroundColor(.blue)
                                .padding(.top, 4)
                        }
                    }
                    .frame(maxWidth: .infinity)
                    .padding(.vertical, 30)
                    .background(Color(uiColor: .secondarySystemBackground))
                    .cornerRadius(24)
                    .padding(.horizontal)

                    // Live Metrics 2x2 Grid
                    LazyVGrid(columns: [GridItem(.flexible()), GridItem(.flexible())], spacing: 14) {
                        LiveHUDCard(
                            title: "Vertical Descent",
                            value: Units.height(m: state.liveVerticalM, system: unit),
                            icon: "arrow.down.forward.circle.fill",
                            color: .blue
                        )

                        LiveHUDCard(
                            title: "Runs Completed",
                            value: "\(state.liveRunCount)",
                            icon: "figure.skiing.downhill",
                            color: .cyan
                        )

                        LiveHUDCard(
                            title: "Current Altitude",
                            value: Units.height(m: state.liveAltM, system: unit),
                            icon: "mountain.2.fill",
                            color: .indigo
                        )

                        LiveHUDCard(
                            title: "Elapsed Time",
                            value: formatTimer(state.liveElapsedSeconds),
                            icon: "stopwatch.fill",
                            color: .orange
                        )
                    }
                    .padding(.horizontal)

                    // Action Controls
                    VStack(spacing: 12) {
                        if state.isRecording {
                            Button(role: .destructive, action: { showingStopConfirm = true }) {
                                Label("Finish Day & Save Session", systemImage: "stop.circle.fill")
                                    .font(.headline)
                                    .frame(maxWidth: .infinity)
                                    .padding()
                                    .background(Color.red)
                                    .foregroundColor(.white)
                                    .cornerRadius(16)
                            }
                        } else {
                            Button(action: { state.startTracking() }) {
                                Label("Start Recording Day", systemImage: "record.circle.fill")
                                    .font(.headline)
                                    .frame(maxWidth: .infinity)
                                    .padding()
                                    .background(Color.blue)
                                    .foregroundColor(.white)
                                    .cornerRadius(16)
                            }
                        }
                    }
                    .padding(.horizontal)
                    .padding(.top, 10)
                }
                .padding(.vertical)
            }
            .navigationTitle("Live Tracker")
            .alert("Finish Ski Day?", isPresented: $showingStopConfirm) {
                Button("Keep Recording", role: .cancel) {}
                Button("Finish & Save", role: .destructive) {
                    state.stopTracking()
                }
            } message: {
                Text("Your session stats and vertical drops will be computed and saved to the Days tab.")
            }
        }
    }

    private func formatTimer(_ seconds: Int) -> String {
        let hrs = seconds / 3600
        let mins = (seconds % 3600) / 60
        let secs = seconds % 60
        if hrs > 0 {
            return String(format: "%02d:%02d:%02d", hrs, mins, secs)
        } else {
            return String(format: "%02d:%02d", mins, secs)
        }
    }
}

private struct LiveHUDCard: View {
    let title: String
    let value: String
    let icon: String
    let color: Color

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                Image(systemName: icon)
                    .foregroundColor(color)
                    .font(.subheadline)
                Spacer()
            }

            Text(value)
                .font(.title3)
                .fontWeight(.bold)
                .lineLimit(1)
                .minimumScaleFactor(0.8)

            Text(title)
                .font(.caption2)
                .foregroundColor(.secondary)
        }
        .padding()
        .background(Color(uiColor: .secondarySystemBackground))
        .cornerRadius(14)
    }
}
