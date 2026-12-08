package com.flowreader.app.ui.reader

import android.app.Activity
import android.content.pm.ActivityInfo
import android.content.res.Configuration
import androidx.activity.ComponentActivity
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.gestures.animateScrollBy
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.ClickableText
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.BarChart
import androidx.compose.material.icons.filled.Bookmark
import androidx.compose.material.icons.filled.BookmarkBorder
import androidx.compose.material.icons.filled.Fullscreen
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.NightsStay
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Timer
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import kotlin.math.abs
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import com.flowreader.app.CrashContext
import com.flowreader.app.data.model.Chapter
import com.flowreader.app.data.model.ContentBlock
import com.flowreader.app.data.model.SleepMode
import com.flowreader.app.ui.AppState
import com.flowreader.app.ui.FontChoice
import com.flowreader.app.ui.I18n
import com.flowreader.app.ui.components.rememberUiSounds
import com.flowreader.app.ui.components.uiClick
import com.flowreader.app.ui.theme.AccentInk
import com.flowreader.app.ui.theme.Ink2
import com.flowreader.app.ui.theme.Ink3
import com.flowreader.app.ui.theme.InkText
import com.flowreader.app.ui.theme.LineColor
import com.flowreader.app.ui.theme.OrangeAccent
import com.flowreader.app.ui.theme.SoftBackground
import com.flowreader.app.ui.theme.Surface2
import com.flowreader.app.ui.theme.Surface3
import com.flowreader.app.ui.theme.toFontFamily
import kotlinx.coroutines.flow.first

/**
 * Reader screen — ARCHITECTURE.md §1.3 (normal mode) + §1.4 (minimal mode).
 *
 * Paragraph counter counts paragraphs only (15 in Ch.2, 7 in Ch.3 — A3);
 * the chart block is reachable via the node rail, not numbered.
 */
@Composable
fun ReaderScreen(
    onBack: () -> Unit,
    initialChapter: Int = 2,
    initialPara: Int = 0,
    openPanel: OpenPanel = OpenPanel.NONE,
    minimal: Boolean = false,
    play: Boolean = false,
    // Activity-scoped (not back-stack-scoped): the same instance survives
    // leaving the Reader, so playback / TTS / ambience keep running in the
    // background. The audio + MediaSession lifecycle lives in AppNavHost's
    // PlaybackHost, which shares this instance.
    viewModel: ReaderViewModel = viewModel(viewModelStoreOwner = LocalContext.current as ComponentActivity),
) {
    val lang by AppState.language.collectAsStateWithLifecycle()
    val night by AppState.night.collectAsStateWithLifecycle()
    val state by viewModel.state.collectAsStateWithLifecycle()
    val book by AppState.book.collectAsStateWithLifecycle()
    val chapter = viewModel.chapter()

    // Crash context (gap 2): the reader is showing this chapter — a crash
    // log must name the book + chapter, not "unknown". Keyed on chapter /
    // book / language so a chapter change or import refreshes it.
    LaunchedEffect(chapter, book, lang) {
        val ch = chapter ?: return@LaunchedEffect
        val b = book
        CrashContext.screen = "reader"
        CrashContext.bookId = ch.bookId
        CrashContext.bookTitle = b?.let { if (lang == "en") it.titleEn else it.title } ?: ch.bookId
        CrashContext.chapterIndex = ch.index
        CrashContext.chapterTitle = if (lang == "en") ch.titleEn else ch.titleZh
    }

    LaunchedEffect(initialChapter, initialPara) {
        AppState.book.first { it != null }
        viewModel.loadChapterByNumber(
            initialChapter, para = initialPara, play = play, openPanel = openPanel, minimal = minimal,
        )
    }

    // TTS / ambience / MediaSession wiring lives in AppNavHost's PlaybackHost
    // (activity scope), so it keeps running after leaving the Reader — see
    // PlaybackHost for items 2, 3 and 6. This screen only reads playback
    // state for its UI.
    val ttsOn by AppState.ttsOn.collectAsStateWithLifecycle()

    val colors = MaterialTheme.colorScheme
    if (chapter == null || book == null) {
        Box(Modifier.fillMaxSize().background(colors.background), contentAlignment = Alignment.Center) {
            Text("FlowReader", fontSize = 18.sp, fontWeight = FontWeight.W900, color = InkText)
        }
        return
    }

    if (state.minimal) {
        MinimalReader(
            chapter = chapter,
            state = state,
            lang = lang,
            night = night,
            viewModel = viewModel,
        )
        return
    }

    NormalReader(
        chapter = chapter,
        state = state,
        lang = lang,
        night = night,
        viewModel = viewModel,
        onBack = onBack,
    )
}

