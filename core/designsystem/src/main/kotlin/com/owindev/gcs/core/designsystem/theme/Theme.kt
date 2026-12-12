package com.owindev.gcs.core.designsystem.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf

internal val NightColorScheme = darkColorScheme(
    primary = Cyan,
    onPrimary = Night1,
    primaryContainer = CyanContainer,
    onPrimaryContainer = CyanLight,
    secondary = TextSecondary,
    onSecondary = Night1,
    secondaryContainer = CyanContainer,
    onSecondaryContainer = CyanLight,
    background = Night0,
    onBackground = TextPrimary,
    surface = Night1,
    onSurface = TextPrimary,
    surfaceVariant = Night4,
    onSurfaceVariant = TextMuted,
    surfaceContainerLowest = Night0,
    surfaceContainerLow = Night2,
    surfaceContainer = Night3,
    surfaceContainerHigh = Night4,
    surfaceContainerHighest = Night5,
    outline = LineStrong,
    outlineVariant = Line,
    error = Red,
    onError = Night1,
    errorContainer = RedContainer,
    onErrorContainer = RedLight,
)

internal val DayColorScheme = lightColorScheme(
    primary = DayCyan,
    onPrimary = Day1,
    primaryContainer = DayCyanContainer,
    onPrimaryContainer = DayCyanDark,
    secondary = DayTextSecondary,
    onSecondary = Day1,
    secondaryContainer = DayCyanContainer,
    onSecondaryContainer = DayCyanDark,
    background = Day0,
    onBackground = DayTextPrimary,
    surface = Day1,
    onSurface = DayTextPrimary,
    surfaceVariant = Day4,
    onSurfaceVariant = DayTextMuted,
    surfaceContainerLowest = Day1,
    surfaceContainerLow = Day2,
    surfaceContainer = Day3,
    surfaceContainerHigh = Day4,
    surfaceContainerHighest = Day5,
    outline = DayLineStrong,
    outlineVariant = DayLine,
    error = DayRed,
    onError = Day1,
    errorContainer = DayRedContainer,
    onErrorContainer = DayRedDark,
)

/** The two palettes the operator can choose between (REQ-030): night by default, high-contrast day outdoors. */
enum class GcsPalette {
    NIGHT,
    DAY,
}

private val LocalGcsPalette = staticCompositionLocalOf { GcsPalette.NIGHT }
private val LocalGcsColors = staticCompositionLocalOf { NightGcsColors }
private val LocalTelemetryTypography = staticCompositionLocalOf { GcsTelemetryTypography }
private val LocalGcsSizes = staticCompositionLocalOf { DefaultGcsSizes }
private val LocalGcsSpacing = staticCompositionLocalOf { DefaultGcsSpacing }

/**
 * GCS theme: the night or the high-contrast day [palette] (REQ-030), Barlow / Barlow Condensed / IBM Plex Mono and
 * large controls. Both palettes give every semantic token the same meaning.
 */
@Composable
fun GcsTheme(palette: GcsPalette = GcsPalette.NIGHT, content: @Composable () -> Unit) {
    CompositionLocalProvider(
        LocalGcsPalette provides palette,
        LocalGcsColors provides if (palette == GcsPalette.DAY) DayGcsColors else NightGcsColors,
        LocalTelemetryTypography provides GcsTelemetryTypography,
        LocalGcsSizes provides DefaultGcsSizes,
        LocalGcsSpacing provides DefaultGcsSpacing,
    ) {
        MaterialTheme(
            colorScheme = if (palette == GcsPalette.DAY) DayColorScheme else NightColorScheme,
            typography = GcsTypography,
            content = content,
        )
    }
}

/**
 * The theme in use with the phone boards' smaller type and tighter spacing while [enabled], for a compact window:
 * colours and touch targets stay as they are (REQ-007).
 */
@Composable
fun GcsCompact(enabled: Boolean, content: @Composable () -> Unit) {
    if (!enabled) {
        content()
        return
    }
    CompositionLocalProvider(
        LocalTelemetryTypography provides CompactTelemetryTypography,
        LocalGcsSpacing provides CompactGcsSpacing,
    ) {
        MaterialTheme(
            colorScheme = MaterialTheme.colorScheme,
            typography = CompactGcsTypography,
            content = content,
        )
    }
}

/** GCS-specific tokens on top of [MaterialTheme]. */
object GcsTheme {
    /**
     * The palette the theme is drawn in: whatever else follows the palette (the theme switch's words, the map's style)
     * reads it here, so it can never disagree with the colours on screen.
     */
    val palette: GcsPalette
        @Composable
        @ReadOnlyComposable
        get() = LocalGcsPalette.current

    val colors: GcsColors
        @Composable
        @ReadOnlyComposable
        get() = LocalGcsColors.current

    val telemetryTypography: TelemetryTypography
        @Composable
        @ReadOnlyComposable
        get() = LocalTelemetryTypography.current

    val sizes: GcsSizes
        @Composable
        @ReadOnlyComposable
        get() = LocalGcsSizes.current

    val spacing: GcsSpacing
        @Composable
        @ReadOnlyComposable
        get() = LocalGcsSpacing.current
}
