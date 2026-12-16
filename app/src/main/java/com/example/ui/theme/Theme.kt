package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val StreamXupDarkColorScheme = darkColorScheme(
    primary = StudioCobaltLight,
    onPrimary = Color(0xFF081226),
    primaryContainer = Color(0xFF172C54),
    onPrimaryContainer = Color(0xFFDBEAFE),
    secondary = SignalEmerald,
    onSecondary = Color(0xFF042218),
    secondaryContainer = SignalEmeraldContainer,
    onSecondaryContainer = Color(0xFFA7F3D0),
    tertiary = ThermalAmber,
    onTertiary = Color(0xFF261802),
    tertiaryContainer = ThermalAmberContainer,
    onTertiaryContainer = Color(0xFFFDE68A),
    error = BroadcastCrimson,
    onError = Color.White,
    errorContainer = BroadcastCrimsonContainer,
    onErrorContainer = Color(0xFFFECDD3),
    background = StudioDarkBackground,
    onBackground = StudioDarkOnSurface,
    surface = StudioDarkSurface,
    onSurface = StudioDarkOnSurface,
    surfaceVariant = StudioDarkSurfaceContainer,
    onSurfaceVariant = StudioDarkOnSurfaceVariant,
    surfaceContainerLowest = StudioDarkBackground,
    surfaceContainerLow = StudioDarkSurface,
    surfaceContainer = StudioDarkSurfaceContainer,
    surfaceContainerHigh = StudioDarkSurfaceHigh,
    outline = StudioDarkOutline,
    outlineVariant = StudioDarkOutline
)

private val StreamXupLightColorScheme = lightColorScheme(
    primary = StudioCobalt,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDBEAFE),
    onPrimaryContainer = Color(0xFF1E3A8A),
    secondary = SignalEmerald,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD1FAE5),
    onSecondaryContainer = Color(0xFF065F46),
    tertiary = ThermalAmber,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFEF3C7),
    onTertiaryContainer = Color(0xFF92400E),
    error = BroadcastCrimson,
    onError = Color.White,
    errorContainer = BroadcastCrimsonLightContainer,
    onErrorContainer = Color(0xFF881337),
    background = StudioLightBackground,
    onBackground = StudioLightOnSurface,
    surface = StudioLightSurface,
    onSurface = StudioLightOnSurface,
    surfaceVariant = StudioLightSurfaceContainer,
    onSurfaceVariant = StudioLightOnSurfaceVariant,
    surfaceContainerLowest = StudioLightSurface,
    surfaceContainerLow = StudioLightBackground,
    surfaceContainer = StudioLightSurfaceContainer,
    surfaceContainerHigh = StudioLightSurfaceHigh,
    outline = StudioLightOutline,
    outlineVariant = StudioLightOutline
)

val StreamXupShapes = Shapes(
    extraSmall = RoundedCornerShape(6.dp),
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(18.dp),
    extraLarge = RoundedCornerShape(24.dp)
)

@Composable
fun StreamXupTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val colorScheme = if (darkTheme) StreamXupDarkColorScheme else StreamXupLightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = StreamXupTypography,
        shapes = StreamXupShapes,
        content = content
    )
}
