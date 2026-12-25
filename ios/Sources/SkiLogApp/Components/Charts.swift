import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

// MARK: - Chart Data Models

public struct BarPoint: Identifiable, Equatable {
    public let id = UUID()
    public let label: String
    public let value: Double
    public let detail: String

    public init(label: String, value: Double, detail: String = "") {
        self.label = label
        self.value = value
        self.detail = detail
    }
}

public struct LinePoint: Identifiable, Equatable {
    public let id = UUID()
    public let x: Double
    public let y: Double
    public let label: String

    public init(x: Double, y: Double, label: String) {
        self.x = x
        self.y = y
        self.label = label
    }
}

public struct ProfileBand: Equatable {
    public let startTime: Int64
    public let endTime: Int64
    public let color: Color
    public let id: Int

    public init(startTime: Int64, endTime: Int64, color: Color, id: Int) {
        self.startTime = startTime
        self.endTime = endTime
        self.color = color
        self.id = id
    }
}

public struct ChartSeries: Identifiable {
    public let id = UUID()
    public let name: String
    public let x: [Double]
    public let y: [Double]
    public let color: Color
    public let dashed: Bool

    public init(name: String, x: [Double], y: [Double], color: Color, dashed: Bool = false) {
        self.name = name
        self.x = x
        self.y = y
        self.color = color
        self.dashed = dashed
    }

    public func value(at xv: Double) -> Double {
        guard !x.isEmpty, xv >= x[0], xv <= x[x.count - 1] else { return .nan }
        var lo = 0
        var hi = x.count - 1
        while hi - lo > 1 {
            let mid = (lo + hi) / 2
            if x[mid] <= xv { lo = mid } else { hi = mid }
        }
        let a = y[lo], b = y[hi]
        if a.isNaN || b.isNaN { return .nan }
        let span = x[hi] - x[lo]
        return span <= 1e-9 ? a : a + (b - a) * ((xv - x[lo]) / span)
    }
}

public enum ChartMath {
    public static func niceCeil(_ value: Double) -> Double {
        if value <= 0 { return 3.0 }
        let exp = floor(log10(value / 3.0))
        let base = pow(10.0, exp)
        for m in [1.0, 2.0, 2.5, 5.0, 10.0] {
            if m * base * 3.0 >= value - 1e-9 { return m * base * 3.0 }
        }
        return 10.0 * base * 3.0
    }

    public static func compact(_ v: Double) -> String {
        if v == 0.0 { return "0" }
        if v >= 1_000_000 { return String(format: "%.1fM", v / 1_000_000) }
        if v >= 10_000 { return "\(Int(v / 1000))k" }
        if v >= 1_000 { return String(format: "%.1fk", v / 1000) }
        if v >= 100 { return "\(Int(v))" }
        if v >= 10 { return String(format: "%.0f", v) }
        return String(format: "%.1f", v)
    }

    public static func compactValue(_ v: Double) -> String {
        abs(v) >= 100 ? String(format: "%.0f", v) : String(format: "%.1f", v)
    }
}

// MARK: - BarChartView

public struct BarChartView: View {
    @Environment(\.skiPalette) private var p
    let points: [BarPoint]
    let height: CGFloat
    let barColor: Color?
    let labelEvery: Int

    @State private var selected: Int? = nil

    public init(points: [BarPoint], height: CGFloat = 170, barColor: Color? = nil, labelEvery: Int = 1) {
        self.points = points
        self.height = height
        self.barColor = barColor
        self.labelEvery = max(1, labelEvery)
    }

