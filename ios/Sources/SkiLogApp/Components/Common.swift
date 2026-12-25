import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

// MARK: - Formatting helpers (mirroring Android Fmt)

public enum Fmt {
    /// Making a formatter is slow, and the live screen and the lists need many. Only used on the main thread.
    private static var formatters: [String: DateFormatter] = [:]

    private static func formatter(_ kind: String, _ timeZone: TimeZone, _ setUp: (DateFormatter) -> Void) -> DateFormatter {
        let key = kind + timeZone.identifier
        if let known = formatters[key] { return known }
        let df = DateFormatter()
        df.timeZone = timeZone
        setUp(df)
        formatters[key] = df
        return df
    }

    private static func date(ms: Int64) -> Date { Date(timeIntervalSince1970: Double(ms) / 1000.0) }

    public static func date(_ ms: Int64, timeZone: TimeZone = .current) -> String {
        formatter("date", timeZone) { $0.dateStyle = .medium; $0.timeStyle = .none }.string(from: date(ms: ms))
    }

    public static func time(_ ms: Int64, timeZone: TimeZone = .current) -> String {
        formatter("time", timeZone) { $0.dateStyle = .none; $0.timeStyle = .short }.string(from: date(ms: ms))
    }

    public static func fullDate(_ date: Date, timeZone: TimeZone = .current) -> String {
        formatter("full", timeZone) { $0.dateStyle = .full; $0.timeStyle = .none }.string(from: date)
    }

    public static func shortDay(_ date: Date, timeZone: TimeZone = .current) -> String {
        formatter("day", timeZone) { $0.setLocalizedDateFormatFromTemplate("MMM d") }.string(from: date)
    }

    public static func month(_ date: Date, timeZone: TimeZone = .current) -> String {
        formatter("month", timeZone) { $0.setLocalizedDateFormatFromTemplate("MMM") }.string(from: date).uppercased()
    }

    public static func dayOfMonth(_ date: Date, timeZone: TimeZone = .current) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        return "\(cal.component(.day, from: date))"
    }

    /// As text, because a number inside a `Text` gets a separator: "2,026".
    public static func year(_ date: Date, timeZone: TimeZone = .current) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        return String(cal.component(.year, from: date))
    }

    public static func weekdayYear(_ date: Date, timeZone: TimeZone = .current) -> String {
        let df = DateFormatter()
        df.dateFormat = "EEE, MMM d, yyyy"
        df.timeZone = timeZone
        return df.string(from: date)
    }

    public static func dateTime(_ ms: Int64, timeZone: TimeZone = .current) -> String {
        "\(date(ms, timeZone: timeZone)) \(time(ms, timeZone: timeZone))"
    }

    public static func relativeDay(_ date: Date, timeZone: TimeZone = .current) -> String {
        var cal = Calendar(identifier: .gregorian)
        cal.timeZone = timeZone
        if cal.isDateInToday(date) { return "Today" }
        if cal.isDateInYesterday(date) { return "Yesterday" }
        return weekdayYear(date, timeZone: timeZone)
    }

    public static func count(_ n: Int, _ noun: String) -> String {
        "\(n) \(noun)\(n == 1 ? "" : "s")"
    }
}

/// Keeps the last result of something slow that a view needs each time it is drawn.
final class Memo<Key: Equatable, Value> {
    private var key: Key?
    private var value: Value?

    func callAsFunction(_ key: Key, _ make: () -> Value) -> Value {
        if let value, self.key == key { return value }
        let made = make()
        self.key = key
        value = made
        return made
    }
}

public enum Keyboard {
    public static func close() {
        UIApplication.shared.sendAction(#selector(UIResponder.resignFirstResponder), to: nil, from: nil, for: nil)
    }
}

// MARK: - Flat Tinted AppCard (18pt radius, no outline) & HeroCard (24pt primaryContainer)

public struct AppCard<Content: View>: View {
    @Environment(\.skiPalette) private var p
    let radius: CGFloat
    let color: Color?
    let content: () -> Content

    public init(radius: CGFloat = 18, color: Color? = nil, @ViewBuilder content: @escaping () -> Content) {
        self.radius = radius
        self.color = color
        self.content = content
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            content()
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(color ?? p.surfaceContainer)
        .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
    }
}

public struct SectionTitle: View {
    @Environment(\.skiPalette) private var p
    let text: String

