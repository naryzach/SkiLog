package com.naryzach.skilog.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.naryzach.skilog.core.SegmentType
import com.naryzach.skilog.data.settings.ThemeMode

/** Colours that are not part of the Material scheme: what a run, a lift or a climb look like on charts and maps. */
data class ExtraColors(
    val run: Color,
    val lift: Color,
    val climb: Color,
    val rest: Color,
    val good: Color,
    val warn: Color,
    /** Slow to fast, for colouring a track by speed. */
    val speedRamp: List<Color>,
)

val LocalExtraColors = staticCompositionLocalOf {
    ExtraColors(Color(0xFF1565C0), Color(0xFFE59A12), Color(0xFF8E5BD0), Color(0xFF8794A6), Color(0xFF2E9E5B), Color(0xFFD97706), listOf(Color(0xFF2B6CB0), Color(0xFF18A999), Color(0xFFF2C94C), Color(0xFFE5484D)))
}

val MaterialTheme.extra: ExtraColors
    @Composable get() = LocalExtraColors.current

fun ExtraColors.forType(type: SegmentType): Color = when (type) {
    SegmentType.RUN -> run
    SegmentType.LIFT -> lift
    SegmentType.CLIMB -> climb
    SegmentType.REST -> rest
}

private val LightScheme = lightColorScheme(
    primary = Color(0xFF1565C0), onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E6FB), onPrimaryContainer = Color(0xFF0A2A52),
    secondary = Color(0xFF0B7A75), onSecondary = Color.White,
    secondaryContainer = Color(0xFFCDEFEA), onSecondaryContainer = Color(0xFF00302D),
    tertiary = Color(0xFFC2570C), onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE0CC), onTertiaryContainer = Color(0xFF3A1700),
    background = Color(0xFFF5F8FC), onBackground = Color(0xFF111B2A),
    surface = Color(0xFFF5F8FC), onSurface = Color(0xFF111B2A),
    surfaceVariant = Color(0xFFE3EAF3), onSurfaceVariant = Color(0xFF475467),
    surfaceContainerLowest = Color.White, surfaceContainerLow = Color(0xFFF9FBFD), surfaceContainer = Color(0xFFEFF3F9),
    surfaceContainerHigh = Color(0xFFE8EDF4), surfaceContainerHighest = Color(0xFFE1E7F0),
    outline = Color(0xFF8794A6), outlineVariant = Color(0xFFD3DBE7),
    error = Color(0xFFBA1A1A), errorContainer = Color(0xFFFFDAD6), onErrorContainer = Color(0xFF410002),
)

private val DarkScheme = darkColorScheme(
    primary = Color(0xFF7DB8FF), onPrimary = Color(0xFF06284D),
    primaryContainer = Color(0xFF16477E), onPrimaryContainer = Color(0xFFD6E6FB),
    secondary = Color(0xFF5FD3C8), onSecondary = Color(0xFF00201E),
    secondaryContainer = Color(0xFF0B4E4A), onSecondaryContainer = Color(0xFFCDEFEA),
    tertiary = Color(0xFFFFA566), onTertiary = Color(0xFF3A1700),
    tertiaryContainer = Color(0xFF7A3500), onTertiaryContainer = Color(0xFFFFE0CC),
    background = Color(0xFF0A111C), onBackground = Color(0xFFE6ECF5),
    surface = Color(0xFF0A111C), onSurface = Color(0xFFE6ECF5),
    surfaceVariant = Color(0xFF1C2838), onSurfaceVariant = Color(0xFFA9B6C8),
    surfaceContainerLowest = Color(0xFF070C14), surfaceContainerLow = Color(0xFF0D1522), surfaceContainer = Color(0xFF121C2B),
    surfaceContainerHigh = Color(0xFF182436), surfaceContainerHighest = Color(0xFF1F2D42),
    outline = Color(0xFF6D7C91), outlineVariant = Color(0xFF263346),
    error = Color(0xFFFFB4AB), errorContainer = Color(0xFF93000A), onErrorContainer = Color(0xFFFFDAD6),
)

private val LightExtra = ExtraColors(
    run = Color(0xFF1565C0), lift = Color(0xFFD98A00), climb = Color(0xFF7B4FC4), rest = Color(0xFF8794A6),
    good = Color(0xFF2E9E5B), warn = Color(0xFFD97706),
    speedRamp = listOf(Color(0xFF2B6CB0), Color(0xFF14A38F), Color(0xFFE0B100), Color(0xFFE5484D)),
)

private val DarkExtra = ExtraColors(
    run = Color(0xFF7DB8FF), lift = Color(0xFFF2B63D), climb = Color(0xFFB491F2), rest = Color(0xFF6D7C91),
    good = Color(0xFF55C987), warn = Color(0xFFF2A33C),
    speedRamp = listOf(Color(0xFF5B9BE0), Color(0xFF3DD6C0), Color(0xFFF5D547), Color(0xFFFF6B6B)),
)

@Composable
fun SkiLogTheme(mode: ThemeMode = ThemeMode.SYSTEM, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
        ThemeMode.LIGHT -> false
        ThemeMode.DARK -> true
    }
    val shapes = Shapes(
        extraSmall = RoundedCornerShape(6.dp), small = RoundedCornerShape(10.dp), medium = RoundedCornerShape(14.dp),
        large = RoundedCornerShape(18.dp), extraLarge = RoundedCornerShape(24.dp),
    )
    CompositionLocalProvider(LocalExtraColors provides (if (dark) DarkExtra else LightExtra)) {
        MaterialTheme(colorScheme = if (dark) DarkScheme else LightScheme, shapes = shapes, content = content)
    }
}