    public var body: some View {
        if points.isEmpty {
            Text("No data yet")
                .font(.system(size: 13))
                .foregroundColor(p.onSurfaceVariant)
                .frame(maxWidth: .infinity, minHeight: height)
        } else {
            let color = barColor ?? p.primary
            let maxVal = ChartMath.niceCeil(points.map(\.value).max() ?? 1.0)
            GeometryReader { geo in
                ZStack(alignment: .topLeading) {
                    Canvas { ctx, size in
                        let labelH: CGFloat = 18
                        let topPad: CGFloat = 24
                        let chartH = max(1, size.height - labelH - topPad)

                        var baseLine = Path()
                        baseLine.move(to: CGPoint(x: 0, y: topPad + chartH))
                        baseLine.addLine(to: CGPoint(x: size.width, y: topPad + chartH))
                        ctx.stroke(baseLine, with: .color(p.outlineVariant), lineWidth: 1)

                        var topLine = Path()
                        topLine.move(to: CGPoint(x: 0, y: topPad))
                        topLine.addLine(to: CGPoint(x: size.width, y: topPad))
                        ctx.stroke(topLine, with: .color(p.outlineVariant.opacity(0.5)), lineWidth: 1)

                        let maxTxt = Text(ChartMath.compact(maxVal)).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant)
                        ctx.draw(maxTxt, at: CGPoint(x: 2, y: topPad - 8), anchor: .leading)

                        let slot = size.width / CGFloat(points.count)
                        let barW = slot * 0.62
                        for (i, pt) in points.enumerated() {
                            let h = CGFloat(pt.value / maxVal) * chartH
                            let x = CGFloat(i) * slot + (slot - barW) / 2
                            let isOn = selected == i || (selected == nil && i == points.count - 1)
                            let rect = CGRect(x: x, y: topPad + chartH - max(h, pt.value > 0 ? 2 : 0), width: barW, height: max(h, pt.value > 0 ? 2 : 0))
                            ctx.fill(Path(roundedRect: rect, cornerRadius: 3), with: .color(isOn ? color : color.opacity(0.5)))

                            if i % labelEvery == 0 || i == points.count - 1 {
                                let lbl = Text(pt.label).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant)
                                ctx.draw(lbl, at: CGPoint(x: CGFloat(i) * slot + slot / 2, y: topPad + chartH + 10), anchor: .center)
                            }
                        }
                    }

                    if let sel = selected, sel >= 0 && sel < points.count {
                        let pt = points[sel]
                        let slot = geo.size.width / CGFloat(points.count)
                        let cx = CGFloat(sel) * slot + slot / 2
                        TooltipBadge(text: pt.detail.isEmpty ? "\(pt.label)  \(ChartMath.compact(pt.value))" : pt.detail)
                            .position(x: min(max(70, cx), max(70, geo.size.width - 70)), y: 12)
                    }
                }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { val in
                            let slot = geo.size.width / CGFloat(points.count)
                            let idx = max(0, min(points.count - 1, Int(val.location.x / slot)))
                            selected = idx
                        }
                )
            }
            .frame(height: height)
        }
    }
}

// MARK: - LineChartView (cumulative season chart with drag scrub)

public struct LineChartView: View {
    @Environment(\.skiPalette) private var p
    let points: [LinePoint]
    let height: CGFloat
    let lineColor: Color?
    let valueFormat: (Double) -> String

    @State private var selected: Int? = nil

    public init(
        points: [LinePoint],
        height: CGFloat = 170,
        lineColor: Color? = nil,
        valueFormat: @escaping (Double) -> String = ChartMath.compact
    ) {
        self.points = points
        self.height = height
        self.lineColor = lineColor
        self.valueFormat = valueFormat
    }

