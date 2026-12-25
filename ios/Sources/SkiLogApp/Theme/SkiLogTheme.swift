import SwiftUI
#if canImport(SkiLogKit)
import SkiLogKit
#endif

public struct SkiLogPalette: Equatable {
    public let primary: Color
    public let onPrimary: Color
    public let primaryContainer: Color
    public let onPrimaryContainer: Color
    public let secondary: Color
    public let onSecondary: Color
    public let secondaryContainer: Color
    public let onSecondaryContainer: Color
    public let tertiary: Color
    public let onTertiary: Color
    public let tertiaryContainer: Color
    public let onTertiaryContainer: Color
    public let background: Color
    public let onBackground: Color
    public let surface: Color
    public let onSurface: Color
    public let surfaceVariant: Color
    public let onSurfaceVariant: Color
    public let surfaceContainerLowest: Color
    public let surfaceContainerLow: Color
    public let surfaceContainer: Color
    public let surfaceContainerHigh: Color
    public let surfaceContainerHighest: Color
    public let outline: Color
    public let outlineVariant: Color
    public let error: Color
    public let onError: Color
    public let errorContainer: Color
    public let onErrorContainer: Color
    public let inverseSurface: Color
    public let inverseOnSurface: Color

    // Extra domain colors
    public let run: Color
    public let lift: Color
    public let climb: Color
    public let rest: Color
    public let good: Color
    public let warn: Color
    public let speedRamp: [Color]

    // Fixed map accent colors
    public let mapStart = Color(hex: 0x2E9E5B)
    public let mapEnd = Color(hex: 0xE5484D)
    public let mapScrubDot = Color(hex: 0x111827)
    public let mapGps = Color(hex: 0x2196F3)
    public let mapPhotoPin = Color(hex: 0xFF8F00)

    public func color(for type: SegmentType) -> Color {
        switch type {
        case .run: return run
        case .lift: return lift
        case .climb: return climb
        case .rest: return rest
        }
    }

    public static let light = SkiLogPalette(
        primary: Color(hex: 0x1565C0),
        onPrimary: .white,
        primaryContainer: Color(hex: 0xD6E6FB),
        onPrimaryContainer: Color(hex: 0x0A2A52),
        secondary: Color(hex: 0x0B7A75),
        onSecondary: .white,
        secondaryContainer: Color(hex: 0xCDEFEA),
        onSecondaryContainer: Color(hex: 0x00302D),
        tertiary: Color(hex: 0xC2570C),
        onTertiary: .white,
        tertiaryContainer: Color(hex: 0xFFE0CC),
        onTertiaryContainer: Color(hex: 0x3A1700),
        background: Color(hex: 0xF5F8FC),
        onBackground: Color(hex: 0x111B2A),
        surface: Color(hex: 0xF5F8FC),
        onSurface: Color(hex: 0x111B2A),
        surfaceVariant: Color(hex: 0xE3EAF3),
        onSurfaceVariant: Color(hex: 0x475467),
        surfaceContainerLowest: .white,
        surfaceContainerLow: Color(hex: 0xF9FBFD),
        surfaceContainer: Color(hex: 0xEFF3F9),
        surfaceContainerHigh: Color(hex: 0xE8EDF4),
        surfaceContainerHighest: Color(hex: 0xE1E7F0),
        outline: Color(hex: 0x8794A6),
        outlineVariant: Color(hex: 0xD3DBE7),
        error: Color(hex: 0xBA1A1A),
        onError: .white,
        errorContainer: Color(hex: 0xFFDAD6),
        onErrorContainer: Color(hex: 0x410002),
        inverseSurface: Color(hex: 0x1D2939),
        inverseOnSurface: Color(hex: 0xF5F8FC),
        run: Color(hex: 0x1565C0),
        lift: Color(hex: 0xD98A00),
        climb: Color(hex: 0x7B4FC4),
        rest: Color(hex: 0x8794A6),
        good: Color(hex: 0x2E9E5B),
        warn: Color(hex: 0xD97706),
        speedRamp: [Color(hex: 0x2B6CB0), Color(hex: 0x14A38F), Color(hex: 0xE0B100), Color(hex: 0xE5484D)]
    )

