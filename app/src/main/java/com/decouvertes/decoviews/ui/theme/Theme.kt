package com.decouvertes.decoviews.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

// An FPV ground station is used outdoors over a live video feed, so the app
// always uses a single high-contrast dark scheme instead of following the
// system theme or wallpaper-based dynamic colors.
private val HudColorScheme = darkColorScheme(
    primary = HudAccent,
    onPrimary = HudBackground,
    secondary = HudOk,
    onSecondary = HudBackground,
    tertiary = HudWarn,
    onTertiary = HudBackground,
    error = HudDanger,
    onError = HudText,
    background = HudBackground,
    onBackground = HudText,
    surface = HudSurface,
    onSurface = HudText,
    surfaceVariant = HudSurfaceVariant,
    onSurfaceVariant = HudTextMuted,
    outline = HudOutline
)

@Composable
fun DecoViewsTheme(
    content: @Composable () -> Unit
) {
    MaterialTheme(
        colorScheme = HudColorScheme,
        typography = Typography,
        content = content
    )
}
