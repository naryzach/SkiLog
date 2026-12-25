import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

@main
struct SkiLogApp: App {
    @StateObject private var appState = AppState()

    var body: some Scene {
        WindowGroup {
            MainTabView()
                .environmentObject(appState)
                .skiLogTheme(appState.settings.theme)
        }
    }
}