    public var body: some View {
        if points.count < 2 {
            Text("Needs a couple of days")
                .font(.system(size: 13))
                .foregroundColor(p.onSurfaceVariant)
                .frame(maxWidth: .infinity, minHeight: height)
        } else {
            let color = lineColor ?? p.primary
            let minX = points.first!.x
            let maxX = points.last!.x
            let top = ChartMath.niceCeil(points.map(\.y).max() ?? 1.0)
            let leftPad: CGFloat = 40
            let rightPad: CGFloat = 8
            let topPad: CGFloat = 26
            let bottomPad: CGFloat = 18

            GeometryReader { geo in
                let w = max(1, geo.size.width - leftPad - rightPad)
                let h = max(1, geo.size.height - topPad - bottomPad)
                let px: (LinePoint) -> CGFloat = { pt in
                    leftPad + CGFloat((pt.x - minX) / max(1e-9, maxX - minX)) * w
                }
                let py: (Double) -> CGFloat = { v in
                    topPad + h * CGFloat(1.0 - v / top)
                }
                let selIdx = min(points.count - 1, max(0, selected ?? (points.count - 1)))
                let selPt = points[selIdx]

                ZStack(alignment: .topLeading) {
                    Canvas { ctx, size in
                        for g in 0...3 {
                            let v = top * Double(g) / 3.0
                            let y = py(v)
                            var line = Path()
                            line.move(to: CGPoint(x: leftPad, y: y))
                            line.addLine(to: CGPoint(x: size.width - rightPad, y: y))
                            ctx.stroke(line, with: .color(p.outlineVariant.opacity(g == 0 ? 1.0 : 0.5)), lineWidth: 1)
                            let lbl = Text(ChartMath.compact(v)).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant)
                            ctx.draw(lbl, at: CGPoint(x: leftPad - 4, y: y), anchor: .trailing)
                        }

                        ctx.draw(Text(points.first!.label).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: leftPad, y: size.height - 8), anchor: .leading)
                        ctx.draw(Text(points.last!.label).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: size.width - rightPad, y: size.height - 8), anchor: .trailing)

                        var path = Path()
                        for (i, pt) in points.enumerated() {
                            let c = CGPoint(x: px(pt), y: py(pt.y))
                            if i == 0 { path.move(to: c) } else { path.addLine(to: c) }
                        }
                        var area = path
                        area.addLine(to: CGPoint(x: px(points.last!), y: py(0)))
                        area.addLine(to: CGPoint(x: px(points.first!), y: py(0)))
                        area.closeSubpath()
                        ctx.fill(
                            area,
                            with: .linearGradient(
                                Gradient(colors: [color.opacity(0.28), color.opacity(0.02)]),
                                startPoint: CGPoint(x: 0, y: topPad),
                                endPoint: CGPoint(x: 0, y: topPad + h)
                            )
                        )
                        ctx.stroke(path, with: .color(color), style: StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round))

                        let sx = px(selPt)
                        let sy = py(selPt.y)
                        var guide = Path()
                        guide.move(to: CGPoint(x: sx, y: topPad))
                        guide.addLine(to: CGPoint(x: sx, y: topPad + h))
                        ctx.stroke(guide, with: .color(color.opacity(0.35)), lineWidth: 1)
                        ctx.fill(Path(ellipseIn: CGRect(x: sx - 4.5, y: sy - 4.5, width: 9, height: 9)), with: .color(color))
                    }

                    TooltipBadge(text: "\(selPt.label)  \(valueFormat(selPt.y))")
                        .position(x: min(max(65, px(selPt)), max(65, geo.size.width - 65)), y: 12)
                }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { val in
                            let targetX = minX + Double((val.location.x - leftPad) / w) * (maxX - minX)
                            if let idx = points.indices.min(by: { abs(points[$0].x - targetX) < abs(points[$1].x - targetX) }) {
                                selected = idx
                            }
                        }
                )
            }
            .frame(height: height)
        }
    }
}

// MARK: - ProfileChartView (Altitude / Speed with shaded bands & live map scrub callback)

public struct ProfileChartView: View {
    @Environment(\.skiPalette) private var p
    let series: ProfileSeries
    let bands: [ProfileBand]
    let height: CGFloat
    let unit: String
    let lineColor: Color?
    let timeLabel: (Int64) -> String
    let selectedBand: Int?
    let onCursor: (Int64?) -> Void

    @State private var cursorIdx: Int? = nil

    public init(
        series: ProfileSeries,
        bands: [ProfileBand] = [],
        height: CGFloat = 190,
        unit: String,
        lineColor: Color? = nil,
        timeLabel: @escaping (Int64) -> String,
        selectedBand: Int? = nil,
        onCursor: @escaping (Int64?) -> Void = { _ in }
    ) {
        self.series = series
        self.bands = bands
        self.height = height
        self.unit = unit
        self.lineColor = lineColor
        self.timeLabel = timeLabel
        self.selectedBand = selectedBand
        self.onCursor = onCursor
    }

