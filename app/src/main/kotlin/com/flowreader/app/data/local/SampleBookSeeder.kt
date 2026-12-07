package com.flowreader.app.data.local

import org.json.JSONObject

/**
 * Seeds the bundled sample book (`assets/sample-book.json`, chapters 2–3
 * verbatim, chapters 1/4 metadata only, chapters 5–47 explicitly unknown —
 * spec A4: do not invent them) into Room on first launch.
 *
 * This is the spec §8.4 preferred path ("seeding into Room keeps one code
 * path for sample vs imported books"). The UI layer's `data/model/SampleBook.kt`
 * still loads the same asset as the format reference / fallback; the two
 * must stay in sync on the asset format.
 *
 * Stable ids: book "sample", chapter "sample-ch{N}", paragraph block
 * "sample-ch{N}-p{index}", chart block "sample-ch{N}-chart{index}", review
 * nodes keep their asset ids ("ch2-n1" …). Node anchors map to blocks:
 * "paragraph N" → that paragraph's block, "chart block …" → the chart block.
 */
object SampleBookSeeder {
    /**
     * Parse the asset JSON and insert the book, chapters and nodes.
     * Returns false (and inserts nothing) when the asset is missing or its
     * format is unexpected — the app then simply has no sample book in Room
     * (same silent-fallback behaviour as spec §8.1 step 7).
     */
    suspend fun seed(db: AppDatabase, assetJson: String): Boolean {
        val parsed = try {
            parse(assetJson)
        } catch (_: Exception) {
            return false
        }
        // An insert failure (e.g. a closed/corrupt DB) must report "not
        // seeded", not throw into the launch path. A failure AFTER the book
        // row was inserted would otherwise leave a half-seeded sample book
        // (book row, no chapters) that the next launch never retries
        // (countBooks() > 0) — drop the row so seeding is retried.
        return try {
            db.bookDao().insertBook(parsed.book)
            db.chapterDao().insertChapters(parsed.chapters)
            if (parsed.nodes.isNotEmpty()) db.nodeDao().insertNodes(parsed.nodes)
            true
        } catch (_: Exception) {
            runCatching { db.bookDao().deleteBook(parsed.book.id) }
            false
        }
    }

    private data class Parsed(
        val book: BookEntity,
        val chapters: List<ChapterEntity>,
        val nodes: List<ReviewNodeEntity>,
    )

    private fun parse(assetJson: String): Parsed {
        val root = JSONObject(assetJson)
        val bookJson = root.getJSONObject("book")
        val book = BookEntity(
            id = "sample",
            title = bookJson.optString("titleZh").ifEmpty { "2027 考研政治核心背诵笔记" },
            editor = bookJson.optString("editor").ifEmpty { null },
            partLabel = bookJson.optString("part").ifEmpty { null },
            totalParagraphs = bookJson.optInt("totalParagraphsClaimed", 0),
            totalChars = bookJson.optInt("totalCharsClaimed", 0),
            totalChaptersClaimed = bookJson.optInt("totalChaptersClaimed", 0).takeIf { it > 0 },
            isImported = false,
            importedAt = null,
        )
        val chaptersJson = root.getJSONArray("chapters")
        val chapters = ArrayList<ChapterEntity>()
        val nodes = ArrayList<ReviewNodeEntity>()
        for (c in 0 until chaptersJson.length()) {
            // One malformed chapter must not lose the whole sample book.
            runCatching { parseChapter(chaptersJson.getJSONObject(c), c, chapters, nodes) }
        }
        return Parsed(book, chapters, nodes)
    }

