import SwiftUI
#if canImport(UIKit)
import UIKit
#endif
#if canImport(SkiLogKit)
import SkiLogKit
#endif

// MARK: - Map Data Types

public struct MapLine: Identifiable {
    public let id: Int
    public let lat: [Double]
    public let lon: [Double]
    public let color: Color
    public let dashed: Bool
    public let widthPt: CGFloat
    public let speeds: [Double]?
    public let tappable: Bool

    public init(
        lat: [Double],
        lon: [Double],
        color: Color,
        id: Int = -1,
        dashed: Bool = false,
        widthPt: CGFloat = 3.0,
        speeds: [Double]? = nil,
        tappable: Bool = true
    ) {
        self.id = id
        self.lat = lat
        self.lon = lon
        self.color = color
        self.dashed = dashed
        self.widthPt = widthPt
        self.speeds = speeds
        self.tappable = tappable
    }
}

public struct MapMarker: Identifiable {
    public let id = UUID()
    public let lat: Double
    public let lon: Double
    public let color: Color

    public init(lat: Double, lon: Double, color: Color) {
        self.lat = lat
        self.lon = lon
        self.color = color
    }
}

public struct MapPhotoPin: Identifiable {
    public let id: Int64
    public let lat: Double
    public let lon: Double
    #if canImport(UIKit)
    public let thumbnail: UIImage?
    #endif

    #if canImport(UIKit)
    public init(id: Int64, lat: Double, lon: Double, thumbnail: UIImage? = nil) {
        self.id = id
        self.lat = lat
        self.lon = lon
        self.thumbnail = thumbnail
    }
    #else
    public init(id: Int64, lat: Double, lon: Double) {
        self.id = id
        self.lat = lat
        self.lon = lon
    }
    #endif
}

// MARK: - Geometry & Projection

struct MapGeometry: Equatable {
    let lat0: Double
    let lon0: Double
    let metersPerDegLon: Double
    let scale: CGFloat
    let offsetX: CGFloat
    let offsetY: CGFloat

    var metersPerPx: Double { 1.0 / Double(scale) }

    func project(lat: Double, lon: Double) -> CGPoint {
        CGPoint(
            x: CGFloat((lon - lon0) * metersPerDegLon) * scale + offsetX,
            y: CGFloat((lat0 - lat) * Geo.metersPerDegreeLat) * scale + offsetY
        )
    }

    func unproject(x: CGFloat, y: CGFloat) -> (lat: Double, lon: Double) {
        let lon = lon0 + Double(x - offsetX) / (metersPerDegLon * Double(scale))
        let lat = lat0 - Double(y - offsetY) / (Geo.metersPerDegreeLat * Double(scale))
        return (lat, lon)
    }

    func fit(line: MapLine, size: CGSize) -> (zoom: CGFloat, pan: CGSize) {
        guard !line.lat.isEmpty else { return (1, .zero) }
        var minX = CGFloat.greatestFiniteMagnitude
        var maxX = -CGFloat.greatestFiniteMagnitude
        var minY = CGFloat.greatestFiniteMagnitude
        var maxY = -CGFloat.greatestFiniteMagnitude
        for i in line.lat.indices {
            let p = project(lat: line.lat[i], lon: line.lon[i])
            minX = min(minX, p.x); maxX = max(maxX, p.x)
            minY = min(minY, p.y); maxY = max(maxY, p.y)
        }
        let margin: CGFloat = 28
        let zx = (size.width - 2 * margin) / max(maxX - minX, 40)
        let zy = (size.height - 2 * margin) / max(maxY - minY, 40)
        let z = max(1, min(24, min(zx, zy)))
        let cx = (minX + maxX) / 2
        let cy = (minY + maxY) / 2
        return (z, CGSize(width: size.width / 2 - cx * z, height: size.height / 2 - cy * z))
    }

    static func remapViewport(
        prev: MapGeometry,
        next: MapGeometry,
        size: CGSize,
        zoom: CGFloat,
        pan: CGSize
    ) -> (zoom: CGFloat, pan: CGSize) {
        guard zoom > 1.001, size.width > 0, size.height > 0 else { return (1, .zero) }
        let center = prev.unproject(x: (size.width / 2 - pan.width) / zoom, y: (size.height / 2 - pan.height) / zoom)
        let oldMpp = prev.metersPerPx / Double(zoom)
        let newZoom = max(1, min(28, CGFloat(next.metersPerPx / oldMpp)))
        if newZoom <= 1.001 { return (1, .zero) }
        let nc = next.project(lat: center.lat, lon: center.lon)
        return (newZoom, CGSize(width: size.width / 2 - nc.x * newZoom, height: size.height / 2 - nc.y * newZoom))
    }

