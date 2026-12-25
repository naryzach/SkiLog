import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct MainTabView: View {
    @EnvironmentObject var state: AppState
    @State private var selectedTab: Int = 0

    public init() {}

    public var body: some View {
        TabView(selection: $selectedTab) {
            DaysView()
                .tabItem {
                    Label("Days", systemImage: "figure.skiing.downhill")
                }
                .tag(0)

            ActiveTrackerView()
                .tabItem {
                    Label("Live Tracker", systemImage: "record.circle.fill")
                }
                .tag(1)

            MountainsView()
                .tabItem {
                    Label("Resorts", systemImage: "mountain.2.fill")
                }
                .tag(2)

            SeasonStatsView()
                .tabItem {
                    Label("Stats", systemImage: "chart.bar.xaxis")
                }
                .tag(3)

            SettingsView()
                .tabItem {
                    Label("Settings", systemImage: "gearshape.fill")
                }
                .tag(4)
        }
        .tint(.blue)
    }
}
