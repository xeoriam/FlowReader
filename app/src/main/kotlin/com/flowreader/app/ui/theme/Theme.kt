package com.flowreader.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Shapes
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.unit.dp

/**
 * Radius system — the preview's rounded/flowing language (§8):
 * Card 24 / Hero 28 / Row 18 / Panel 20 / Pill 999. No hard square corners
 * on controls: buttons and chips use Pill, cards use Card, hero uses Hero,
 * list rows use Row, panels/end-cards use Panel.
 */
object FlowRadii {
    val Card = 24.dp
    val Hero = 28.dp
    val Row = 18.dp
    val Panel = 20.dp
    val Pill = 999.dp
}

/** Material3 shapes wired to the radius system. */
val FlowReaderShapes = Shapes(
    small = RoundedCornerShape(FlowRadii.Row),       // 18 — list rows, small tiles
    medium = RoundedCornerShape(FlowRadii.Card),     // 24 — cards
    large = RoundedCornerShape(FlowRadii.Hero),      // 28 — hero, sheets
    extraLarge = RoundedCornerShape(FlowRadii.Pill), // 999 — pills, chips
)

private val LightColorScheme = lightColorScheme(
    primary = OrangeAccent,
    onPrimary = PureWhite,
    primaryContainer = SoftBackground,
    onPrimaryContainer = InkText,
    secondary = OrangeAccentDark,
    // Pure-white background: the preview's phone surface is white; the
    // #F2F2F4 grey (AppBg) is only the desktop page backdrop outside the
    // phone, which does not exist on native.
    background = PureWhite,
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
        shapes = FlowReaderShapes,
        content = content,
    )
}
