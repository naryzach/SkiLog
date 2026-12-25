import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

@main
struct SkiLogApp: App {
    @StateObject private var appState = AppState()
    @Environment(\.scenePhase) private var scenePhase

    var body: some Scene {
        WindowGroup {
            MainTabView()
                .environmentObject(appState)
                .skiLogTheme(appState.settings.theme)
                .onReceive(NotificationCenter.default.publisher(for: UIApplication.willTerminateNotification)) { _ in
                    appState.leftScreen()
                }
        }
        .onChange(of: scenePhase) { phase in
            switch phase {
            case .active: appState.cameToFront()
            case .background: appState.leftScreen()
            default: break
            }
        }
    }
}
