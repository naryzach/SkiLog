import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct SettingsView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    @State private var editingVerticalGoal = false
    @State private var editingDaysGoal = false
    @State private var goalDraft = ""
    @State private var removing: Mountain? = nil

    public init() {}

    public var body: some View {
        let s = appState.settings
        let b = appState.backupSettings
        let u = s.units

        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                // 1. Tracking
                SectionTitle("Tracking")
                AppCard {
                    VStack(spacing: 0) {
                        pickerRow("Sport", value: s.sport.label) {
                            ForEach(Sport.allCases, id: \.self) { sp in
                                Button(sp.label) { appState.updateSettings { $0.sport = sp } }
                            }
                        }
                        Divider().padding(.horizontal, 16)
                        pickerRow("GPS updates", value: s.gpsIntervalSec == 1 ? "Every second (most accurate)" : "Every \(s.gpsIntervalSec) seconds (saves battery)") {
                            ForEach([1, 2, 3, 5], id: \.self) { sec in
                                Button(sec == 1 ? "Every second (most accurate)" : "Every \(sec) seconds (saves battery)") {
                                    appState.updateSettings { $0.gpsIntervalSec = sec }
                                }
                            }
                        }
                        Divider().padding(.horizontal, 16)
                        pickerRow("Run & lift detection", value: "\(s.sensitivity.label): \(s.sensitivity.blurb)") {
                            ForEach(Sensitivity.allCases, id: \.self) { sens in
                                Button("\(sens.label) — \(sens.blurb)") {
                                    appState.updateSettings { $0.sensitivity = sens }
                                }
                            }
                        }
                        Divider().padding(.horizontal, 16)
                        switchRow(
                            "Stop automatically",
                            summary: "Finishes and saves the day if you've been idle for a long while or are driving home",
                            isOn: Binding(get: { s.autoStop }, set: { v in appState.updateSettings { $0.autoStop = v } })
                        )
                        if s.autoStop {
                            Divider().padding(.horizontal, 16)
                            pickerRow("Idle for", value: "\(s.autoStopMinutes) minutes without a run or lift") {
                                ForEach([60, 120, 180, 240], id: \.self) { mins in
                                    Button("\(mins) minutes") { appState.updateSettings { $0.autoStopMinutes = mins } }
                                }
                            }
                        }
                        Divider().padding(.horizontal, 16)
                        switchRow(
                            "Keep screen on while tracking",
                            summary: "Only while SkiLog is open on the tracking screen. Uses battery.",
                            isOn: Binding(get: { s.keepScreenOn }, set: { v in appState.updateSettings { $0.keepScreenOn = v } })
                        )
                    }
                }

                // 2. Fast Laps
                SectionTitle("Fast laps")
                AppCard {
                    VStack(spacing: 0) {
                        switchRow(
                            "Start timing when I move",
                            summary: "Clock starts when you set off. After a lift ride it waits until you head downhill.",
                            isOn: Binding(get: { s.lapAutoStart }, set: { v in appState.updateSettings { $0.lapAutoStart = v } })
                        )
                        Divider().padding(.horizontal, 16)
                        switchRow(
                            "Stop timing when I stop",
                            summary: "Ends the lap when you come to a stop. Off: end it yourself.",
                            isOn: Binding(get: { s.lapAutoEnd }, set: { v in appState.updateSettings { $0.lapAutoEnd = v } })
                        )
                        Divider().padding(.horizontal, 16)
                        switchRow(
                            "Vibrate for start and finish",
                            summary: "Haptic feedback when armed, started, and finished.",
                            isOn: Binding(get: { s.lapVibrate }, set: { v in appState.updateSettings { $0.lapVibrate = v } })
                        )
                        Divider().padding(.horizontal, 16)
                        switchRow(
                            "Record G-force",
                            summary: "Uses the motion sensor during fast laps to record peak G-force.",
                            isOn: Binding(get: { s.lapSensors }, set: { v in appState.updateSettings { $0.lapSensors = v } })
                        )
                    }
                }

                // 3. Mountains
                SectionTitle("Mountains")
                AppCard {
                    VStack(alignment: .leading, spacing: 0) {
                        switchRow(
                            "Look up unknown mountains online",
                            summary: "SkiLog includes \(appState.repository.bundledMountains.count) ski areas. For unlisted areas it can ask OpenStreetMap using rounded coordinates.",
                            isOn: Binding(get: { s.onlineMountainLookup }, set: { v in appState.updateSettings { $0.onlineMountainLookup = v } })
                        )
                        if !appState.userMountains.isEmpty {
                            Divider().padding(.horizontal, 16)
                            Text("Added or found online")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(p.onSurfaceVariant)
                                .padding(.horizontal, 16)
                                .padding(.top, 10)
                            ForEach(appState.userMountains) { m in
                                HStack {
                                    VStack(alignment: .leading, spacing: 2) {
                                        Text(m.name).font(.system(size: 14)).foregroundColor(p.onSurface)
                                        Text(m.source == "OSM" ? "found on OpenStreetMap" : "added by you")
                                            .font(.system(size: 12))
                                            .foregroundColor(p.onSurfaceVariant)
                                    }
                                    Spacer()
                                    Button(role: .destructive) {
                                        removing = m
                                    } label: {
                                        Image(systemName: "trash")
                                            .foregroundColor(p.error)
                                            .frame(width: 44, height: 44)
                                    }
                                    .accessibilityLabel("Remove \(m.name)")
                                }
                                .padding(.horizontal, 16)
                                .padding(.vertical, 8)
                            }
                        }
                    }
                }

                // 4. Units & Seasons
                SectionTitle("Units & seasons")
                AppCard {
                    VStack(spacing: 0) {
                        pickerRow("Units", value: "\(u.label) (\(u.blurb))") {
                            ForEach(UnitSystem.allCases, id: \.self) { unit in
                                Button("\(unit.label) (\(unit.blurb))") { appState.updateSettings { $0.units = unit } }
                            }
                        }
                        Divider().padding(.horizontal, 16)
                        pickerRow("A season starts in", value: Season.monthName(s.seasonStartMonth)) {
                            ForEach(1...12, id: \.self) { m in
                                Button(Season.monthName(m)) { appState.updateSettings { $0.seasonStartMonth = m } }
                            }
                        }
                        Divider().padding(.horizontal, 16)
                        Button {
                            goalDraft = s.goalVerticalM > 0 ? "\(Int(Units.heightValue(m: s.goalVerticalM, system: u).rounded()))" : ""
                            editingVerticalGoal = true
                        } label: {
                            rowContent(title: "Vertical goal", summary: s.goalVerticalM > 0 ? "\(Units.height(m: s.goalVerticalM, system: u)) a season" : "None")
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.horizontal, 16)
                        Button {
                            goalDraft = s.goalDays > 0 ? "\(s.goalDays)" : ""
                            editingDaysGoal = true
                        } label: {
                            rowContent(title: "Days goal", summary: s.goalDays > 0 ? "\(s.goalDays) days a season" : "None")
                        }
                        .buttonStyle(.plain)
                    }
                }

                // 5. Appearance
                SectionTitle("Appearance")
                AppCard {
                    pickerRow("Theme", value: s.theme.label) {
                        ForEach(ThemeMode.allCases, id: \.self) { mode in
                            Button(mode.label) { appState.updateSettings { $0.theme = mode } }
                        }
                    }
                }

                // 6. Your data (Backup + Import & export)
                SectionTitle("Your data")
                AppCard {
                    VStack(spacing: 0) {
                        NavigationLink {
                            BackupView()
                        } label: {
                            let bSummary = b.isConfigured
                                ? "\(b.target.label)\(b.auto != .off ? ", \(b.auto.label.lowercased())" : "")"
                                : "Not set up. Back up to a folder or your NAS / WebDAV server."
                            rowContent(title: "Backup", summary: bSummary, chevron: true)
                        }
                        .buttonStyle(.plain)

                        Divider().padding(.horizontal, 16)

                        NavigationLink {
                            DataView()
                        } label: {
                            rowContent(title: "Import & export", summary: "GPX, Ski Tracks (.skiz), CSV and full backups", chevron: true)
                        }
                        .buttonStyle(.plain)
                    }
                }

                SectionTitle("About")
                Text("SkiLog keeps everything on your device. The built-in list of \(appState.repository.bundledMountains.count) ski areas comes from Wikidata (public domain). Mountains looked up online use OpenStreetMap data © OpenStreetMap contributors.")
                    .font(.system(size: 12))
                    .foregroundColor(p.onSurfaceVariant)
                    .padding(.bottom, 28)
            }
            .padding(.horizontal, 16)
        }
        .background(p.background.ignoresSafeArea())
        .navigationTitle("Settings")
        .navigationBarTitleDisplayMode(.inline)
        .alert(
            "Remove this mountain?",
            isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
            presenting: removing
        ) { m in
            Button("Remove", role: .destructive) { appState.removeUserMountain(key: m.key) }
            Button("Cancel", role: .cancel) {}
        } message: { m in
            Text("\(m.name) is no longer found by itself. Days you spent there keep it.")
        }
        .alert("Vertical goal (\(Units.heightLabel(system: u)) per season)", isPresented: $editingVerticalGoal) {
            TextField("No goal", text: $goalDraft)
                .keyboardType(.numberPad)
            Button("Save") {
                let raw = Double(goalDraft.filter(\.isNumber)) ?? 0
                let meters = u == .imperial ? raw * Units.metersPerFoot : raw
                appState.updateSettings { $0.goalVerticalM = meters }
            }
            Button("Cancel", role: .cancel) {}
        }
        .alert("Days goal (per season)", isPresented: $editingDaysGoal) {
            TextField("No goal", text: $goalDraft)
                .keyboardType(.numberPad)
            Button("Save") {
                // By way of Double, because a number that is too long for an Int would count as none.
                let val = Int(min(366, Double(goalDraft.filter(\.isNumber)) ?? 0))
                appState.updateSettings { $0.goalDays = val }
            }
            Button("Cancel", role: .cancel) {}
        }
    }

    private func rowContent(title: String, summary: String, chevron: Bool = false) -> some View {
        HStack {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 15))
                    .foregroundColor(p.onSurface)
                Text(summary)
                    .font(.system(size: 12))
                    .foregroundColor(p.onSurfaceVariant)
                    .multilineTextAlignment(.leading)
            }
            Spacer(minLength: 8)
            if chevron {
                Image(systemName: "chevron.right")
                    .font(.system(size: 13, weight: .semibold))
                    .foregroundColor(p.onSurfaceVariant)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .contentShape(Rectangle())
    }

    private func pickerRow<M: View>(_ title: String, value: String, @ViewBuilder menu: () -> M) -> some View {
        Menu {
            menu()
        } label: {
            rowContent(title: title, summary: value, chevron: true)
        }
        .buttonStyle(.plain)
    }

    private func switchRow(_ title: String, summary: String, isOn: Binding<Bool>) -> some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(title)
                    .font(.system(size: 15))
                    .foregroundColor(p.onSurface)
                Text(summary)
                    .font(.system(size: 12))
                    .foregroundColor(p.onSurfaceVariant)
            }
            Spacer(minLength: 4)
            Toggle(title, isOn: isOn)
                .labelsHidden()
                .tint(p.primary)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 10)
    }
}
