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
    @State private var notice: (String, Bool)? = nil
    /// The certificate of a server that nobody vouches for, waiting for the user's decision.
    @State private var certificate: String? = nil
    @State private var found: [BackupFile]? = nil
    @State private var restoring: BackupFile? = nil

    public init() {}

    public var body: some View {
        let b = appState.backupSettings

        ScrollView {
            VStack(alignment: .leading, spacing: 12) {
                if let job = appState.job { JobRow(job) }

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
                                    return "\(b.lastBackupOk ? "Last backup" : "Failed on") \(Fmt.dateTime(b.lastBackupAt)). \(b.lastBackupMessage)"
                                }()
                                Text(statusLine)
                                    .font(.system(size: 12))
                                    .foregroundColor((b.isConfigured && b.lastBackupAt > 0 && !b.lastBackupOk) ? p.error : p.onSurfaceVariant)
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
                                    .background(b.isConfigured && appState.job == nil ? p.primary : p.outline)
                                    .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                            }
                            .buttonStyle(.plain)
                            .disabled(!b.isConfigured || appState.job != nil)

                            if b.isConfigured {
                                Button("Turn off") {
                                    appState.updateBackupSettings { $0.target = .none }
                                    found = nil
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
                        TextField(String("https://nas.example.com:8443"), text: $webDavUrl)
                            .accessibilityLabel("Server address")
                            .textFieldStyle(.roundedBorder)
                            .keyboardType(.URL)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        TextField("Username", text: $webDavUser)
                            .accessibilityLabel("Username")
                            .textContentType(.username)
                            .textFieldStyle(.roundedBorder)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()
                        SecureField("Password", text: $webDavPassword)
                            .accessibilityLabel("Password")
                            .textFieldStyle(.roundedBorder)
                        TextField("Folder on server", text: $webDavFolder)
                            .accessibilityLabel("Folder on server")
                            .textFieldStyle(.roundedBorder)
                            .textInputAutocapitalization(.never)
                            .autocorrectionDisabled()

                        if webDavUrl.lowercased().hasPrefix("http://") {
                            Text("This address isn't encrypted (http), so your password could be read on the way. Use https.")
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
                                .background(webDavUrl.isEmpty || appState.job != nil ? p.outline : p.primary)
                                .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .disabled(webDavUrl.isEmpty || appState.job != nil)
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
                if b.auto != .off {
                    Text("iOS doesn't let an app start by itself at a set time. SkiLog makes the backup when a day is saved or when you open it.")
                        .font(.system(size: 12))
                        .foregroundColor(p.onSurfaceVariant)
                }
                Text("A backup has every day with its GPS points, your laps, mountains and settings. Photos are not in it.")
                    .font(.system(size: 12))
                    .foregroundColor(p.onSurfaceVariant)

                if b.isConfigured {
                    SectionTitle("Restore")
                    restoreList
                }
            }
            .padding(16)
        }
        .scrollDismissesKeyboard(.interactively)
        .background(p.background.ignoresSafeArea())
        .alert("Trust this server?", isPresented: Binding(get: { certificate != nil }, set: { if !$0 { certificate = nil } }), presenting: certificate) { print in
            Button("Trust it") { testAndSaveWebDav(trusting: print) }
            Button("Cancel", role: .cancel) {}
        } message: { print in
            Text("Nobody vouches for its certificate, which is normal for a home server. Only go on if this is your server's fingerprint:\n\n\(print)")
        }
        .confirmationDialog(
            restoring.map { "Backup from \($0.label)" } ?? "",
            isPresented: Binding(get: { restoring != nil }, set: { if !$0 { restoring = nil } }),
            titleVisibility: .visible,
            presenting: restoring
        ) { file in
            Button("Add the days that are missing here") { restore(file, .merge) }
            Button("Replace everything", role: .destructive) { restore(file, .replace) }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("Replacing deletes all days on this phone first.")
        }
        .navigationTitle("Backup")
        .navigationBarTitleDisplayMode(.inline)
        .onAppear {
            editingTarget = b.target == .webdav ? .webdav : .folder
            webDavUrl = b.webDavUrl
            webDavUser = b.webDavUser
            webDavPassword = appState.backups.password
            webDavFolder = b.webDavFolder.isEmpty ? "SkiLog" : b.webDavFolder
        }
        .fileImporter(isPresented: $showingFolderPicker, allowedContentTypes: [.folder], allowsMultipleSelection: false) { res in
            do {
                guard let folder = try res.get().first else { return }
                let bookmark = try FolderDestination.bookmark(for: folder)
                appState.updateBackupSettings {
                    $0.target = .folder
                    $0.folderBookmark = bookmark
                    $0.folderPath = ""
                    $0.folderLabel = folder.lastPathComponent
                    $0.lastFingerprint = ""
                }
                found = nil
                notice = ("Backups go to \(folder.lastPathComponent) now.", false)
            } catch {
                notice = ("That folder can't be used. \(error.localizedDescription)", true)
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

    // MARK: - Restoring

    @ViewBuilder private var restoreList: some View {
        if let found {
            if found.isEmpty {
                Text("There are no backups yet.")
                    .font(.system(size: 13))
                    .foregroundColor(p.onSurfaceVariant)
            }
            ForEach(found) { file in
                Button { restoring = file } label: {
                    AppCard(radius: 14) {
                        HStack {
                            Text(file.label)
                                .font(.system(size: 14, weight: .semibold))
                                .foregroundColor(p.onSurface)
                            Spacer()
                            Text(ByteCountFormatter.string(fromByteCount: file.sizeBytes, countStyle: .file))
                                .font(.system(size: 12))
                                .foregroundColor(p.onSurfaceVariant)
                        }
                        .padding(14)
                    }
                }
                .buttonStyle(.plain)
                .disabled(appState.job != nil)
            }
        } else {
            Button {
                showBackups()
            } label: {
                Label("Show the backups", systemImage: "clock.arrow.circlepath")
            }
            .buttonStyle(.bordered)
            .disabled(appState.job != nil)
        }
    }

    private func showBackups() {
        Task {
            do {
                found = try await appState.run("Looking for backups…") { [backups = appState.backups] in try await backups.list() }
            } catch {
                notice = (BackupService.reason(error), true)
            }
        }
    }

    private func restore(_ file: BackupFile, _ mode: ImportMode) {
        if mode == .replace, appState.tracker.isActive || appState.tracker.status == .interrupted {
            notice = ("A day is being recorded. Finish it before you replace everything.", true)
            return
        }
        Task {
            do {
                let report = try await appState.run("Restoring…") { [backups = appState.backups] in
                    try await backups.restore(file, mode: mode)
                }
                notice = (report.text, false)
            } catch {
                notice = ("Nothing was restored. \(BackupService.reason(error))", true)
            }
        }
    }

    // MARK: - Setting up and backing up

    private func testAndSaveWebDav(trusting: String? = nil) {
        Keyboard.close()
        notice = nil
        var settings = appState.backupSettings
        let address = webDavUrl.trimmingCharacters(in: .whitespacesAndNewlines)
        // A certificate that was accepted for one server says nothing about another one.
        settings.trustedCertSha256 = trusting ?? (address == settings.webDavUrl ? settings.trustedCertSha256 : "")
        settings.target = .webdav
        settings.webDavUrl = address
        settings.webDavUser = webDavUser.trimmingCharacters(in: .whitespacesAndNewlines)
        settings.webDavFolder = webDavFolder.trimmingCharacters(in: .whitespacesAndNewlines)
        settings.lastFingerprint = ""
        let password = webDavPassword
        Task {
            do {
                let label = try await appState.run("Trying the server…") { [backups = appState.backups, settings] in
                    let place = try backups.destination(for: settings, password: password)
                    try await place.check()
                    return place.label
                }
                guard appState.backups.setPassword(password) else {
                    notice = ("The connection works, but the password could not be stored in the keychain.", true)
                    return
                }
                appState.updateBackupSettings { [settings] in $0 = settings }
                found = nil
                notice = ("Connected. Backups go to \(label).", false)
            } catch BackupError.certificate(let reason) {
                do {
                    let address = try WebDavDestination.parse(settings.webDavUrl)
                    certificate = try await PinnedTls.fetchFingerprint(of: address)
                } catch {
                    notice = (reason, true)
                }
            } catch {
                notice = (BackupService.reason(error), true)
            }
        }
    }

    private func runBackupNow() {
        notice = nil
        Task {
            do {
                _ = try await appState.run("Backing up…") { [backups = appState.backups] in try await backups.run() }
                found = nil
                notice = ("The backup is saved.", false)
            } catch {
                notice = (BackupService.reason(error), true)
            }
        }
    }
}
