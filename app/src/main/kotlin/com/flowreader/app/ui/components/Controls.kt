package com.flowreader.app.ui.components

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.LocalIndication
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowreader.app.audio.UiSounds
import com.flowreader.app.ui.theme.AccentInk
import com.flowreader.app.ui.theme.FlowRadii
import com.flowreader.app.ui.theme.Ink2
import com.flowreader.app.ui.theme.InkText
import com.flowreader.app.ui.theme.LineColor
import com.flowreader.app.ui.theme.OrangeAccent
import com.flowreader.app.ui.theme.SoftBackground
import com.flowreader.app.ui.theme.Surface2

/**
 * Shared UI-click player for button `onClick` lambdas that cannot use
 * [uiClick] (Material3 Button / IconButton / Switch / OutlinedButton).
 * Call `uiSounds.playClick()` first inside the handler, then the action.
 */
@Composable
fun rememberUiSounds(): UiSounds {
    val context = LocalContext.current
    return remember(context) { UiSounds.getInstance(context) }
}

/**
 * Button press behaviour (acceptance #6), for custom pill/row controls
 * built on `Box`/`Row` + `clickable`: replaces a plain `.clickable {}`.
 *
 * - Plays the quiet UI click ([UiSounds]) on tap.
 * - Press scale 1.00 → 0.94 while held (120 ms tween, no bounce — the
 *   preview's flowing language, not a springy pop).
 * - Keeps the default Material ripple (the `clickable` indication).
 *
 * Deliberately NOT used for reading-text taps (paragraph / unit taps) or
 * for the panel scrim — those are navigation gestures, not buttons, and
 * must stay silent.
 */
@Composable
fun Modifier.uiClick(onClick: () -> Unit): Modifier {
    // @Composable extension (not Modifier.composed, which was removed in
    // this Compose version) so it can use remember + animateFloatAsState.
    // All call sites are inside @Composable functions.
    val context = LocalContext.current
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (pressed) 0.94f else 1f,
        animationSpec = tween(120),
        label = "pressScale",
    )
    return this
        .graphicsLayer {
            scaleX = scale
            scaleY = scale
        }
        .clickable(
            interactionSource = interactionSource,
            indication = LocalIndication.current,
            onClick = {
                UiSounds.getInstance(context).playClick()
                onClick()
            },
        )
}

/**
 * Segmented control (2/3/4 columns) — preview's `.seg` buttons, fully
 * rounded (pill) per the radius system (§8).
 * Selected = black bg + white text; unselected = surface2 bg.
 */
@Composable
fun SegmentedControl(
    options: List<String>,
    selectedIndex: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        options.forEachIndexed { i, label ->
            val selected = i == selectedIndex
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(FlowRadii.Pill))
                    .background(if (selected) InkText else Surface2)
                    .border(1.dp, if (selected) InkText else LineColor, RoundedCornerShape(FlowRadii.Pill))
                    .clickable { onSelect(i) }
                    .padding(vertical = 9.dp, horizontal = 4.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.W700,
                    color = if (selected) Color.White else InkText,
                    textAlign = TextAlign.Center,
                )
            }
        }
    }
}

/** Section heading inside a panel (12 sp grey, like the preview). */
@Composable
fun PanelHeading(text: String) {
    Text(
        text = text,
        fontSize = 12.sp,
        fontWeight = FontWeight.W700,
        color = Ink2,
        modifier = Modifier.padding(top = 12.dp, bottom = 6.dp),
    )
}

/** Small hint paragraph inside a panel (11 sp, tertiary, 1.5 line height). */
@Composable
fun PanelHint(text: String) {
    Text(
        text = text,
        fontSize = 11.sp,
        color = Ink2,
        lineHeight = 17.sp,
        modifier = Modifier.padding(top = 8.dp),
    )
}

/** Status line (11 sp, accent-ink on accent-soft, panel radius) — never empty. */
@Composable
fun StatusLine(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(FlowRadii.Panel))
            .background(SoftBackground)
            .padding(vertical = 7.dp, horizontal = 10.dp),
    ) {
        Text(text = text, fontSize = 11.sp, color = AccentInk)
    }
}

/** Slider with a live value bubble above the thumb while dragging/focused. */
@Composable
fun LivelySlider(
    value: Float,
    onValueChange: (Float) -> Unit,
    valueRange: ClosedFloatingPointRange<Float>,
    steps: Int,
    bubbleText: String,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier) {
        // Value bubble — preview's `.slider .bubble`: ink pill, white text.
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(FlowRadii.Pill))
                    .background(InkText)
                    .padding(horizontal = 8.dp, vertical = 5.dp),
            ) {
                Text(
                    text = bubbleText,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.W800,
                    color = Color.White,
                )
            }
        }
        Slider(
            value = value,
            onValueChange = onValueChange,
            valueRange = valueRange,
            steps = steps,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = OrangeAccent,
                inactiveTrackColor = Surface2,
            ),
        )
    }
}
