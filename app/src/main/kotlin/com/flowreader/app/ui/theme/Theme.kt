package com.flowreader.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable

private val LightColorScheme = lightColorScheme(
    primary = OrangeAccent,
    onPrimary = PureWhite,
    primaryContainer = SoftBackground,
    onPrimaryContainer = InkText,
    secondary = OrangeAccentDark,
    background = AppBg,
    onBackground = InkText,
    surface = PureWhite,
    onSurface = InkText,
    surfaceVariant = Surface2,
    onSurfaceVariant = Ink2,
    outline = LineColor,
)

/**
 * Night scheme uses the warm paper from the preview's eye-care mode
 * instead of a black dark theme (§6.2).
 */
private val NightColorScheme = darkColorScheme(
    primary = OrangeAccent,
    onPrimary = PureWhite,
    primaryContainer = NightAccentSoft,
    onPrimaryContainer = NightInkText,
    secondary = OrangeAccentDark,
    background = NightBg,
    onBackground = NightInkText,
    surface = WarmPaper,
    onSurface = NightInkText,
    surfaceVariant = NightSurface2,
    onSurfaceVariant = NightInk2,
    outline = NightLine,
)

/**
 * FlowReader Material3 theme. Pass [darkTheme] explicitly for the
 * in-app night / eye-care toggle; defaults to the system setting.
 * The app drives this from AppState.night (manual toggle wins, else the
 * 22:00–07:00 auto window) — see navigation/AppNavHost.
 */
@Composable
fun FlowReaderTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) NightColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content,
    )
}