    static func build(
        lines: [MapLine],
        terrainBounds: TerrainBounds?,
        size: CGSize,
        margin: CGFloat = 18,
        centerLocation: (Double, Double)? = nil
    ) -> MapGeometry? {
        guard size.width > 0, size.height > 0 else { return nil }
        var minLat = 90.0, maxLat = -90.0, minLon = 180.0, maxLon = -180.0
        var any = false
        for l in lines {
            for i in l.lat.indices {
                any = true
                minLat = min(minLat, l.lat[i]); maxLat = max(maxLat, l.lat[i])
                minLon = min(minLon, l.lon[i]); maxLon = max(maxLon, l.lon[i])
            }
        }
        if let tb = terrainBounds {
            any = true
            minLat = min(minLat, tb.minLat); maxLat = max(maxLat, tb.maxLat)
            minLon = min(minLon, tb.minLon); maxLon = max(maxLon, tb.maxLon)
        }
        if !any, let c = centerLocation {
            any = true
            let dLat = 1500.0 / Geo.metersPerDegreeLat
            let dLon = 1500.0 / max(1000.0, Geo.metersPerDegreeLon(lat: c.0))
            minLat = c.0 - dLat; maxLat = c.0 + dLat
            minLon = c.1 - dLon; maxLon = c.1 + dLon
        }
        guard any else { return nil }
        let centerLat = (minLat + maxLat) / 2.0
        let perLon = Geo.metersPerDegreeLat * cos(centerLat * .pi / 180.0)
        let widthM = max((maxLon - minLon) * perLon, 120.0)
        let heightM = max((maxLat - minLat) * Geo.metersPerDegreeLat, 120.0)
        let usableW = max(20.0, Double(size.width) - Double(margin) * 4.0)
        let usableH = max(20.0, Double(size.height) - Double(margin) * 4.0)
        let s = CGFloat(min(usableW / widthM, usableH / heightM))
        let offX = (size.width - CGFloat((maxLon - minLon) * perLon) * s) / 2
        let offY = (size.height - CGFloat((maxLat - minLat) * Geo.metersPerDegreeLat) * s) / 2
        return MapGeometry(lat0: maxLat, lon0: minLon, metersPerDegLon: perLon, scale: s, offsetX: offX, offsetY: offY)
    }

    static func distanceToSegmentSq(px: CGFloat, py: CGFloat, ax: CGFloat, ay: CGFloat, bx: CGFloat, by: CGFloat) -> CGFloat {
        let dx = bx - ax
        let dy = by - ay
        let len2 = dx * dx + dy * dy
        let t: CGFloat = len2 <= 0 ? 0 : max(0, min(1, ((px - ax) * dx + (py - ay) * dy) / len2))
        let ex = ax + t * dx - px
        let ey = ay + t * dy - py
        return ex * ex + ey * ey
    }

    static func niceDistance(_ m: Double) -> Double {
        if m <= 0 { return 1.0 }
        let exp = floor(log10(m))
        let base = pow(10.0, exp)
        let f = m / base
        if f < 1.5 { return 1.0 * base }
        if f < 3.5 { return 2.0 * base }
        if f < 7.5 { return 5.0 * base }
        return 10.0 * base
    }
}

// MARK: - TrackMapView

public struct TrackMapView: View {
    @Environment(\.skiPalette) private var p
    @ObservedObject private var tileStore: TerrainTileStore

    let lines: [MapLine]
    let height: CGFloat?
    let markers: [MapMarker]
    let photoPins: [MapPhotoPin]
    let onPhotoClick: ((Int64) -> Void)?
    let onLineClick: ((Int) -> Void)?
    let cursorLocation: (Double, Double)?
    let currentLocation: (Double, Double)?
    let currentBearing: Float?
    let colorBySpeed: Bool
    let topSpeed: Double
    let selectedId: Int?
    let terrainBounds: TerrainBounds?
    let terrainStyle: TerrainStyle
    let onStyleChange: ((TerrainStyle) -> Void)?
    let recenterTrigger: Int
    let units: UnitSystem

