import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

/// v1.1.5 Interactive map, speed/altitude profile with synced scrub dot, detailed equal-height stats, and geotagged photos for a single run, lift, or climb.
public struct SegmentDetailSheet: View {
    @Environment(\.skiPalette) private var p
    @Environment(\.dismiss) private var dismiss

    let segment: SkiSegment
    let number: Int
    let track: Track?
    let photos: [SkiPhoto]
    let units: UnitSystem
    let timeZone: TimeZone
    let tileStore: TerrainTileStore
    let photoStore: PhotoStore
    let onPhotoClick: ((SkiPhoto) -> Void)?

    @State private var terrainStyle: TerrainStyle = .trails
    @State private var showSpeedProfile: Bool
    @State private var scrubTimeMs: Int64? = nil

    public init(
        segment: SkiSegment,
        number: Int,
        track: Track?,
        photos: [SkiPhoto] = [],
        units: UnitSystem,
        timeZone: TimeZone = .current,
        tileStore: TerrainTileStore,
        photoStore: PhotoStore,
        onPhotoClick: ((SkiPhoto) -> Void)? = nil
    ) {
        self.segment = segment
        self.number = number
        self.track = track
        self.photos = photos
        self.units = units
        self.timeZone = timeZone
        self.tileStore = tileStore
        self.photoStore = photoStore
        self.onPhotoClick = onPhotoClick
        self._showSpeedProfile = State(initialValue: segment.type == .run)
    }

    /// The points of this stretch, ready to draw. Working them out takes too long to do for each redraw.
    private struct Drawing {
        let track: Track
        let line: MapLine
        let bounds: TerrainBounds
    }

    private struct DrawingKey: Equatable {
        let segment: SkiSegment
        let hasTrack: Bool
        let palette: SkiLogPalette
    }

    private struct SeriesKey: Equatable {
        let segment: SkiSegment
        let hasTrack: Bool
        let speed: Bool
        let units: UnitSystem
    }

    @State private var drawing = Memo<DrawingKey, Drawing?>()
    @State private var series = Memo<SeriesKey, ProfileSeries>()

    private func draw(_ color: Color) -> Drawing? {
        drawing(DrawingKey(segment: segment, hasTrack: track != nil, palette: p)) {
            guard let t = track?.trimmedTo(fromMs: segment.startTimeMs, toMs: segment.endTimeMs), t.count >= 2 else { return nil }
            let speeds = segment.type == .run ? Profiles.rawSpeeds(track: t) : nil
            var idx = Array(Swift.stride(from: 0, to: t.count, by: max(1, t.count / 300)))
            if idx.last != t.count - 1 { idx.append(t.count - 1) }
            let line = MapLine(
                lat: idx.map { t.lat[$0] },
                lon: idx.map { t.lon[$0] },
                color: color,
                id: 0,
                dashed: segment.type == .lift || segment.type == .climb,
                widthPt: 4.0,
                speeds: speeds.map { sp in idx.map { sp[$0].isNaN ? 0.0 : sp[$0] } }
            )
            let bounds = TerrainBounds.overview(
                minLat: t.lat.min() ?? 0, maxLat: t.lat.max() ?? 0,
                minLon: t.lon.min() ?? 0, maxLon: t.lon.max() ?? 0
            )
            return Drawing(track: t, line: line, bounds: bounds)
        }
    }

    private var segPhotos: [SkiPhoto] {
        PhotoGeo.forSegment(photos, segment: segment)
    }

    private var photoPins: [MapPhotoPin] {
        segPhotos.map { ph in
            #if canImport(UIKit)
            MapPhotoPin(id: ph.id, lat: ph.lat, lon: ph.lon, thumbnail: photoStore.thumbnail(for: ph, maxPixel: 128))
            #else
            MapPhotoPin(id: ph.id, lat: ph.lat, lon: ph.lon)
            #endif
        }
    }

