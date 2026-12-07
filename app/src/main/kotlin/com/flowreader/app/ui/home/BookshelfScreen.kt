package com.flowreader.app.ui.home

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Book
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.UploadFile
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.flowreader.app.CrashContext
import com.flowreader.app.data.local.BookRepository
import com.flowreader.app.ui.AppState
import com.flowreader.app.ui.components.uiClick
import com.flowreader.app.ui.reader.OpenPanel
import com.flowreader.app.ui.theme.Ink2
import com.flowreader.app.ui.theme.Ink3
import com.flowreader.app.ui.theme.InkText
import com.flowreader.app.ui.theme.LineColor
import com.flowreader.app.ui.theme.OrangeAccent
import com.flowreader.app.ui.theme.SoftBackground
import com.flowreader.app.ui.theme.Surface2
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Bookshelf ("我的" tab, v1.2 #4) — Clean Light + Bento, soft-orange accent.
 *
 * Lists ALL books (imported + sample) with title, chapter/paragraph counts
 * and whole-book progress. Tapping a book makes it the current book on Home
 * ([AppState.setActiveBook]) and opens the Reader at its saved position
 * (or chapter 1 when never opened). Imported books can be deleted with a
 * confirm dialog; the sample book cannot be deleted. The list is live from
 * Room ([AppState.allBooks]), so an import or a delete updates it with no
 * restart.
 */
@Composable
fun BookshelfScreen(
    onOpenReader: (chapter: Int, para: Int, panel: OpenPanel, minimal: Boolean, play: Boolean) -> Unit,
    onNavigateHome: () -> Unit,
) {
    val lang by AppState.language.collectAsStateWithLifecycle()
    val books by AppState.allBooks.collectAsStateWithLifecycle()
    val currentBook by AppState.book.collectAsStateWithLifecycle()
    val history by AppState.history.collectAsStateWithLifecycle()
    val colors = MaterialTheme.colorScheme
    val scope = rememberCoroutineScope()
    val launchImport = rememberImportLauncher(onOpenReader)
    var pendingDelete by remember { mutableStateOf<BookRepository.BookSummary?>(null) }

    LaunchedEffect(Unit) {
        CrashContext.screen = "bookshelf"
        CrashContext.clearReading()
    }

    fun openBook(summary: BookRepository.BookSummary) {
        val totalChapters = summary.chapterCount.coerceAtLeast(1)
        val chapterNumber = ((summary.progressChapterIndex ?: 0) + 1)
            .coerceIn(1, totalChapters)
        val para = (summary.progressParaIndex ?: 0).coerceAtLeast(0)
        AppState.setActiveBook(summary.book.id)
        scope.launch {
            // Wait for the Room active book to switch (same pattern as the
            // import flow) so the Reader opens the tapped book, not the
            // one that was active before.
            withTimeoutOrNull(3_000) {
                AppState.book.first { it?.id == summary.book.id }
            }
            onOpenReader(chapterNumber, para, OpenPanel.NONE, false, summary.hasProgress)
        }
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
                // Header: title + count + import button.
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (lang == "en") "My Bookshelf" else "我的书架",
                            fontSize = 26.sp, fontWeight = FontWeight.W900,
                            lineHeight = 34.sp, color = colors.onBackground,
                        )
                        Spacer(Modifier.height(4.dp))
                        Text(
                            text = if (lang == "en") "${books.size} books"
                            else "共 ${books.size} 本",
                            fontSize = 13.sp, fontWeight = FontWeight.Medium, color = Ink2,
                        )
                    }
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(999.dp))
                            .background(OrangeAccent)
                            .uiClick { launchImport() }
                            .padding(horizontal = 14.dp, vertical = 9.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            Icons.Filled.UploadFile, contentDescription = null,
                            tint = Color.White, modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text(
                            text = if (lang == "en") "Import" else "导入",
                            fontSize = 13.sp, fontWeight = FontWeight.W800, color = Color.White,
                        )
                    }
                }
                Spacer(Modifier.height(16.dp))
                if (books.isEmpty()) {
                    // Empty shelf — point at the import action, don't show
                    // the sample book's title here.
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(24.dp))
                            .background(Surface2)
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally,
                    ) {
                        Text(
                            text = if (lang == "en") "Your bookshelf is empty"
                            else "书架还是空的",
                            fontSize = 15.sp, fontWeight = FontWeight.W800, color = InkText,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = if (lang == "en") "Import a TXT / MD / DOCX to start reading"
                            else "导入 TXT / MD / DOCX 文档，开始阅读",
                            fontSize = 13.sp, color = Ink2,
                        )
                        Spacer(Modifier.height(14.dp))
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(999.dp))
                                .background(OrangeAccent)
                                .uiClick { launchImport() }
                                .padding(horizontal = 18.dp, vertical = 11.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = if (lang == "en") "Import a document" else "导入文档",
                                fontSize = 14.sp, fontWeight = FontWeight.W900, color = Color.White,
                            )
                        }
                    }
                } else {
                    books.forEach { summary ->
                        BookRow(
                            summary = summary,
                            lang = lang,
                            isCurrent = summary.book.id == currentBook?.id,
                            onOpen = { openBook(summary) },
                            onDelete = { pendingDelete = summary },
                        )
                        Spacer(Modifier.height(12.dp))
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
            // Bottom tab bar (shared with Home; 我的 is the active tab).
            BottomTabBar(
                active = BottomTab.BOOKSHELF,
                onHome = onNavigateHome,
                onRead = {
                    val target = lastPosition(currentBook?.chapters, history)
                    onOpenReader(target.first, target.second, OpenPanel.NONE, false, false)
                },
                onImport = launchImport,
                onBookshelf = {},
            )
        }
    }

    // Delete confirm (v1.2 #4: delete only with a confirm step).
    val toDelete = pendingDelete
    if (toDelete != null) {
        AlertDialog(
            onDismissRequest = { pendingDelete = null },
            title = {
                Text(
                    text = toDelete.book.title,
                    fontSize = 17.sp, fontWeight = FontWeight.W800, color = InkText,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
            },
            text = {
                Text(
                    text = if (lang == "en") {
                        "Delete this book? Its chapters, review nodes and bookmarks will be removed. This cannot be undone."
                    } else {
                        "删除这本书？章节、复习节点和书签都会一起删除，无法恢复。"
                    },
                    fontSize = 14.sp, color = Ink2,
                )
            },
            confirmButton = {
                TextButton(onClick = {
                    pendingDelete = null
                    AppState.deleteBook(toDelete.book.id) { ok ->
                        AppState.showToast(
                            if (lang == "en") {
                                if (ok) "Book deleted" else "Delete failed"
                            } else {
                                if (ok) "已删除该书" else "删除失败"
                            },
                        )
                    }
                }) {
                    Text(
                        text = if (lang == "en") "Delete" else "删除",
                        fontSize = 14.sp, fontWeight = FontWeight.W800, color = OrangeAccent,
                    )
                }
            },
            dismissButton = {
                TextButton(onClick = { pendingDelete = null }) {
                    Text(
                        text = if (lang == "en") "Cancel" else "取消",
                        fontSize = 14.sp, color = Ink2,
                    )
                }
            },
        )
    }
}

