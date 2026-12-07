package com.example.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val FuturisticDarkColorScheme = darkColorScheme(
    primary = NeonCyan,
    onPrimary = CyberBlack,
    primaryContainer = CyberPanelElevated,
    onPrimaryContainer = NeonCyanBright,
    secondary = NeonPurple,
    onSecondary = TextPrimaryWhite,
    secondaryContainer = PremiumPanelBg,
    onSecondaryContainer = NeonPurpleLight,
    tertiary = ElectricBlue,
    background = CyberBlack,
    onBackground = TextPrimaryWhite,
    surface = CyberNavyDark,
    onSurface = TextPrimaryWhite,
    surfaceVariant = CyberPanelGlass,
    onSurfaceVariant = TextSecondaryCyan,
    error = ErrorCoral,
    onError = TextPrimaryWhite,
    outline = CyberBorderSubtle
)

@Composable
fun MyApplicationTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = FuturisticDarkColorScheme,
        typography = Typography,
        content = content
    )
}
