package com.flowreader.app.data.local

import android.util.Log
import com.flowreader.app.data.import.NodeJson
import com.flowreader.app.data.import.ParsedBlock
import com.flowreader.app.data.import.ParsedBook
import com.flowreader.app.data.model.Book
import com.flowreader.app.data.model.Chapter
import com.flowreader.app.data.model.ContentBlock
import com.flowreader.app.data.model.ReviewNode
import com.flowreader.app.data.store.SettingsStore
import java.util.UUID
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf

/**
 * Repository over Room (books, chapters, nodes, bookmarks, history, progress).
 *
 * The UI layer reads books through here and maps [StoredBlock] to its own
 * `ContentBlock` model classes (data/model/); block ids are stable strings
 * shared with [ReviewNodeEntity.blockId].
 *
 * Import semantics (spec §3.4, §8.1 step 6, A15): importing a book replaces
 * the *active* book, clears history + bookmarks, and keeps the previous
 * book's rows in Room (no delete) so a book switcher can be added later.
 */
class BookRepository(
    private val db: AppDatabase,
    private val settingsStore: SettingsStore,
) {
    private val bookDao get() = db.bookDao()
    private val chapterDao get() = db.chapterDao()
    private val nodeDao get() = db.nodeDao()
    private val bookmarkDao get() = db.bookmarkDao()
    private val historyDao get() = db.historyDao()
    private val progressDao get() = db.progressDao()

    // -- Books -------------------------------------------------------------

    /**
     * The active book: `last_book_id` from DataStore when set, else the
     * sample book if present, else the most recently imported book.
     *
     * v1.2 #3 root cause (second half): the old flow emitted `flowOf(null)`
     * whenever `last_book_id` was unset — and nothing ever sets it to the
     * sample book (the seeder only inserts the row), so on a fresh install
     * the live flow never produced the sample book even though
     * [getActiveBook] fell back to it. It also emitted null (ignored by
     * AppState, leaving a stale book on screen) when the stored id pointed
     * at a deleted row. Both cases now fall through to [fallbackBookFlow],
     * matching [getActiveBook]'s fallback, so the live flow and the
     * one-shot read can no longer disagree.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeActiveBook(): Flow<BookWithChapters?> =
        settingsStore.lastBookId.flatMapLatest { lastId ->
            val primary: Flow<BookWithChapters?> = if (lastId != null) {
                combine(
                    bookDao.observeBook(lastId),
                    chapterDao.observeChaptersForBook(lastId),
                ) { book, chapters ->
                    book?.let { BookWithChapters(it, chapters) }
                }
            } else {
                flowOf(null)
            }
            // A null primary (no id stored, or the stored book is gone)
            // falls back to the sample / most-recent book instead of
            // emitting null and stranding the UI on a stale book.
            primary.flatMapLatest { bwc ->
                bwc?.let { flowOf(it) } ?: fallbackBookFlow()
            }
        }

    /**
     * Fallback active book as a flow: the sample book first, else the most
     * recently imported book ([BookDao.getFallbackBook] ordering). Reads
     * the fallback id once, then observes that book's rows so later edits
     * still re-emit. A DB failure yields null, never a crash.
     */
    private fun fallbackBookFlow(): Flow<BookWithChapters?> = flow {
        val fallback = runCatching { bookDao.getFallbackBook() }.getOrNull()
        if (fallback == null) {
            emit(null)
            return@flow
        }
        emitAll(
            combine(
                bookDao.observeBook(fallback.id),
                chapterDao.observeChaptersForBook(fallback.id),
            ) { book, chapters ->
                book?.let { BookWithChapters(it, chapters) }
            },
        )
    }

    suspend fun getActiveBook(): BookWithChapters? {
        // A DB / DataStore failure (or a read racing the first-launch seed)
        // must surface as "no book yet", never as a crash in the caller.
        return try {
            val lastId = settingsStore.lastBookId.first()
            if (lastId != null) {
                val withChapters = chapterDao.getBookWithChapters(lastId)
                if (withChapters != null) return withChapters
            }
            val fallback = bookDao.getFallbackBook() ?: return null
            chapterDao.getBookWithChapters(fallback.id)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "getActiveBook failed; returning null", e)
            null
        }
    }

    suspend fun getBookWithChapters(bookId: String): BookWithChapters? {
        // A blank id or a DB failure is "no such book", never a crash.
        if (bookId.isBlank()) return null
        return try {
            chapterDao.getBookWithChapters(bookId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "getBookWithChapters failed for $bookId", e)
            null
        }
    }

    suspend fun countBooks(): Int = runCatching { bookDao.countBooks() }
        .onFailure { Log.w(TAG, "countBooks failed; reporting 0", it) }
        .getOrDefault(0)

    // -- Bookshelf (v1.2 #4) ------------------------------------------------

    /**
     * One row of the bookshelf: the book, how many chapters it has, and
     * whole-book reading progress (0..1) from its saved [ProgressEntity].
     * [hasProgress] distinguishes "never opened" from "opened at 0%".
     */
    data class BookSummary(
        val book: BookEntity,
        val chapterCount: Int,
        val progressFrac: Float,
        val hasProgress: Boolean,
        /** Saved reading position (0-based chapter / paragraph), null when never opened. */
        val progressChapterIndex: Int?,
        val progressParaIndex: Int?,
    )

    /**
     * All books (imported + sample) with per-book progress, for the
     * bookshelf. Each book's chapters + progress are observed, so an
     * import, a delete, or a reading session re-emits the list. A bad row
     * for one book degrades to that book being skipped, never a crash or
     * an empty shelf.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeAllBooks(): Flow<List<BookSummary>> =
        bookDao.observeAllBooks().flatMapLatest { books ->
            if (books.isEmpty()) return@flatMapLatest flowOf(emptyList())
            combine(
                books.map { entity ->
                    combine(
                        chapterDao.observeChaptersForBook(entity.id),
                        progressDao.observeProgress(entity.id),
                    ) { chapters, progress ->
                        runCatching { toSummary(entity, chapters, progress) }.getOrNull()
                    }
                },
            ) { summaries -> summaries.filterNotNull() }
        }

    private fun toSummary(
        entity: BookEntity,
        chapters: List<ChapterEntity>,
        progress: ProgressEntity?,
    ): BookSummary = BookSummary(
        book = entity,
        chapterCount = chapters.size.coerceAtLeast(0),
        progressFrac = progressFraction(chapters, progress),
        hasProgress = progress != null,
        progressChapterIndex = progress?.chapterIndex?.coerceAtLeast(0),
        progressParaIndex = progress?.paraIndex?.coerceAtLeast(0),
    )

    /**
     * Whole-book progress 0..1: paragraphs in chapters before the saved
     * chapter + paragraphs read in it, over all readable (non-chart)
     * paragraphs. Out-of-range saved indices are clamped; a corrupt
     * chapter's blocks count as 0 paragraphs ([blocksFromJson] already
     * yields an empty list for bad JSON). Never throws.
     */
    private fun progressFraction(
        chapters: List<ChapterEntity>,
        progress: ProgressEntity?,
    ): Float {
        if (progress == null || chapters.isEmpty()) return 0f
        return try {
            val counts = chapters.map { ch ->
                blocksFromJson(ch.blocksJson).count { !it.isChart }.coerceAtLeast(0)
            }
            val total = counts.sum().coerceAtLeast(1)
            val idx = progress.chapterIndex.coerceIn(0, counts.size - 1)
            val before = counts.take(idx).sum()
            val inChapter = (progress.paraIndex + 1)
                .coerceIn(0, counts[idx].coerceAtLeast(1))
            val done = (before + inChapter).coerceIn(0, total)
            (done.toFloat() / total).coerceIn(0f, 1f)
        } catch (e: Exception) {
            Log.w(TAG, "progressFraction failed", e)
            0f
        }
    }

    /**
     * Make [bookId] the active book (bookshelf tap-to-open). Returns false
     * for a blank/unknown id or a write failure — the caller keeps the
     * previous active book instead of crashing.
     */
    suspend fun setActiveBook(bookId: String): Boolean {
        if (bookId.isBlank()) return false
        return try {
            val entity = bookDao.getBook(bookId) ?: return false
            settingsStore.setLastBookId(entity.id)
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "setActiveBook failed for $bookId", e)
            false
        }
    }

    /**
     * Delete an imported book and its chapters, review nodes and bookmarks.
     * The sample book is never deletable (returns false). When the deleted
     * book was the active one, the active book moves to the fallback
     * (sample, else most recent import) so Home never points at a deleted
     * row; when no book remains, the active id is cleared. History and
     * progress rows have no per-book delete — they are keyed by bookId and
     * invisible once the book is gone, and stale history is pruned. One
     * failed sub-delete must not abort the rest. Returns false on failure.
     */
    suspend fun deleteBook(bookId: String): Boolean {
        if (bookId.isBlank()) return false
        return try {
            val entity = bookDao.getBook(bookId) ?: return false
            if (!entity.isImported) return false
            runCatching { nodeDao.deleteNodesForBook(bookId) }
                .onFailure { Log.w(TAG, "deleteBook: nodes failed for $bookId", it) }
            runCatching { chapterDao.deleteChaptersForBook(bookId) }
                .onFailure { Log.w(TAG, "deleteBook: chapters failed for $bookId", it) }
            runCatching {
                bookmarkDao.getBookmarks(bookId).forEach { bookmarkDao.deleteBookmark(it.id) }
            }.onFailure { Log.w(TAG, "deleteBook: bookmarks failed for $bookId", it) }
            runCatching { historyDao.pruneToSix() }
                .onFailure { Log.w(TAG, "deleteBook: history prune failed", it) }
            bookDao.deleteBook(bookId)
            // Read the active id defensively: a DataStore failure here
            // must not report the (already completed) delete as failed.
            val lastId = runCatching { settingsStore.lastBookId.first() }.getOrNull()
            if (lastId == bookId) {
                val fallback = runCatching { bookDao.getFallbackBook() }.getOrNull()
                runCatching { settingsStore.setLastBookId(fallback?.id) }
                    .onFailure { Log.w(TAG, "deleteBook: could not switch active book", it) }
            }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "deleteBook failed for $bookId", e)
            false
        }
    }

    /**
     * Persist an imported [ParsedBook] as the new active book. History and
     * bookmarks are cleared (preview behaviour); previous books are kept.
     * Returns the new book id.
     */
    suspend fun saveImportedBook(parsed: ParsedBook): String {
        val bookId = "imported-" + UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        // A blank title or a negative/duplicate chapter index in parsed
        // input must not produce a broken row: fall back to a generic
        // title and coerce indices to 0.. (the importer already rejects
        // empty documents, this is belt-and-braces for bad parses).
        val title = parsed.title.ifBlank { "Imported book" }
        val book = BookEntity(
            id = bookId,
            title = title,
            editor = null,
            partLabel = null,
            totalParagraphs = parsed.totalParagraphs.coerceAtLeast(0),
            totalChars = parsed.totalChars.coerceAtLeast(0),
            totalChaptersClaimed = parsed.chapters.size.coerceAtLeast(0),
            isImported = true,
            importedAt = now,
        )
        val chapters = parsed.chapters.map { chapter ->
            val index = chapter.index.coerceAtLeast(0)
            ChapterEntity(
                id = "$bookId-ch$index",
                bookId = bookId,
                index = index,
                titleZh = chapter.titleZh,
                titleEn = chapter.titleEn,
                shortZh = chapter.titleZh,
                shortEn = chapter.titleEn,
                paragraphsClaimed = chapter.paragraphCount.coerceAtLeast(0),
                blocksJson = blocksToJson(chapter.blocks.mapIndexed { blockIndex, block ->
                    toStoredBlock(bookId, index, blockIndex, block)
                }),
            )
        }
        val nodes = parsed.chapters.flatMap { chapter ->
            val index = chapter.index.coerceAtLeast(0)
            chapter.blocks.mapIndexedNotNull { blockIndex, block ->
                val nodeName = when (block) {
                    is ParsedBlock.Chart -> block.nodeName
                    is ParsedBlock.Paragraph -> block.nodeName
                } ?: return@mapIndexedNotNull null
                ReviewNodeEntity(
                    id = "$bookId-ch$index-n$blockIndex",
                    chapterId = "$bookId-ch$index",
                    blockId = blockId(bookId, index, blockIndex),
                    originalName = nodeName,
                    name = nodeName,
                    deleted = false,
                    isChart = block is ParsedBlock.Chart,
                )
            }
        }
        // Sequential inserts, each its own transaction (Room forbids suspend
        // DAO calls inside runInTransaction). A crash mid-import leaves a
        // partial book; the importer reports failure and the next launch
        // falls back to the previous active book via getFallbackBook().
        bookDao.insertBook(book)
        chapterDao.insertChapters(chapters)
        if (nodes.isNotEmpty()) nodeDao.insertNodes(nodes)
        historyDao.clearAllHistory()
        bookmarkDao.clearAllBookmarks()
        settingsStore.setLastBookId(bookId)
        return bookId
    }

    private fun blockId(bookId: String, chapterIndex: Int, blockIndex: Int): String =
        "$bookId-ch$chapterIndex-b$blockIndex"

    private fun toStoredBlock(
        bookId: String,
        chapterIndex: Int,
        blockIndex: Int,
        block: ParsedBlock,
    ): StoredBlock = when (block) {
        is ParsedBlock.Paragraph -> StoredBlock.paragraph(
            id = blockId(bookId, chapterIndex, blockIndex),
            text = block.text,
            keyPhrases = block.keyPhrases,
            enNote = block.enNote,
            nodeName = block.nodeName,
        )
        is ParsedBlock.Chart -> StoredBlock.chart(
            id = blockId(bookId, chapterIndex, blockIndex),
            headers = block.headers,
            rows = block.rows,
            caption = block.caption,
            nodeName = block.nodeName,
        )
    }

    // -- Review nodes ------------------------------------------------------

    fun observeNodesForChapter(chapterId: String): Flow<List<ReviewNodeEntity>> =
        nodeDao.observeNodesForChapter(chapterId)

    suspend fun getNodesForChapter(chapterId: String): List<ReviewNodeEntity> =
        nodeDao.getNodesForChapter(chapterId)

    /** Rename on commit = instant save (spec §1.3). Blank names or ids are ignored. */
    suspend fun renameNode(nodeId: String, name: String) {
        if (nodeId.isBlank() || name.isBlank()) return
        try {
            nodeDao.renameNode(nodeId, name.trim())
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "renameNode failed for $nodeId", e)
        }
    }

    /** Soft-delete; the row stays greyed-out with a Restore button. */
    suspend fun deleteNode(nodeId: String) {
        if (nodeId.isBlank()) return
        try {
            nodeDao.setNodeDeleted(nodeId, true)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "deleteNode failed for $nodeId", e)
        }
    }

    suspend fun restoreNode(nodeId: String) {
        if (nodeId.isBlank()) return
        try {
            nodeDao.setNodeDeleted(nodeId, false)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "restoreNode failed for $nodeId", e)
        }
    }

    suspend fun exportNodesJson(bookId: String): String =
        NodeJson.export(nodeDao.getNodesForBook(bookId))

    /**
     * Apply an imported node JSON document to [bookId]'s nodes (matched by
     * `id` or `original` name). Returns the number of matched nodes, or -1
     * when the file is not a valid node JSON document. One bad entry or
     * one failed write must not abort the rest of the import.
     */
    suspend fun importNodesJson(bookId: String, json: String): Int {
        val entries = NodeJson.parse(json) ?: return -1
        val current = try {
            nodeDao.getNodesForBook(bookId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "importNodesJson: could not read nodes for $bookId", e)
            return -1
        }
        val byId = current.associateBy { it.id }
        val byOriginal = current.associateBy { it.originalName }
        var matched = 0
        for (entry in entries) {
            val node = byId[entry.id] ?: byOriginal[entry.original] ?: continue
            if (entry.name.isBlank()) continue
            matched++
            runCatching { nodeDao.renameNode(node.id, entry.name) }
                .onFailure { Log.w(TAG, "importNodesJson: rename failed for ${node.id}", it) }
            runCatching { nodeDao.setNodeDeleted(node.id, entry.deleted) }
                .onFailure { Log.w(TAG, "importNodesJson: delete-flag failed for ${node.id}", it) }
        }
        return matched
    }

    // -- Bookmarks ---------------------------------------------------------

    fun observeBookmarks(bookId: String): Flow<List<BookmarkEntity>> =
        bookmarkDao.observeBookmarks(bookId)

    fun observeBookmarkCount(bookId: String): Flow<Int> =
        bookmarkDao.observeBookmarkCount(bookId)

    /**
     * Add a bookmark at [paraIndex] of [chapterIndex]. The snippet is the
     * paragraph text, whitespace-collapsed, first 44 chars (spec §2.2).
     * Out-of-range indices are clamped, never trusted blindly.
     */
    suspend fun addBookmark(
        bookId: String,
        chapterIndex: Int,
        paraIndex: Int,
        paragraphText: String,
        note: String,
    ): BookmarkEntity {
        val snippet = paragraphText.replace(Regex("\\s+"), " ").trim().take(44)
        val bookmark = BookmarkEntity(
            id = UUID.randomUUID().toString(),
            bookId = bookId,
            chapterIndex = chapterIndex.coerceAtLeast(0),
            paraIndex = paraIndex.coerceAtLeast(0),
            note = note.trim(),
            snippet = snippet,
            createdAt = System.currentTimeMillis(),
        )
        bookmarkDao.insertBookmark(bookmark)
        return bookmark
    }

    suspend fun deleteBookmark(bookmarkId: String) {
        try {
            bookmarkDao.deleteBookmark(bookmarkId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "deleteBookmark failed for $bookmarkId", e)
        }
    }

    // -- History -----------------------------------------------------------

    fun observeHistoryForBook(bookId: String): Flow<List<HistoryEntity>> =
        historyDao.observeHistoryForBook(bookId)

    /**
     * Record a reading position. One row per (book, chapter), updated in
     * place; pruned to the 6 most recent entries (spec §3.4). A failed
     * history write must never interrupt reading.
     */
    suspend fun recordHistory(bookId: String, chapterIndex: Int, paraIndex: Int) {
        try {
            historyDao.upsert(
                HistoryEntity(
                    bookId,
                    chapterIndex.coerceAtLeast(0),
                    paraIndex.coerceAtLeast(0),
                    System.currentTimeMillis(),
                ),
            )
            historyDao.pruneToSix()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "recordHistory failed for $bookId", e)
        }
    }

    // -- Progress ----------------------------------------------------------

    suspend fun saveProgress(bookId: String, chapterIndex: Int, paraIndex: Int, unitIndex: Int) {
        try {
            progressDao.saveProgress(
                ProgressEntity(
                    bookId,
                    chapterIndex.coerceAtLeast(0),
                    paraIndex.coerceAtLeast(0),
                    unitIndex.coerceAtLeast(0),
                    System.currentTimeMillis(),
                ),
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "saveProgress failed for $bookId", e)
        }
    }

    suspend fun getProgress(bookId: String): ProgressEntity? {
        return try {
            progressDao.getProgress(bookId)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "getProgress failed for $bookId", e)
            null
        }
    }

    fun observeProgress(bookId: String): Flow<ProgressEntity?> = progressDao.observeProgress(bookId)

    // -- Sample book -------------------------------------------------------

    /** Seed the bundled sample book on first launch (spec §8.4, preferred path). */
    suspend fun seedSampleBookIfNeeded(assetJson: String?): Boolean {
        if (countBooks() > 0) return false
        if (assetJson.isNullOrBlank()) return false
        return try {
            SampleBookSeeder.seed(db, assetJson)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "Sample-book seeding failed", e)
            false
        }
    }

    // -- UI mapping (persistence handoff) ----------------------------------

    /**
     * Map a Room [BookWithChapters] (plus its review nodes) to the UI [Book]
     * model. This is the persistence handoff: the UI reads books through
     * [observeActiveBook] and this mapping, never the in-memory sample asset.
     *
     * Field derivations (Room does not store these):
     * - `Book.titleEn` is not stored in Room (and nothing in the UI reads
     *   it — chapter titles carry the English text), so it falls back to
     *   the Chinese title.
     * - `Chapter.number` = index + 1. The seeder sets index = number - 1
     *   for the sample book, and the splitter numbers imported chapters
     *   from 0, so this holds for both.
     * - `headingEn` = titleEn with a leading "Chapter N: " prefix stripped
     *   (the asset's headingEn is exactly that); imported books have
     *   titleEn == titleZh, so nothing is stripped.
     * - `hasSampleContent` / `inPreview` = whether the chapter has any
     *   blocks (metadata-only chapters, e.g. sample ch. 1/4, have none).
     * - End-card copy: the dedicated heading / next line stored on the
     *   chapter (sample book, from the asset) win; when absent (imported
     *   books, metadata-only chapters) the heading falls back to the UI's
     *   generic strings and the next line is derived from the next chapter
     *   with content — the next chapter's title, exactly once (see
     *   [nextLineZh]/[nextLineEn]; the old derivation concatenated
     *   short + title, which are the same string for imported books and
     *   printed the title twice). A stored next line is also passed
     *   through [dedupeDoubledTitle] so a doubled title already in the
     *   database cannot reach the end card either.
     * - A review node's flow/para indices are resolved from its blockId
     *   against the chapter's mapped blocks; a missing block falls back
     *   to flow 0 / para null (same fallback as the asset loader).
     */
    suspend fun mapToUiBook(bwc: BookWithChapters): Book {
        val entity = bwc.book
        // Hardening (v1.2 crash work): one bad chapter row, one corrupt
        // blocks JSON, or one failed node read must not kill the whole
        // book — that chapter is skipped (or mapped with empty blocks /
        // nodes) and the rest still renders. A catastrophic failure
        // returns a shell book (title + no chapters) instead of throwing
        // into the UI collector.
        return try {
            val chapters = bwc.chapters
            val blocksByChapter: List<List<ContentBlock>> =
                chapters.map { ch ->
                    runCatching { mapBlocks(blocksFromJson(ch.blocksJson)) }
                        .getOrDefault(emptyList())
                }
            val nodesByChapter: List<List<ReviewNode>> =
                chapters.mapIndexed { i, ch ->
                    runCatching {
                        nodeDao.getNodesForChapter(ch.id)
                            .mapNotNull { e -> mapNode(e, blocksByChapter.getOrNull(i).orEmpty()) }
                    }.getOrDefault(emptyList())
                }
            val mappedChapters = chapters.mapIndexedNotNull { position, ch ->
                runCatching {
                    val blocks = blocksByChapter.getOrNull(position).orEmpty()
                    val number = (ch.index + 1).coerceAtLeast(1)
                    val hasContent = blocks.isNotEmpty()
                    val nextWithContent = (position + 1 until chapters.size)
                        .firstOrNull { i -> blocksByChapter.getOrNull(i)?.isNotEmpty() == true }
                        ?.let { chapters[it] }
                    Chapter(
                        id = ch.id,
                        bookId = ch.bookId,
                        index = ch.index.coerceAtLeast(0),
                        number = number,
                        titleZh = ch.titleZh,
                        titleEn = ch.titleEn,
                        shortZh = ch.shortZh,
                        shortEn = ch.shortEn,
                        headingEn = ch.titleEn.removePrefix("Chapter $number: "),
                        paragraphsClaimed = ch.paragraphsClaimed?.coerceAtLeast(0),
                        hasSampleContent = hasContent,
                        inPreview = hasContent,
                        blocks = blocks,
                        nodes = nodesByChapter.getOrNull(position).orEmpty(),
                        endCardHeadingZh = ch.endCardHeadingZh,
                        endCardHeadingEn = ch.endCardHeadingEn,
                        endCardNextLineZh = ch.endCardNextLineZh?.let { dedupeDoubledTitle(it) }
                            ?: nextWithContent?.let { nextLineZh(it) },
                        endCardNextLineEn = ch.endCardNextLineEn?.let { dedupeDoubledTitle(it) }
                            ?: nextWithContent?.let { nextLineEn(it) },
                    )
                }.getOrNull()
            }
            Book(
                id = entity.id,
                title = entity.title,
                titleEn = entity.title,
                editor = entity.editor,
                partLabel = entity.partLabel,
                totalParagraphs = entity.totalParagraphs.coerceAtLeast(0),
                totalChars = entity.totalChars.coerceAtLeast(0),
                chapters = mappedChapters,
                isImported = entity.isImported,
                importedAt = entity.importedAt,
            )
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.w(TAG, "mapToUiBook failed for ${entity.id}; returning shell book", e)
            Book(
                id = entity.id,
                title = entity.title,
                titleEn = entity.title,
                editor = entity.editor,
                partLabel = entity.partLabel,
                totalParagraphs = entity.totalParagraphs.coerceAtLeast(0),
                totalChars = entity.totalChars.coerceAtLeast(0),
                chapters = emptyList(),
                isImported = entity.isImported,
                importedAt = entity.importedAt,
            )
        }
    }

    /**
     * [StoredBlock] → UI [ContentBlock]; flowIndex counts every block,
     * paraIndex paragraphs only. A block with a blank id is skipped (a
     * node can never resolve to it, and a blank id would break the
     * reader's block lookup); a single bad block never aborts the chapter.
     */
    private fun mapBlocks(stored: List<StoredBlock>): List<ContentBlock> {
        val blocks = ArrayList<ContentBlock>(stored.size)
        var paraIdx = 0
        for ((flowIdx, s) in stored.withIndex()) {
            if (s.id.isBlank()) continue
            runCatching {
                if (s.isChart) {
                    blocks += ContentBlock.Chart(
                        id = s.id,
                        flowIndex = flowIdx,
                        tag = "Chart node",
                        headers = s.headers,
                        rows = s.rows,
                        caption = s.caption.orEmpty(),
                        nodeName = s.nodeName,
                    )
                } else {
                    blocks += ContentBlock.Paragraph(
                        id = s.id,
                        flowIndex = flowIdx,
                        paraIndex = paraIdx++,
                        text = s.text.orEmpty(),
                        keyPhrases = s.keyPhrases,
                        enNote = s.enNote,
                        nodeName = s.nodeName,
                    )
                }
            }.onFailure { Log.w(TAG, "mapBlocks: skipping bad block at flow $flowIdx", it) }
        }
        return blocks
    }

    /**
     * [ReviewNodeEntity] → UI [ReviewNode], resolving jump indices from
     * its block. Returns null for a row with a blank id / chapterId /
     * blockId (the caller drops it) instead of surfacing a broken node;
     * a missing block falls back to flow 0 / para null.
     */
    private fun mapNode(e: ReviewNodeEntity, blocks: List<ContentBlock>): ReviewNode? {
        if (e.id.isBlank() || e.chapterId.isBlank() || e.blockId.isBlank()) return null
        val target = blocks.firstOrNull { block ->
            when (block) {
                is ContentBlock.Paragraph -> block.id == e.blockId
                is ContentBlock.Chart -> block.id == e.blockId
            }
        }
        return ReviewNode(
            id = e.id,
            chapterId = e.chapterId,
            blockId = e.blockId,
            originalName = e.originalName,
            name = e.name,
            deleted = e.deleted,
            isChart = e.isChart,
            paraIndex = (target as? ContentBlock.Paragraph)?.paraIndex,
            flowIndex = when (target) {
                is ContentBlock.Paragraph -> target.flowIndex
                is ContentBlock.Chart -> target.flowIndex
                null -> 0
            },
        )
    }

    /**
     * Derived end-card next line, Chinese.
     *
     * ROOT CAUSE of the duplicated end-card title (acceptance screenshot:
     * "下一章：1.2 为什么要拍这支片子 1.2 为什么要拍这支片子"): the old
     * derivation was `"下一章：${shortZh} ${titleZh}"`, but short and title
     * are the SAME string for every chapter this path can produce — for
     * imported books the splitter copies the heading into both fields,
     * and for the sample book the seeder copied titleZh into shortZh.
     * Concatenating them printed the title twice. The short form is now
     * used only when it actually adds something the title does not
     * already say (and a short form that is a prefix of the title, e.g.
     * "第三章" vs "第三章 认识世界和改造世界", also collapses to the title).
     */
    private fun nextLineZh(next: ChapterEntity): String {
        val short = next.shortZh.trim()
        val title = next.titleZh.trim()
        val label = when {
            short.isEmpty() || short == title -> title
            title.startsWith(short) -> title
            else -> "$short $title"
        }
        return "下一章：$label"
    }

    /** Derived end-card next line, English — same dedupe as [nextLineZh]. */
    private fun nextLineEn(next: ChapterEntity): String {
        val short = next.shortEn.trim()
        val title = next.titleEn.trim()
        val label = when {
            short.isEmpty() || short == title -> title
            title.startsWith(short) -> title
            else -> "$short · $title"
        }
        return "Next: $label"
    }

    /**
     * Collapse a title printed twice in a row inside a stored end-card
     * line ("下一章：A A" / "Next: A · A" → "下一章：A" / "Next: A").
     * Only fires on an exact immediate repeat of the same segment, so
     * legitimate lines (e.g. the sample ch. 2 line
     * "下一章：第三章 认识世界和改造世界 · 7 段预览节选") pass through
     * untouched. Belt-and-braces for rows already seeded with a doubled
     * line — the derivation fix above stops new ones from being created.
     */
    private fun dedupeDoubledTitle(line: String): String {
        val trimmed = line.trim()
        val match = DOUBLED_TITLE_REGEX.matchEntire(trimmed) ?: return trimmed
        return (match.groupValues[1] + match.groupValues[2]).trim()
    }

    companion object {
        private const val TAG = "BookRepository"

        /**
         * Optional "下一章："/"Next: " prefix, then a segment repeated
         * once, separated by a space or " · ". Group 1 = prefix (may be
         * empty), group 2 = the title printed once.
         */
        private val DOUBLED_TITLE_REGEX =
            Regex("""^(.*?(?:：|:)\s*)?(.+?)(?:\s+·\s+|\s+)\2$""")
    }
}