    @State private var canvasSize: CGSize = .zero
    @State private var zoom: CGFloat = 1.0
    @State private var pan: CGSize = .zero
    @State private var dragStartPan: CGSize? = nil
    @State private var pinchStartZoom: CGFloat? = nil
    @State private var pinchStartPan: CGSize? = nil
    @State private var anchorLocation: (Double, Double)? = nil
    @State private var lastBounds: TerrainBounds? = nil
    @State private var lastGeo: MapGeometry? = nil

    private let speedBuckets = 24
    private let maxVisibleTiles = 160
    private let minTileZoom = 10

    public init(
        lines: [MapLine],
        tileStore: TerrainTileStore,
        height: CGFloat? = 280,
        markers: [MapMarker] = [],
        photoPins: [MapPhotoPin] = [],
        onPhotoClick: ((Int64) -> Void)? = nil,
        onLineClick: ((Int) -> Void)? = nil,
        cursorLocation: (Double, Double)? = nil,
        currentLocation: (Double, Double)? = nil,
        currentBearing: Float? = nil,
        colorBySpeed: Bool = false,
        topSpeed: Double = 25.0,
        selectedId: Int? = nil,
        terrainBounds: TerrainBounds? = nil,
        terrainStyle: TerrainStyle = .trails,
        onStyleChange: ((TerrainStyle) -> Void)? = nil,
        recenterTrigger: Int = 0,
        units: UnitSystem = .imperial
    ) {
        self.lines = lines
        self._tileStore = ObservedObject(wrappedValue: tileStore)
        self.height = height
        self.markers = markers
        self.photoPins = photoPins
        self.onPhotoClick = onPhotoClick
        self.onLineClick = onLineClick
        self.cursorLocation = cursorLocation
        self.currentLocation = currentLocation
        self.currentBearing = currentBearing
        self.colorBySpeed = colorBySpeed
        self.topSpeed = max(8.0, topSpeed)
        self.selectedId = selectedId
        self.terrainBounds = terrainBounds
        self.terrainStyle = terrainStyle
        self.onStyleChange = onStyleChange
        self.recenterTrigger = recenterTrigger
        self.units = units
    }

    private func rampColor(_ t: Double) -> Color {
        let ramp = p.speedRamp
        let pos = max(0.0, min(1.0, t)) * Double(ramp.count - 1)
        let i = min(Int(pos), ramp.count - 2)
        return Color.lerp(from: ramp[i], to: ramp[i + 1], t: pos - Double(i))
    }