    public init(_ text: String) {
        self.text = text
    }

    public var body: some View {
        Text(text)
            .font(.system(size: 16, weight: .semibold))
            .foregroundColor(p.onSurface)
            .padding(.top, 14)
            .padding(.bottom, 4)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

// MARK: - Pill capsule (16% tint bg + bold text)

public struct Pill: View {
    let text: String
    let color: Color

    public init(_ text: String, color: Color) {
        self.text = text
        self.color = color
    }

    public var body: some View {
        Text(text)
            .font(.system(size: 12, weight: .semibold))
            .foregroundColor(color)
            .padding(.horizontal, 10)
            .padding(.vertical, 4)
            .background(color.opacity(0.16))
            .clipShape(Capsule())
    }
}

// MARK: - v1.1.6 Equal-Height StatGrid (SwiftUI Layout protocol)

/// Tiles arranged in `columns` per row, all identical width AND identical height (the height of the tallest tile
/// across the entire grid — e.g. tiles with a `sub` line and tiles without have the exact same height).
public struct EqualHeightGridLayout: Layout {
    public let columns: Int
    public let spacing: CGFloat

    public init(columns: Int = 2, spacing: CGFloat = 10) {
        self.columns = max(1, columns)
        self.spacing = spacing
    }

    public func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        guard !subviews.isEmpty else { return .zero }
        let totalWidth = proposal.width ?? 320
        let cellWidth = max(0, (totalWidth - spacing * CGFloat(columns - 1)) / CGFloat(columns))
        let maxCellHeight = subviews.map { $0.sizeThatFits(ProposedViewSize(width: cellWidth, height: nil)).height }.max() ?? 0
        let rows = (subviews.count + columns - 1) / columns
        let totalHeight = CGFloat(rows) * maxCellHeight + CGFloat(max(0, rows - 1)) * spacing
        return CGSize(width: totalWidth, height: totalHeight)
    }

    public func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        guard !subviews.isEmpty else { return }
        let cellWidth = max(0, (bounds.width - spacing * CGFloat(columns - 1)) / CGFloat(columns))
        let maxCellHeight = subviews.map { $0.sizeThatFits(ProposedViewSize(width: cellWidth, height: nil)).height }.max() ?? 0
        let fixedProposal = ProposedViewSize(width: cellWidth, height: maxCellHeight)

        for (i, subview) in subviews.enumerated() {
            let col = i % columns
            let row = i / columns
            let x = bounds.minX + CGFloat(col) * (cellWidth + spacing)
            let y = bounds.minY + CGFloat(row) * (maxCellHeight + spacing)
            subview.place(at: CGPoint(x: x, y: y), anchor: .topLeading, proposal: fixedProposal)
        }
    }
}

public struct StatGrid<Content: View>: View {
    let columns: Int
    let spacing: CGFloat
    let content: () -> Content

    public init(columns: Int = 2, spacing: CGFloat = 10, @ViewBuilder content: @escaping () -> Content) {
        self.columns = columns
        self.spacing = spacing
        self.content = content
    }

    public var body: some View {
        EqualHeightGridLayout(columns: columns, spacing: spacing) {
            content()
        }
    }
}

public struct StatTile: View {
    @Environment(\.skiPalette) private var p
    let label: String
    let value: String
    let sub: String?
    let accent: Color?
    let compact: Bool
    let action: (() -> Void)?

    public init(
        _ label: String,
        value: String,
        sub: String? = nil,
        accent: Color? = nil,
        compact: Bool = false,
        action: (() -> Void)? = nil
    ) {
        self.label = label
        self.value = value
        self.sub = sub
        self.accent = accent
        self.compact = compact
        self.action = action
    }