// ---------------------------------------------------------------------------
// Normal mode
// ---------------------------------------------------------------------------

@Composable
private fun NormalReader(
    chapter: Chapter,
    state: ReaderState,
    lang: String,
    night: Boolean,
    viewModel: ReaderViewModel,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val listState = rememberLazyListState()
    val fontChoice by AppState.fontChoice.collectAsStateWithLifecycle()
    val fontSize by AppState.fontSizeSp.collectAsStateWithLifecycle()
    val speed by AppState.speed.collectAsStateWithLifecycle()
    val ttsOn by AppState.ttsOn.collectAsStateWithLifecycle()
    val engine by AppState.engine.collectAsStateWithLifecycle()
    val sleepMode by AppState.sleepMode.collectAsStateWithLifecycle()
    val sleepRemaining by AppState.sleepRemainingMin.collectAsStateWithLifecycle()
    val ambienceActive by AppState.ambienceActive.collectAsStateWithLifecycle()
    val bookmarks by AppState.bookmarks.collectAsStateWithLifecycle()
    val nodesMap by AppState.nodes.collectAsStateWithLifecycle()
    val autoNext by AppState.autoNext.collectAsStateWithLifecycle()

    val nodes = nodesMap[chapter.id].orEmpty().filter { !it.deleted }
    val totalParas = chapter.paraCount

    // v1.3: 平滑滚动跟随 —— 段落切换时把目标段落放到视口中间偏上（约 38%），
    // 段内 unit 推进时只做小步平移，保证 focus 浮块始终落在中间舒适区，不跳到顶部。
    var listTopInRoot by remember { mutableFloatStateOf(0f) }
    var listHeightPx by remember { mutableFloatStateOf(0f) }
    var focusCenterInRoot by remember { mutableStateOf<Float?>(null) }

    fun targetCenterY(): Float = listTopInRoot + listHeightPx * 0.38f

    // 切段 / 点段落跳转：把目标段落顶部放到视口约 35% 处（不是顶对齐，避免“跳一页”）。
    // 注意两点：① LazyColumn 第 0 项是章节标题，段落块从 index 1 开始；
    // ② scrollOffset 为负数才表示“item 停在视口偏下的位置”，正数会把 item 顶出屏幕。
    var scrollSettling by remember { mutableStateOf(false) }
    LaunchedEffect(state.paraIndex, listHeightPx > 0f) {
        if (listHeightPx <= 0f) return@LaunchedEffect
        scrollSettling = true
        focusCenterInRoot = null
        val flow = chapter.paragraphs.getOrNull(state.paraIndex)?.flowIndex ?: 0
        val offset = -((listHeightPx * 0.35f).toInt().coerceAtLeast(0))
        try {
            listState.animateScrollToItem((1 + flow).coerceAtLeast(0), scrollOffset = offset)
        } catch (_: Exception) {
            // 快速切章/取消动画时忽略
        } finally {
            scrollSettling = false
        }
    }
    // 来自 ViewModel 的显式滚动（节点跳转等）。
    LaunchedEffect(Unit) {
        viewModel.scrollToFlow.collect { flow ->
            val offset = -((listHeightPx * 0.35f).toInt().coerceAtLeast(0))
            runCatching { listState.animateScrollToItem((1 + flow).coerceAtLeast(0), scrollOffset = offset) }
        }
    }
    // 段内 unit 推进：focus 浮块偏离中间舒适区时，小幅平移跟随（不跳跃）。
    // scrollSettling 期间让位给上面的整段定位动画，避免两个滚动动画互相取消。
    LaunchedEffect(state.paraIndex, state.unitIndex, focusCenterInRoot, scrollSettling) {
        if (scrollSettling) return@LaunchedEffect
        val center = focusCenterInRoot ?: return@LaunchedEffect
        if (listHeightPx <= 0f) return@LaunchedEffect
        val target = targetCenterY()
        val delta = center - target
        val comfort = listHeightPx * 0.06f
        if (abs(delta) > comfort) {
            runCatching { listState.animateScrollBy(delta) }
        }
    }

    val fontFamily = fontChoice.toFontFamily()

    Column(Modifier.fillMaxSize().background(colors.background)) {
        ReaderTopBar(
            chapter = chapter, state = state, lang = lang,
            onBack = {
                viewModel.backToHome()
                onBack()
            },
        )
        Box(
            Modifier
                .weight(1f)
                .onGloballyPositioned {
                    listTopInRoot = it.positionInRoot().y
                    listHeightPx = it.size.height.toFloat()
                },
        ) {
            LazyColumn(
                state = listState,
                modifier = Modifier.fillMaxSize(),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    start = 24.dp, end = 24.dp, top = 24.dp, bottom = 40.dp,
                ),
            ) {
                item {
                    Text(
                        text = I18n.t("rd.label", lang),
                        fontSize = 12.sp, fontWeight = FontWeight.W700,
                        color = OrangeAccent,
                        letterSpacing = 1.sp,
                    )
                    Spacer(Modifier.height(10.dp))
                    Text(
                        text = chapter.headingEn,
                        fontSize = 21.sp, fontWeight = FontWeight.W700,
                        lineHeight = 29.sp, color = colors.onBackground,
                        fontFamily = fontFamily,
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        text = I18n.t("rd.sub", lang),
                        fontSize = 12.sp, color = Ink2, lineHeight = 18.sp,
                        modifier = Modifier.padding(bottom = 22.dp),
                    )
                }
                itemsIndexed(chapter.blocks, key = { _, b ->
                    when (b) {
                        is ContentBlock.Paragraph -> b.id
                        is ContentBlock.Chart -> b.id
                    }
                }) { _, block ->
                    when (block) {
                        is ContentBlock.Paragraph -> {
                            val isCurrent = block.paraIndex == state.paraIndex
                            val isSeen = block.paraIndex < state.paraIndex
                            ParagraphItem(
                                block = block,
                                units = state.units.getOrNull(block.paraIndex).orEmpty(),
                                currentUnit = if (isCurrent) state.unitIndex else -1,
                                isCurrent = isCurrent,
                                isSeen = isSeen,
                                fontSize = fontSize,
                                fontFamily = fontFamily,
                                ink = colors.onBackground,
                                onUnitTap = { u -> viewModel.jumpToUnit(block.paraIndex, u) },
                                onParaTap = { viewModel.jumpToPara(block.paraIndex) },
                                onFocusUnitPositioned = { centerY ->
                                    if (isCurrent) focusCenterInRoot = centerY
                                },
                            )
                        }
                        is ContentBlock.Chart -> ChartBlockView(block = block, lang = lang)
                    }
                }
                item {
                    EndCard(
                        chapter = chapter, state = state, lang = lang,
                        autoNext = autoNext, viewModel = viewModel,
                        onBackToHome = {
                            viewModel.backToHome()
                            onBack()
                        },
                    )
                    Text(
                        text = I18n.t("ec.note", lang),
                        fontSize = 13.sp, color = Ink3,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.fillMaxWidth().padding(top = 18.dp),
                    )
                }
            }
            // Node rail (right edge, 3 dots/chapter).
            if (nodes.isNotEmpty()) {
                Column(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 110.dp, end = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    nodes.forEach { node ->
                        Box(
                            modifier = Modifier
                                .size(26.dp)
                                .clip(CircleShape)
                                .background(colors.surface)
                                .border(1.dp, LineColor, CircleShape)
                                .uiClick {
                                    viewModel.jumpToNode(node.flowIndex, node.paraIndex, node.name)
                                },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = if (node.isChart) Icons.Filled.BarChart else Icons.Filled.Bookmark,
                                contentDescription = node.name,
                                tint = InkText,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                    }
                }
            }
            if (state.panel != ReaderPanel.NONE) {
                PanelScrim(onDismiss = { viewModel.closePanels() })
            }
        }
        // Panels (exactly one open at a time). Rounded top corners (24 dp)
        // and a 300 ms expand + fade so they glide in/out instead of jumping.
        // The sheet sizes to its content up to 460 dp (v1.2 #6): short
        // panels (e.g. Sound) end compactly right after their content
        // instead of leaving a large blank area; long panels (Voice, Nodes)
        // still cap at 460 dp and scroll inside.
        AnimatedVisibility(
            visible = state.panel != ReaderPanel.NONE,
            enter = expandVertically(animationSpec = tween(300)) + fadeIn(animationSpec = tween(300)),
            exit = shrinkVertically(animationSpec = tween(300)) + fadeOut(animationSpec = tween(300)),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 460.dp)
                    .clip(RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .background(colors.surface)
                    .border(1.dp, LineColor, RoundedCornerShape(topStart = 24.dp, topEnd = 24.dp))
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
            ) {
                when (state.panel) {
                    ReaderPanel.SOUND -> SoundPanel(lang)
                    ReaderPanel.VOICE -> VoicePanel(lang)
                    ReaderPanel.FONT -> FontPanel(lang)
                    ReaderPanel.SLEEP -> SleepPanel(lang, viewModel)
                    ReaderPanel.NODES -> NodesPanel(lang, viewModel)
                    ReaderPanel.NONE -> Unit
                }
            }
        }
        ReaderDock(
            chapter = chapter, state = state, lang = lang, speed = speed, ttsOn = ttsOn,
            engine = engine, fontChoice = fontChoice, night = night,
            sleepMode = sleepMode, sleepRemaining = sleepRemaining,
            ambienceCount = ambienceActive.size, bookmarksCount = bookmarks.size,
            viewModel = viewModel,
        )
    }
}

