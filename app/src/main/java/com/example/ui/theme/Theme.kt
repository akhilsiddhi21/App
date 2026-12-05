package com.example.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

private val DarkColors = darkColorScheme(
    primary = SignalAmber,
    onPrimary = SignalAmberDark,
    primaryContainer = Color(0xFF3A2405),
    onPrimaryContainer = Color(0xFFFFD8A6),
    secondary = CadCyan,
    onSecondary = CadCyanDark,
    secondaryContainer = Color(0xFF0E344A),
    onSecondaryContainer = Color(0xFFBAE6FD),
    tertiary = StatusSuccess,
    background = ObsidianBg,
    onBackground = SteelText,
    surface = CarbonSurface,
    onSurface = SteelText,
    surfaceVariant = CarbonSurfaceElevated,
    onSurfaceVariant = MutedSlateText,
    outline = CarbonOutline,
    error = StatusError,
    onError = Color(0xFF4C0519)
)

private val LightColors = lightColorScheme(
    primary = LightAmber,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFFEF3C7),
    onPrimaryContainer = Color(0xFF78350F),
    secondary = LightCyan,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFE0F2FE),
    onSecondaryContainer = Color(0xFF075985),
    tertiary = Color(0xFF15803D),
    background = LightCanvasBg,
    onBackground = LightInk,
    surface = LightCardSurface,
    onSurface = LightInk,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightMutedInk,
    outline = LightOutline,
    error = Color(0xFFBE123C),
    onError = Color.White
)

private val DffMakerShapes = Shapes(
    small = RoundedCornerShape(10.dp),
    medium = RoundedCornerShape(14.dp),
    large = RoundedCornerShape(20.dp),
    extraLarge = RoundedCornerShape(26.dp)
)

@Composable
fun DffMakerTheme(
    darkTheme: Boolean = true,
    content: @Composable () -> Unit
) {
    val scheme = if (darkTheme) DarkColors else LightColors
    MaterialTheme(
        colorScheme = scheme,
        typography = DffMakerTypography,
        shapes = DffMakerShapes,
        content = content
    )
}