    public var body: some View {
        if series.count < 2 {
            Text("No data")
                .font(.system(size: 13))
                .foregroundColor(p.onSurfaceVariant)
                .frame(maxWidth: .infinity, minHeight: height)
        } else {
            let color = lineColor ?? p.onSurface
            let minV = series.values.min() ?? 0
            let maxV = series.values.max() ?? 1
            let span = max(maxV - minV, 1.0)
            let step = ChartMath.niceCeil(span) / 3.0
            let lo = floor((minV - span * 0.05) / step) * step
            let hi = max(ceil((maxV + span * 0.05) / step) * step, lo + step)
            let t0 = series.times.first ?? 0
            let t1 = series.times.last ?? 1
            let leftPad: CGFloat = 44
            let rightPad: CGFloat = 8
            let topPad: CGFloat = 26
            let bottomPad: CGFloat = 18

            GeometryReader { geo in
                let w = max(1, geo.size.width - leftPad - rightPad)
                let h = max(1, geo.size.height - topPad - bottomPad)
                let px: (Int64) -> CGFloat = { time in
                    leftPad + CGFloat(Double(time - t0) / Double(max(1, t1 - t0))) * w
                }
                let py: (Double) -> CGFloat = { v in
                    topPad + h * CGFloat(1.0 - (v - lo) / (hi - lo))
                }

                ZStack(alignment: .topLeading) {
                    Canvas { ctx, size in
                        for bnd in bands {
                            let x0 = px(max(bnd.startTime, t0))
                            let x1 = px(min(bnd.endTime, t1))
                            if x1 > x0 {
                                let alpha = (bnd.id == selectedBand) ? 0.38 : 0.16
                                ctx.fill(Path(CGRect(x: x0, y: topPad, width: x1 - x0, height: h)), with: .color(bnd.color.opacity(alpha)))
                            }
                        }

                        var v = lo
                        var guardCount = 0
                        while v <= hi + 1e-6 && guardCount < 8 {
                            let y = py(v)
                            var gl = Path()
                            gl.move(to: CGPoint(x: leftPad, y: y))
                            gl.addLine(to: CGPoint(x: size.width - rightPad, y: y))
                            ctx.stroke(gl, with: .color(p.outlineVariant.opacity(0.6)), lineWidth: 1)
                            ctx.draw(Text(ChartMath.compact(v)).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: leftPad - 4, y: y), anchor: .trailing)
                            v += step
                            guardCount += 1
                        }

                        ctx.draw(Text(unit).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: 2, y: 10), anchor: .leading)
                        ctx.draw(Text(timeLabel(t0)).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: leftPad, y: size.height - 8), anchor: .leading)
                        ctx.draw(Text(timeLabel(t1)).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: size.width - rightPad, y: size.height - 8), anchor: .trailing)

                        var path = Path()
                        for i in 0..<series.count {
                            let pt = CGPoint(x: px(series.times[i]), y: py(series.values[i]))
                            if i == 0 { path.move(to: pt) } else { path.addLine(to: pt) }
                        }
                        ctx.stroke(path, with: .color(color), style: StrokeStyle(lineWidth: 1.8, lineCap: .round, lineJoin: .round))

                        if let ci = cursorIdx, ci >= 0 && ci < series.count {
                            let cx = px(series.times[ci])
                            let cy = py(series.values[ci])
                            var guide = Path()
                            guide.move(to: CGPoint(x: cx, y: topPad))
                            guide.addLine(to: CGPoint(x: cx, y: topPad + h))
                            ctx.stroke(guide, with: .color(color.opacity(0.45)), lineWidth: 1)
                            ctx.fill(Path(ellipseIn: CGRect(x: cx - 4, y: cy - 4, width: 8, height: 8)), with: .color(color))
                        }
                    }