// ---------------------------------------------------------------------------
// Top bar — back + chapter title only (#2), slimmed in v1.2 #2 so it does
// not eat reading space: 36 dp back button, 4 dp vertical padding, 2 dp
// progress bar. Same bar in portrait and landscape.
// Every control that used to live here (nodes / bookmark / timer / night,
// plus the orientation + minimal buttons) now lives in the bottom dock
// (ReaderDock). The title stays centred by balancing the 36 dp back button
// with an equal spacer on the right.
// ---------------------------------------------------------------------------

@Composable
private fun ReaderTopBar(
    chapter: Chapter,
    state: ReaderState,
    lang: String,
    onBack: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    val uiSounds = rememberUiSounds()
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .padding(horizontal = 12.dp, vertical = 4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = {
                    uiSounds.playClick()
                    onBack()
                },
                modifier = Modifier
                    .size(36.dp)
                    .clip(CircleShape)
                    .background(Surface2),
            ) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Back", tint = InkText, modifier = Modifier.size(18.dp))
            }
            Column(
                Modifier.weight(1f).padding(horizontal = 8.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text(
                    text = if (lang == "en") chapter.titleEn else chapter.titleZh,
                    fontSize = 12.sp, fontWeight = FontWeight.W700,
                    color = colors.onBackground, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = I18n.t("para.counter", lang, state.paraIndex + 1, chapter.paraCount),
                    fontSize = 10.sp, color = Ink2,
                )
            }
            Spacer(Modifier.size(36.dp))
        }
        // Progress bar: (currentPara+1)/totalParas.
        val frac = (state.paraIndex + 1).toFloat() / chapter.paraCount.coerceAtLeast(1)
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .clip(RoundedCornerShape(999.dp))
                .background(Surface3)
                .padding(top = 4.dp),
        ) {
            Box(
                Modifier
                    .fillMaxWidth(frac)
                    .height(2.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(OrangeAccent),
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Paragraph (flowing text + focus marker)
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ParagraphItem(
    block: ContentBlock.Paragraph,
    units: List<FocusUnit>,
    currentUnit: Int,
    isCurrent: Boolean,
    isSeen: Boolean,
    fontSize: Int,
    fontFamily: FontFamily,
    ink: Color,
    onUnitTap: (Int) -> Unit,
    onParaTap: () -> Unit,
    onFocusUnitPositioned: (Float) -> Unit = {},
) {
    val alpha = when {
        isCurrent -> 1f
        isSeen -> 0.48f
        else -> 0.22f
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .alpha(alpha)
            .offset(y = if (!isCurrent && !isSeen) 6.dp else 0.dp)
            .clip(RoundedCornerShape(18.dp))
            .background(if (isCurrent) SoftBackground else Color.Transparent)
            .padding(horizontal = 6.dp, vertical = 8.dp)
            .clickable { onParaTap() },
    ) {
        if (block.enNote != null) {
            Text(
                text = block.enNote,
                fontSize = 11.sp, fontWeight = FontWeight.W700, color = AccentInk,
                modifier = Modifier.padding(bottom = 4.dp),
            )
        }
        if (units.isEmpty()) {
            Text(
                text = block.text,
                fontSize = fontSize.sp, lineHeight = (fontSize * 1.95f).sp,
                fontFamily = fontFamily, color = ink,
            )
        } else {
            // v1.3: per-unit 渲染（竖版/普通模式统一）——当前 unit 用圆角胶囊背景，
            // 和极简模式一致的圆润感；每个 unit padding 一致，避免切换时布局抖动。
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.Start,
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                units.forEachIndexed { ui, unit ->
                    val isFocus = isCurrent && ui == currentUnit
                    val isPast = isCurrent && ui < currentUnit
                    val keyHit = block.keyPhrases.any { phrase -> phrase.contains(unit.text.trim()) && unit.text.trim().isNotEmpty() }
                    val textColor = when {
                        isFocus -> Color.White
                        isPast -> Ink3
                        else -> ink
                    }
                    val bg = if (isFocus) OrangeAccent else Color.Transparent
                    val shape = RoundedCornerShape(999.dp)
                    Text(
                        text = unit.text,
                        fontSize = fontSize.sp,
                        lineHeight = (fontSize * 1.95f).sp,
                        fontFamily = fontFamily,
                        fontWeight = if (isFocus || keyHit) FontWeight.W800 else FontWeight.Normal,
                        color = textColor,
                        textDecoration = if (keyHit && !isFocus) TextDecoration.Underline else TextDecoration.None,
                        modifier = Modifier
                            .then(
                                if (isFocus) Modifier
                                    .clip(shape)
                                    .background(bg)
                                    .padding(horizontal = 4.dp, vertical = 2.dp)
                                    .onGloballyPositioned { coords ->
                                        val pos = coords.positionInRoot()
                                        onFocusUnitPositioned(pos.y + coords.size.height / 2f)
                                    }
                                else Modifier.padding(horizontal = 4.dp, vertical = 2.dp)
                            )
                            .clickable { onUnitTap(ui) },
                    )
                }
            }
        }
    }
    Spacer(Modifier.height(20.dp))
}

// ---------------------------------------------------------------------------
// Chart block
// ---------------------------------------------------------------------------

@Composable
private fun ChartBlockView(block: ContentBlock.Chart, lang: String) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(Surface2)
            .border(1.dp, LineColor, RoundedCornerShape(18.dp))
            .padding(14.dp),
    ) {
        Row(
            modifier = Modifier
                .clip(RoundedCornerShape(999.dp))
                .background(SoftBackground)
                .padding(horizontal = 8.dp, vertical = 3.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(Icons.Filled.BarChart, contentDescription = null, tint = AccentInk, modifier = Modifier.size(11.dp))
            Spacer(Modifier.width(4.dp))
            Text(block.tag, fontSize = 11.sp, fontWeight = FontWeight.W700, color = AccentInk)
        }
        Spacer(Modifier.height(10.dp))
        Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).border(1.dp, LineColor, RoundedCornerShape(18.dp))) {
            Row(Modifier.fillMaxWidth().background(Surface3)) {
                block.headers.forEach { h ->
                    Text(
                        h, fontSize = 13.sp, fontWeight = FontWeight.W700, color = InkText,
                        modifier = Modifier.weight(1f).padding(8.dp, 10.dp),
                    )
                }
            }
            block.rows.forEach { row ->
                Row(Modifier.fillMaxWidth().background(Color.White)) {
                    row.forEach { cell ->
                        Text(
                            cell, fontSize = 13.sp, color = InkText,
                            modifier = Modifier.weight(1f).padding(8.dp, 10.dp),
                        )
                    }
                }
            }
        }
        Spacer(Modifier.height(8.dp))
        Text(block.caption, fontSize = 12.sp, color = Ink2, lineHeight = 18.sp)
    }
    Spacer(Modifier.height(20.dp))
}