    public var body: some View {
        let segColor = p.color(for: segment.type)
        let rideDown = segment.isRideDown
        let isRun = segment.type == .run
        let drawn = draw(segColor)

        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 12) {
                    // Header
                    VStack(alignment: .leading, spacing: 4) {
                        HStack(spacing: 8) {
                            Pill(segment.type.label, color: segColor)
                            Text("\(segment.type.label) \(number)\(rideDown ? " (ride down)" : "")")
                                .font(.system(size: 20, weight: .bold))
                                .foregroundColor(p.onSurface)
                        }
                        Text("\(Fmt.time(segment.startTimeMs, timeZone: timeZone)) – \(Fmt.time(segment.endTimeMs, timeZone: timeZone)) · \(Units.duration(ms: segment.durationMs))")
                            .font(.system(size: 13))
                            .foregroundColor(p.onSurfaceVariant)
                    }

                    // Map
                    if let drawn {
                        let t = drawn.track
                        let markers = [
                            MapMarker(lat: t.lat.first!, lon: t.lon.first!, color: p.mapStart),
                            MapMarker(lat: t.lat.last!, lon: t.lon.last!, color: p.mapEnd)
                        ]
                        let cursorLoc: (Double, Double)? = scrubTimeMs.flatMap { at in
                            PhotoGeo.interpolateAt(track: t, timeMs: at).map { ($0.lat, $0.lon) }
                        }

                        TrackMapView(
                            lines: [drawn.line],
                            tileStore: tileStore,
                            height: 240,
                            markers: markers,
                            photoPins: photoPins,
                            onPhotoClick: { pid in
                                if let ph = segPhotos.first(where: { $0.id == pid }) {
                                    onPhotoClick?(ph)
                                }
                            },
                            cursorLocation: cursorLoc,
                            colorBySpeed: isRun,
                            topSpeed: max(segment.maxSpeed, 8.0),
                            terrainBounds: drawn.bounds,
                            terrainStyle: terrainStyle,
                            onStyleChange: { terrainStyle = $0 },
                            units: units
                        )
                    } else {
                        Text("The GPS points for this stretch aren't available, so there is no map or chart.")
                            .font(.system(size: 13))
                            .foregroundColor(p.onSurfaceVariant)
                    }

                    // Equal-Height Stats Grid
                    let vertValue = Units.height(m: rideDown ? (segment.startAlt - segment.endAlt) : segment.verticalM, system: units)
                    let vertLabel = (isRun || rideDown) ? "Vertical drop" : "Vertical climb"
                    if isRun {
                        StatGrid(columns: 3, spacing: 8) {
                            StatTile(vertLabel, value: vertValue, accent: segColor, compact: true)
                            StatTile("Distance", value: Units.distanceShort(m: segment.distanceM, system: units), compact: true)
                            StatTile("Duration", value: Units.duration(ms: segment.durationMs), compact: true)
                            StatTile("Top speed", value: Units.speed(mps: segment.maxSpeed, system: units), compact: true)
                            StatTile("Avg speed", value: Units.speed(mps: segment.avgSpeed, system: units), compact: true)
                            StatTile("Pitch", value: Units.slope(degrees: segment.avgSlopeDeg), sub: "max \(Units.slope(degrees: segment.maxSlopeDeg))", compact: true)
                        }
                    } else {
                        StatGrid(columns: 2, spacing: 8) {
                            StatTile(vertLabel, value: vertValue, accent: segColor, compact: true)
                            StatTile("Distance", value: Units.distanceShort(m: segment.distanceM, system: units), compact: true)
                            StatTile("Duration", value: Units.duration(ms: segment.durationMs), compact: true)
                            StatTile("Avg speed", value: Units.speed(mps: segment.avgSpeed, system: units), compact: true)
                        }
                    }

                    Text("Elevation \(Units.height(m: segment.startAlt, system: units)) → \(Units.height(m: segment.endAlt, system: units))")
                        .font(.system(size: 12))
                        .foregroundColor(p.onSurfaceVariant)

                    // Interactive Speed / Altitude Profile synced to map scrub dot
                    if let t = drawn?.track, t.count >= 3 {
                        let series = series(SeriesKey(segment: segment, hasTrack: true, speed: showSpeedProfile, units: units)) {
                            showSpeedProfile
                                ? Profiles.speed(track: t) { Units.speedValue(mps: $0, system: units) }
                                : Profiles.altitude(track: t) { Units.heightValue(m: $0, system: units) }
                        }

                        HStack {
                            Text("Profile")
                                .font(.system(size: 15, weight: .semibold))
                                .foregroundColor(p.onSurface)
                            Spacer()
                            FilterChipButton("Speed", selected: showSpeedProfile) { showSpeedProfile = true }
                            FilterChipButton("Altitude", selected: !showSpeedProfile) { showSpeedProfile = false }
                        }

                        ProfileChartView(
                            series: series,
                            unit: showSpeedProfile ? Units.speedLabel(system: units) : Units.heightLabel(system: units),
                            lineColor: showSpeedProfile ? p.tertiary : segColor,
                            timeLabel: { Fmt.time($0, timeZone: timeZone) },
                            onCursor: { scrubTimeMs = $0 }
                        )

                        Text("Drag along the chart to move the dot on the map.")
                            .font(.system(size: 11))
                            .foregroundColor(p.onSurfaceVariant)
                    }

                    if !segPhotos.isEmpty {
                        Text("Photos")
                            .font(.system(size: 15, weight: .semibold))
                            .foregroundColor(p.onSurface)
                        PhotoStripView(photos: segPhotos, photoStore: photoStore, timeZone: timeZone) { ph in
                            onPhotoClick?(ph)
                        }
                    }
                }
                .padding(16)
            }
            .background(p.background.ignoresSafeArea())
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }
}
