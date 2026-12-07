package com.flowreader.app.ui.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircleOutline
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Headphones
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Minimize
import androidx.compose.material.icons.filled.Person
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material.icons.filled.VolumeUp
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flowreader.app.FlowReaderApp
import com.flowreader.app.audio.SplashAudio
import com.flowreader.app.data.import.BookImporter
import com.flowreader.app.data.model.Chapter
import com.flowreader.app.ui.AppState
import com.flowreader.app.ui.I18n
import com.flowreader.app.ui.reader.OpenPanel
import com.flowreader.app.ui.theme.Ink2
import com.flowreader.app.ui.theme.Ink3
import com.flowreader.app.ui.theme.InkText
import com.flowreader.app.ui.theme.LineColor
import com.flowreader.app.ui.theme.NightHero
import com.flowreader.app.ui.theme.OrangeAccent
import com.flowreader.app.ui.theme.SoftBackground
import com.flowreader.app.ui.theme.Surface2
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.util.Calendar
import java.util.Locale

/**
 * Home screen — ARCHITECTURE.md §1.2.
 * Chapter list is exactly the 4 preview rows (A4: chapters 5–47 are not
 * invented; they appear only after a real import).
 * Date is the real current date (A2), greeting follows the hour.
 * "我的" tab is a no-op, matching the preview (A1).
 */
