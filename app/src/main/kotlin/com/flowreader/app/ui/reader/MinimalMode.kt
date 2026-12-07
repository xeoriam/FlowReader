package com.flowreader.app.ui.reader

import android.content.res.Configuration
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.flowreader.app.data.model.Chapter
import com.flowreader.app.ui.FontChoice
import com.flowreader.app.ui.I18n
import com.flowreader.app.ui.theme.Ink2
import com.flowreader.app.ui.theme.Ink3
import com.flowreader.app.ui.theme.InkText
import com.flowreader.app.ui.theme.LineColor
import com.flowreader.app.ui.theme.OrangeAccent
import com.flowreader.app.ui.theme.toFontFamily
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Minimal mode (§1.4): a single horizontally scrolling line of text.
 * Focus unit anchored at the CENTRE (50%) of viewport width (v1.2 #5 —
 * was 38%, which let the marker drift behind the spoken word); edge fade;
 * bottom progress bar. The scroll follows [ReaderState.unitIndex], which
 * the ViewModel drives from ONE clock — the spoken position (TTS
 * onRangeStart) when TTS is on, the timer stepper otherwise — so the pill
 * below can never sit ahead of the voice (#4). The scroll itself is a fast
 * (150 ms) animation for small steps and an instant snap when it has fallen
 * far behind the target (fast speech, or a jump): re-starting a slow
 * animation on every unit change never caught up, which is what left the
 * marker lagging behind the text.
 * Width estimation: CJK char ≈ 1.0 em, Latin char ≈ 0.5 em (approximation —
 * exact per-unit measurement would need onGloballyPositioned per unit).
 */
@Composable
fun MinimalStage(
    chapter: Chapter,
    state: ReaderState,
    fontChoice: FontChoice,
    fontSizeSp: Int,
    lang: String,
    night: Boolean,
    surfaceColor: Color,
    onTapLine: () -> Unit,
    onTapUnit: (para: Int, unit: Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    val fontSize = if (isLandscape) 25.sp else 22.sp
    val fontFamily = fontChoice.toFontFamily()
    val scrollState = rememberScrollState()
    val density = LocalDensity.current

    // Flatten units with cumulative estimated widths.
    val flat = remember(chapter, state.units) {
        val list = mutableListOf<Triple<Int, Int, FocusUnit>>()
        state.units.forEachIndexed { p, units ->
            units.forEachIndexed { u, unit -> list += Triple(p, u, unit) }
        }
        list
    }
    val emPx = with(density) { fontSize.toPx() }
    fun unitWidthPx(unit: FocusUnit): Float {
        var w = 0f
        for (c in unit.text) {
            w += if (c.code in 0x4E00..0x9FFF) emPx else emPx * 0.5f
        }
        return w + emPx * 0.32f // EN word spacing (preview: 0.32 em margin)
    }
    // Cumulative width before each (para, unit).
    val cumWidth = remember(flat, emPx) {
        val map = HashMap<Pair<Int, Int>, Float>()
        var acc = 0f
        var prevPara = -1
        for ((p, u, unit) in flat) {
            if (prevPara >= 0 && p != prevPara) acc += emPx * 2.4f // paragraph separator
            map[p to u] = acc
            acc += unitWidthPx(unit)
            prevPara = p
        }
        map
    }

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val viewportW = with(density) { maxWidth.toPx() }
        val fadeWidth = maxWidth * 0.07f
        // Centre the CURRENT unit: scroll so the middle of the unit being
        // read sits at 50% of the viewport width — neither ahead nor
        // behind the voice. The LaunchedEffect re-runs on every unit
        // change, so the pill is re-centred on each spoken word/character.
        LaunchedEffect(state.paraIndex, state.unitIndex, viewportW) {
            val start = cumWidth[state.paraIndex to state.unitIndex] ?: 0f
            val current = flat.firstOrNull { it.first == state.paraIndex && it.second == state.unitIndex }?.third
            val halfW = if (current != null) unitWidthPx(current) / 2f else 0f
            val target = (start + halfW - viewportW * 0.5f).coerceAtLeast(0f).roundToInt()
            // Catch-up snap: if the scroll is far behind the target (fast
            // speech, or a jump), snap instantly instead of chasing with an
            // animation that restarts on every unit and never catches up.
            // Small steps animate quickly (150 ms) so the line still glides.
            if (abs(target - scrollState.value) > viewportW * 0.25f) {
                scrollState.scrollTo(target)
            } else {
                scrollState.animateScrollTo(target, animationSpec = tween(150))
            }
        }
        Column(Modifier.fillMaxSize()) {
            Box(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .clickable { onTapLine() },
                contentAlignment = Alignment.Center,
            ) {
                Row(
                    modifier = Modifier.horizontalScroll(scrollState),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    var prevPara = -1
                    for ((p, u, unit) in flat) {
                        if (prevPara >= 0 && p != prevPara) {
                            Spacer(Modifier.width((fontSize.value * 2.4f).dp))
                        }
                        val isCurrent = p == state.paraIndex && u == state.unitIndex
                        val isRead = p < state.paraIndex || (p == state.paraIndex && u < state.unitIndex)
                        Text(
                            text = unit.text.trimEnd(),
                            fontSize = fontSize,
                            fontFamily = fontFamily,
                            lineHeight = (fontSize.value * 1.6f).sp,
                            fontWeight = if (isCurrent) FontWeight.W800 else FontWeight.Normal,
                            color = when {
                                isCurrent -> Color.White
                                isRead -> Ink2
                                else -> Ink3
                            },
                            // Focus marker (#8): a fully rounded pill (999 dp),
                            // never a square. Every unit carries the SAME
                            // padding so the highlight moving from one unit
                            // to the next cannot shift the line's layout.
                            modifier = Modifier
                                .then(
                                    if (isCurrent) Modifier
                                        .clip(RoundedCornerShape(999.dp))
                                        .background(OrangeAccent)
                                        .padding(horizontal = 4.dp, vertical = 2.dp)
                                    else Modifier.padding(horizontal = 4.dp, vertical = 2.dp),
                                )
                                .clickable { onTapUnit(p, u) },
                        )
                        prevPara = p
                    }
                }
                // Edge fade mask (transparent → opaque over 7% at each edge).
                Box(
                    Modifier
                        .align(Alignment.CenterStart)
                        .width(fadeWidth)
                        .height(80.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(surfaceColor, surfaceColor.copy(alpha = 0f)),
                            ),
                        ),
                )
                Box(
                    Modifier
                        .align(Alignment.CenterEnd)
                        .width(fadeWidth)
                        .height(80.dp)
                        .background(
                            Brush.horizontalGradient(
                                listOf(surfaceColor.copy(alpha = 0f), surfaceColor),
                            ),
                        ),
                )
            }
            // Bottom progress bar.
            val totalParas = chapter.paraCount.coerceAtLeast(1)
            val unitsInPara = state.units.getOrNull(state.paraIndex)?.size?.coerceAtLeast(1) ?: 1
            val frac = ((state.paraIndex + state.unitIndex.toFloat() / unitsInPara) / totalParas)
                .coerceIn(0f, 1f)
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .background(LineColor),
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(frac)
                        .height(3.dp)
                        .background(OrangeAccent),
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Floating ball (§1.4): draggable, snaps to nearest horizontal edge,
// auto-fades near the focus word, hide/recall via edge tab.
// ---------------------------------------------------------------------------

@Composable
fun FloatingBall(
    lang: String,
    playing: Boolean,
    ttsOn: Boolean,
    positionText: String,
    onPlayPause: () -> Unit,
    onToggleTts: () -> Unit,
    onOpenSound: () -> Unit,
    onHide: () -> Unit,
    onExit: () -> Unit,
    ballHidden: Boolean,
    onRecall: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val density = LocalDensity.current
        val maxW = with(density) { maxWidth.toPx() }
        val maxH = with(density) { maxHeight.toPx() }
        var offset by remember {
            mutableStateOf(Offset(maxW - 44.dp.value * density.density, maxH / 2f))
        }
        var menuOpen by remember { mutableStateOf(false) }
        var dragging by remember { mutableStateOf(false) }

        // Keep the ball inside after a rotation / size change.
        LaunchedEffect(maxW, maxH) {
            offset = Offset(
                offset.x.coerceIn(8.dp.value * density.density, (maxW - 42.dp.value * density.density).coerceAtLeast(0f)),
                offset.y.coerceIn(60.dp.value * density.density, (maxH - 90.dp.value * density.density).coerceAtLeast(0f)),
            )
        }

        if (ballHidden) {
            // Edge tab (14×58 dp) at the right edge, vertically centred.
            // Half-pill on its free edge (#8 radius system).
            Box(
                modifier = Modifier
                    .align(Alignment.CenterEnd)
                    .size(14.dp, 58.dp)
                    .clip(RoundedCornerShape(topStart = 999.dp, bottomStart = 999.dp))
                    .background(InkText.copy(alpha = 0.45f))
                    .clickable { onRecall() },
            )
            return@BoxWithConstraints
        }

        // Auto-fade: ball near the focus anchor zone (25%–55% of width) → 13%.
        val faded = !dragging && offset.x in (maxW * 0.25f)..(maxW * 0.55f)
        val ballAlpha = if (faded) 0.13f else 0.55f

        Box(
            modifier = Modifier
                .offset { IntOffset(offset.x.roundToInt(), offset.y.roundToInt()) }
                .size(34.dp)
                .shadow(4.dp, RoundedCornerShape(17.dp))
                .clip(RoundedCornerShape(17.dp))
                .background(InkText.copy(alpha = ballAlpha))
                .pointerInput(Unit) {
                    detectTapGestures(onTap = { menuOpen = !menuOpen })
                }
                .pointerInput(Unit) {
                    detectDragGestures(
                        onDragStart = { dragging = true },
                        onDragEnd = {
                            dragging = false
                            menuOpen = false
                            val margin = 8.dp.value * density.density
                            val snappedX = if (offset.x + 17.dp.value * density.density < maxW / 2) margin
                            else (maxW - 34.dp.value * density.density - margin).coerceAtLeast(margin)
                            val clampedY = offset.y.coerceIn(
                                60.dp.value * density.density,
                                (maxH - 90.dp.value * density.density).coerceAtLeast(0f),
                            )
                            offset = Offset(snappedX, clampedY)
                        },
                        onDrag = { change, dragAmount ->
                            change.consume()
                            offset = Offset(
                                (offset.x + dragAmount.x).coerceIn(0f, (maxW - 34.dp.value * density.density).coerceAtLeast(0f)),
                                (offset.y + dragAmount.y).coerceIn(0f, (maxH - 34.dp.value * density.density).coerceAtLeast(0f)),
                            )
                        },
                    )
                },
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.Filled.Tune,
                contentDescription = if (lang == "en") "Controls" else "控制",
                tint = Color.White,
                modifier = Modifier.size(16.dp),
            )
        }

        if (menuOpen) {
            val onRightHalf = offset.x > maxW / 2
            Box(
                modifier = Modifier
                    .offset {
                        val x = if (onRightHalf) (offset.x - 150.dp.value * density.density)
                        else (offset.x + 42.dp.value * density.density)
                        IntOffset(
                            x.coerceIn(8.dp.value * density.density, (maxW - 150.dp.value * density.density).coerceAtLeast(0f)).roundToInt(),
                            offset.y.roundToInt(),
                        )
                    }
                    .width(150.dp)
                    .shadow(8.dp, RoundedCornerShape(20.dp))
                    .clip(RoundedCornerShape(20.dp))
                    .background(Color.White)
                    .padding(vertical = 6.dp),
            ) {
                Column {
                    BallMenuItem(if (playing) I18n.t("mm.pause", lang) else I18n.t("mm.play", lang)) {
                        menuOpen = false; onPlayPause()
                    }
                    BallMenuItem(
                        I18n.t("mm.tts", lang) + if (ttsOn) " ✓" else "",
                    ) { menuOpen = false; onToggleTts() }
                    Text(
                        text = positionText + if (ttsOn) " · " + I18n.t("mm.pos.tts", lang).substringAfter("·").trim() else "",
                        fontSize = 11.sp, color = Ink2,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                    )
                    BallMenuItem(I18n.t("mm.sound", lang)) { menuOpen = false; onOpenSound() }
                    BallMenuItem(I18n.t("mm.hide", lang)) { menuOpen = false; onHide() }
                    BallMenuItem(I18n.t("mm.exit", lang)) { menuOpen = false; onExit() }
                }
            }
        }
    }
}

@Composable
private fun BallMenuItem(label: String, onClick: () -> Unit) {
    Text(
        text = label,
        fontSize = 13.sp,
        fontWeight = FontWeight.W600,
        color = InkText,
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 14.dp, vertical = 8.dp),
    )
}