    private fun parseChapter(
        ch: JSONObject,
        position: Int,
        chapters: MutableList<ChapterEntity>,
        nodes: MutableList<ReviewNodeEntity>,
    ) {
        val number = ch.optInt("number", position + 1).coerceAtLeast(1)
        val chapterId = "sample-ch$number"
        val blocks = ArrayList<StoredBlock>()
        val parasJson = ch.optJSONArray("paragraphs")
        if (parasJson != null) {
            for (p in 0 until parasJson.length()) {
                // One malformed paragraph must not lose its chapter.
                runCatching { parseParagraph(parasJson.getJSONObject(p), p, number, blocks) }
            }
        }
        chapters += ChapterEntity(
            id = chapterId,
            bookId = "sample",
            index = number - 1,
            titleZh = ch.optString("titleZh"),
            titleEn = ch.optString("titleEn", ch.optString("titleZh")),
            // Short forms match the asset loader (data/model/SampleBook.kt:
            // "第X章" / "Ch. N") — the seeder used to copy the full title
            // here, which made short == title and fed the duplicated
            // end-card next line (see BookRepository.nextLineZh).
            shortZh = "第${cnNum(number)}章",
            shortEn = "Ch. $number",
            paragraphsClaimed = ch.optInt("paragraphsClaimed", 0).takeIf { it > 0 },
            blocksJson = blocksToJson(blocks),
            // Dedicated end-card copy from the asset (ch. 2–3); null when
            // the chapter has no endCard object — the UI then falls back
            // to the generic headings / derived next line.
            endCardHeadingZh = ch.optJSONObject("endCard")?.optString("headingZh")?.ifEmpty { null },
            endCardHeadingEn = ch.optJSONObject("endCard")?.optString("headingEn")?.ifEmpty { null },
            endCardNextLineZh = ch.optJSONObject("endCard")?.optString("nextLineZh")?.ifEmpty { null },
            endCardNextLineEn = ch.optJSONObject("endCard")?.optString("nextLineEn")?.ifEmpty { null },
        )
        val nodesJson = ch.optJSONArray("reviewNodes")
        if (nodesJson != null) {
            for (n in 0 until nodesJson.length()) {
                // One malformed node must not lose the chapter's other nodes.
                runCatching {
                    val node = nodesJson.getJSONObject(n)
                    val nodeId = node.optString("id", "")
                    val name = node.optString("name", "")
                    val anchor = node.optString("anchor", "")
                    if (nodeId.isEmpty() || name.isEmpty()) return@runCatching
                    val blockId = resolveAnchor(number, anchor, blocks) ?: return@runCatching
                    nodes += ReviewNodeEntity(
                        id = nodeId,
                        chapterId = chapterId,
                        blockId = blockId,
                        originalName = name,
                        name = name,
                        deleted = false,
                        isChart = node.optString("kind") == "chart",
                    )
                }
            }
        }
    }

    private fun parseParagraph(
        para: JSONObject,
        position: Int,
        chapterNumber: Int,
        blocks: MutableList<StoredBlock>,
    ) {
        val index = para.optInt("index", position + 1).coerceAtLeast(1)
        if (para.optString("kind") == "chart") {
            val table = para.optJSONObject("table")
            val headers = ArrayList<String>()
            val rows = ArrayList<List<String>>()
            if (table != null) {
                val h = table.optJSONArray("headers")
                if (h != null) for (i in 0 until h.length()) headers += h.optString(i)
                val r = table.optJSONArray("rows")
                if (r != null) {
                    for (i in 0 until r.length()) {
                        val rowJson = r.optJSONArray(i)
                        val row = ArrayList<String>()
                        if (rowJson != null) {
                            for (j in 0 until rowJson.length()) row += rowJson.optString(j)
                        }
                        rows += row
                    }
                }
            }
            blocks += StoredBlock.chart(
                id = "sample-ch$chapterNumber-chart$index",
                headers = headers,
                rows = rows,
                caption = para.optString("caption", ""),
                nodeName = para.optString("node").ifEmpty { null },
            )
        } else {
            val keyPhrases = ArrayList<String>()
            val kp = para.optJSONArray("keyPhrases")
            if (kp != null) for (i in 0 until kp.length()) keyPhrases += kp.optString(i)
            blocks += StoredBlock.paragraph(
                id = "sample-ch$chapterNumber-p$index",
                text = para.optString("text", ""),
                keyPhrases = keyPhrases,
                enNote = para.optString("enNote").ifEmpty { null },
                nodeName = para.optString("node").ifEmpty { null },
            )
        }
    }

    /** Same mapping as the asset loader (SampleBook.kt) for 1–10. */
    private fun cnNum(n: Int): String = when (n) {
        1 -> "一"; 2 -> "二"; 3 -> "三"; 4 -> "四"; 5 -> "五"
        6 -> "六"; 7 -> "七"; 8 -> "八"; 9 -> "九"; 10 -> "十"
        else -> n.toString()
    }

    private fun resolveAnchor(chapterNumber: Int, anchor: String, blocks: List<StoredBlock>): String? {
        if ("chart" in anchor.lowercase()) {
            return blocks.firstOrNull { it.isChart }?.id
        }
        val match = Regex("""paragraph\s+(\d+)""", RegexOption.IGNORE_CASE).find(anchor)
        val paraIndex = match?.groupValues?.getOrNull(1)?.toIntOrNull() ?: return null
        return blocks.firstOrNull {
            !it.isChart && it.id == "sample-ch$chapterNumber-p$paraIndex"
        }?.id
    }
}
