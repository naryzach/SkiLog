import SwiftUI
import UniformTypeIdentifiers
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct BackupView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    @State private var editingTarget: BackupTarget = .folder
    @State private var webDavUrl = ""
    @State private var webDavUser = ""
    @State private var webDavPassword = ""
    @State private var webDavFolder = "SkiLog"
    @State private var showingFolderPicker = false
    @State private var busyText: String? = nil
    @State private var notice: (String, Bool)? = nil

    public init() {}

    public var body: some View {
        let b = appState.backupSettings

        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if let busy = busyText {
                    HStack(spacing: 10) {
                        ProgressView()
                        Text(busy).font(.system(size: 13, weight: .semibold)).foregroundColor(p.onSurface)
                    }
                }

                if let (text, isErr) = notice {
                    AppCard(radius: 14, color: isErr ? p.errorContainer : p.secondaryContainer) {
                        Text(text)
                            .font(.system(size: 13))
                            .foregroundColor(isErr ? p.onErrorContainer : p.onSecondaryContainer)
                            .padding(14)
                    }
                    .onTapGesture { notice = nil }
                }

                // Status Card
                AppCard(radius: 20) {
                    VStack(alignment: .leading, spacing: 10) {
                        HStack(spacing: 12) {
                            Image(systemName: b.isConfigured ? "checkmark.icloud.fill" : "icloud.slash")
                                .font(.system(size: 22))
                                .foregroundColor(b.isConfigured ? p.primary : p.outline)
                            VStack(alignment: .leading, spacing: 2) {
                                Text(b.isConfigured ? "Backing up to: \(b.target.label)" : "Backups are off")
                                    .font(.system(size: 15, weight: .semibold))
                                    .foregroundColor(p.onSurface)
                                let statusLine: String = {
                                    if !b.isConfigured { return "Choose a destination below." }
                                    if b.lastBackupAt == 0 { return "No backup has run yet." }
                                    return "Last: \(Fmt.dateTime(b.lastBackupAt)) — \(b.lastBackupMessage)"
                                }()
                                Text(statusLine)
                                    .font(.system(size: 12))
                                    .foregroundColor((b.isConfigured && !b.lastBackupOk) ? p.error : p.onSurfaceVariant)
                            }
                        }

                        HStack(spacing: 10) {
                            Button {
                                runBackupNow()
                            } label: {
                                Text("Back up now")
                                    .font(.system(size: 14, weight: .semibold))
                                    .foregroundColor(p.onPrimary)
                                    .padding(.horizontal, 16)
                                    .padding(.vertical, 9)
                                    .background(b.isConfigured && busyText == nil ? p.primary : p.outline)
                                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            }
                            .buttonStyle(.plain)
                            .disabled(!b.isConfigured || busyText != nil)

                            if b.isConfigured {
                                Button("Turn off") {
                                    appState.updateBackupSettings { $0.target = .none }
                                }
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(p.error)
                            }
                        }
                    }
                    .padding(16)
                }

                SectionTitle("Where to back up")

                destinationCard(
                    selected: editingTarget == .folder,
                    active: b.target == .folder,
                    icon: "folder.fill",
                    title: "iCloud Drive / device folder",
                    body: "Back up full SkiLog .zip archives to iCloud Drive, Files, or any mounted folder."
                ) { editingTarget = .folder }

                if editingTarget == .folder {
                    VStack(alignment: .leading, spacing: 8) {
                        if b.target == .folder && !b.folderLabel.isEmpty {
                            Text("Current folder: \(b.folderLabel)")
                                .font(.system(size: 13, weight: .medium))
                                .foregroundColor(p.onSurface)
                        }
                        Button {
                            showingFolderPicker = true
                        } label: {
                            Label(b.target == .folder ? "Choose a different folder" : "Choose folder", systemImage: "folder")
                        }
                        .buttonStyle(.bordered)
                    }
                    .padding(.leading, 8)
                }

                destinationCard(
                    selected: editingTarget == .webdav,
                    active: b.target == .webdav,
                    icon: "server.rack",
                    title: "NAS / WebDAV server",
                    body: "Synology, QNAP, TrueNAS, Nextcloud, ownCloud — anything that speaks WebDAV."
                ) { editingTarget = .webdav }

                if editingTarget == .webdav {
                    VStack(alignment: .leading, spacing: 8) {
                        TextField("Server address (https://nas.local:5006/backups)", text: $webDavUrl)
                            .textFieldStyle(.roundedBorder)
                            .keyboardType(.URL)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        TextField("Username", text: $webDavUser)
                            .textFieldStyle(.roundedBorder)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        SecureField("Password", text: $webDavPassword)
                            .textFieldStyle(.roundedBorder)
                        TextField("Folder on server", text: $webDavFolder)
                            .textFieldStyle(.roundedBorder)
                            .textInputAutocapitalization(.never)

                        if webDavUrl.lowercased().hasPrefix("http://") {
                            Text("This address isn't encrypted (http). Prefer https if your NAS supports it.")
                                .font(.system(size: 12))
                                .foregroundColor(p.error)
                        }

                        Button {
                            testAndSaveWebDav()
                        } label: {
                            Text("Test connection & save")
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(p.onPrimary)
                                .frame(maxWidth: .infinity)
                                .frame(height: 44)
                                .background(webDavUrl.isEmpty || busyText != nil ? p.outline : p.primary)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .disabled(webDavUrl.isEmpty || busyText != nil)
                    }
                    .padding(.leading, 8)
                }

                SectionTitle("Automatic backups")
                AppCard {
                    VStack(spacing: 0) {
                        Menu {
                            ForEach(AutoBackup.allCases, id: \.self) { a in
                                Button(a.label) { appState.updateBackupSettings { $0.auto = a } }
                            }
                        } label: {
                            HStack {
                                Text("When").foregroundColor(p.onSurface)
                                Spacer()
                                Text(b.auto.label).fontWeight(.semibold).foregroundColor(p.primary)
                            }
                            .padding(14)
                        }
                        Divider().padding(.horizontal, 14)
                        Toggle("Only on Wi-Fi", isOn: Binding(
                            get: { b.wifiOnly },
                            set: { v in appState.updateBackupSettings { $0.wifiOnly = v } }
                        ))
                        .tint(p.primary)
                        .padding(14)
                        Divider().padding(.horizontal, 14)
                        Stepper("Keep the latest \(b.keepLast)", value: Binding(
                            get: { b.keepLast },
                            set: { v in appState.updateBackupSettings { $0.keepLast = max(1, min(50, v)) } }
                        ))
                        .padding(14)
                    }
                }
            }
            .padding(16)
        }
        .background(p.background.ignoresSafeArea())
        .navigationTitle("Backup")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            editingTarget = b.target == .webdav ? .webdav : .folder
            webDavUrl = b.webDavUrl
            webDavUser = b.webDavUser
            webDavPassword = b.webDavPassword
            webDavFolder = b.webDavFolder.isEmpty ? "SkiLog" : b.webDavFolder
        }
        .fileImporter(isPresented: $showingFolderPicker, allowedContentTypes: [.folder], allowsMultipleSelection: false) { res in
            if case .success(let urls) = res, let folder = urls.first {
                appState.updateBackupSettings {
                    $0.target = .folder
                    $0.folderPath = folder.path
                    $0.folderLabel = folder.lastPathComponent
                }
                notice = ("Backup folder set to \(folder.lastPathComponent).", false)
            }
        }
    }

    private func destinationCard(selected: Bool, active: Bool, icon: String, title: String, body: String, onTap: @escaping () -> Void) -> some View {
        Button(action: onTap) {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: icon)
                    .font(.system(size: 18))
                    .foregroundColor(p.primary)
                VStack(alignment: .leading, spacing: 3) {
                    HStack {
                        Text(title)
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(p.onSurface)
                        if active {
                            Text("· in use")
                                .font(.system(size: 12, weight: .semibold))
                                .foregroundColor(p.primary)
                        }
                    }
                    Text(body)
                        .font(.system(size: 12))
                        .foregroundColor(p.onSurfaceVariant)
                        .multilineTextAlignment(.leading)
                }
                Spacer()
            }
            .padding(14)
            .background(p.surfaceContainer)
            .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
            .overlay(
                RoundedRectangle(cornerRadius: 16, style: .continuous)
                    .stroke(selected ? p.primary : p.outlineVariant, lineWidth: selected ? 2 : 1)
            )
        }
        .buttonStyle(.plain)
    }

    private func testAndSaveWebDav() {
        let trimmed = webDavUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let url = URL(string: trimmed) else {
            notice = ("Enter a valid WebDAV server URL.", true)
            return
        }
        busyText = "Testing WebDAV connection…"
        Task {
            var req = URLRequest(url: url, timeoutInterval: 15)
            req.httpMethod = "OPTIONS"
            if !webDavUser.isEmpty {
                let cred = Data("\(webDavUser):\(webDavPassword)".utf8).base64EncodedString()
                req.setValue("Basic \(cred)", forHTTPHeaderField: "Authorization")
            }
            do {
                let (_, resp) = try await URLSession.shared.data(for: req)
                let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                await MainActor.run {
                    busyText = nil
                    if (200...399).contains(code) || code == 405 {
                        appState.updateBackupSettings {
                            $0.target = .webdav
                            $0.webDavUrl = trimmed
                            $0.webDavUser = webDavUser
                            $0.webDavPassword = webDavPassword
                            $0.webDavFolder = webDavFolder.isEmpty ? "SkiLog" : webDavFolder
                        }
                        notice = ("Connected and saved WebDAV backup target.", false)
                    } else {
                        notice = ("Server responded with HTTP \(code).", true)
                    }
                }
            } catch {
                await MainActor.run {
                    busyText = nil
                    notice = ("Connection failed: \(error.localizedDescription)", true)
                }
            }
        }
    }

    private func runBackupNow() {
        let b = appState.backupSettings
        busyText = "Creating backup…"
        let df = DateFormatter()
        df.dateFormat = "yyyy-MM-dd-HHmm"
        let fname = "skilog-backup-\(df.string(from: Date())).zip"

        Task {
            do {
                let zipData = try DataManager.makeBackupZip(repository: appState.repository)
                if b.target == .folder {
                    let dir = URL(fileURLWithPath: b.folderPath)
                    let dest = dir.appendingPathComponent(fname)
                    try zipData.write(to: dest, options: .atomic)
                } else if b.target == .webdav {
                    let base = b.webDavUrl.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                    let folder = b.webDavFolder.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
                    let targetStr = folder.isEmpty ? "\(base)/\(fname)" : "\(base)/\(folder)/\(fname)"
                    guard let url = URL(string: targetStr) else { throw URLError(.badURL) }
                    var req = URLRequest(url: url, timeoutInterval: 30)
                    req.httpMethod = "PUT"
                    req.httpBody = zipData
                    if !b.webDavUser.isEmpty {
                        let cred = Data("\(b.webDavUser):\(b.webDavPassword)".utf8).base64EncodedString()
                        req.setValue("Basic \(cred)", forHTTPHeaderField: "Authorization")
                    }
                    let (_, resp) = try await URLSession.shared.data(for: req)
                    let code = (resp as? HTTPURLResponse)?.statusCode ?? 0
                    guard (200...299).contains(code) else {
                        throw NSError(domain: "WebDAV", code: code, userInfo: [NSLocalizedDescriptionKey: "HTTP \(code)"])
                    }
                }
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                await MainActor.run {
                    busyText = nil
                    appState.updateBackupSettings {
                        $0.lastBackupAt = nowMs
                        $0.lastBackupOk = true
                        $0.lastBackupMessage = "Saved \(fname)"
                    }
                    notice = ("Backup saved: \(fname)", false)
                }
            } catch {
                let nowMs = Int64(Date().timeIntervalSince1970 * 1000)
                await MainActor.run {
                    busyText = nil
                    appState.updateBackupSettings {
                        $0.lastBackupAt = nowMs
                        $0.lastBackupOk = false
                        $0.lastBackupMessage = error.localizedDescription
                    }
                    notice = ("Backup failed: \(error.localizedDescription)", true)
                }
            }
        }
    }
}
