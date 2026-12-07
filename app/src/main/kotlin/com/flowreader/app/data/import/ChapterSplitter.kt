package com.flowreader.app.data.import

/**
 * Parsed-book model + chapter splitting (ARCHITECTURE.md §8.1).
 *
 * This file is pure Kotlin (no Android APIs) so the splitting rules can be
 * unit-tested on the JVM. It is shared by the TXT/MD path ([PlainTextParser])
 * and the DOCX path ([DocxParser]) — both produce [DocElement]s, this file
 * turns them into chapters.
 *
 * Heading rule, verbatim from the spec §8.1: a line is a chapter heading iff
 * it matches `^(Chapter\s+\d+|Part\s+\d+|Section\s+\d+|#{1,3}\s|第[一二三四五六七八九十百千零\d]+章|导论|绪论)`
 * AND is ≤ 40 characters; heading text has leading `#{1,3} ` stripped.
 * DOCX style headings (Heading 1/2/3 via `w:pStyle`) count as headings
 * regardless of the text regex (spec §8.2).
 *
 * Table rule (TXT/MD only; DOCX tables arrive as real [DocElement.Table]s):
 * a line is a table line iff it contains `|` or matches
 * `/^(Figure|Table|Chart)\s*\d/i`; consecutive table lines form one group →
 * one chart block / review node ("Chart node N · {chapter title}").
 * Paragraphs are never auto-noded on import (spec §3.4).
 */
data class ParsedBook(
    val title: String,
    val chapters: List<ParsedChapter>,
    val totalParagraphs: Int,
    val totalChars: Int,
    /** Number of chart/table groups = number of review nodes created. */
    val totalNodes: Int,
)

data class ParsedChapter(
    /** 0-based chapter order. */
    val index: Int,
    val titleZh: String,
    /** Imported books: same as [titleZh] — reading content is never translated. */
    val titleEn: String,
    val blocks: List<ParsedBlock>,
) {
    val paragraphCount: Int get() = blocks.count { it is ParsedBlock.Paragraph }
    val nodeCount: Int get() = blocks.count { it is ParsedBlock.Chart }
}

sealed interface ParsedBlock {
    data class Paragraph(
        val text: String,
        /** Bold runs from DOCX (`w:b`); empty for TXT/MD. */
        val keyPhrases: List<String> = emptyList(),
        /** "EN · English passage…" label, or null. Set by the splitter (see below). */
        val enNote: String? = null,
        /** Imported paragraphs are never auto-noded: always null. */
        val nodeName: String? = null,
    ) : ParsedBlock

    data class Chart(
        val headers: List<String>,
        val rows: List<List<String>>,
        val caption: String,
        val nodeName: String? = null,
    ) : ParsedBlock
}

/** Raw document elements, in order. Produced by [DocxParser] and [PlainTextParser]. */
sealed interface DocElement {
    data class Paragraph(
        val text: String,
        /** True when a DOCX heading style (Heading 1/2/3) marked this paragraph. */
        val isStyleHeading: Boolean = false,
        /** Bold runs from DOCX (`w:b`); empty for TXT/MD. */
        val keyPhrases: List<String> = emptyList(),
    ) : DocElement

    data class Table(
        val headers: List<String>,
        val rows: List<List<String>>,
    ) : DocElement
}

object ChapterSplitter {
    val HEADING_REGEX = Regex(
        """^(Chapter\s+\d+|Part\s+\d+|Section\s+\d+|#{1,3}\s|第[一二三四五六七八九十百千零\d]+章|导论|绪论)""",
    )
    private val HEADING_HASH_PREFIX = Regex("""^#{1,3}\s+""")
    private val TABLE_LINE_REGEX = Regex("""^(Figure|Table|Chart)\s*\d""", RegexOption.IGNORE_CASE)

    const val EN_NOTE = "EN · English passage — the English voice takes over automatically"

    /** The TXT/MD table-line test (spec §8.1 step 4). */
    fun isTableLine(line: String): Boolean = '|' in line || TABLE_LINE_REGEX.containsMatchIn(line)

    /** The heading test (spec §8.1 step 3). Style headings bypass the regex. */
    fun isHeading(text: String, isStyleHeading: Boolean = false): Boolean {
        if (isStyleHeading) return true
        return text.length <= 40 && HEADING_REGEX.containsMatchIn(text)
    }

    fun cleanHeading(text: String): String = HEADING_HASH_PREFIX.replace(text.trim(), "").trim()