/** One bookshelf row: title, counts, progress, current-book mark, delete. */
@Composable
private fun BookRow(
    summary: BookRepository.BookSummary,
    lang: String,
    isCurrent: Boolean,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val book = summary.book
    val colors = MaterialTheme.colorScheme
    val meta = if (lang == "en") {
        "${summary.chapterCount} chapters · ${book.totalParagraphs.coerceAtLeast(0)} paras"
    } else {
        "${summary.chapterCount} 章 · ${book.totalParagraphs.coerceAtLeast(0)} 段"
    }
    val progressLabel = if (!summary.hasProgress) {
        if (lang == "en") "Not started" else "未开始"
    } else {
        val pct = (summary.progressFrac * 100).toInt().coerceIn(0, 100)
        if (lang == "en") "Read $pct%" else "已读 $pct%"
    }
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(18.dp))
            .background(colors.surface)
            .border(
                width = if (isCurrent) 1.5.dp else 1.dp,
                color = if (isCurrent) OrangeAccent else LineColor,
                shape = RoundedCornerShape(18.dp),
            )
            .uiClick { onOpen() }
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(44.dp)
                    .clip(RoundedCornerShape(13.dp))
                    .background(SoftBackground),
                contentAlignment = Alignment.Center,
            ) {
                Icon(Icons.Filled.Book, contentDescription = null, tint = OrangeAccent, modifier = Modifier.size(22.dp))
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    text = book.title,
                    fontSize = 15.sp, fontWeight = FontWeight.W800,
                    color = colors.onBackground,
                    maxLines = 2, overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(3.dp))
                Text(meta, fontSize = 12.sp, color = Ink2)
            }
            if (book.isImported) {
                IconButton(onClick = onDelete, modifier = Modifier.size(40.dp)) {
                    Icon(Icons.Filled.Delete, contentDescription = null, tint = Ink3, modifier = Modifier.size(20.dp))
                }
            }
        }
        Spacer(Modifier.height(10.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            // Progress bar.
            Box(
                Modifier
                    .weight(1f)
                    .height(6.dp)
                    .clip(RoundedCornerShape(999.dp))
                    .background(LineColor),
            ) {
                if (summary.hasProgress) {
                    Box(
                        Modifier
                            .fillMaxWidth(summary.progressFrac.coerceIn(0.02f, 1f))
                            .height(6.dp)
                            .clip(RoundedCornerShape(999.dp))
                            .background(OrangeAccent),
                    )
                }
            }
            Spacer(Modifier.width(10.dp))
            Text(progressLabel, fontSize = 12.sp, fontWeight = FontWeight.W700, color = Ink2)
            if (isCurrent) {
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(SoftBackground)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = if (lang == "en") "Reading" else "正在读",
                        fontSize = 11.sp, fontWeight = FontWeight.W700, color = OrangeAccent,
                    )
                }
            } else {
                Spacer(Modifier.width(8.dp))
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(999.dp))
                        .background(Surface2)
                        .padding(horizontal = 8.dp, vertical = 3.dp),
                ) {
                    Text(
                        text = if (book.isImported) {
                            if (lang == "en") "Imported" else "已导入"
                        } else {
                            if (lang == "en") "Sample" else "示例"
                        },
                        fontSize = 11.sp, fontWeight = FontWeight.W700, color = Ink2,
                    )
                }
            }
        }
    }
}