    public var body: some View {
        let currentGeo = MapGeometry.build(
            lines: lines,
            terrainBounds: terrainBounds,
            size: canvasSize,
            margin: 18,
            centerLocation: anchorLocation ?? currentLocation
        )
        let _ = tileStore.tileVersion // subscribe to tile arrivals

        ZStack(alignment: .topTrailing) {
            GeometryReader { geoProxy in
                let sz = geoProxy.size
                Canvas { ctx, size in
                    guard let g = currentGeo else { return }

                    // 1. Cached terrain tiles
                    #if canImport(UIKit)
                    if terrainStyle != .none && size.width > 0 && size.height > 0 {
                        let topLeft = g.unproject(x: -pan.width / zoom, y: -pan.height / zoom)
                        let botRight = g.unproject(x: (size.width - pan.width) / zoom, y: (size.height - pan.height) / zoom)
                        let vMinLat = min(topLeft.lat, botRight.lat)
                        let vMaxLat = max(topLeft.lat, botRight.lat)
                        let vMinLon = min(topLeft.lon, botRight.lon)
                        let vMaxLon = max(topLeft.lon, botRight.lon)

                        let idealZ = TileMath.zoomForScale(screenMetersPerPx: g.metersPerPx / Double(zoom), lat: (vMinLat + vMaxLat) / 2.0)
                        let range = TileMath.rangeCovering(
                            minLat: vMinLat, maxLat: vMaxLat, minLon: vMinLon, maxLon: vMaxLon,
                            zoom: idealZ, maxTiles: maxVisibleTiles, minZoom: minTileZoom
                        )

                        let midX = Double(range.minX + range.maxX) / 2.0
                        let midY = Double(range.minY + range.maxY) / 2.0
                        var wanted: [(Int, Int)] = []
                        for ty in range.minY...range.maxY {
                            for tx in range.minX...range.maxX { wanted.append((tx, ty)) }
                        }
                        wanted.sort { a, b in
                            let da = pow(Double(a.0) - midX, 2) + pow(Double(a.1) - midY, 2)
                            let db = pow(Double(b.0) - midX, 2) + pow(Double(b.1) - midY, 2)
                            return da < db
                        }

                        let tileAlpha: Double = terrainStyle == .satellite ? 0.96 : 0.90
                        for (tx, ty) in wanted {
                            guard let piece = tileStore.tilePiece(style: terrainStyle, z: range.z, x: tx, y: ty) else { continue }
                            let tl = g.project(lat: TileMath.tileYToLat(y: ty, z: range.z), lon: TileMath.tileXToLon(x: tx, z: range.z))
                            let br = g.project(lat: TileMath.tileYToLat(y: ty + 1, z: range.z), lon: TileMath.tileXToLon(x: tx + 1, z: range.z))
                            let left = floor(tl.x * zoom + pan.width)
                            let top = floor(tl.y * zoom + pan.height)
                            let right = ceil(br.x * zoom + pan.width)
                            let bottom = ceil(br.y * zoom + pan.height)
                            let dst = CGRect(x: left, y: top, width: right - left, height: bottom - top)
                            guard dst.width > 0 && dst.height > 0 else { continue }

                            if piece.srcRect.width < TerrainTileStore.tilePx, let cg = piece.image.cgImage {
                                let scale = CGFloat(cg.width) / TerrainTileStore.tilePx
                                let cropRect = CGRect(
                                    x: piece.srcRect.minX * scale,
                                    y: piece.srcRect.minY * scale,
                                    width: piece.srcRect.width * scale,
                                    height: piece.srcRect.height * scale
                                )
                                if let cropped = cg.cropping(to: cropRect) {
                                    ctx.opacity = tileAlpha
                                    ctx.draw(Image(uiImage: UIImage(cgImage: cropped)), in: dst)
                                    ctx.opacity = 1.0
                                }
                            } else {
                                ctx.opacity = tileAlpha
                                ctx.draw(Image(uiImage: piece.image), in: dst)
                                ctx.opacity = 1.0
                            }
                        }
                    }
                    #endif

                    // 2. Faint graticule
                    let mpp = g.metersPerPx / Double(zoom)
                    let gridM = MapGeometry.niceDistance(mpp * 90.0)
                    let gridPx = CGFloat(gridM / mpp)
                    let gridColor = p.outlineVariant.opacity(terrainStyle != .none ? 0.20 : 0.50)
                    if gridPx > 20 {
                        var gx = pan.width.truncatingRemainder(dividingBy: gridPx)
                        if gx < 0 { gx += gridPx }
                        while gx < size.width {
                            var lp = Path()
                            lp.move(to: CGPoint(x: gx, y: 0))
                            lp.addLine(to: CGPoint(x: gx, y: size.height))
                            ctx.stroke(lp, with: .color(gridColor), lineWidth: 0.7)
                            gx += gridPx
                        }
                        var gy = pan.height.truncatingRemainder(dividingBy: gridPx)
                        if gy < 0 { gy += gridPx }
                        while gy < size.height {
                            var lp = Path()
                            lp.move(to: CGPoint(x: 0, y: gy))
                            lp.addLine(to: CGPoint(x: size.width, y: gy))
                            ctx.stroke(lp, with: .color(gridColor), lineWidth: 0.7)
                            gy += gridPx
                        }
                    }

                    // 3. Track polylines (24-bucket speed ramp or solid/dashed color)
                    let zoomScale = pow(Double(zoom), 0.42)
                    let ramp = (0..<speedBuckets).map { rampColor(Double($0) / Double(speedBuckets - 1)) }
                    for line in lines where line.lat.count >= 2 {
                        let isSelected = (selectedId == nil || line.id == selectedId)
                        let alpha: Double = isSelected ? 1.0 : 0.28
                        let w = line.widthPt * CGFloat(zoomScale) * ((selectedId != nil && line.id == selectedId) ? 1.5 : 1.0)
                        let dash: [CGFloat] = line.dashed ? [8, 6] : []

                        if colorBySpeed, let sp = line.speeds, sp.count == line.lat.count {
                            var buckets = Array(repeating: Path(), count: speedBuckets)
                            var prev = g.project(lat: line.lat[0], lon: line.lon[0])
                            prev = CGPoint(x: prev.x * zoom + pan.width, y: prev.y * zoom + pan.height)
                            for i in 1..<line.lat.count {
                                let raw = g.project(lat: line.lat[i], lon: line.lon[i])
                                let cur = CGPoint(x: raw.x * zoom + pan.width, y: raw.y * zoom + pan.height)
                                let v = max(0.0, min(1.0, ((sp[i] + sp[i - 1]) / 2.0) / topSpeed))
                                let bIdx = min(speedBuckets - 1, Int(v * Double(speedBuckets - 1)))
                                buckets[bIdx].move(to: prev)
                                buckets[bIdx].addLine(to: cur)
                                prev = cur
                            }
                            let style = StrokeStyle(lineWidth: w, lineCap: .round, lineJoin: .round)
                            for (k, path) in buckets.enumerated() where !path.isEmpty {
                                ctx.stroke(path, with: .color(ramp[k].opacity(alpha)), style: style)
                            }
                        } else {
                            var path = Path()
                            for i in 0..<line.lat.count {
                                let raw = g.project(lat: line.lat[i], lon: line.lon[i])
                                let pt = CGPoint(x: raw.x * zoom + pan.width, y: raw.y * zoom + pan.height)
                                if i == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
                            }
                            let style = StrokeStyle(lineWidth: w, lineCap: .round, lineJoin: .round, dash: dash)
                            ctx.stroke(path, with: .color(line.color.opacity(alpha)), style: style)
                        }
                    }

                    // 4. Start & End markers
                    let mR: CGFloat = 6
                    for m in markers {
                        let raw = g.project(lat: m.lat, lon: m.lon)
                        let c = CGPoint(x: raw.x * zoom + pan.width, y: raw.y * zoom + pan.height)
                        ctx.fill(Path(ellipseIn: CGRect(x: c.x - mR - 2, y: c.y - mR - 2, width: (mR + 2) * 2, height: (mR + 2) * 2)), with: .color(.white))
                        ctx.fill(Path(ellipseIn: CGRect(x: c.x - mR, y: c.y - mR, width: mR * 2, height: mR * 2)), with: .color(m.color))
                    }

                    // 5. Circular thumbnail photo pins (#FF8F00 ring + pointer tail)
                    let pinR: CGFloat = 16
                    let ringW: CGFloat = 2.5
                    let pointerH: CGFloat = 6
                    for pin in photoPins {
                        let raw = g.project(lat: pin.lat, lon: pin.lon)
                        let tip = CGPoint(x: raw.x * zoom + pan.width, y: raw.y * zoom + pan.height)
                        let center = CGPoint(x: tip.x, y: tip.y - pinR - pointerH * 0.6)

                        var tail = Path()
                        tail.move(to: tip)
                        tail.addLine(to: CGPoint(x: center.x - pinR * 0.45, y: center.y + pinR * 0.65))
                        tail.addLine(to: CGPoint(x: center.x + pinR * 0.45, y: center.y + pinR * 0.65))
                        tail.closeSubpath()
                        ctx.fill(tail, with: .color(.white))

                        let outerR = pinR + ringW
                        ctx.fill(Path(ellipseIn: CGRect(x: center.x - outerR - 1, y: center.y - outerR, width: (outerR + 1) * 2, height: (outerR + 1) * 2)), with: .color(.black.opacity(0.25)))
                        ctx.fill(Path(ellipseIn: CGRect(x: center.x - outerR, y: center.y - outerR, width: outerR * 2, height: outerR * 2)), with: .color(.white))

                        let ovalRect = CGRect(x: center.x - pinR, y: center.y - pinR, width: pinR * 2, height: pinR * 2)
                        #if canImport(UIKit)
                        if let thumb = pin.thumbnail {
                            var clipped = ctx
                            clipped.clip(to: Path(ellipseIn: ovalRect))
                            clipped.draw(Image(uiImage: thumb), in: ovalRect)
                        } else {
                            ctx.fill(Path(ellipseIn: ovalRect), with: .color(p.mapPhotoPin))
                            let innerR = pinR * 0.36
                            ctx.fill(Path(ellipseIn: CGRect(x: center.x - innerR, y: center.y - innerR, width: innerR * 2, height: innerR * 2)), with: .color(.white))
                        }
                        #else
                        ctx.fill(Path(ellipseIn: ovalRect), with: .color(p.mapPhotoPin))
                        #endif

                        ctx.stroke(Path(ellipseIn: CGRect(x: center.x - outerR, y: center.y - outerR, width: outerR * 2, height: outerR * 2)), with: .color(p.mapPhotoPin), lineWidth: 1.4)
                    }

                    // 6. Chart scrub cursor dot (#111827)
                    if let cur = cursorLocation {
                        let raw = g.project(lat: cur.0, lon: cur.1)
                        let c = CGPoint(x: raw.x * zoom + pan.width, y: raw.y * zoom + pan.height)
                        ctx.fill(Path(ellipseIn: CGRect(x: c.x - 16, y: c.y - 16, width: 32, height: 32)), with: .color(p.mapScrubDot.opacity(0.20)))
                        ctx.fill(Path(ellipseIn: CGRect(x: c.x - 8, y: c.y - 8, width: 16, height: 16)), with: .color(.white))
                        ctx.fill(Path(ellipseIn: CGRect(x: c.x - 5.5, y: c.y - 5.5, width: 11, height: 11)), with: .color(p.mapScrubDot))
                    }

                    // 7. Live GPS dot (#2196F3) + heading arrow
                    if let loc = currentLocation {
                        let raw = g.project(lat: loc.0, lon: loc.1)
                        let c = CGPoint(x: raw.x * zoom + pan.width, y: raw.y * zoom + pan.height)
                        ctx.fill(Path(ellipseIn: CGRect(x: c.x - 18, y: c.y - 18, width: 36, height: 36)), with: .color(p.mapGps.opacity(0.20)))
                        ctx.fill(Path(ellipseIn: CGRect(x: c.x - 9, y: c.y - 9, width: 18, height: 18)), with: .color(.white))
                        ctx.fill(Path(ellipseIn: CGRect(x: c.x - 6.5, y: c.y - 6.5, width: 13, height: 13)), with: .color(p.mapGps))

                        if let brg = currentBearing, !brg.isNaN {
                            let rad = Double(brg - 90) * .pi / 180.0
                            let tip = CGPoint(x: c.x + 14 * CGFloat(cos(rad)), y: c.y + 14 * CGFloat(sin(rad)))
                            let b1 = CGPoint(x: c.x + 8 * CGFloat(cos(rad + 140 * .pi / 180)), y: c.y + 8 * CGFloat(sin(rad + 140 * .pi / 180)))
                            let b2 = CGPoint(x: c.x + 8 * CGFloat(cos(rad - 140 * .pi / 180)), y: c.y + 8 * CGFloat(sin(rad - 140 * .pi / 180)))
                            var arrow = Path()
                            arrow.move(to: tip); arrow.addLine(to: b1); arrow.addLine(to: b2); arrow.closeSubpath()
                            ctx.fill(arrow, with: .color(p.mapGps))
                        }
                    }

                    // 8. Scale bar & tile attribution
                    let barM = MapGeometry.niceDistance(mpp * 70.0)
                    let barPx = CGFloat(barM / mpp)
                    let sy = size.height - 14
                    let sx0: CGFloat = 12
                    // The map tiles are the same in the dark theme, so what is written on them goes by the map, not by the theme.
                    let ink: Color
                    let paper: Color
                    switch terrainStyle {
                    case .none:
                        ink = p.onSurfaceVariant
                        paper = .clear
                    case .satellite:
                        ink = .white
                        paper = .black.opacity(0.45)
                    default:
                        ink = .black.opacity(0.8)
                        paper = .white.opacity(0.6)
                    }
                    let scaleText = ctx.resolve(Text(Units.scaleLabel(m: barM, system: units)).font(.system(size: 10, weight: .medium)).foregroundColor(ink))
                    let scaleWidth = max(barPx, scaleText.measure(in: size).width)
                    ctx.fill(Path(roundedRect: CGRect(x: sx0 - 6, y: sy - 21, width: scaleWidth + 12, height: 28), cornerRadius: 6), with: .color(paper))
                    var sb = Path()
                    sb.move(to: CGPoint(x: sx0, y: sy)); sb.addLine(to: CGPoint(x: sx0 + barPx, y: sy))
                    sb.move(to: CGPoint(x: sx0, y: sy - 4)); sb.addLine(to: CGPoint(x: sx0, y: sy + 4))
                    sb.move(to: CGPoint(x: sx0 + barPx, y: sy - 4)); sb.addLine(to: CGPoint(x: sx0 + barPx, y: sy + 4))
                    ctx.stroke(sb, with: .color(ink), style: StrokeStyle(lineWidth: 2, lineCap: .round))
                    ctx.draw(scaleText, at: CGPoint(x: sx0, y: sy - 12), anchor: .leading)

                    if terrainStyle != .none {
                        let creditText: String
                        switch terrainStyle {
                        case .trails: creditText = "© Esri · OSM · OpenSnowMap"
                        case .topo: creditText = "© Esri · OpenStreetMap"
                        default: creditText = "© Esri · Maxar"
                        }
                        let credit = ctx.resolve(Text(creditText).font(.system(size: 9)).foregroundColor(ink))
                        let creditWidth = credit.measure(in: size).width
                        ctx.fill(Path(roundedRect: CGRect(x: size.width - creditWidth - 13, y: size.height - 18, width: creditWidth + 10, height: 15), cornerRadius: 5), with: .color(paper))
                        ctx.draw(credit, at: CGPoint(x: size.width - 8, y: size.height - 10), anchor: .trailing)
                    }
                }
                .onAppear {
                    canvasSize = sz
                    if anchorLocation == nil { anchorLocation = currentLocation }
                }
                .onChange(of: sz) { newSize in canvasSize = newSize }
                .onChange(of: currentGeo) { newG in
                    guard let g = newG else { return }
                    let boundsChanged = terrainBounds != nil && lastBounds != nil && terrainBounds != lastBounds
                    if boundsChanged {
                        zoom = 1.0
                        pan = .zero
                    } else if let prev = lastGeo, prev != g, zoom > 1.001 {
                        let remapped = MapGeometry.remapViewport(prev: prev, next: g, size: sz, zoom: zoom, pan: pan)
                        zoom = remapped.zoom
                        pan = remapped.pan
                    }
                    if let tb = terrainBounds { lastBounds = tb }
                    lastGeo = g
                }
                .onChange(of: selectedId) { newSel in
                    guard let g = currentGeo else { return }
                    if let sid = newSel, let line = lines.first(where: { $0.id == sid }) {
                        let fitted = g.fit(line: line, size: sz)
                        zoom = fitted.zoom
                        pan = fitted.pan
                    } else {
                        zoom = 1.0
                        pan = .zero
                    }
                }
                .onChange(of: recenterTrigger) { _ in
                    guard let loc = currentLocation, let g = currentGeo else { return }
                    let pt = g.project(lat: loc.0, lon: loc.1)
                    let targetZoom = max(zoom, 4.0)
                    zoom = targetZoom
                    pan = CGSize(width: sz.width / 2 - pt.x * targetZoom, height: sz.height / 2 - pt.y * targetZoom)
                }
                .onChange(of: cursorLocation?.0) { _ in
                    guard let cur = cursorLocation, let g = currentGeo, zoom > 1.001, sz.width > 0, sz.height > 0 else { return }
                    let pt = g.project(lat: cur.0, lon: cur.1)
                    let sx = pt.x * zoom + pan.width
                    let sy = pt.y * zoom + pan.height
                    let mx = sz.width * 0.15
                    let my = sz.height * 0.15
                    if sx < mx || sx > sz.width - mx || sy < my || sy > sz.height - my {
                        pan = CGSize(width: sz.width / 2 - pt.x * zoom, height: sz.height / 2 - pt.y * zoom)
                    }
                }
                .contentShape(Rectangle())
                // Only a zoomed map takes the finger. Otherwise the page under it could not be scrolled.
                .gesture(
                    DragGesture(minimumDistance: 4)
                        .onChanged { value in
                            guard pinchStartZoom == nil else { return }
                            let start = dragStartPan
                                ?? CGSize(width: pan.width - value.translation.width, height: pan.height - value.translation.height)
                            dragStartPan = start
                            pan = CGSize(width: start.width + value.translation.width, height: start.height + value.translation.height)
                        }
                        .onEnded { _ in dragStartPan = nil },
                    including: zoom > 1.001 ? .all : .subviews
                )
                .simultaneousGesture(
                    MagnificationGesture()
                        .onChanged { value in
                            if pinchStartZoom == nil {
                                pinchStartZoom = zoom
                                pinchStartPan = pan
                                dragStartPan = nil
                            }
                            let baseZ = pinchStartZoom ?? 1.0
                            let baseP = pinchStartPan ?? .zero
                            let newZ = max(1.0, min(28.0, baseZ * value))
                            let factor = newZ / baseZ
                            let cx = sz.width / 2
                            let cy = sz.height / 2
                            zoom = newZ
                            if newZ <= 1.001 {
                                pan = .zero
                            } else {
                                pan = CGSize(
                                    width: cx - (cx - baseP.width) * factor,
                                    height: cy - (cy - baseP.height) * factor
                                )
                            }
                        }
                        .onEnded { _ in
                            pinchStartZoom = nil
                            pinchStartPan = nil
                        }
                )
                .onTapGesture(count: 2) {
                    withAnimation(.easeOut(duration: 0.2)) {
                        zoom = 1.0
                        pan = .zero
                    }
                }
                .onTapGesture(count: 1) { tap in
                    handleTap(at: tap, geo: currentGeo)
                }
                .accessibilityElement()
                .accessibilityLabel("Map")
            }

            // Floating 4-layer style toggle pill
            if let onStyleChange {
                HStack(spacing: 2) {
                    ForEach(TerrainStyle.allCases, id: \.self) { style in
                        let active = terrainStyle == style
                        Button {
                            onStyleChange(style)
                        } label: {
                            Text(style.label)
                                .font(.system(size: 11, weight: active ? .bold : .medium))
                                .foregroundColor(active ? p.onPrimary : p.onSurfaceVariant)
                                .padding(.horizontal, 8)
                                .padding(.vertical, 8)
                                .background(active ? p.primary : Color.clear)
                                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
                        }
                        .buttonStyle(.plain)
                        .accessibilityLabel("Map style \(style.label)")
                        .accessibilityAddTraits(active ? .isSelected : [])
                    }
                }
                .padding(3)
                .background(p.surface.opacity(0.90))
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
                .padding(8)
            }
        }
        .frame(maxWidth: .infinity)
        .frame(height: height)
        .background(p.surfaceContainerHigh)
        .clipShape(RoundedRectangle(cornerRadius: height == nil ? 0 : 18, style: .continuous))
    }

