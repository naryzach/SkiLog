import SwiftUI
import UniformTypeIdentifiers
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct DataView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    @State private var shareURL: URL? = nil
    @State private var showingImporter = false
    @State private var pendingImportURLs: [URL] = []
    @State private var importMode: ImportMode = .merge
    @State private var showingModeDialog = false
    @State private var alertTitle = ""
    @State private var alertBody = ""
    @State private var showingAlert = false
    @State private var confirmErase = false

    public init() {}

    private var todayStamp: String {
        let df = DateFormatter()
        df.locale = Locale(identifier: "en_US_POSIX")
        df.dateFormat = "yyyy-MM-dd"
        return df.string(from: Date())
    }

    public var body: some View {
        let u = appState.unitSystem
        let repository = appState.repository

        ScrollView {
            VStack(alignment: .leading, spacing: 10) {
                if let job = appState.job { JobRow(job) }
                SectionTitle("Export")
                exportCard("Full backup (.zip)", body: "Every ski day with its GPS track, your mountains and settings, for this app and the Android one. Photos are not in it.") {
                    exportFile(name: BackupNames.forDate()) {
                        try DataManager.makeBackupZip(repository: repository)
                    }
                }
                exportCard("All days as GPX files (.zip)", body: "One standard GPX track per day. Opens in Google Earth, Strava, Garmin Connect, Slopes and most other apps.") {
                    exportFile(name: "skilog-gpx-\(todayStamp).zip") {
                        try DataManager.makeAllGpxZip(repository: repository)
                    }
                }
                exportCard("Days as CSV", body: "One row per ski day, in \(u.label.lowercased()) units. Opens in Excel, Numbers, or Google Sheets.") {
                    exportFile(name: "skilog-days-\(todayStamp).csv") {
                        DataManager.daysCsv(repository: repository, units: u)
                    }
                }
                exportCard("Runs and lifts as CSV", body: "One row per run or lift: time, distance, vertical, speeds and slope.") {
                    exportFile(name: "skilog-runs-\(todayStamp).csv") {
                        DataManager.runsCsv(repository: repository, units: u)
                    }
                }
                exportCard("Fast laps as CSV", body: "One row per fast lap: time, splits, speeds, slope, peak G and GPS rate.") {
                    exportFile(name: "skilog-laps-\(todayStamp).csv") {
                        DataManager.lapsCsv(repository: repository, units: u)
                    }
                }
                Text("To export a single day as GPX, open it and use the ··· menu.")
                    .font(.system(size: 12))
                    .foregroundColor(p.onSurfaceVariant)

                SectionTitle("Import")
                Text("Bring in days from Ski Tracks (.skiz), GPX files from Strava, Garmin, Slopes, zips of those, or a SkiLog backup (.zip). Runs, lifts and mountains are analyzed automatically.")
                    .font(.system(size: 13))
                    .foregroundColor(p.onSurfaceVariant)

                Button {
                    showingImporter = true
                } label: {
                    Label("Choose files to import", systemImage: "square.and.arrow.down")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(p.onPrimary)
                        .frame(maxWidth: .infinity)
                        .frame(height: 48)
                        .background(p.primary)
                        .clipShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
                }
                .buttonStyle(.plain)
                .disabled(appState.job != nil)

                SectionTitle("Danger zone")
                Button {
                    if appState.tracker.isActive || appState.tracker.status == .interrupted {
                        showAlert(title: "A day is being recorded", body: "Finish it first.")
                    } else {
                        confirmErase = true
                    }
                } label: {
                    Label("Erase all data", systemImage: "trash")
                        .font(.system(size: 15, weight: .semibold))
                        .foregroundColor(p.error)
                        .frame(maxWidth: .infinity)
                        .frame(height: 48)
                        .overlay(RoundedRectangle(cornerRadius: 14, style: .continuous).stroke(p.error.opacity(0.6), lineWidth: 1.2))
                }
                .buttonStyle(.plain)
                .disabled(appState.job != nil)
                .padding(.bottom, 24)
            }
            .padding(.horizontal, 16)
        }
        .background(p.background.ignoresSafeArea())
        .navigationTitle("Import & export")
        .navigationBarTitleDisplayMode(.inline)
        .sheet(isPresented: Binding(get: { shareURL != nil }, set: { if !$0 { shareURL = nil } })) {
            if let url = shareURL { ShareFileSheet(url: url) }
        }
        .fileImporter(
            isPresented: $showingImporter,
            allowedContentTypes: [.data, .zip, .xml],
            allowsMultipleSelection: true
        ) { result in
            switch result {
            case .failure(let err):
                showAlert(title: "Import failed", body: err.localizedDescription)
            case .success(let urls):
                guard !urls.isEmpty else { return }
                pendingImportURLs = urls
                importMode = .merge
                showingModeDialog = true
            }
        }
        .confirmationDialog(pendingImportURLs.count == 1 ? "Import 1 file" : "Import \(pendingImportURLs.count) files", isPresented: $showingModeDialog, titleVisibility: .visible) {
            Button("Add to what's here (Merge — safe)") { runImport(mode: .merge) }
            // Only one backup can take the place of everything.
            if pendingImportURLs.count == 1, pendingImportURLs[0].pathExtension.lowercased() == "zip" {
                Button("Replace everything (Restore backup)", role: .destructive) { runImport(mode: .replace) }
            }
            Button("Cancel", role: .cancel) { pendingImportURLs = [] }
        } message: {
            Text("Days that are here already are left as they are. Replacing only works with a SkiLog backup.")
        }
        .alert(alertTitle, isPresented: $showingAlert) {
            Button("OK", role: .cancel) {}
        } message: {
            Text(alertBody)
        }
        .alert("Erase all data?", isPresented: $confirmErase) {
            Button("Erase everything", role: .destructive) {
                appState.eraseAll()
                showAlert(title: "Done", body: "All data was erased.")
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("This permanently deletes every ski day, track, fast lap, photo and custom mountain from this phone.")
        }
    }

    private func exportCard(_ title: String, body: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            AppCard {
                HStack(spacing: 12) {
                    Image(systemName: "arrow.down.doc.fill")
                        .font(.system(size: 20))
                        .foregroundColor(p.primary)
                    VStack(alignment: .leading, spacing: 2) {
                        Text(title)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(p.onSurface)
                        Text(body)
                            .font(.system(size: 12))
                            .foregroundColor(p.onSurfaceVariant)
                    }
                    Spacer()
                }
                .padding(14)
            }
        }
        .buttonStyle(.plain)
    }

    private func exportFile(name: String, build: @escaping () throws -> Data) {
        Task {
            do {
                shareURL = try await appState.run("Getting \(name) ready…") {
                    let url = FileManager.default.temporaryDirectory.appendingPathComponent(name)
                    try build().write(to: url, options: .atomic)
                    return url
                }
            } catch {
                showAlert(title: "Export failed", body: error.localizedDescription)
            }
        }
    }

    private func runImport(mode: ImportMode) {
        let urls = pendingImportURLs
        pendingImportURLs = []
        if mode == .replace, appState.tracker.isActive || appState.tracker.status == .interrupted {
            showAlert(title: "A day is being recorded", body: "Finish it before you replace everything.")
            return
        }
        Task {
            do {
                let report = try await appState.importFiles(urls, mode: mode)
                showAlert(title: report.added > 0 ? "Import complete" : "Nothing new", body: report.text)
            } catch {
                showAlert(title: "Import failed", body: error.localizedDescription)
            }
        }
    }

    private func showAlert(title: String, body: String) {
        alertTitle = title
        alertBody = body
        showingAlert = true
    }
}

extension ImportReport {
    /// The summary with the first few warnings.
    var text: String {
        let more = warnings.count - 3
        return ([summary] + warnings.prefix(3) + (more > 0 ? ["And \(more) more."] : [])).joined(separator: "\n\n")
    }
}

/// What is running right now.
struct JobRow: View {
    @Environment(\.skiPalette) private var p
    let title: String

    init(_ title: String) { self.title = title }

    var body: some View {
        HStack(spacing: 10) {
            ProgressView()
            Text(title)
                .font(.system(size: 13, weight: .semibold))
                .foregroundColor(p.onSurface)
        }
        .padding(.top, 8)
        .accessibilityElement(children: .combine)
    }
}