@Composable
fun HomeScreen(
    onOpenReader: (chapter: Int, para: Int, panel: OpenPanel, minimal: Boolean, play: Boolean) -> Unit,
) {
    val lang by AppState.language.collectAsStateWithLifecycle()
    val night by AppState.night.collectAsStateWithLifecycle()
    val book by AppState.book.collectAsStateWithLifecycle()
    val history by AppState.history.collectAsStateWithLifecycle()
    val progress by AppState.progress.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    var showSplash by remember { mutableStateOf(false) }

    // ---- Import entry point (item 1): pick a TXT/MD/DOCX, parse it into a
    // Book via BookImporter, toast the result, then open the Reader at the
    // imported book's first chapter (number 1).
    val context = LocalContext.current
    val importScope = rememberCoroutineScope()
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        importScope.launch {
            val importer = (context.applicationContext as FlowReaderApp).container.bookImporter
            try {
                val result = importer.importDocument(uri)
                AppState.toast(
                    "toast.import.success",
                    AppState.language.value,
                    result.title, result.chapterCount, result.paragraphCount, result.nodeCount,
                )
                // Wait for the Room active book to switch to the imported
                // book (item 7 binding) before opening the Reader, so the
                // Reader loads the imported book and not the stale sample.
                withTimeoutOrNull(5_000) {
                    AppState.book.first { it?.id == result.bookId }
                }
                onOpenReader(1, 0, OpenPanel.NONE, false, false)
            } catch (e: BookImporter.ImportException) {
                AppState.showToast(
                    if (AppState.language.value == "en") e.failure.messageEn
                    else e.failure.messageZh,
                )
            }
        }
    }
    val launchImport = {
        importLauncher.launch(BookImporter.IMPORT_MIME_TYPES)
    }

    Box(
        Modifier
            .fillMaxSize()
            .background(colors.background),
    ) {
      Column(Modifier.fillMaxSize()) {
        Column(
            Modifier
                .weight(1f)
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp),
        ) {
            Spacer(Modifier.height(22.dp))
            // Header: date + greeting + avatar.
            Row(verticalAlignment = Alignment.Top) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = homeDate(lang),
                        fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ink2,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = greeting(lang),
                        fontSize = 26.sp, fontWeight = FontWeight.W900,
                        lineHeight = 34.sp, color = colors.onBackground,
                    )
                }
                Box(
                    modifier = Modifier
                        .size(40.dp)
                        .clip(CircleShape)
                        .background(InkText),
                    contentAlignment = Alignment.Center,
                ) {
                    Text("F", fontSize = 15.sp, fontWeight = FontWeight.W900, color = Color.White)
                }
            }
            Spacer(Modifier.height(12.dp))
            // Hero card.
            val heroFrac = heroProgress(book?.chapters, progress?.chapterIndex, progress?.paraIndex)
            val heroMeta = if (progress == null || history.isEmpty()) {
                I18n.t("hero.meta.fresh", lang)
            } else {
                val ch = book?.chapters?.getOrNull(progress!!.chapterIndex)
                val time = java.text.SimpleDateFormat("HH:mm", Locale.getDefault())
                    .format(java.util.Date(progress!!.updatedAt))
                I18n.t(
                    "hero.meta.history", lang,
                    if (lang == "en") (ch?.shortEn ?: "") else (ch?.shortZh ?: ""),
                    progress!!.paraIndex + 1, time,
                )
            }
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(28.dp))
                    .background(if (night) NightHero else InkText)
                    .padding(20.dp),
            ) {
                // Decorative accent circle, top-right.
                Box(
                    Modifier
                        .align(Alignment.TopEnd)
                        .size(72.dp)
                        .offset(x = 24.dp, y = (-24).dp)
                        .clip(CircleShape)
                        .background(OrangeAccent.copy(alpha = 0.35f)),
                )
                Column {
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.14f))
                            .padding(horizontal = 10.dp, vertical = 4.dp),
                    ) {
                        Text(
                            I18n.t("hero.tag", lang),
                            fontSize = 11.sp, fontWeight = FontWeight.W700, color = Color.White,
                        )
                    }
                    Spacer(Modifier.height(12.dp))
                    Text(
                        text = I18n.t("hero.title", lang),
                        fontSize = 21.sp, fontWeight = FontWeight.W800,
                        lineHeight = 29.sp, color = Color.White,
                        modifier = Modifier.fillMaxWidth(0.85f),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = I18n.t("hero.sub", lang),
                        fontSize = 13.sp, color = Color.White.copy(alpha = 0.72f),
                    )
                    Spacer(Modifier.height(14.dp))
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(7.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(Color.White.copy(alpha = 0.22f)),
                    ) {
                        Box(
                            Modifier
                                .fillMaxWidth(heroFrac)
                                .height(7.dp)
                                .clip(RoundedCornerShape(999.dp))
                                .background(OrangeAccent),
                        )
                    }
                    Spacer(Modifier.height(10.dp))
                    Row {
                        Text(
                            text = heroMeta,
                            fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f),
                            modifier = Modifier.weight(1f),
                        )
                        Text(
                            text = I18n.t("hero.chars", lang),
                            fontSize = 12.sp, color = Color.White.copy(alpha = 0.75f),
                        )
                    }
                    Spacer(Modifier.height(14.dp))
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(46.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(OrangeAccent)
                            .clickable {
                                val target = lastPosition(book?.chapters, history)
                                onOpenReader(target.first, target.second, OpenPanel.NONE, false, true)
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (history.isEmpty()) I18n.t("hero.cta", lang) else I18n.t("hero.continue", lang),
                            fontSize = 15.sp, fontWeight = FontWeight.W900, color = Color.White,
                        )
                    }
                }
            }
            Spacer(Modifier.height(12.dp))
            // Replay splash.
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(44.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(colors.surface)
                    .border(1.dp, LineColor, RoundedCornerShape(14.dp))
                    .clickable { showSplash = true },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center,
            ) {
                Icon(Icons.Filled.VolumeUp, contentDescription = null, tint = OrangeAccent, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text(
                    I18n.t("home.replay", lang),
                    fontSize = 13.sp, fontWeight = FontWeight.W700, color = colors.onBackground,
                )
            }
            Spacer(Modifier.height(12.dp))
            // 2×2 mini-card grid.
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MiniCard(
                    icon = Icons.Filled.UploadFile,
                    title = I18n.t("card.import.b", lang),
                    sub = I18n.t("card.import.s", lang),
                    modifier = Modifier.weight(1f),
                    onClick = launchImport,
                )
                MiniCard(
                    icon = Icons.Filled.Headphones,
                    title = I18n.t("card.sound.b", lang),
                    sub = I18n.t("card.sound.s", lang),
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenReader(2, 0, OpenPanel.SOUND, false, false) },
                )
            }
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                MiniCard(
                    icon = Icons.Filled.Mic,
                    title = I18n.t("card.tts.b", lang),
                    sub = I18n.t("card.tts.s", lang),
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenReader(2, 0, OpenPanel.VOICE, false, false) },
                )
                MiniCard(
                    icon = Icons.Filled.Minimize,
                    title = I18n.t("card.min.b", lang),
                    sub = I18n.t("card.min.s", lang),
                    modifier = Modifier.weight(1f),
                    onClick = { onOpenReader(2, 0, OpenPanel.NONE, true, false) },
                )
            }
            Spacer(Modifier.height(16.dp))
            // Section title.
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = I18n.t("home.chapters", lang),
                    fontSize = 16.sp, fontWeight = FontWeight.W800, color = colors.onBackground,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = I18n.t("home.chapters.note", lang),
                    fontSize = 12.sp, color = Ink3,
                )
            }
            Spacer(Modifier.height(8.dp))
            // Chapter list — exactly the 4 preview rows.
            (book?.chapters ?: emptyList()).forEach { ch ->
                ChapterRow(chapter = ch, lang = lang) {
                    when (ch.number) {
                        1 -> {
                            AppState.toast("toast.ch1")
                            onOpenReader(2, 0, OpenPanel.NONE, false, false)
                        }
                        4 -> {
                            AppState.toast("toast.ch4")
                            onOpenReader(3, 0, OpenPanel.NONE, false, false)
                        }
                        else -> onOpenReader(ch.number, 0, OpenPanel.NONE, false, false)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Spacer(Modifier.height(8.dp))
            Text(
                text = I18n.t("home.foot", lang),
                fontSize = 12.sp, color = Ink3,
                textAlign = TextAlign.Center,
                modifier = Modifier.fillMaxWidth(),
            )
            Spacer(Modifier.height(16.dp))
        }
        // Bottom tab bar (Home only).
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .background(colors.surface)
                .border(1.dp, LineColor)
                .padding(vertical = 6.dp),
        ) {
            TabItem(icon = Icons.Filled.Home, label = I18n.t("tab.home", lang), active = true, onClick = {})
            TabItem(icon = Icons.Filled.Book, label = I18n.t("tab.read", lang), active = false, onClick = {
                val target = lastPosition(book?.chapters, history)
                onOpenReader(target.first, target.second, OpenPanel.NONE, false, false)
            })
            TabItem(icon = Icons.Filled.AddCircleOutline, label = I18n.t("tab.import", lang), active = false, onClick = launchImport)
            // 我的: no handler at all in the preview (A1) — deliberately a no-op.
            TabItem(icon = Icons.Filled.Person, label = I18n.t("tab.me", lang), active = false, onClick = {})
        }
      }
      if (showSplash) {
          val container = (context.applicationContext as FlowReaderApp).container
          SplashReplay(
              lang = lang,
              splashAudio = container.splashAudio,
              scope = container.mainScope,
              onDone = { showSplash = false },
          )
      }
    }
}