    public var body: some View {
        let inner = VStack(alignment: .leading, spacing: 2) {
            HStack(spacing: 4) {
                Text(label)
                    .font(.system(size: compact ? 11 : 12, weight: .medium))
                    .foregroundColor(p.onSurfaceVariant)
                    .lineLimit(1)
                Spacer(minLength: 0)
                if action != nil {
                    Image(systemName: "chevron.right")
                        .font(.system(size: compact ? 10 : 11, weight: .semibold))
                        .foregroundColor(p.onSurfaceVariant)
                }
            }
            Text(value)
                .font(.system(size: compact ? 17 : 21, weight: .bold).monospacedDigit())
                .foregroundColor(accent ?? p.onSurface)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            if let sub, !sub.isEmpty {
                Text(sub)
                    .font(.system(size: 11))
                    .foregroundColor(p.onSurfaceVariant)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, compact ? 10 : 14)
        .padding(.vertical, compact ? 8 : 12)
        .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .topLeading)
        .background(p.surfaceContainer)
        .clipShape(RoundedRectangle(cornerRadius: compact ? 14 : 16, style: .continuous))

        if let action {
            Button(action: action) { inner }
                .buttonStyle(.plain)
        } else {
            inner
        }
    }
}

// MARK: - Rating Stars, Goal Bar, TimeSplit, EmptyState

public struct RatingStars: View {
    @Environment(\.skiPalette) private var p
    let rating: Int
    let size: CGFloat
    let onChange: ((Int) -> Void)?

    public init(rating: Int, size: CGFloat = 18, onChange: ((Int) -> Void)? = nil) {
        self.rating = rating
        self.size = size
        self.onChange = onChange
    }

    public var body: some View {
        HStack(spacing: 4) {
            ForEach(1...5, id: \.self) { i in
                let on = i <= rating
                Image(systemName: on ? "star.fill" : "star")
                    .font(.system(size: size))
                    .foregroundColor(on ? p.tertiary : p.outline)
                    .onTapGesture {
                        if let onChange {
                            onChange(rating == i ? 0 : i)
                        }
                    }
            }
        }
    }
}

public struct GoalBar: View {
    @Environment(\.skiPalette) private var p
    let title: String
    let fraction: Double
    let caption: String

    public init(title: String, fraction: Double, caption: String) {
        self.title = title
        self.fraction = fraction
        self.caption = caption
    }

    public var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            HStack {
                Text(title)
                    .font(.system(size: 13, weight: .medium))
                    .foregroundColor(p.onSurface)
                Spacer()
                Text(caption)
                    .font(.system(size: 12).monospacedDigit())
                    .foregroundColor(p.onSurfaceVariant)
            }
            GeometryReader { geo in
                ZStack(alignment: .leading) {
                    Capsule().fill(p.surfaceVariant)
                    Capsule()
                        .fill(fraction >= 1.0 ? p.good : p.primary)
                        .frame(width: max(0, geo.size.width * min(1.0, max(0.0, fraction))))
                }
            }
            .frame(height: 8)
        }
    }
}

public struct TimeSplitBar: View {
    @Environment(\.skiPalette) private var p
    let runMs: Int64
    let liftMs: Int64
    let restMs: Int64
    let elapsedMs: Int64

    public var body: some View {
        let total = Double(max(1, runMs + liftMs + restMs))
        let denom = max(1, elapsedMs)
        VStack(alignment: .leading, spacing: 6) {
            GeometryReader { geo in
                HStack(spacing: 0) {
                    if runMs > 0 {
                        Rectangle().fill(p.run).frame(width: geo.size.width * (Double(runMs) / total))
                    }
                    if liftMs > 0 {
                        Rectangle().fill(p.lift).frame(width: geo.size.width * (Double(liftMs) / total))
                    }
                    if restMs > 0 {
                        Rectangle().fill(p.rest.opacity(0.5)).frame(width: geo.size.width * (Double(restMs) / total))
                    }
                }
            }
            .frame(height: 12)
            .clipShape(RoundedRectangle(cornerRadius: 6, style: .continuous))

            HStack(spacing: 12) {
                legendItem("Skiing", ms: runMs, color: p.run, denom: denom)
                legendItem("Lifts", ms: liftMs, color: p.lift, denom: denom)
                legendItem("Resting", ms: restMs, color: p.rest, denom: denom)
            }
        }
    }