                    if let ci = cursorIdx, ci >= 0 && ci < series.count {
                        let cx = px(series.times[ci])
                        TooltipBadge(text: "\(timeLabel(series.times[ci]))  \(ChartMath.compactValue(series.values[ci])) \(unit)")
                            .position(x: min(max(70, cx), max(70, geo.size.width - 70)), y: 12)
                    }
                }
                .contentShape(Rectangle())
                .gesture(
                    DragGesture(minimumDistance: 0)
                        .onChanged { val in
                            let frac = max(0.0, min(1.0, Double((val.location.x - leftPad) / w)))
                            let targetTime = t0 + Int64(frac * Double(t1 - t0))
                            var best = 0
                            var bestD = Int64.max
                            for i in 0..<series.count {
                                let d = abs(series.times[i] - targetTime)
                                if d < bestD { bestD = d; best = i }
                            }
                            cursorIdx = best
                            onCursor(series.times[best])
                        }
                        .onEnded { _ in
                            cursorIdx = nil
                            onCursor(nil)
                        }
                )
            }
            .frame(height: height)
        }
    }
}

// MARK: - SeriesChartView (Multi-series Fast Lap comparison chart)

public struct SeriesChartView: View {
    @Environment(\.skiPalette) private var p
    let series: [ChartSeries]
    let height: CGFloat
    let xUnit: String
    let yUnit: String
    let zeroLine: Bool

    @State private var cursorX: Double? = nil

    public init(series: [ChartSeries], height: CGFloat = 210, xUnit: String, yUnit: String, zeroLine: Bool = false) {
        self.series = series
        self.height = height
        self.xUnit = xUnit
        self.yUnit = yUnit
        self.zeroLine = zeroLine
    }

