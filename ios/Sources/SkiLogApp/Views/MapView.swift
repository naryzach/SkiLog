import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

/// Full-screen interactive trail & terrain map with resort picker, offline caching, recenter & camera FABs, and live HUD bar.
public struct MapView: View {
    @EnvironmentObject var appState: AppState
    @Environment(\.skiPalette) private var p

    let initialMountainKey: String?

    @State private var mountain: Mountain? = nil
    @State private var bounds: TerrainBounds? = nil
    @State private var terrainStyle: TerrainStyle = .trails
    @State private var isCached = false
    @State private var caching = false
    /// One sheet at a time.
    private enum MapSheet: Identifiable {
        case picker
        case photo(SkiPhoto)

        var id: String {
            switch self {
            case .picker: return "picker"
            case .photo(let photo): return "photo \(photo.id)"
            }
        }
    }

    @State private var sheet: MapSheet? = nil
    @State private var recenterTrigger = 0
    @State private var showingCamera = false
    @State private var cameraLaunchedAtMs: Int64 = 0
    @State private var toastMessage: String? = nil

    public init(initialMountainKey: String? = nil) {
        self.initialMountainKey = initialMountainKey
    }

    private var livePhotos: [SkiPhoto] {
        guard let sid = appState.tracker.sessionId else { return [] }
        return appState.repository.photos(for: sid)
    }

    private var photoPins: [MapPhotoPin] {
        livePhotos.map { ph in
            #if canImport(UIKit)
            MapPhotoPin(id: ph.id, lat: ph.lat, lon: ph.lon, thumbnail: appState.photoStore.thumbnail(for: ph, maxPixel: 128))
            #else
            MapPhotoPin(id: ph.id, lat: ph.lat, lon: ph.lon)
            #endif
        }
    }

    private var liveLines: [MapLine] {
        guard appState.tracker.isActive || appState.tracker.status == .interrupted else { return [] }
        let track = appState.tracker.snapshotTrack()
        guard track.count >= 2 else { return [] }
        let strideVal = max(1, track.count / 600)
        var idx = Array(Swift.stride(from: 0, to: track.count, by: strideVal))
        if idx.last != track.count - 1 { idx.append(track.count - 1) }
        return [
            MapLine(
                lat: idx.map { track.lat[$0] },
                lon: idx.map { track.lon[$0] },
                color: p.run,
                widthPt: 3.5
            )
        ]
    }

    private var currentLoc: (Double, Double)? {
        let tr: TrackingManager = appState.tracker
        guard !tr.latitude.isNaN && !tr.longitude.isNaN else { return nil }
        return (tr.latitude, tr.longitude)
    }