// ---------------------------------------------------------------------------
// End card (3 variants)
// ---------------------------------------------------------------------------

@Composable
private fun EndCard(
    chapter: Chapter,
    state: ReaderState,
    lang: String,
    autoNext: Boolean,
    viewModel: ReaderViewModel,
    onBackToHome: () -> Unit,
) {
    val isLast = !viewModel.hasNextChapter()
    val uiSounds = rememberUiSounds()
    // Dedicated end-card heading from the book (sample ch. 2–3); imported
    // books and metadata-only chapters fall back to the generic strings.
    val heading = if (lang == "en") {
        chapter.endCardHeadingEn ?: I18n.t(if (isLast) "ec2.done" else "ec.done", lang)
    } else {
        chapter.endCardHeadingZh ?: I18n.t(if (isLast) "ec2.done" else "ec.done", lang)
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Surface2)
            .border(1.dp, LineColor, RoundedCornerShape(20.dp))
            .padding(18.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        if (isLast) {
            Text(
                text = heading,
                fontSize = 17.sp, fontWeight = FontWeight.W800, color = InkText,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = chapter.endCardNextLineZh?.let { if (lang == "en") chapter.endCardNextLineEn ?: it else it }
                    ?: I18n.t("ec2.done", lang),
                fontSize = 13.sp, color = Ink2, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    uiSounds.playClick()
                    viewModel.rereadChapter()
                },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                colors = ButtonDefaults.buttonColors(containerColor = OrangeAccent),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(I18n.t("ec2.reread", lang), fontSize = 15.sp, fontWeight = FontWeight.W900, color = Color.White)
            }
            Spacer(Modifier.height(8.dp))
            OutlinedButton(
                onClick = {
                    uiSounds.playClick()
                    onBackToHome()
                },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(I18n.t("ec2.home", lang), fontSize = 15.sp, fontWeight = FontWeight.W700, color = InkText)
            }
        } else {
            Text(
                text = heading,
                fontSize = 17.sp, fontWeight = FontWeight.W800, color = InkText,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                text = chapter.endCardNextLineZh?.let { if (lang == "en") chapter.endCardNextLineEn ?: it else it } ?: "",
                fontSize = 13.sp, color = Ink2, textAlign = TextAlign.Center,
            )
            Spacer(Modifier.height(14.dp))
            Button(
                onClick = {
                    uiSounds.playClick()
                    viewModel.nextChapter(play = true)
                },
                modifier = Modifier.fillMaxWidth().height(46.dp),
                colors = ButtonDefaults.buttonColors(containerColor = OrangeAccent),
                shape = RoundedCornerShape(999.dp),
            ) {
                Text(I18n.t("ec.nextbtn", lang), fontSize = 15.sp, fontWeight = FontWeight.W900, color = Color.White)
            }
            Spacer(Modifier.height(12.dp))
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = I18n.t("ec.auto", lang),
                    fontSize = 13.sp, color = Ink2,
                    modifier = Modifier.weight(1f),
                )
                Switch(
                    checked = autoNext,
                    onCheckedChange = {
                        uiSounds.playClick()
                        viewModel.setAutoNext(it)
                    },
                )
            }
            if (state.countdown > 0) {
                Spacer(Modifier.height(6.dp))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = I18n.t("ec.countdown", lang, state.countdown),
                        fontSize = 13.sp, color = AccentInk,
                        modifier = Modifier.weight(1f),
                    )
                    OutlinedButton(onClick = {
                        uiSounds.playClick()
                        viewModel.cancelCountdown()
                    }) {
                        Text(if (lang == "en") "Cancel" else "取消", fontSize = 12.sp)
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Dock (#2): the ONLY control bar in the reader. Everything that used to
// live in the top button row now lives here: play/pause, flow speed, font,
// minimalist, timer, night, nodes, bookmark, ambience, voice — plus the
// read-aloud toggle and the orientation switch (both also used to be in the
// top bar).
//
// v1.2 #2 — COLLAPSIBLE, collapsed by default. Collapsed, only the play
// strip shows (play/pause + flow-speed slider + expand chevron, ~64 dp),
// so the dock never blocks the text. Expanded, the chips appear in two
// frequency groups: "常用" (every session: ambience / read-aloud / voice /
// font) and "更多" (occasional: minimal / timer / night / nodes / bookmark /
// orientation). The same dock serves portrait and landscape —
// NormalReader is orientation-agnostic, and the chips wrap in a FlowRow,
// so in landscape the two groups simply take fewer rows. The dock sits in
// the Column flow below the LazyColumn (which has weight 1f), so it never
// overlays the reading text — the list scrolls in its own bounds above it.
// ---------------------------------------------------------------------------

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun ReaderDock(
    chapter: Chapter,
    state: ReaderState,
    lang: String,
    speed: Float,
    ttsOn: Boolean,
    engine: String,
    fontChoice: FontChoice,
    night: Boolean,
    sleepMode: SleepMode,
    sleepRemaining: Int,
    ambienceCount: Int,
    bookmarksCount: Int,
    viewModel: ReaderViewModel,
) {
    val context = LocalContext.current
    val colors = MaterialTheme.colorScheme
    val uiSounds = rememberUiSounds()
    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE
    // Collapsed by default: the play strip alone must not block the text.
    var dockExpanded by remember { mutableStateOf(false) }
    Column(
        Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(1.dp, LineColor)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        // Play strip — always visible.
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(
                onClick = {
                    uiSounds.playClick()
                    viewModel.togglePlay()
                },
                modifier = Modifier
                    .size(48.dp)
                    .clip(CircleShape)
                    .background(OrangeAccent),
            ) {
                Icon(
                    imageVector = if (state.playing) Icons.Filled.Pause else Icons.Filled.PlayArrow,
                    contentDescription = if (state.playing) "Pause" else "Play",
                    tint = Color.White, modifier = Modifier.size(20.dp),
                )
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row {
                    Text(
                        text = I18n.t("dock.speed", lang),
                        fontSize = 11.sp, fontWeight = FontWeight.W700, color = Ink2,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "${"%.1f".format(speed)}×",
                        fontSize = 11.sp, fontWeight = FontWeight.W900, color = OrangeAccent,
                    )
                }
                Slider(
                    value = speed,
                    onValueChange = { viewModel.setSpeed(it) },
                    valueRange = 0.5f..3.0f,
                    steps = 4,
                    colors = SliderDefaults.colors(
                        thumbColor = Color.White,
                        activeTrackColor = OrangeAccent,
                        inactiveTrackColor = Surface2,
                    ),
                )
            }
            Spacer(Modifier.width(8.dp))
            // Collapse / expand toggle (explicit control, v1.2 #2).
            IconButton(
                onClick = {
                    uiSounds.playClick()
                    dockExpanded = !dockExpanded
                },
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(Surface2),
            ) {
                Icon(
                    imageVector = if (dockExpanded) Icons.Filled.KeyboardArrowDown else Icons.Filled.KeyboardArrowUp,
                    contentDescription = if (dockExpanded) {
                        if (lang == "en") "Collapse controls" else "收起功能栏"
                    } else {
                        if (lang == "en") "Expand controls" else "展开功能栏"
                    },
                    tint = InkText, modifier = Modifier.size(22.dp),
                )
            }
        }
        // Grouped chips — only when expanded.
        AnimatedVisibility(
            visible = dockExpanded,
            enter = expandVertically(animationSpec = tween(200)) + fadeIn(animationSpec = tween(200)),
            exit = shrinkVertically(animationSpec = tween(200)) + fadeOut(animationSpec = tween(200)),
        ) {
            Column {
                DockGroupLabel(if (lang == "en") "Frequent" else "常用")
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DockChip(
                        label = if (ambienceCount > 0) I18n.t("chip.sound.n", lang, ambienceCount) else I18n.t("chip.sound", lang),
                        icon = Icons.Filled.Headphones,
                        active = ambienceCount > 0 || state.panel == ReaderPanel.SOUND,
                        onClick = { viewModel.togglePanel(ReaderPanel.SOUND) },
                    )
                    DockChip(
                        label = I18n.t("chip.tts", lang),
                        icon = Icons.Filled.VolumeUp,
                        active = ttsOn,
                        onClick = {
                            val on = !ttsOn
                            AppState.setTtsOn(on)
                            AppState.toast(if (on) "toast.tts.on" else "toast.tts.off")
                        },
                    )
                    DockChip(
                        label = if (engine == "builtin") I18n.t("chip.voice.builtin", lang) else I18n.t("chip.voice.system", lang),
                        icon = Icons.Filled.Mic,
                        active = state.panel == ReaderPanel.VOICE,
                        onClick = { viewModel.togglePanel(ReaderPanel.VOICE) },
                    )
                    DockChip(
                        label = when (fontChoice) {
                            FontChoice.SYSTEM -> I18n.t("chip.font.system", lang)
                            FontChoice.SANS -> I18n.t("chip.font.sans", lang)
                            FontChoice.SERIF -> I18n.t("chip.font.serif", lang)
                            FontChoice.MONO -> I18n.t("chip.font.mono", lang)
                            FontChoice.HAND -> I18n.t("chip.font.hand", lang)
                        },
                        icon = Icons.Filled.Minimize,
                        active = state.panel == ReaderPanel.FONT,
                        onClick = { viewModel.togglePanel(ReaderPanel.FONT) },
                    )
                }
                DockGroupLabel(if (lang == "en") "More" else "更多")
                FlowRow(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    DockChip(
                        label = I18n.t("chip.min", lang),
                        icon = Icons.Filled.Minimize,
                        active = false,
                        onClick = { viewModel.setMinimal(true) },
                    )
                    DockChip(
                        label = if (sleepMode != SleepMode.OFF && sleepMode != SleepMode.CHAPTER_END)
                            I18n.t("chip.sleep.left", lang, sleepRemaining)
                        else I18n.t("chip.sleep", lang),
                        icon = Icons.Filled.Timer,
                        active = sleepMode != SleepMode.OFF || state.panel == ReaderPanel.SLEEP,
                        onClick = { viewModel.togglePanel(ReaderPanel.SLEEP) },
                    )
                    DockChip(
                        label = I18n.t("util.night", lang),
                        icon = Icons.Filled.NightsStay,
                        active = night,
                        onClick = {
                            val on = !night
                            AppState.setNightManual(on)
                            AppState.toast(if (on) "toast.night.on" else "toast.night.off")
                        },
                    )
                    DockChip(
                        label = I18n.t("chip.nodes", lang),
                        icon = Icons.Filled.BarChart,
                        active = state.panel == ReaderPanel.NODES,
                        onClick = { viewModel.togglePanel(ReaderPanel.NODES) },
                    )
                    DockChip(
                        label = if (bookmarksCount > 0) I18n.t("util.bookmark.n", lang, bookmarksCount)
                        else I18n.t("util.bookmark", lang),
                        icon = if (bookmarksCount > 0) Icons.Filled.Bookmark else Icons.Filled.BookmarkBorder,
                        active = false,
                        onClick = {
                            val para = chapter.paragraphs.getOrNull(state.paraIndex) ?: return@DockChip
                            AppState.addBookmark(
                                chapter.bookId, chapter.index, state.paraIndex, para.text,
                                AppState.bookmarkNote.value,
                            )
                            AppState.toast(
                                "toast.bm.added", lang,
                                if (lang == "en") chapter.shortEn else chapter.shortZh,
                                state.paraIndex + 1,
                            )
                        },
                    )
                    DockChip(
                        label = I18n.t(if (isLandscape) "portrait" else "landscape", lang),
                        icon = Icons.Filled.Fullscreen,
                        active = false,
                        onClick = {
                            val activity = context as? Activity
                            activity?.requestedOrientation = if (isLandscape) {
                                ActivityInfo.SCREEN_ORIENTATION_PORTRAIT
                            } else {
                                ActivityInfo.SCREEN_ORIENTATION_LANDSCAPE
                            }
                        },
                    )
                }
            }
        }
    }
}

