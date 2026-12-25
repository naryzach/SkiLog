import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct SettingsView: View {
    @EnvironmentObject var state: AppState
    @State private var showingResetAlert: Bool = false
    @State private var showingExportSheet: Bool = false
    @State private var exportText: String = ""

    public init() {}

    public var body: some View {
        NavigationStack {
            Form {
                Section("Preferences") {
                    Picker("Units", selection: Binding(
                        get: { state.unitSystem },
                        set: { state.updateUnitSystem($0) }
                    )) {
                        ForEach(UnitSystem.allCases, id: \.self) { unit in
                            Text(unit.rawValue).tag(unit)
                        }
                    }

                    Picker("Default Sport", selection: Binding(
                        get: { state.defaultSport },
                        set: { state.updateDefaultSport($0) }
                    )) {
                        Text("Skiing").tag("Ski")
                        Text("Snowboarding").tag("Snowboard")
                        Text("Telemark").tag("Telemark")
                        Text("Ski Touring").tag("Touring")
                    }
                }

                Section("Data Management") {
                    Button(action: exportSessionsJSON) {
                        Label("Export Sessions (JSON)", systemImage: "square.and.arrow.up")
                    }

                    Button(role: .destructive, action: { showingResetAlert = true }) {
                        Label("Reset to Demo Ski Days", systemImage: "arrow.counterclockwise")
                    }
                }

                Section("About SkiLog") {
                    HStack {
                        Text("Version")
                        Spacer()
                        Text("1.0.0 (Native Swift)")
                            .foregroundColor(.secondary)
                    }

                    HStack {
                        Text("Platform")
                        Spacer()
                        Text("iOS 16+ / SwiftUI")
                            .foregroundColor(.secondary)
                    }

                    HStack {
                        Text("Architecture")
                        Spacer()
                        Text("SkiLogKit + App")
                            .foregroundColor(.secondary)
                    }
                }
            }
            .navigationTitle("Settings")
            .alert("Reset Ski Days?", isPresented: $showingResetAlert) {
                Button("Cancel", role: .cancel) {}
                Button("Reset", role: .destructive) {
                    state.resetToDefaults()
                }
            } message: {
                Text("This will replace all recorded sessions with the sample Whistler, Vail, and Palisades Tahoe ski days.")
            }
            .sheet(isPresented: $showingExportSheet) {
                NavigationStack {
                    TextEditor(text: .constant(exportText))
                        .font(.system(.body, design: .monospaced))
                        .padding()
                        .navigationTitle("Data Export")
                        #if os(iOS)
                        .navigationBarTitleDisplayMode(.inline)
                        #endif
                        .toolbar {
                            ToolbarItem(placement: .confirmationAction) {
                                Button("Done") { showingExportSheet = false }
                            }
                        }
                }
            }
        }
    }

    private func exportSessionsJSON() {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        encoder.dateEncodingStrategy = .iso8601
        if let data = try? encoder.encode(state.sessions), let str = String(data: data, encoding: .utf8) {
            exportText = str
            showingExportSheet = true
        }
    }
}