    private func handleTap(at tap: CGPoint, geo: MapGeometry?) {
        guard let g = geo else { return }

        // 1. Photo pins sit on top of lines, so they win hit testing
        if let onPhotoClick, !photoPins.isEmpty {
            let hitR: CGFloat = 28
            let pinCenterOffsetY: CGFloat = 19.6
            var bestId: Int64? = nil
            var bestDistSq = hitR * hitR
            for pin in photoPins {
                let pt = g.project(lat: pin.lat, lon: pin.lon)
                let dx = tap.x - (pt.x * zoom + pan.width)
                let dy = tap.y - (pt.y * zoom + pan.height - pinCenterOffsetY)
                let d2 = dx * dx + dy * dy
                if d2 <= bestDistSq {
                    bestDistSq = d2
                    bestId = pin.id
                }
            }
            if let bestId {
                onPhotoClick(bestId)
                return
            }
        }

        // 2. Nearest tappable run/lift polyline within 24pt
        if let onLineClick {
            let reach: CGFloat = 24
            var bestLine = -1
            var bestSq = reach * reach
            for line in lines where line.tappable && line.id >= 0 && line.lat.count >= 2 {
                var prev = g.project(lat: line.lat[0], lon: line.lon[0])
                for k in 1..<line.lat.count {
                    let cur = g.project(lat: line.lat[k], lon: line.lon[k])
                    let d2 = MapGeometry.distanceToSegmentSq(
                        px: tap.x, py: tap.y,
                        ax: prev.x * zoom + pan.width, ay: prev.y * zoom + pan.height,
                        bx: cur.x * zoom + pan.width, by: cur.y * zoom + pan.height
                    )
                    if d2 < bestSq { bestSq = d2; bestLine = line.id }
                    prev = cur
                }
            }
            if bestLine >= 0 {
                onLineClick(bestLine)
            }
        }
    }
}

// MARK: - Helper to build MapLines from Track & Segments

public func buildMapLines(track: Track, segments: [SkiSegment], palette: SkiLogPalette) -> [MapLine] {
    guard !track.isEmpty else { return [] }
    let speeds = Profiles.rawSpeeds(track: track)
    return segments.map { seg in
        let a = max(0, min(track.count - 1, seg.startIdx))
        let b = max(a, min(track.count - 1, seg.endIdx))
        let strideVal = max(1, (b - a + 1) / 300)
        var idx = Array(Swift.stride(from: a, through: b, by: strideVal))
        if idx.last != b { idx.append(b) }
        return MapLine(
            lat: idx.map { track.lat[$0] },
            lon: idx.map { track.lon[$0] },
            color: palette.color(for: seg.type),
            id: seg.idx,
            dashed: seg.type == .lift || seg.type == .climb,
            widthPt: seg.type == .rest ? 1.5 : 3.5,
            speeds: seg.type == .run ? idx.map { speeds[$0].isNaN ? 0.0 : speeds[$0] } : nil,
            tappable: seg.type != .rest
        )
    }
}