private fun lastPosition(
    chapters: List<Chapter>?,
    history: List<com.flowreader.app.data.model.HistoryEntry>,
): Pair<Int, Int> {
    val top = history.firstOrNull()
    if (top != null) {
        val number = chapters?.getOrNull(top.chapterIndex)?.number ?: 2
        return number to top.paraIndex
    }
    return 2 to 0
}

private fun heroProgress(
    chapters: List<Chapter>?,
    chapterIndex: Int?,
    paraIndex: Int?,
): Float {
    if (chapterIndex == null || paraIndex == null) return 0.02f
    val ch = chapters?.getOrNull(chapterIndex) ?: return 0.02f
    return ((paraIndex + 1).toFloat() / ch.paraCount.coerceAtLeast(1)).coerceAtLeast(0.02f)
}

private fun homeDate(lang: String): String {
    val now = LocalDate.now()
    return if (lang == "en") {
        now.format(DateTimeFormatter.ofPattern("EEEE, MMM d", Locale.ENGLISH))
    } else {
        now.format(DateTimeFormatter.ofPattern("M月d日 · EEEE", Locale.CHINESE))
    }
}

private fun greeting(lang: String): String {
    val hour = Calendar.getInstance().get(Calendar.HOUR_OF_DAY)
    val key = when (hour) {
        in 5..11 -> "home.hi1.morning"
        in 12..17 -> "home.hi1.afternoon"
        else -> "home.hi1"
    }
    val hi1 = I18n.t(key, lang)
    val hi2 = I18n.t("home.hi2", lang)
    return "$hi1\n$hi2"
}