    /**
     * Split [elements] into chapters titled from headings. Lines before the
     * first heading ("preamble") attach to the first chapter; if no heading
     * is ever found, the whole file is one chapter titled with [title]
     * (the file's base name, spec §8.1 step 3).
     */
    fun split(title: String, elements: List<DocElement>): ParsedBook {
        val chapters = mutableListOf<MutableList<ParsedBlock>>()
        val chapterTitles = mutableListOf<String>()
        var current: MutableList<ParsedBlock>? = null
        var currentTitle: String? = null
        val preamble = mutableListOf<ParsedBlock>()
        var chartIndexInChapter = 0

        fun openChapter(headingText: String) {
            // A heading that cleans to nothing (e.g. just "## ") is not a
            // usable chapter title; fall back to the book title.
            currentTitle = cleanHeading(headingText).ifEmpty { title }
            // Preamble chart blocks move into this chapter, so the per-chapter
            // chart counter continues from them (no duplicate node names).
            chartIndexInChapter = preamble.count { it is ParsedBlock.Chart }
            current = mutableListOf<ParsedBlock>().also {
                if (preamble.isNotEmpty()) it += preamble
                preamble.clear()
            }.also { chapters += it }
            chapterTitles += currentTitle
        }

        fun addBlock(block: ParsedBlock) {
            val c = current
            if (c != null) c += block else preamble += block
        }

        for (element in elements) {
            when (element) {
                is DocElement.Paragraph -> {
                    if (isHeading(element.text, element.isStyleHeading)) {
                        openChapter(element.text)
                    } else {
                        addBlock(
                            ParsedBlock.Paragraph(
                                text = element.text,
                                keyPhrases = element.keyPhrases,
                            ),
                        )
                    }
                }
                is DocElement.Table -> {
                    val chapterTitle = currentTitle ?: title
                    // Current chapter's 1-based number is chapters.size once
                    // open; preamble tables (no chapter yet) belong to ch. 1.
                    val chapterNumber = if (current != null) chapters.size else 1
                    chartIndexInChapter++
                    addBlock(
                        ParsedBlock.Chart(
                            headers = element.headers,
                            rows = element.rows,
                            caption = "Table $chapterNumber-$chartIndexInChapter · $chapterTitle",
                            nodeName = "Chart node $chartIndexInChapter · $chapterTitle",
                        ),
                    )
                }
            }
        }

        if (chapters.isEmpty()) {
            // No heading found: one chapter titled with the file's base name.
            chapters += preamble.toMutableList()
            chapterTitles += title
        }

        val parsedChapters = chapters.mapIndexed { index, blocks ->
            // chapters / chapterTitles grow in lock-step (openChapter adds
            // to both; the no-heading fallback adds to both), but never
            // trust the pairing blindly — an out-of-range title falls back
            // to the book title instead of crashing the import.
            val chapterTitle = chapterTitles.getOrNull(index) ?: title
            ParsedChapter(index, chapterTitle, chapterTitle, blocks.toList())
        }

        // EN-note pass: if the book is mostly Chinese, English paragraphs get
        // the "EN · English passage" label (same Latin-vs-CJK rule as
        // tts/LanguageDetector — kept as a local copy so import stays
        // independent of the TTS layer).
        val allParagraphs = parsedChapters.flatMap { it.blocks }
            .filterIsInstance<ParsedBlock.Paragraph>()
        val chineseMajority = allParagraphs.count { isMostlyChinese(it.text) } >=
            allParagraphs.count { isMostlyEnglish(it.text) }
        val labelled = if (!chineseMajority) {
            parsedChapters
        } else {
            parsedChapters.map { chapter ->
                chapter.copy(
                    blocks = chapter.blocks.map { block ->
                        if (block is ParsedBlock.Paragraph && isMostlyEnglish(block.text)) {
                            block.copy(enNote = EN_NOTE)
                        } else {
                            block
                        }
                    },
                )
            }
        }

        var totalParagraphs = 0
        var totalChars = 0
        var totalNodes = 0
        for (chapter in labelled) {
            for (block in chapter.blocks) {
                when (block) {
                    is ParsedBlock.Paragraph -> {
                        totalParagraphs++
                        totalChars += block.text.length
                    }
                    is ParsedBlock.Chart -> totalNodes++
                }
            }
        }
        return ParsedBook(title, labelled, totalParagraphs, totalChars, totalNodes)
    }

    /** Latin letters outnumber CJK chars × 0.6 → English (spec §4.1 rule). */
    fun isMostlyEnglish(text: String): Boolean {
        var latin = 0
        var chinese = 0
        for (ch in text) {
            when {
                ch in 'a'..'z' || ch in 'A'..'Z' -> latin++
                ch in '一'..'\u9fff' -> chinese++
            }
        }
        return latin > chinese * 0.6
    }

    fun isMostlyChinese(text: String): Boolean = !isMostlyEnglish(text)
}
