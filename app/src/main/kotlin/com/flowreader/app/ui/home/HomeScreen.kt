package com.flowreader.app.ui.home

import android.net.Uri
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.core.CubicBezierEasing
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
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
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flowreader.app.CrashContext
import com.flowreader.app.CrashLog
import com.flowreader.app.FlowReaderApp
import com.flowreader.app.R
import com.flowreader.app.audio.SplashAudio
import com.flowreader.app.data.import.BookImporter
import com.flowreader.app.data.model.Book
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
import com.flowreader.app.ui.theme.PureWhite
import com.flowreader.app.ui.theme.SoftBackground
import com.flowreader.app.ui.theme.Surface2
import com.flowreader.app.ui.components.uiClick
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
 * The hero card shows the ACTUAL current book (v1.2 #3): title, subtitle,
 * character count and progress all come from [AppState.book], never from
 * the hardcoded sample-book strings — importing a book updates the hero
 * as soon as Room emits it. Chapter list is exactly the 4 preview rows
 * for the sample book (A4: chapters 5–47 are not invented; they appear
 * only after a real import).
 * Date is the real current date (A2), greeting follows the hour.
 * "我的" opens the bookshelf (v1.2 #4).
 *
 * [rememberImportLauncher] is shared with the bookshelf so both screens
 * import through the same flow (toast → wait for the Room active book to
 * switch → open the Reader at chapter 1).
 */
@Composable
fun HomeScreen(
    onOpenReader: (chapter: Int, para: Int, panel: OpenPanel, minimal: Boolean, play: Boolean) -> Unit,
    onOpenBookshelf: () -> Unit,
) {
    val lang by AppState.language.collectAsStateWithLifecycle()
    val night by AppState.night.collectAsStateWithLifecycle()
    val book by AppState.book.collectAsStateWithLifecycle()
    val history by AppState.history.collectAsStateWithLifecycle()
    val progress by AppState.progress.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    var showSplash by remember { mutableStateOf(false) }
    val context = LocalContext.current

    // Crash context (gap 2): entering Home means the user is not reading —
    // a crash here must log screen=home, not a stale reader chapter.
    LaunchedEffect(Unit) {
        CrashContext.screen = "home"
        CrashContext.clearReading()
    }

    // ---- Import entry point (item 1): shared with the bookshelf —
    // see [rememberImportLauncher].
    val launchImport = rememberImportLauncher(onOpenReader)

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
            Spacer(Modifier.height(8.dp))
            val crashLogAvailable = remember { CrashLog.hasLogs(context) }
            if (crashLogAvailable) {
                Text(
                    text = if (lang == "en") "Export crash log" else "导出崩溃日志",
                    fontSize = 11.sp,
                    color = Ink3,
                    modifier = Modifier
                        .padding(bottom = 6.dp)
                        .clickable {
                            runCatching {
                                CrashLog.shareIntent(context)?.let { intent -> intent.addFlags(android.content.Intent.FLAG_ACTIVITY_NEW_TASK); context.startActivity(intent) }
                            }
                        },
                )
            }
            Spacer(Modifier.height(4.dp))
            // Hero card — v1.2 #3: everything here comes from the ACTUAL
            // current book (AppState.book). The old code rendered the
            // hardcoded sample-book strings (hero.title / hero.sub /
            // hero.chars / hero.meta.fresh), so the card always said
            // "2027 考研政治核心背诵笔记" no matter what was imported.
            // With no book at all (empty library) the card becomes an
            // import prompt instead of showing the sample title.
            val heroFrac = heroProgress(book, progress?.chapterIndex, progress?.paraIndex)
            // Plain local copy: smart casts do not apply to the delegated
            // `book` val, so the null-checked uses below go through this.
            val currentBook = book
            val heroTitle = currentBook?.title?.takeIf { it.isNotBlank() }
                ?: I18n.t("card.import.b", lang)
            val heroTag = if (currentBook?.isImported == true) {
                // "背诵部分" is sample-book-only; an imported book just says "正在读".
                if (lang == "en") "Now reading" else "正在读"
            } else {
                I18n.t("hero.tag", lang)
            }
            val heroSub = when {
                currentBook == null -> I18n.t("card.import.s", lang)
                !currentBook.editor.isNullOrBlank() || !currentBook.partLabel.isNullOrBlank() ->
                    listOfNotNull(currentBook.editor, currentBook.partLabel).joinToString(" · ")
                lang == "en" -> "${currentBook.chapters.size} chapters · ${currentBook.totalParagraphs} paras"
                else -> "${currentBook.chapters.size} 章 · ${currentBook.totalParagraphs} 段"
            }
            val heroChars = if (currentBook == null) "" else formatCharCount(currentBook.totalChars, lang)
            val heroMeta = if (currentBook == null) {
                ""
            } else if (progress == null || history.isEmpty()) {
                if (lang == "en") "Not started · 0 / ${currentBook.totalParagraphs} paras"
                else "尚未开始 · 0 / ${currentBook.totalParagraphs} 段"
            } else {
                val ch = currentBook.chapters.getOrNull(progress!!.chapterIndex)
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
                    if (currentBook != null) {
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(Color.White.copy(alpha = 0.14f))
                                .padding(horizontal = 10.dp, vertical = 4.dp),
                        ) {
                            Text(
                                heroTag,
                                fontSize = 11.sp, fontWeight = FontWeight.W700, color = Color.White,
                            )
                        }
                        Spacer(Modifier.height(12.dp))
                    }
                    Text(
                        text = heroTitle,
                        fontSize = 21.sp, fontWeight = FontWeight.W800,
                        lineHeight = 29.sp, color = Color.White,
                        modifier = Modifier.fillMaxWidth(0.85f),
                    )
                    Spacer(Modifier.height(6.dp))
                    Text(
                        text = heroSub,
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
                            text = heroChars,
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
                            .uiClick {
                                if (currentBook == null) {
                                    launchImport()
                                } else {
                                    val target = lastPosition(currentBook.chapters, history)
                                    onOpenReader(target.first, target.second, OpenPanel.NONE, false, true)
                                }
                            },
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.Center,
                    ) {
                        Icon(Icons.Filled.PlayArrow, contentDescription = null, tint = Color.White, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = when {
                                currentBook == null -> I18n.t("card.import.b", lang)
                                history.isEmpty() -> I18n.t("hero.cta", lang)
                                else -> I18n.t("hero.continue", lang)
                            },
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
                    .uiClick { showSplash = true },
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
                    text = if (lang == "en") "${book?.chapters?.size ?: 0} chapters"
                    else "共 ${book?.chapters?.size ?: 0} 章",
                    fontSize = 12.sp, color = Ink3,
                )
            }
            Spacer(Modifier.height(8.dp))
            // Chapter list — exactly the 4 preview rows for the sample
            // book; an imported book lists its own real chapters.
            // The ch.1 / ch.4 redirects ("not in the preview, opening
            // ch. 2 / 3") are sample-book-only: an imported book's
            // chapters 1 and 4 have real content and open directly.
            val isSampleBook = book?.isImported == false
            (book?.chapters ?: emptyList()).forEach { ch ->
                ChapterRow(chapter = ch, lang = lang) {
                    if (isSampleBook) {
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
                    } else {
                        onOpenReader(ch.number, 0, OpenPanel.NONE, false, false)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            Spacer(Modifier.height(8.dp))
            // The "sample content is excerpted" footer only applies to the
            // sample book — an imported book is the user's full document.
            if (isSampleBook) {
                Text(
                    text = I18n.t("home.foot", lang),
                    fontSize = 12.sp, color = Ink3,
                    textAlign = TextAlign.Center,
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            Spacer(Modifier.height(16.dp))
        }
        // Bottom tab bar (shared with the bookshelf).
        BottomTabBar(
            active = BottomTab.HOME,
            onHome = {},
            onRead = {
                val target = lastPosition(book?.chapters, history)
                onOpenReader(target.first, target.second, OpenPanel.NONE, false, false)
            },
            onImport = launchImport,
            onBookshelf = onOpenBookshelf,
        )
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

/**
 * Shared document-import launcher (Home + bookshelf).
 *
 * Picks a TXT/MD/DOCX, parses it into a Book via BookImporter, toasts the
 * result, then opens the Reader at the imported book's first chapter
 * (number 1). Waits for the Room active book to switch to the imported
 * book (item 7 binding) before opening the Reader, so the Reader loads
 * the imported book and not the stale sample.
 */
@Composable
internal fun rememberImportLauncher(
    onOpenReader: (chapter: Int, para: Int, panel: OpenPanel, minimal: Boolean, play: Boolean) -> Unit,
): () -> Unit {
    val context = LocalContext.current
    val importScope = rememberCoroutineScope()
    val importLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.OpenDocument(),
    ) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        // Confirm the pick registered at once — a big DOCX can take seconds
        // to parse, and before this the screen gave no feedback at all.
        AppState.toast("toast.import.start")
        importScope.launch {
            val importer = (context.applicationContext as FlowReaderApp).container.bookImporter
            try {
                val result = importer.importDocument(uri)
                AppState.toast(
                    "toast.import.success",
                    AppState.language.value,
                    result.title, result.chapterCount, result.paragraphCount, result.nodeCount,
                )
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
    return { importLauncher.launch(BookImporter.IMPORT_MIME_TYPES) }
}

/** Bottom-tab destinations shared by Home and the bookshelf. */
internal enum class BottomTab { HOME, READ, IMPORT, BOOKSHELF }

/**
 * The bottom tab bar (Home + bookshelf share it so the tabs always behave
 * the same). [active] is the tab this screen is on; IMPORT is an action,
 * not a destination, so it is never the active tab.
 */
@Composable
internal fun BottomTabBar(
    active: BottomTab,
    onHome: () -> Unit,
    onRead: () -> Unit,
    onImport: () -> Unit,
    onBookshelf: () -> Unit,
) {
    val lang by AppState.language.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .background(colors.surface)
            .border(1.dp, LineColor)
            .padding(vertical = 6.dp),
    ) {
        TabItem(icon = Icons.Filled.Home, label = I18n.t("tab.home", lang), active = active == BottomTab.HOME, playSound = active != BottomTab.HOME, onClick = onHome)
        TabItem(icon = Icons.Filled.Book, label = I18n.t("tab.read", lang), active = false, onClick = onRead)
        TabItem(icon = Icons.Filled.AddCircleOutline, label = I18n.t("tab.import", lang), active = false, onClick = onImport)
        TabItem(icon = Icons.Filled.Person, label = I18n.t("tab.me", lang), active = active == BottomTab.BOOKSHELF, playSound = active != BottomTab.BOOKSHELF, onClick = onBookshelf)
    }
}

/** Last reading position from history (shared by Home and the bookshelf). */
internal fun lastPosition(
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

/**
 * Whole-book progress 0..1 for the hero bar (v1.2 #3): paragraphs in
 * chapters before the saved one + paragraphs read in it, over all
 * readable paragraphs. The old version was chapter-relative only, so the
 * bar barely moved in a 47-chapter book. Out-of-range indices are
 * clamped; no progress yet reads as the 0.02 floor so the bar stays visible.
 */
private fun heroProgress(
    book: Book?,
    chapterIndex: Int?,
    paraIndex: Int?,
): Float {
    val chapters = book?.chapters ?: return 0.02f
    if (chapters.isEmpty()) return 0.02f
    val total = chapters.sumOf { it.paraCount }.coerceAtLeast(1)
    if (chapterIndex == null || paraIndex == null) return 0.02f
    val idx = chapterIndex.coerceIn(0, chapters.size - 1)
    val ch = chapters.getOrNull(idx) ?: return 0.02f
    val before = chapters.take(idx).sumOf { it.paraCount }
    val done = (before + (paraIndex + 1).coerceIn(0, ch.paraCount)).coerceIn(0, total)
    return (done.toFloat() / total).coerceIn(0.02f, 1f)
}

/** "约 6.7 万字" / "≈ 67,000 chars" from the real character count. */
private fun formatCharCount(totalChars: Int, lang: String): String {
    val n = totalChars.coerceAtLeast(0)
    return if (lang == "en") {
        "≈ ${"%,d".format(n)} chars"
    } else if (n >= 10_000) {
        "约 ${"%.1f".format(n / 10_000.0)} 万字"
    } else {
        "约 $n 字"
    }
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
            .uiClick { onClick() }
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
            .uiClick { onClick() }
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
private fun RowScope.TabItem(icon: ImageVector, label: String, active: Boolean, playSound: Boolean = true, onClick: () -> Unit) {
    // No-op tabs (already-active Home, 我的) stay silent: a click sound
    // must never promise an action that does not happen.
    val tap = if (playSound) Modifier.uiClick { onClick() } else Modifier.clickable { onClick() }
    Column(
        modifier = Modifier
            .weight(1f)
            .height(46.dp)
            .then(tap),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        Icon(icon, contentDescription = label, tint = if (active) OrangeAccent else Ink2, modifier = Modifier.size(21.dp))
        Text(label, fontSize = 11.sp, color = if (active) OrangeAccent else Ink2)
    }
}

// ---------------------------------------------------------------------------
// Splash replay overlay (§1.1 / 验收 #1) — the preview's animated sequence,
// not a static image. Pure-white Clean Light background. Timeline (ms):
//   0     window + cat fade/scale in (win-in, 450 ms)
//   160   sashes start swinging open (rotateY ±103°, 620 ms, ease .65,0,.3,1)
//   170   real creak (SplashAudio — bundled window_creak.mp3)
//   480   cat blinks (lids cover the eyes, ~140 ms)
//   600   "FlowReader" wordmark fades in + orange rule grows to 56 dp
//   850   "轻点任意处跳过" hint fades in
//   950   real meow (SplashAudio — bundled kitten_meow.mp3)
//   1320  whole overlay fades out (250 ms)
//   1680  done (matches the preview's kill at 1680 ms)
// Tap anywhere: both sounds immediately, still creak first, quick 160 ms fade.
// The cat is the bundled pixel Siamese (R.drawable.splash_cat — cream body,
// dark ears/face/paws, blue eyes), NOT a black silhouette.
// ---------------------------------------------------------------------------

private object SplashTimeline {
    const val SASH_START_MS = 160L
    const val BLINK_ON_MS = 480L
    const val WORD_MS = 600L
    const val BLINK_OFF_MS = 620L
    const val HINT_MS = 850L
    const val FADE_MS = 1320L
    const val DONE_MS = 1680L
}

@Composable
private fun SplashReplay(
    lang: String,
    splashAudio: SplashAudio,
    scope: CoroutineScope,
    onDone: () -> Unit,
) {
    var finished by remember { mutableStateOf(false) }
    var entered by remember { mutableStateOf(false) }
    var sashOpen by remember { mutableStateOf(false) }
    var blink by remember { mutableStateOf(false) }
    var wordVisible by remember { mutableStateOf(false) }
    var hintVisible by remember { mutableStateOf(false) }
    var fading by remember { mutableStateOf(false) }
    var skipped by remember { mutableStateOf(false) }

    val density = LocalDensity.current
    val sceneLiftPx = with(density) { 8.dp.toPx() }
    val wordLiftPx = with(density) { 8.dp.toPx() }
    val catLiftPx = with(density) { 1.5.dp.toPx() }

    // Window in: fade + scale .94 → 1 + rise 8 dp, 450 ms.
    val sceneAlpha by animateFloatAsState(
        targetValue = if (entered) 1f else 0f,
        animationSpec = tween(450, easing = FastOutSlowInEasing), label = "sceneAlpha",
    )
    val sceneScale by animateFloatAsState(
        targetValue = if (entered) 1f else 0.94f,
        animationSpec = tween(450, easing = FastOutSlowInEasing), label = "sceneScale",
    )
    val sceneLift by animateFloatAsState(
        targetValue = if (entered) 0f else sceneLiftPx,
        animationSpec = tween(450, easing = FastOutSlowInEasing), label = "sceneLift",
    )
    // Sashes swing open: rotateY 0 → ±103°, 620 ms, preview easing.
    val sashAngle by animateFloatAsState(
        targetValue = if (sashOpen) 103f else 0f,
        animationSpec = tween(620, easing = CubicBezierEasing(0.65f, 0f, 0.3f, 1f)),
        label = "sashAngle",
    )
    // Cat breathes gently once the window is open.
    val catScale by animateFloatAsState(
        targetValue = if (sashOpen) 1.016f else 1f,
        animationSpec = tween(360), label = "catScale",
    )
    val catLift by animateFloatAsState(
        targetValue = if (sashOpen) -catLiftPx else 0f,
        animationSpec = tween(360), label = "catLift",
    )
    // Blink: lids drop over the eyes in 70 ms.
    val lidScaleY by animateFloatAsState(
        targetValue = if (blink) 1f else 0f,
        animationSpec = tween(70), label = "lidScaleY",
    )
    // Wordmark + rule + hint fade in.
    val wordAlpha by animateFloatAsState(
        targetValue = if (wordVisible) 1f else 0f,
        animationSpec = tween(300), label = "wordAlpha",
    )
    val wordLift by animateFloatAsState(
        targetValue = if (wordVisible) 0f else wordLiftPx,
        animationSpec = tween(300), label = "wordLift",
    )
    val ruleWidth by animateDpAsState(
        targetValue = if (wordVisible) 56.dp else 0.dp,
        animationSpec = tween(300, easing = CubicBezierEasing(0.22f, 1f, 0.36f, 1f)),
        label = "ruleWidth",
    )
    val hintAlpha by animateFloatAsState(
        targetValue = if (hintVisible) 1f else 0f,
        animationSpec = tween(300), label = "hintAlpha",
    )
    // Fade out (250 ms normally, 160 ms on skip).
    val overlayAlpha by animateFloatAsState(
        targetValue = if (fading) 0f else 1f,
        animationSpec = tween(if (skipped) 160 else 250), label = "overlayAlpha",
    )

    fun finishFast() {
        if (finished) return
        finished = true
        skipped = true
        fading = true
        splashAudio.playImmediately(scope)
        scope.launch {
            delay(180)
            onDone()
        }
    }

    LaunchedEffect(Unit) {
        entered = true
        splashAudio.playSequence(scope)
        delay(SplashTimeline.SASH_START_MS)
        if (finished) return@LaunchedEffect
        sashOpen = true
        delay(SplashTimeline.BLINK_ON_MS - SplashTimeline.SASH_START_MS)
        if (finished) return@LaunchedEffect
        blink = true
        delay(SplashTimeline.WORD_MS - SplashTimeline.BLINK_ON_MS)
        if (finished) return@LaunchedEffect
        wordVisible = true
        delay(SplashTimeline.BLINK_OFF_MS - SplashTimeline.WORD_MS)
        if (finished) return@LaunchedEffect
        blink = false
        delay(SplashTimeline.HINT_MS - SplashTimeline.BLINK_OFF_MS)
        if (finished) return@LaunchedEffect
        hintVisible = true
        delay(SplashTimeline.FADE_MS - SplashTimeline.HINT_MS)
        if (finished) return@LaunchedEffect
        fading = true
        delay(SplashTimeline.DONE_MS - SplashTimeline.FADE_MS)
        if (finished) return@LaunchedEffect
        onDone()
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .graphicsLayer { alpha = overlayAlpha }
            .background(PureWhite)
            .clickable { finishFast() },
        contentAlignment = Alignment.Center,
    ) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            // Scene: window + sill, with the win-in transform.
            Box(
                modifier = Modifier.graphicsLayer {
                    alpha = sceneAlpha
                    scaleX = sceneScale
                    scaleY = sceneScale
                    translationY = sceneLift
                },
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    // Pixel-block wooden lattice window, 252 × 280 dp.
                    Box(
                        modifier = Modifier
                            .size(252.dp, 280.dp)
                            .shadow(
                                elevation = 10.dp,
                                shape = RoundedCornerShape(12.dp),
                                ambientColor = Color(0xFF78501E).copy(alpha = 0.16f),
                                spotColor = Color(0xFF78501E).copy(alpha = 0.16f),
                            )
                            .clip(RoundedCornerShape(12.dp))
                            .background(Color(0xFFBFE3F2)),
                    ) {
                        // Pixel sky: sun, clouds, hills.
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val w = size.width
                            val h = size.height
                            val px = w / 36f
                            drawRect(Color(0xFFFFC93C), Offset(px * 4, px * 4), Size(px * 5, px * 5))
                            drawRect(Color.White, Offset(px * 18, px * 6), Size(px * 10, px * 3))
                            drawRect(Color.White, Offset(px * 24, px * 10), Size(px * 8, px * 3))
                            drawRect(Color(0xFF8CCB68), Offset(0f, h * 0.62f), Size(w, h * 0.38f))
                            drawRect(Color(0xFF66B44A), Offset(0f, h * 0.72f), Size(w, h * 0.28f))
                            drawRect(Color(0xFF4E9A3D), Offset(0f, h * 0.84f), Size(w, h * 0.16f))
                        }
                        // Two lattice sashes, hinged at the outer edges.
                        SashPanel(
                            left = true,
                            angle = -sashAngle,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .offset(y = 10.dp)
                                .size(126.dp, 260.dp),
                        )
                        SashPanel(
                            left = false,
                            angle = sashAngle,
                            modifier = Modifier
                                .align(Alignment.TopStart)
                                .offset(x = 126.dp, y = 10.dp)
                                .size(126.dp, 260.dp),
                        )
                        // Wooden frame, drawn over the sash edges.
                        Canvas(modifier = Modifier.fillMaxSize()) {
                            val outer = 1.dp.toPx()
                            val ring = 2.dp.toPx()
                            val frame = 10.dp.toPx()
                            drawRoundRect(
                                color = Color(0xFF8A6742),
                                topLeft = Offset(outer, outer),
                                size = Size(size.width - 2 * outer, size.height - 2 * outer),
                                cornerRadius = CornerRadius(12.dp.toPx()),
                                style = Stroke(ring),
                            )
                            drawRoundRect(
                                color = Color(0xFFB98A5E),
                                topLeft = Offset(ring + frame / 2, ring + frame / 2),
                                size = Size(size.width - 2 * (ring + frame / 2), size.height - 2 * (ring + frame / 2)),
                                cornerRadius = CornerRadius(10.dp.toPx()),
                                style = Stroke(frame),
                            )
                        }
                        // Pixel Siamese cat, sitting on the sill line.
                        Box(
                            modifier = Modifier
                                .align(Alignment.BottomCenter)
                                .offset(y = (-10).dp)
                                .size(118.dp)
                                .graphicsLayer {
                                    scaleX = catScale
                                    scaleY = catScale
                                    translationY = catLift
                                },
                        ) {
                            Image(
                                painter = painterResource(R.drawable.splash_cat),
                                contentDescription = null,
                                modifier = Modifier.fillMaxSize(),
                            )
                            // Blink lids (eye positions measured on the cat art,
                            // same fractions as the preview): dark-brown lids
                            // drop from the top of each eye.
                            Box(
                                modifier = Modifier
                                    .offset(x = 44.1.dp, y = 35.2.dp)
                                    .size(10.9.dp, 7.6.dp)
                                    .graphicsLayer {
                                        scaleY = lidScaleY
                                        transformOrigin = TransformOrigin(0.5f, 0f)
                                    }
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color(0xFF43301F)),
                            )
                            Box(
                                modifier = Modifier
                                    .offset(x = 66.1.dp, y = 32.1.dp)
                                    .size(9.3.dp, 7.7.dp)
                                    .graphicsLayer {
                                        scaleY = lidScaleY
                                        transformOrigin = TransformOrigin(0.5f, 0f)
                                    }
                                    .clip(RoundedCornerShape(2.dp))
                                    .background(Color(0xFF43301F)),
                            )
                        }
                    }
                    // Windowsill, slightly wider than the window.
                    Canvas(
                        modifier = Modifier
                            .offset(y = (-2).dp)
                            .width(278.dp)
                            .height(12.dp)
                            .clip(RoundedCornerShape(4.dp)),
                    ) {
                        drawRect(Color(0xFFC08A48), Offset.Zero, Size(size.width, size.height / 2))
                        drawRect(Color(0xFF9C6B34), Offset(0f, size.height / 2), Size(size.width, size.height / 2))
                    }
                }
            }
            Spacer(Modifier.height(20.dp))
            Text(
                text = buildAnnotatedString {
                    append("Flow")
                    withStyle(SpanStyle(color = OrangeAccent)) { append("Reader") }
                },
                fontSize = 21.sp, fontWeight = FontWeight.W900,
                letterSpacing = 3.sp, color = InkText,
                modifier = Modifier.graphicsLayer {
                    alpha = wordAlpha
                    translationY = wordLift
                },
            )
            Spacer(Modifier.height(8.dp))
            Box(
                Modifier
                    .width(ruleWidth)
                    .height(2.dp)
                    .clip(RoundedCornerShape(2.dp))
                    .background(OrangeAccent),
            )
            Spacer(Modifier.height(10.dp))
            Text(
                text = I18n.t("splash.hint", lang),
                fontSize = 12.sp, color = Color(0xFF8A7A5C),
                modifier = Modifier.graphicsLayer { alpha = hintAlpha },
            )
        }
    }
}

/**
 * One lattice sash of the splash window: translucent glass with a diagonal
 * shine, wooden lattice bars (two horizontals, one vertical at the inner
 * edge). Rotates open around its outer edge via [angle] (rotateY degrees).
 */
@Composable
private fun SashPanel(left: Boolean, angle: Float, modifier: Modifier = Modifier) {
    val density = LocalDensity.current
    Box(
        modifier = modifier.graphicsLayer {
            rotationY = angle
            transformOrigin = TransformOrigin(if (left) 0f else 1f, 0.5f)
            cameraDistance = 12f * density.density
        },
    ) {
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            val bar = 8.dp.toPx()
            // Glass: white, brighter at the top.
            drawRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.22f),
                        Color.White.copy(alpha = 0.06f),
                    ),
                    start = Offset.Zero,
                    end = Offset(0f, h),
                ),
            )
            // Diagonal shine.
            val shine = Path().apply {
                moveTo(0f, 0f)
                lineTo(w * 0.6f, 0f)
                lineTo(w * 0.25f, h)
                lineTo(0f, h)
                close()
            }
            drawPath(
                path = shine,
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.White.copy(alpha = 0.34f),
                        Color.White.copy(alpha = 0f),
                    ),
                    start = Offset.Zero,
                    end = Offset(w * 0.5f, h * 0.5f),
                ),
            )
            // Lattice bars: two horizontals + one vertical at the inner edge.
            val wood = Color(0xFFA9805B)
            val highlight = Color.White.copy(alpha = 0.25f)
            fun hBar(y: Float) {
                drawRect(wood, Offset(0f, y), Size(w, bar))
                drawRect(highlight, Offset(0f, y), Size(w, 2.dp.toPx()))
            }
            hBar(h * 0.32f)
            hBar(h * 0.65f)
            val vx = if (left) w - bar else 0f
            drawRect(wood, Offset(vx, 0f), Size(bar, h))
            drawRect(highlight, Offset(vx, 0f), Size(2.dp.toPx(), h))
        }
    }
}