/** Tiny group heading above a dock chip row (10 sp tertiary). */
@Composable
private fun DockGroupLabel(text: String) {
    Text(
        text = text,
        fontSize = 10.sp, fontWeight = FontWeight.W700, color = Ink3,
        modifier = Modifier.padding(top = 10.dp, bottom = 4.dp),
    )
}

@Composable
private fun DockChip(label: String, icon: ImageVector, active: Boolean, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .height(48.dp)
            .clip(RoundedCornerShape(999.dp))
            .background(if (active) OrangeAccent else Surface2)
            .border(1.dp, if (active) OrangeAccent else LineColor, RoundedCornerShape(999.dp))
            .uiClick { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Icon(icon, contentDescription = null, tint = if (active) Color.White else InkText, modifier = Modifier.size(16.dp))
        Spacer(Modifier.width(4.dp))
        Text(
            label, fontSize = 12.sp, fontWeight = FontWeight.W600,
            color = if (active) Color.White else InkText,
        )
    }
}

// ---------------------------------------------------------------------------
// Minimal mode wrapper
// ---------------------------------------------------------------------------

@Composable
private fun MinimalReader(
    chapter: Chapter,
    state: ReaderState,
    lang: String,
    night: Boolean,
    viewModel: ReaderViewModel,
) {
    val colors = MaterialTheme.colorScheme
    val fontChoice by AppState.fontChoice.collectAsStateWithLifecycle()
    val fontSize by AppState.fontSizeSp.collectAsStateWithLifecycle()
    val ttsOn by AppState.ttsOn.collectAsStateWithLifecycle()
    Box(Modifier.fillMaxSize().background(colors.surface)) {
        MinimalStage(
            chapter = chapter,
            state = state,
            fontChoice = fontChoice,
            fontSizeSp = fontSize,
            lang = lang,
            night = night,
            surfaceColor = colors.surface,
            onTapLine = { viewModel.togglePlay() },
            onTapUnit = { p, u -> viewModel.jumpToUnit(p, u) },
        )
        FloatingBall(
            lang = lang,
            playing = state.playing,
            ttsOn = ttsOn,
            positionText = I18n.t("mm.pos", lang, state.paraIndex + 1, chapter.paraCount),
            onPlayPause = { viewModel.togglePlay() },
            onToggleTts = {
                val on = !ttsOn
                AppState.setTtsOn(on)
                AppState.toast(if (on) "toast.tts.on" else "toast.tts.off")
            },
            onOpenSound = {
                viewModel.setMinimal(false)
                viewModel.togglePanel(ReaderPanel.SOUND)
            },
            onHide = { viewModel.setBallHidden(true) },
            onExit = { viewModel.setMinimal(false) },
            ballHidden = state.ballHidden,
            onRecall = { viewModel.setBallHidden(false) },
        )
    }
}