    private func legendItem(_ label: String, ms: Int64, color: Color, denom: Int64) -> some View {
        HStack(spacing: 4) {
            Circle().fill(color).frame(width: 8, height: 8)
            let pct = denom > 0 ? Int(ms * 100 / denom) : 0
            Text("\(label) \(Units.duration(ms: ms)) (\(pct)%)")
                .font(.system(size: 11).monospacedDigit())
                .foregroundColor(p.onSurfaceVariant)
                .lineLimit(1)
                .minimumScaleFactor(0.8)
        }
    }
}

public struct EmptyStateView: View {
    @Environment(\.skiPalette) private var p
    let icon: String
    let title: String
    let bodyText: String

    public init(icon: String, title: String, body: String) {
        self.icon = icon
        self.title = title
        self.bodyText = body
    }

    public var body: some View {
        VStack(spacing: 10) {
            Image(systemName: icon)
                .font(.system(size: 44))
                .foregroundColor(p.outline)
            Text(title)
                .font(.system(size: 17, weight: .semibold))
                .foregroundColor(p.onSurface)
                .multilineTextAlignment(.center)
            Text(bodyText)
                .font(.system(size: 14))
                .foregroundColor(p.onSurfaceVariant)
                .multilineTextAlignment(.center)
        }
        .padding(32)
        .frame(maxWidth: .infinity)
    }
}

// MARK: - Compact Flow Layout (iOS 16+) for Condition Pills & Lap Chips

public struct FlowChipsLayout: Layout {
    public var spacing: CGFloat = 6

    public init(spacing: CGFloat = 6) {
        self.spacing = spacing
    }

    public func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let maxW = proposal.width ?? 320
        var x: CGFloat = 0
        var y: CGFloat = 0
        var rowH: CGFloat = 0
        for s in subviews {
            let sz = s.sizeThatFits(.unspecified)
            if x > 0 && x + sz.width > maxW {
                x = 0
                y += rowH + spacing
                rowH = 0
            }
            x += sz.width + spacing
            rowH = max(rowH, sz.height)
        }
        return CGSize(width: maxW, height: y + rowH)
    }

    public func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var x = bounds.minX
        var y = bounds.minY
        var rowH: CGFloat = 0
        for s in subviews {
            let sz = s.sizeThatFits(.unspecified)
            if x > bounds.minX && x + sz.width > bounds.maxX {
                x = bounds.minX
                y += rowH + spacing
                rowH = 0
            }
            s.place(at: CGPoint(x: x, y: y), anchor: .topLeading, proposal: ProposedViewSize(sz))
            x += sz.width + spacing
            rowH = max(rowH, sz.height)
        }
    }
}

public struct FilterChipButton: View {
    @Environment(\.skiPalette) private var p
    let label: String
    let selected: Bool
    let action: () -> Void

    public init(_ label: String, selected: Bool, action: @escaping () -> Void) {
        self.label = label
        self.selected = selected
        self.action = action
    }

    public var body: some View {
        Button(action: action) {
            Text(label)
                .font(.system(size: 13, weight: selected ? .semibold : .medium))
                .foregroundColor(selected ? p.onPrimaryContainer : p.onSurfaceVariant)
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background(selected ? p.primaryContainer : p.surfaceContainer)
                .clipShape(RoundedRectangle(cornerRadius: 10, style: .continuous))
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(selected ? .isSelected : [])
    }
}


extension View {
    /// Follows a finger across a chart. A drag up or down still scrolls the page.
    func scrubbing(_ moved: @escaping (CGFloat) -> Void, ended: @escaping () -> Void = {}) -> some View {
        contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 15)
                    .onChanged { moved($0.location.x) }
                    .onEnded { _ in ended() }
            )
            .simultaneousGesture(SpatialTapGesture().onEnded { moved($0.location.x) })
    }
}

public extension View {
    @ViewBuilder
    func compatNavigationDestination<V: Hashable, D: View>(
        item: Binding<V?>,
        @ViewBuilder destination: @escaping (V) -> D
    ) -> some View {
        let isPresented = Binding<Bool>(
            get: { item.wrappedValue != nil },
            set: { if !$0 { item.wrappedValue = nil } }
        )
        self.navigationDestination(isPresented: isPresented) {
            if let value = item.wrappedValue {
                destination(value)
            }
        }
    }
}
