package com.flowreader.app.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowreader.app.ui.theme.AccentInk
import com.flowreader.app.ui.theme.Ink2
import com.flowreader.app.ui.theme.InkText
import com.flowreader.app.ui.theme.LineColor
import com.flowreader.app.ui.theme.OrangeAccent
import com.flowreader.app.ui.theme.SoftBackground
import com.flowreader.app.ui.theme.Surface2

/**
 * Segmented control (2/3/4 columns) — preview's `.seg` buttons.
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
                    .clip(RoundedCornerShape(10.dp))
                    .background(if (selected) InkText else Surface2)
                    .border(1.dp, if (selected) InkText else LineColor, RoundedCornerShape(10.dp))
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

/** Status line (11 sp, accent-ink on accent-soft, rounded) — never empty. */
@Composable
fun StatusLine(text: String) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(10.dp))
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
        Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
            Text(
                text = bubbleText,
                fontSize = 11.sp,
                fontWeight = FontWeight.W800,
                color = OrangeAccent,
            )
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
