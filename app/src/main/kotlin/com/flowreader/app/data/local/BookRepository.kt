package com.flowreader.app.data.local

import com.flowreader.app.data.import.NodeJson
import com.flowreader.app.data.import.ParsedBlock
import com.flowreader.app.data.import.ParsedBook
import com.flowreader.app.data.model.Book
import com.flowreader.app.data.model.Chapter
import com.flowreader.app.data.model.ContentBlock
import com.flowreader.app.data.model.ReviewNode
import com.flowreader.app.data.store.SettingsStore
import java.util.UUID
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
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
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    fun observeActiveBook(): Flow<BookWithChapters?> =
        settingsStore.lastBookId.flatMapLatest { lastId ->
            if (lastId != null) {
                combine(
                    bookDao.observeBook(lastId),
                    chapterDao.observeChaptersForBook(lastId),
                ) { book, chapters ->
                    book?.let { BookWithChapters(it, chapters) }
                }
            } else {
                flowOf(null)
            }
        }

    suspend fun getActiveBook(): BookWithChapters? {
        val lastId = settingsStore.lastBookId.first()
        if (lastId != null) {
            val withChapters = chapterDao.getBookWithChapters(lastId)
            if (withChapters != null) return withChapters
        }
        val fallback = bookDao.getFallbackBook() ?: return null
        return chapterDao.getBookWithChapters(fallback.id)
    }

    suspend fun getBookWithChapters(bookId: String): BookWithChapters? =
        chapterDao.getBookWithChapters(bookId)

    suspend fun countBooks(): Int = bookDao.countBooks()

    /**
     * Persist an imported [ParsedBook] as the new active book. History and
     * bookmarks are cleared (preview behaviour); previous books are kept.
     * Returns the new book id.
     */
    suspend fun saveImportedBook(parsed: ParsedBook): String {
        val bookId = "imported-" + UUID.randomUUID().toString()
        val now = System.currentTimeMillis()
        val book = BookEntity(
            id = bookId,
            title = parsed.title,
            editor = null,
            partLabel = null,
            totalParagraphs = parsed.totalParagraphs,
            totalChars = parsed.totalChars,
            totalChaptersClaimed = parsed.chapters.size,
            isImported = true,
            importedAt = now,
        )
        val chapters = parsed.chapters.map { chapter ->
            ChapterEntity(
                id = "$bookId-ch${chapter.index}",
                bookId = bookId,
                index = chapter.index,
                titleZh = chapter.titleZh,
                titleEn = chapter.titleEn,
                shortZh = chapter.titleZh,
                shortEn = chapter.titleEn,
                paragraphsClaimed = chapter.paragraphCount,
                blocksJson = blocksToJson(chapter.blocks.mapIndexed { blockIndex, block ->
                    toStoredBlock(bookId, chapter.index, blockIndex, block)
                }),
            )
        }
        val nodes = parsed.chapters.flatMap { chapter ->
            chapter.blocks.mapIndexedNotNull { blockIndex, block ->
                val nodeName = when (block) {
                    is ParsedBlock.Chart -> block.nodeName
                    is ParsedBlock.Paragraph -> block.nodeName
                } ?: return@mapIndexedNotNull null
                ReviewNodeEntity(
                    id = "$bookId-ch${chapter.index}-n$blockIndex",
                    chapterId = "$bookId-ch${chapter.index}",
                    blockId = blockId(bookId, chapter.index, blockIndex),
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

    /** Rename on commit = instant save (spec §1.3). */
    suspend fun renameNode(nodeId: String, name: String) {
        nodeDao.renameNode(nodeId, name.trim())
    }

    /** Soft-delete; the row stays greyed-out with a Restore button. */
    suspend fun deleteNode(nodeId: String) = nodeDao.setNodeDeleted(nodeId, true)

    suspend fun restoreNode(nodeId: String) = nodeDao.setNodeDeleted(nodeId, false)

    suspend fun exportNodesJson(bookId: String): String =
        NodeJson.export(nodeDao.getNodesForBook(bookId))

    /**
     * Apply an imported node JSON document to [bookId]'s nodes (matched by
     * `id` or `original` name). Returns the number of matched nodes, or -1
     * when the file is not a valid node JSON document.
     */
    suspend fun importNodesJson(bookId: String, json: String): Int {
        val entries = NodeJson.parse(json) ?: return -1
        val current = nodeDao.getNodesForBook(bookId)
        val byId = current.associateBy { it.id }
        val byOriginal = current.associateBy { it.originalName }
        var matched = 0
        for (entry in entries) {
            val node = byId[entry.id] ?: byOriginal[entry.original] ?: continue
            matched++
            nodeDao.renameNode(node.id, entry.name)
            nodeDao.setNodeDeleted(node.id, entry.deleted)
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
            chapterIndex = chapterIndex,
            paraIndex = paraIndex,
            note = note.trim(),
            snippet = snippet,
            createdAt = System.currentTimeMillis(),
        )
        bookmarkDao.insertBookmark(bookmark)
        return bookmark
    }

    suspend fun deleteBookmark(bookmarkId: String) = bookmarkDao.deleteBookmark(bookmarkId)

    // -- History -----------------------------------------------------------

    fun observeHistoryForBook(bookId: String): Flow<List<HistoryEntity>> =
        historyDao.observeHistoryForBook(bookId)

    /**
     * Record a reading position. One row per (book, chapter), updated in
     * place; pruned to the 6 most recent entries (spec §3.4).
     */
    suspend fun recordHistory(bookId: String, chapterIndex: Int, paraIndex: Int) {
        historyDao.upsert(
            HistoryEntity(bookId, chapterIndex, paraIndex, System.currentTimeMillis()),
        )
        historyDao.pruneToSix()
    }

    // -- Progress ----------------------------------------------------------

    suspend fun saveProgress(bookId: String, chapterIndex: Int, paraIndex: Int, unitIndex: Int) {
        progressDao.saveProgress(
            ProgressEntity(bookId, chapterIndex, paraIndex, unitIndex, System.currentTimeMillis()),
        )
    }

    suspend fun getProgress(bookId: String): ProgressEntity? = progressDao.getProgress(bookId)

    fun observeProgress(bookId: String): Flow<ProgressEntity?> = progressDao.observeProgress(bookId)

    // -- Sample book -------------------------------------------------------

    /** Seed the bundled sample book on first launch (spec §8.4, preferred path). */
    suspend fun seedSampleBookIfNeeded(assetJson: String?): Boolean {
        if (countBooks() > 0) return false
        if (assetJson.isNullOrBlank()) return false
        return SampleBookSeeder.seed(db, assetJson)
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
     *   generic strings and the next line is derived as
     *   "下一章：<shortZh> <titleZh>" from the next chapter with content.
     * - A review node's flow/para indices are resolved from its blockId
     *   against the chapter's mapped blocks; a missing block falls back
     *   to flow 0 / para null (same fallback as the asset loader).
     */
    suspend fun mapToUiBook(bwc: BookWithChapters): Book {
        val entity = bwc.book
        val blocksByChapter: List<List<ContentBlock>> =
            bwc.chapters.map { ch -> mapBlocks(blocksFromJson(ch.blocksJson)) }
        val nodesByChapter: List<List<ReviewNode>> =
            bwc.chapters.mapIndexed { i, ch ->
                nodeDao.getNodesForChapter(ch.id)
                    .mapNotNull { e -> mapNode(e, blocksByChapter[i]) }
            }
        val chapters = bwc.chapters.mapIndexed { position, ch ->
            val blocks = blocksByChapter[position]
            val number = ch.index + 1
            val hasContent = blocks.isNotEmpty()
            val nextWithContent = (position + 1 until bwc.chapters.size)
                .firstOrNull { i -> blocksByChapter[i].isNotEmpty() }
                ?.let { bwc.chapters[it] }
            Chapter(
                id = ch.id,
                bookId = ch.bookId,
                index = ch.index,
                number = number,
                titleZh = ch.titleZh,
                titleEn = ch.titleEn,
                shortZh = ch.shortZh,
                shortEn = ch.shortEn,
                headingEn = ch.titleEn.removePrefix("Chapter $number: "),
                paragraphsClaimed = ch.paragraphsClaimed,
                hasSampleContent = hasContent,
                inPreview = hasContent,
                blocks = blocks,
                nodes = nodesByChapter[position],
                endCardHeadingZh = ch.endCardHeadingZh,
                endCardHeadingEn = ch.endCardHeadingEn,
                endCardNextLineZh = ch.endCardNextLineZh
                    ?: nextWithContent?.let { "下一章：${it.shortZh} ${it.titleZh}" },
                endCardNextLineEn = ch.endCardNextLineEn
                    ?: nextWithContent?.let { "Next: ${it.shortEn} · ${it.titleEn}" },
            )
        }
        return Book(
            id = entity.id,
            title = entity.title,
            titleEn = entity.title,
            editor = entity.editor,
            partLabel = entity.partLabel,
            totalParagraphs = entity.totalParagraphs,
            totalChars = entity.totalChars,
            chapters = chapters,
            isImported = entity.isImported,
            importedAt = entity.importedAt,
        )
    }

    /** [StoredBlock] → UI [ContentBlock]; flowIndex counts every block, paraIndex paragraphs only. */
    private fun mapBlocks(stored: List<StoredBlock>): List<ContentBlock> {
        val blocks = ArrayList<ContentBlock>(stored.size)
        var paraIdx = 0
        for ((flowIdx, s) in stored.withIndex()) {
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
        }
        return blocks
    }

    /** [ReviewNodeEntity] → UI [ReviewNode], resolving jump indices from its block. */
    private fun mapNode(e: ReviewNodeEntity, blocks: List<ContentBlock>): ReviewNode {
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
}