    public static let dark = SkiLogPalette(
        primary: Color(hex: 0x7DB8FF),
        onPrimary: Color(hex: 0x06284D),
        primaryContainer: Color(hex: 0x16477E),
        onPrimaryContainer: Color(hex: 0xD6E6FB),
        secondary: Color(hex: 0x5FD3C8),
        onSecondary: Color(hex: 0x00201E),
        secondaryContainer: Color(hex: 0x0B4E4A),
        onSecondaryContainer: Color(hex: 0xCDEFEA),
        tertiary: Color(hex: 0xFFA566),
        onTertiary: Color(hex: 0x3A1700),
        tertiaryContainer: Color(hex: 0x7A3500),
        onTertiaryContainer: Color(hex: 0xFFE0CC),
        background: Color(hex: 0x0A111C),
        onBackground: Color(hex: 0xE6ECF5),
        surface: Color(hex: 0x0A111C),
        onSurface: Color(hex: 0xE6ECF5),
        surfaceVariant: Color(hex: 0x1C2838),
        onSurfaceVariant: Color(hex: 0xA9B6C8),
        surfaceContainerLowest: Color(hex: 0x070C14),
        surfaceContainerLow: Color(hex: 0x0D1522),
        surfaceContainer: Color(hex: 0x121C2B),
        surfaceContainerHigh: Color(hex: 0x182436),
        surfaceContainerHighest: Color(hex: 0x1F2D42),
        outline: Color(hex: 0x6D7C91),
        outlineVariant: Color(hex: 0x263346),
        error: Color(hex: 0xFFB4AB),
        onError: Color(hex: 0x690005),
        errorContainer: Color(hex: 0x93000A),
        onErrorContainer: Color(hex: 0xFFDAD6),
        inverseSurface: Color(hex: 0xE6ECF5),
        inverseOnSurface: Color(hex: 0x111B2A),
        run: Color(hex: 0x7DB8FF),
        lift: Color(hex: 0xF2B63D),
        climb: Color(hex: 0xB491F2),
        rest: Color(hex: 0x6D7C91),
        good: Color(hex: 0x55C987),
        warn: Color(hex: 0xF2A33C),
        speedRamp: [Color(hex: 0x5B9BE0), Color(hex: 0x3DD6C0), Color(hex: 0xF5D547), Color(hex: 0xFF6B6B)]
    )

    public static func forScheme(_ scheme: ColorScheme) -> SkiLogPalette {
        scheme == .dark ? .dark : .light
    }
}

public extension Color {
    init(hex: UInt32, alpha: Double = 1.0) {
        let r = Double((hex >> 16) & 0xFF) / 255.0
        let g = Double((hex >> 8) & 0xFF) / 255.0
        let b = Double(hex & 0xFF) / 255.0
        self.init(.sRGB, red: r, green: g, blue: b, opacity: alpha)
    }

    static func lerp(from a: Color, to b: Color, t: Double) -> Color {
        let clamped = max(0.0, min(1.0, t))
        #if canImport(UIKit)
        let ua = UIColor(a)
        let ub = UIColor(b)
        var r1: CGFloat = 0, g1: CGFloat = 0, b1: CGFloat = 0, a1: CGFloat = 0
        var r2: CGFloat = 0, g2: CGFloat = 0, b2: CGFloat = 0, a2: CGFloat = 0
        ua.getRed(&r1, green: &g1, blue: &b1, alpha: &a1)
        ub.getRed(&r2, green: &g2, blue: &b2, alpha: &a2)
        return Color(
            .sRGB,
            red: Double(r1 + (r2 - r1) * clamped),
            green: Double(g1 + (g2 - g1) * clamped),
            blue: Double(b1 + (b2 - b1) * clamped),
            opacity: Double(a1 + (a2 - a1) * clamped)
        )
        #else
        return clamped < 0.5 ? a : b
        #endif
    }
}

private struct SkiLogPaletteKey: EnvironmentKey {
    static let defaultValue: SkiLogPalette = .light
}

public extension EnvironmentValues {
    var skiPalette: SkiLogPalette {
        get { self[SkiLogPaletteKey.self] }
        set { self[SkiLogPaletteKey.self] = newValue }
    }
}

public extension ThemeMode {
    var preferredColorScheme: ColorScheme? {
        switch self {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }
}

public struct SkiLogThemeModifier: ViewModifier {
    @Environment(\.colorScheme) private var systemScheme
    let mode: ThemeMode

    private var activeScheme: ColorScheme {
        mode.preferredColorScheme ?? systemScheme
    }

    public func body(content: Content) -> some View {
        let palette = SkiLogPalette.forScheme(activeScheme)
        content
            .environment(\.skiPalette, palette)
            .preferredColorScheme(mode.preferredColorScheme)
            .tint(palette.primary)
    }
}

public extension View {
    func skiLogTheme(_ mode: ThemeMode) -> some View {
        modifier(SkiLogThemeModifier(mode: mode))
    }
}
