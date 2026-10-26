import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

@main
public struct SkiLogApp: App {
    @StateObject private var appState = AppState()

    public init() {}

    public var body: some Scene {
        WindowGroup {
            MainTabView()
                .environmentObject(appState)
        }
    }
}
