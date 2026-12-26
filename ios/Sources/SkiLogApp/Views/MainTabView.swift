import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

/// Exact 4-tab navigation matching Android v1.1.6:
/// Ski (or Board when sport == Snowboarding), Days, Stats, Mountains.
/// Trail Map and Settings live in the Home top navigation bar.
public struct MainTabView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    public init() {}

    public var body: some View {
        let isBoard = appState.settings.sport == .snowboard
        TabView(selection: $appState.selectedTab) {
            HomeView()
                .tabItem {
                    Label(
                        isBoard ? "Board" : "Ski",
                        systemImage: isBoard ? "figure.snowboarding" : "figure.skiing.downhill"
                    )
                }
                .tag(0)

            DaysView()
                .tabItem {
                    Label("Days", systemImage: "calendar")
                }
                .tag(1)

            StatsView()
                .tabItem {
                    Label("Stats", systemImage: "chart.bar.fill")
                }
                .tag(2)

            MountainsView()
                .tabItem {
                    Label("Mountains", systemImage: "mountain.2.fill")
                }
                .tag(3)
        }
        .tint(p.primary)
        .alert(
            appState.dataProblem?.title ?? "",
            isPresented: Binding(get: { appState.dataProblem != nil }, set: { if !$0 { appState.dataProblem = nil } }),
            presenting: appState.dataProblem
        ) { _ in
            Button("OK", role: .cancel) {}
        } message: { problem in
            Text(problem.message)
        }
    }
}