@Composable
private fun MiniCard(icon: ImageVector, title: String, sub: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Column(
        modifier = modifier
            .height(104.dp)
            .clip(RoundedCornerShape(24.dp))
            .background(Surface2)
            .clickable { onClick() }
            .padding(18.dp),
    ) {
        Box(
            modifier = Modifier
                .size(34.dp)
                .clip(RoundedCornerShape(11.dp))
                .background(SoftBackground),
            contentAlignment = Alignment.Center,
        ) {
            Icon(icon, contentDescription = null, tint = OrangeAccent, modifier = Modifier.size(19.dp))
        }
        Spacer(Modifier.height(8.dp))
        Text(title, fontSize = 14.sp, fontWeight = FontWeight.W800, color = InkText)
        Text(sub, fontSize = 12.sp, color = Ink2, lineHeight = 16.sp)
    }
}

@Composable
private fun ChapterRow(chapter: Chapter, lang: String, onClick: () -> Unit) {
    val number = "%02d".format(chapter.number)
    val title = if (lang == "en") chapter.titleEn else chapter.titleZh
    val sub = if (lang == "en") {
        "Chapter ${chapter.number} · ${chapter.paragraphsClaimed ?: chapter.paraCount} paras" +
            if (chapter.hasSampleContent) " · In preview" else ""
    } else {
        "第${cnNum(chapter.number)}章 · ${chapter.paragraphsClaimed ?: chapter.paraCount} 段" +
            if (chapter.hasSampleContent) " · 预览含本章" else ""
    }
    val nodeCount = chapter.nodes.size
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(MaterialTheme.colorScheme.surface)
            .border(1.dp, LineColor, RoundedCornerShape(18.dp))
            .clickable { onClick() }
            .padding(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(Surface2),
            contentAlignment = Alignment.Center,
        ) {
            Text(number, fontSize = 13.sp, fontWeight = FontWeight.W900, color = InkText)
        }
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            Text(
                title, fontSize = 14.sp, fontWeight = FontWeight.W600,
                color = MaterialTheme.colorScheme.onBackground,
                maxLines = 1, overflow = TextOverflow.Ellipsis,
            )
            Text(sub, fontSize = 12.sp, color = Ink2)
        }
        if (nodeCount > 0) {
            Row(
                modifier = Modifier
                    .clip(RoundedCornerShape(999.dp))
                    .background(SoftBackground)
                    .padding(horizontal = 8.dp, vertical = 3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = I18n.t("nodes3", lang).replace("3", nodeCount.toString()),
                    fontSize = 11.sp, fontWeight = FontWeight.W700, color = OrangeAccent,
                )
            }
        }
    }
}

private fun cnNum(n: Int): String = when (n) {
    1 -> "一"; 2 -> "二"; 3 -> "三"; 4 -> "四"; 5 -> "五"
    6 -> "六"; 7 -> "七"; 8 -> "八"; 9 -> "九"; 10 -> "十"
    else -> n.toString()
}