    public var body: some View {
        let usable = series.filter { $0.x.count >= 2 && $0.y.contains(where: { !$0.isNaN }) }
        if usable.isEmpty {
            Text("Nothing recorded for this")
                .font(.system(size: 13))
                .foregroundColor(p.onSurfaceVariant)
                .frame(maxWidth: .infinity, minHeight: height)
        } else {
            let maxX = max(1e-6, usable.compactMap { $0.x.last }.max() ?? 1.0)
            let allY = usable.flatMap { $0.y.filter { !$0.isNaN } }
            let rawMinY = min(zeroLine ? 0.0 : Double.greatestFiniteMagnitude, allY.min() ?? 0.0)
            let rawMaxY = max(zeroLine ? 0.0 : -Double.greatestFiniteMagnitude, allY.max() ?? 1.0)
            let span = max(rawMaxY - rawMinY, 1e-6)
            let step = ChartMath.niceCeil(span) / 3.0
            let rawLo = floor((rawMinY - span * 0.04) / step) * step
            let lo = (rawMinY >= 0.0 && rawLo < 0.0) ? 0.0 : rawLo
            let hi = max(ceil((rawMaxY + span * 0.04) / step) * step, lo + step)
            let leftPad: CGFloat = 44
            let rightPad: CGFloat = 8
            let topPad: CGFloat = 26
            let bottomPad: CGFloat = 18

            VStack(alignment: .leading, spacing: 6) {
                GeometryReader { geo in
                    let w = max(1, geo.size.width - leftPad - rightPad)
                    let h = max(1, geo.size.height - topPad - bottomPad)
                    let px: (Double) -> CGFloat = { xv in leftPad + CGFloat(xv / maxX) * w }
                    let py: (Double) -> CGFloat = { v in topPad + h * CGFloat(1.0 - (v - lo) / (hi - lo)) }

                    ZStack(alignment: .topLeading) {
                        Canvas { ctx, size in
                            var v = lo
                            var g = 0
                            while v <= hi + 1e-9 && g < 8 {
                                let y = py(v)
                                var line = Path()
                                line.move(to: CGPoint(x: leftPad, y: y))
                                line.addLine(to: CGPoint(x: size.width - rightPad, y: y))
                                ctx.stroke(line, with: .color(p.outlineVariant.opacity(0.6)), lineWidth: 1)
                                let fmt = step >= 1.0 ? String(format: "%.0f", v) : (step >= 0.1 ? String(format: "%.1f", v) : String(format: "%.2f", v))
                                ctx.draw(Text(fmt).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: leftPad - 4, y: y), anchor: .trailing)
                                v += step
                                g += 1
                            }

                            if zeroLine {
                                let y0 = py(0)
                                var z = Path()
                                z.move(to: CGPoint(x: leftPad, y: y0))
                                z.addLine(to: CGPoint(x: size.width - rightPad, y: y0))
                                ctx.stroke(z, with: .color(p.onSurfaceVariant), lineWidth: 1.5)
                            }

                            ctx.draw(Text(yUnit).font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: 2, y: 10), anchor: .leading)
                            ctx.draw(Text("0").font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: leftPad, y: size.height - 8), anchor: .leading)
                            ctx.draw(Text("\(ChartMath.compactValue(maxX)) \(xUnit)").font(.system(size: 10)).foregroundColor(p.onSurfaceVariant), at: CGPoint(x: size.width - rightPad, y: size.height - 8), anchor: .trailing)

                            for s in usable {
                                var path = Path()
                                var pen = false
                                for i in s.x.indices {
                                    let yy = s.y[i]
                                    if yy.isNaN { pen = false; continue }
                                    let pt = CGPoint(x: px(s.x[i]), y: py(yy))
                                    if !pen { path.move(to: pt); pen = true } else { path.addLine(to: pt) }
                                }
                                let style = StrokeStyle(lineWidth: s.dashed ? 1.6 : 2.4, lineCap: .round, lineJoin: .round, dash: s.dashed ? [8, 5] : [])
                                ctx.stroke(path, with: .color(s.color), style: style)
                            }

                            if let cxVal = cursorX {
                                let cx = px(cxVal)
                                var guide = Path()
                                guide.move(to: CGPoint(x: cx, y: topPad))
                                guide.addLine(to: CGPoint(x: cx, y: topPad + h))
                                ctx.stroke(guide, with: .color(p.onSurfaceVariant.opacity(0.5)), lineWidth: 1)
                                for s in usable {
                                    let yv = s.value(at: cxVal)
                                    if !yv.isNaN {
                                        let cy = py(yv)
                                        ctx.fill(Path(ellipseIn: CGRect(x: cx - 4, y: cy - 4, width: 8, height: 8)), with: .color(s.color))
                                    }
                                }
                            }
                        }

                        if let cxVal = cursorX {
                            let parts = usable.compactMap { s -> String? in
                                let yv = s.value(at: cxVal)
                                return yv.isNaN ? nil : "\(s.name) \(ChartMath.compactValue(yv))"
                            }
                            let label = "\(ChartMath.compactValue(cxVal)) \(xUnit)  " + parts.joined(separator: "  ")
                            TooltipBadge(text: label)
                                .position(x: min(max(90, px(cxVal)), max(90, geo.size.width - 90)), y: 12)
                        }
                    }
                    .contentShape(Rectangle())
                    .gesture(
                        DragGesture(minimumDistance: 0)
                            .onChanged { val in
                                let frac = max(0.0, min(1.0, Double((val.location.x - leftPad) / w)))
                                cursorX = frac * maxX
                            }
                    )
                }
                .frame(height: height)

                if usable.count > 1 {
                    HStack(spacing: 14) {
                        ForEach(usable) { s in
                            HStack(spacing: 5) {
                                Circle().fill(s.color).frame(width: 9, height: 9)
                                Text(s.name).font(.system(size: 11)).foregroundColor(p.onSurfaceVariant)
                            }
                        }
                    }
                }
            }
        }
    }
}

private struct TooltipBadge: View {
    @Environment(\.skiPalette) private var p
    let text: String

    var body: some View {
        Text(text)
            .font(.system(size: 11, weight: .medium).monospacedDigit())
            .foregroundColor(p.inverseOnSurface)
            .padding(.horizontal, 8)
            .padding(.vertical, 4)
            .background(p.inverseSurface)
            .clipShape(RoundedRectangle(cornerRadius: 7, style: .continuous))
            .lineLimit(1)
    }
}
