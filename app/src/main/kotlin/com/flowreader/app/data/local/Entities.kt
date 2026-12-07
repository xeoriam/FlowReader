package com.flowreader.app.data.local

import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.Index
import androidx.room.PrimaryKey

/**
 * Room entities for FlowReader (ARCHITECTURE.md §2.2, §8.4).
 *
 * Persistence split: Room holds everything that is content or user data
 * (books, chapters, blocks, review nodes, bookmarks, history, progress).
 * Settings live in DataStore (see data/store/SettingsStore.kt).
 *
 * Content blocks are stored as a JSON column on the chapter (v1 decision
 * from the spec §2.2: "blocks as a JSON column on the chapter for v1").
 * See [BlockJson] for the serialised shape. Block ids are stable strings
 * (e.g. "sample-ch2-p1") so [ReviewNodeEntity.blockId] can point at them.
 */
@Entity(tableName = "books")
data class BookEntity(
    @PrimaryKey val id: String,
    val title: String,
    /** e.g. "徐涛 主编" — null for imported books without an editor line. */
    val editor: String?,
    /** e.g. "第一部分：马克思主义基本原理" — null for imported books. */
    val partLabel: String?,
    val totalParagraphs: Int,
    val totalChars: Int,
    /** Claimed full-book chapter count (47 for the sample book); null if unknown. */
    val totalChaptersClaimed: Int?,
    val isImported: Boolean,
    val importedAt: Long?,
)

/**
 * One chapter. [blocksJson] is a JSON array of [StoredBlock] (see BlockJson.kt).
 * [paragraphsClaimed] is the full book's count (58 for ch. 2) which may differ
 * from the actual blocks in the sample (15) — display only (spec A5).
 */
@Entity(
    tableName = "chapters",
    foreignKeys = [
        ForeignKey(
            entity = BookEntity::class,
            parentColumns = ["id"],
            childColumns = ["bookId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("bookId")],
)
data class ChapterEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    /** 0-based chapter order inside the book. */
    val index: Int,
    val titleZh: String,
    /** Imported books: same as [titleZh] (reading content is never translated). */
    val titleEn: String,
    val shortZh: String,
    val shortEn: String,
    val paragraphsClaimed: Int?,
    val blocksJson: String,
    /** Dedicated end-card heading from the sample asset (null for imported books). */
    val endCardHeadingZh: String? = null,
    val endCardHeadingEn: String? = null,
    /** Dedicated end-card next-line from the sample asset (null → derived from the next chapter). */
    val endCardNextLineZh: String? = null,
    val endCardNextLineEn: String? = null,
)

/**
 * A review node. Renames and soft-deletes are persisted instantly (spec §1.3
 * nodes panel: "修改即时保存"). [deleted] = soft-delete; the row stays so it
 * can be restored. JSON export/import matches nodes by [id] or [originalName]
 * (see data/import/NodeJson.kt). No cloud sync in v1.
 */
@Entity(
    tableName = "review_nodes",
    foreignKeys = [
        ForeignKey(
            entity = ChapterEntity::class,
            parentColumns = ["id"],
            childColumns = ["chapterId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
    indices = [Index("chapterId")],
)
data class ReviewNodeEntity(
    @PrimaryKey val id: String,
    val chapterId: String,
    /** Id of the paragraph/chart block this node anchors to. */
    val blockId: String,
    val originalName: String,
    val name: String,
    val deleted: Boolean,
    val isChart: Boolean,
)

/**
 * A bookmark at a paragraph, with an optional note.
 * [snippet] = paragraph text, whitespace-collapsed, first 44 chars (spec §2.2).
 * Newest first (order by [createdAt] DESC).
 */
@Entity(
    tableName = "bookmarks",
    indices = [Index("bookId")],
)
data class BookmarkEntity(
    @PrimaryKey val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val paraIndex: Int,
    val note: String,
    val snippet: String,
    val createdAt: Long,
)

/**
 * Reading history. One row per (book, chapter) — updated in place as the
 * paragraph advances (spec §3.4). Max 6 entries, most recent first; the
 * repository prunes older rows on insert.
 */
@Entity(
    tableName = "reading_history",
    primaryKeys = ["bookId", "chapterIndex"],
)
data class HistoryEntity(
    val bookId: String,
    val chapterIndex: Int,
    val paraIndex: Int,
    /** Epoch millis of the last visit; drives ordering and the HH:MM label. */
    val time: Long,
)

/** Last reading position per book (single row per book). */
@Entity(tableName = "reading_progress")
data class ProgressEntity(
    @PrimaryKey val bookId: String,
    val chapterIndex: Int,
    val paraIndex: Int,
    val unitIndex: Int,
    val updatedAt: Long,
)