@Composable
private fun RowScope.TabItem(icon: ImageVector, label: String, active: Boolean, onClick: () -> Unit) {
    Column(
        modifier = Modifier
            .weight(1f)
            .height(46.dp)
            .clickable { onClick() },
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (active) OrangeAccent else Ink2, modifier = Modifier.size(21.dp))
        Text(label, fontSize = 11.sp, color = if (active) OrangeAccent else Ink2)
    }
}

// ---------------------------------------------------------------------------
// Splash replay overlay (§1.1, visual only — creak/meow audio is the
// audio agent's SplashAudio wiring point).
// Pixel-block wooden lattice window drawn with Canvas rects; auto-dismiss
// after ~1.68 s; tap anywhere skips immediately.
// ---------------------------------------------------------------------------

@Composable
private fun SplashReplay(
    lang: String,
    splashAudio: SplashAudio,
    scope: CoroutineScope,
    onDone: () -> Unit,
) {
    // Item 4: the real creak-then-meow sequence (creak 170 ms, meow 950 ms)
    // starts with the overlay. `scope` is the app-level mainScope so the
    // sounds play to completion even after the overlay dismisses.
    LaunchedEffect(Unit) {
        splashAudio.playSequence(scope)
        delay(1680)
        splashAudio.cancelSequence()
        onDone()
    }
    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFFFBF2DC))
            .clickable {
                // Tap-to-skip: both sounds immediately, still creak first.
                splashAudio.playImmediately(scope)
                onDone()
            },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Canvas(modifier = Modifier.size(252.dp, 280.dp)) {
                val w = size.width
                val h = size.height
                val px = w / 36f
                // Sky
                drawRect(Color(0xFFA5DFF7), Offset(0f, 0f), Size(w, h))
                // Sun (pixel blocks, top-left)
                drawRect(Color(0xFFFFC93C), Offset(px * 4, px * 4), Size(px * 5, px * 5))
                // Clouds
                drawRect(Color.White, Offset(px * 18, px * 6), Size(px * 10, px * 3))
                drawRect(Color.White, Offset(px * 24, px * 10), Size(px * 8, px * 3))
                // Hills
                drawRect(Color(0xFF8CCB68), Offset(0f, h * 0.62f), Size(w, h * 0.38f))
                drawRect(Color(0xFF66B44A), Offset(0f, h * 0.72f), Size(w, h * 0.28f))
                drawRect(Color(0xFF4E9A3D), Offset(0f, h * 0.84f), Size(w, h * 0.16f))
                // Pixel Siamese cat (dark silhouette blocks, bottom centre)
                val cat = Color(0xFF3A3230)
                drawRect(cat, Offset(px * 15, h - px * 9), Size(px * 6, px * 5))
                drawRect(cat, Offset(px * 14, h - px * 12), Size(px * 2, px * 3))
                drawRect(cat, Offset(px * 20, h - px * 12), Size(px * 2, px * 3))
                drawRect(cat, Offset(px * 15, h - px * 4), Size(px * 6, px * 4))
                // Frame
                val frame = Color(0xFF6B4423)
                drawRect(frame, Offset(0f, 0f), Size(w, px * 2))
                drawRect(frame, Offset(0f, h - px * 2), Size(w, px * 2))
                drawRect(frame, Offset(0f, 0f), Size(px * 2, h))
                drawRect(frame, Offset(w - px * 2, 0f), Size(px * 2, h))
                drawRect(Color(0xFF9C6B34), Offset(px * 2, 0f), Size(px, h))
                drawRect(Color(0xFF9C6B34), Offset(w - px * 3, 0f), Size(px, h))
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = buildAnnotatedString {
                    append("Flow")
                    withStyle(SpanStyle(color = OrangeAccent)) { append("Reader") }
                },
                fontSize = 21.sp, fontWeight = FontWeight.W900,
                letterSpacing = 3.sp, color = InkText,
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = I18n.t("splash.hint", lang),
                fontSize = 12.sp, color = Color(0xFF8A7A5C),
            )
        }
    }
}
