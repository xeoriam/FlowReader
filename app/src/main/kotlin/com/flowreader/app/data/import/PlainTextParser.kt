package com.flowreader.app.data.import

import java.io.BufferedReader

/**
 * TXT / MD import (ARCHITECTURE.md §8.1 steps 2–4).
 *
 * Lines are read one at a time (streaming — the whole file is never held in
 * memory as a single string beyond the parsed elements). Rules, verbatim
 * from the spec:
 * - trim, drop empties, drop any line containing "书页" (page-footer noise)
 * - heading iff the §8.1 regex matches and the line is ≤ 40 chars
 *   (see [ChapterSplitter.isHeading])
 * - table line iff it contains `|` or matches `/^(Figure|Table|Chart)\s*\d/i`;
 *   consecutive table lines form one group → one chart block / review node
 */
object PlainTextParser {
    /**
     * Sanity cap on parsed elements — same reason as DocxParser's cap:
     * a pathological file must fail the import, not OOM the app. Real
     * books are far below this. Parsing stops here; the caller still
     * gets a usable (truncated) book rather than a crash.
     */
    private const val MAX_ELEMENTS = 200_000

    /** Split a `|`-separated table line into trimmed cells (drops the empty cells from leading/trailing pipes). */
    fun splitCells(line: String): List<String> {
        val parts = line.split('|').map { it.trim() }
        var start = 0
        var end = parts.size
        while (start < end && parts[start].isEmpty()) start++
        while (end > start && parts[end - 1].isEmpty()) end--
        return parts.subList(start, end)
    }

    /** Parse already-split lines into [DocElement]s. */
    fun parseLines(lines: Sequence<String>): List<DocElement> {
        val elements = ArrayList<DocElement>()
        var tableGroup = ArrayList<String>()
        fun flushTableGroup() {
            if (tableGroup.isEmpty()) return
            val rows = tableGroup.map { line ->
                if ('|' in line) splitCells(line) else listOf(line.trim())
            }
            val firstHasCells = '|' in tableGroup.first()
            elements += DocElement.Table(
                headers = if (firstHasCells) rows.first() else emptyList(),
                rows = if (firstHasCells) rows.drop(1) else rows,
            )
            tableGroup = ArrayList()
        }
        for (raw in lines) {
            if (elements.size >= MAX_ELEMENTS) break
            val line = raw.trim()
            if (line.isEmpty() || "书页" in line) continue
            if (ChapterSplitter.isTableLine(line)) {
                tableGroup += line
            } else {
                flushTableGroup()
                elements += DocElement.Paragraph(
                    text = line,
                    isStyleHeading = false,
                )
            }
        }
        flushTableGroup()
        return elements
    }

    /** Parse a [BufferedReader] (one line at a time) into a [ParsedBook]. */
    fun parseReader(title: String, reader: BufferedReader): ParsedBook {
        val elements = parseLines(reader.lineSequence())
        return ChapterSplitter.split(title, elements)
    }

    /** Convenience for an in-memory string (tests / small files). */
    fun parseText(title: String, text: String): ParsedBook =
        ChapterSplitter.split(title, parseLines(text.lineSequence()))
}