    public var body: some View {
        let tr: TrackingManager = appState.tracker
        let u = appState.unitSystem

        ZStack(alignment: .bottom) {
            TrackMapView(
                lines: liveLines,
                tileStore: appState.tileStore,
                height: nil,
                photoPins: photoPins,
                onPhotoClick: { pid in sheet = livePhotos.first { $0.id == pid }.map { .photo($0) } },
                currentLocation: currentLoc,
                currentBearing: tr.bearing.isNaN ? nil : tr.bearing,
                terrainBounds: bounds,
                terrainStyle: terrainStyle,
                onStyleChange: { terrainStyle = $0 },
                recenterTrigger: recenterTrigger,
                units: u
            )
            .ignoresSafeArea(edges: .bottom)

            // Floating Action Buttons (bottom-right)
            VStack(spacing: 12) {
                if tr.isActive && tr.sessionId != nil && tr.status != .waitingForGps {
                    Button {
                        cameraLaunchedAtMs = Int64(Date().timeIntervalSince1970 * 1000)
                        showingCamera = true
                    } label: {
                        Image(systemName: "camera.fill")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(p.onPrimaryContainer)
                            .frame(width: 52, height: 52)
                            .background(p.primaryContainer)
                            .clipShape(Circle())
                            .shadow(radius: 4, y: 2)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Take a photo")
                }

                if currentLoc != nil {
                    Button {
                        recenterTrigger += 1
                    } label: {
                        Image(systemName: "location.fill")
                            .font(.system(size: 18, weight: .semibold))
                            .foregroundColor(p.primary)
                            .frame(width: 52, height: 52)
                            .background(p.surfaceContainerHigh)
                            .clipShape(Circle())
                            .shadow(radius: 4, y: 2)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel("Show where I am")
                }
            }
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .bottomTrailing)
            .padding(.trailing, 16)
            .padding(.bottom, tr.isActive ? 98 : 28)

            // Live HUD bar at bottom when recording
            if tr.isActive {
                HStack {
                    let actColor: Color = {
                        switch tr.activity {
                        case .skiing: return p.run
                        case .onLift: return p.lift
                        case .climbing: return p.climb
                        default: return p.onSurfaceVariant
                        }
                    }()
                    Pill(tr.activity.label(for: tr.sport), color: actColor)
                    Spacer()
                    VStack(spacing: 0) {
                        Text(Units.num(Units.speedValue(mps: tr.status == .paused ? 0 : tr.speedMps, system: u), decimals: 0))
                            .font(.system(size: 20, weight: .bold).monospacedDigit())
                            .foregroundColor(p.onSurface)
                        Text(Units.speedLabel(system: u))
                            .font(.system(size: 10))
                            .foregroundColor(p.onSurfaceVariant)
                    }
                    Spacer()
                    VStack(spacing: 0) {
                        Text(Units.height(m: tr.stats.verticalM, system: u))
                            .font(.system(size: 16, weight: .semibold).monospacedDigit())
                            .foregroundColor(p.onSurface)
                        Text("Vertical")
                            .font(.system(size: 10))
                            .foregroundColor(p.onSurfaceVariant)
                    }
                    Spacer()
                    VStack(spacing: 0) {
                        Text("\(tr.stats.runCount)")
                            .font(.system(size: 16, weight: .semibold).monospacedDigit())
                            .foregroundColor(p.run)
                        Text("Runs")
                            .font(.system(size: 10))
                            .foregroundColor(p.onSurfaceVariant)
                    }
                }
                .padding(.horizontal, 16)
                .padding(.vertical, 12)
                .background(p.surface.opacity(0.94))
                .clipShape(RoundedRectangle(cornerRadius: 20, style: .continuous))
                .shadow(radius: 6, y: 3)
                .padding(.horizontal, 16)
                .padding(.bottom, 12)
            }

            if let msg = toastMessage {
                Text(msg)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(p.inverseOnSurface)
                    .padding(.horizontal, 14)
                    .padding(.vertical, 9)
                    .background(p.inverseSurface)
                    .clipShape(Capsule())
                    .padding(.bottom, tr.isActive ? 90 : 24)
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            ToolbarItem(placement: .principal) {
                Button { sheet = .picker } label: {
                    HStack(spacing: 4) {
                        Text(mountain?.name ?? "Resort Map")
                            .font(.system(size: 16, weight: .bold))
                            .foregroundColor(p.onSurface)
                            .lineLimit(1)
                        Image(systemName: "chevron.down")
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundColor(p.onSurfaceVariant)
                    }
                }
            }
            ToolbarItem(placement: .topBarTrailing) {
                if let m = mountain {
                    if isCached {
                        Image(systemName: "checkmark.circle.fill")
                            .foregroundColor(p.good)
                            .accessibilityLabel("Saved for offline use")
                    } else if caching {
                        ProgressView()
                    } else {
                        Button {
                            prefetch(m)
                        } label: {
                            Image(systemName: "arrow.down.circle")
                                .foregroundColor(p.primary)
                        }
                        .accessibilityLabel("Save offline")
                    }
                }
            }
        }
        .onAppear { resolveInitialMountain() }
        .sheet(item: $sheet) { open in
            switch open {
            case .picker:
                MountainPickerSheet(
                    catalog: appState.catalog,
                    nearLat: currentLoc?.0,
                    nearLon: currentLoc?.1,
                    allowNone: false,
                    onAddCustom: { name, lat, lon in appState.addCustomMountain(name: name, lat: lat, lon: lon) },
                    onPick: { picked in
                        if let m = picked { selectMountain(m) }
                    }
                )
            case .photo(let photo):
                PhotoViewerSheet(
                    photo: photo,
                    photoStore: appState.photoStore,
                    units: u,
                    onUpdateCaption: { appState.updatePhotoCaption(id: photo.id, caption: $0) },
                    onRemove: { appState.deletePhoto(id: photo.id) }
                )
            }
        }
        #if canImport(UIKit)
        .fullScreenCover(isPresented: $showingCamera) {
            CameraCaptureSheet(
                onImage: { img in
                    showingCamera = false
                    if let sid = tr.sessionId,
                       let pinned = appState.photoStore.pinImage(img, sessionId: sid, launchedAtMs: cameraLaunchedAtMs, track: tr.snapshotTrack(), lastFix: tr.lastFixLocation) {
                        appState.addPhoto(pinned)
                        showToast("Photo added to the map")
                    } else {
                        showToast("The photo could not be added.")
                    }
                },
                onCancel: { showingCamera = false }
            )
            .ignoresSafeArea()
        }
        #endif
    }

    private func resolveInitialMountain() {
        guard mountain == nil else { return }
        let cat = appState.catalog
        let targetKey = initialMountainKey ?? appState.tracker.mountain?.key
        let found: Mountain? = {
            if let key = targetKey, !key.isEmpty, let m = cat.byKey(key) { return m }
            if let loc = currentLoc {
                return cat.nearest(lat: loc.0, lon: loc.1) ?? cat.closest(lat: loc.0, lon: loc.1, count: 1, maxM: 35_000).first?.0
            }
            if let recent = appState.sessions.first(where: { $0.mountain != nil })?.mountain { return recent }
            return cat.search(query: "Whistler", limit: 1).first ?? cat.all.first
        }()
        if let m = found { selectMountain(m) }
    }

    private func selectMountain(_ m: Mountain) {
        mountain = m
        bounds = TerrainBounds.around(mountain: m)
        isCached = appState.tileStore.isMountainCached(m.key)
    }

    private func prefetch(_ m: Mountain) {
        #if canImport(UIKit)
        caching = true
        Task {
            let ok = await appState.tileStore.prefetchMountain(m)
            await MainActor.run {
                caching = false
                isCached = appState.tileStore.isMountainCached(m.key)
                showToast(ok ? "Saved \(m.name) for offline use" : "Some tiles couldn't download; try again on Wi-Fi")
            }
        }
        #endif
    }

    private func showToast(_ msg: String) {
        withAnimation { toastMessage = msg }
        DispatchQueue.main.asyncAfter(deadline: .now() + 2.8) {
            withAnimation { if toastMessage == msg { toastMessage = nil } }
        }
    }
}
