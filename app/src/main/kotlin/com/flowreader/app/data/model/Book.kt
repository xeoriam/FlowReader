package com.flowreader.app.data.model

/**
 * Data models — ARCHITECTURE.md §2.2, verbatim shapes.
 * Plain data only; no Room / persistence here (another agent owns that).
 */

data class Book(
    val id: String,
    val title: String,
    val titleEn: String,
    val editor: String?,
    val partLabel: String?,
    val totalParagraphs: Int,
    val totalChars: Int,
    val chapters: List<Chapter>,
    val isImported: Boolean = false,
    val importedAt: Long? = null,
)

data class Chapter(
    val id: String,
    val bookId: String,
    val index: Int, // 0-based position in book.chapters
    val number: Int, // display number, e.g. 2 for Chapter 2
    val titleZh: String,
    val titleEn: String,
    val shortZh: String,
    val shortEn: String,
    val headingEn: String,
    val paragraphsClaimed: Int?,
    val hasSampleContent: Boolean,
    val inPreview: Boolean,
    val blocks: List<ContentBlock>,
    val nodes: List<ReviewNode>,
    val endCardHeadingZh: String? = null,
    val endCardHeadingEn: String? = null,
    val endCardNextLineZh: String? = null,
    val endCardNextLineEn: String? = null,
) {
    /** Paragraph blocks only, in order. */
    val paragraphs: List<ContentBlock.Paragraph>
        get() = blocks.filterIsInstance<ContentBlock.Paragraph>()
    val paraCount: Int get() = paragraphs.size
}

sealed interface ContentBlock {
    /** flowIndex counts every block (incl. charts) in reading order; paraIndex counts paragraphs only. */
    data class Paragraph(
        val id: String,
        val flowIndex: Int,
        val paraIndex: Int,
        val text: String,
        val keyPhrases: List<String> = emptyList(),
        val enNote: String? = null,
        val nodeName: String? = null,
    ) : ContentBlock

    data class Chart(
        val id: String,
        val flowIndex: Int,
        val tag: String, // "Chart node"
        val headers: List<String>,
        val rows: List<List<String>>,
        val caption: String,
        val nodeName: String? = null,
    ) : ContentBlock
}

data class ReviewNode(
    val id: String,
    val chapterId: String,
    val blockId: String,
    val originalName: String,
    var name: String,
    var deleted: Boolean = false,
    val isChart: Boolean = false,
    /** Paragraph index (paragraphs only) the node jumps to, or null for chart blocks. */
    val paraIndex: Int? = null,
    /** Flow index (incl. charts) the node jumps to. */
    val flowIndex: Int = 0,
)

data class Bookmark(
    val id: String,
    val bookId: String,
    val chapterIndex: Int,
    val paraIndex: Int,
    val note: String,
    val snippet: String, // paragraph text, whitespace-collapsed, first 44 chars
    val createdAt: Long,
)

data class HistoryEntry(
    val bookId: String,
    val chapterIndex: Int,
    val paraIndex: Int,
    val time: Long,
) // max 6, most-recent first; update in place per chapter

data class ReadingProgress(
    val bookId: String,
    val chapterIndex: Int,
    val paraIndex: Int,
    val unitIndex: Int,
    val updatedAt: Long,
)

enum class SleepMode { OFF, MIN_15, MIN_30, MIN_45, MIN_60, CHAPTER_END }

fun SleepMode.minutes(): Int? = when (this) {
    SleepMode.MIN_15 -> 15
    SleepMode.MIN_30 -> 30
    SleepMode.MIN_45 -> 45
    SleepMode.MIN_60 -> 60
    else -> null
}
