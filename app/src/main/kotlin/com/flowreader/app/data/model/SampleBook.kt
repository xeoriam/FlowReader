package com.flowreader.app.data.model

import android.content.Context
import org.json.JSONObject

/**
 * Loads the bundled sample book from `assets/sample-book.json`
 * (copy of docs/sample-book.json — chapters 2–3 verbatim, chapters 1/4 metadata only).
 * Reading content is never translated; English sample text is kept as-is.
 */
object SampleBook {

    fun load(context: Context): Book {
        val json = context.assets.open("sample-book.json").bufferedReader().use { it.readText() }
        return parse(JSONObject(json))
    }

    fun parse(root: JSONObject): Book {
        val bookJson = root.getJSONObject("book")
        val chaptersJson = root.getJSONArray("chapters")
        val chapters = mutableListOf<Chapter>()
        for (i in 0 until chaptersJson.length()) {
            // One malformed chapter must not lose the whole sample book.
            runCatching { chapters += parseChapter(chaptersJson.getJSONObject(i), bookId = "sample") }
        }
        return Book(
            id = "sample",
            title = bookJson.optString("titleZh", "2027 考研政治核心背诵笔记"),
            titleEn = bookJson.optString("titleEn", "2027 Postgraduate Politics — Core Memorization Notes"),
            editor = bookJson.optString("editor", "徐涛 主编").takeIf { it.isNotEmpty() },
            partLabel = bookJson.optString("part").takeIf { it.isNotEmpty() },
            totalParagraphs = bookJson.optInt("totalParagraphsClaimed", 2015),
            totalChars = bookJson.optInt("totalCharsClaimed", 67000),
            chapters = chapters,
        )
    }

    private fun parseChapter(c: JSONObject, bookId: String): Chapter {
        val number = c.optInt("number", 0)
        val titleZh = c.optString("titleZh", "")
        val titleEn = c.optString("titleEn", "")
        val headingEn = c.optString("headingEn", titleEn)
        val hasSample = c.optBoolean("hasSampleContent", false)
        val inPreview = c.optBoolean("inPreview", false)
        val blocks = mutableListOf<ContentBlock>()
        var paraIdx = 0
        var flowIdx = 0
        if (c.has("paragraphs")) {
            val paras = c.getJSONArray("paragraphs")
            for (i in 0 until paras.length()) {
                // One malformed paragraph must not lose its chapter.
                runCatching {
                    val p = paras.getJSONObject(i)
                val kind = p.optString("kind", "paragraph")
                if (kind == "chart") {
                    val table = p.optJSONObject("table")
                    val headers = jsonStringList(table?.optJSONArray("headers"))
                    val rows = mutableListOf<List<String>>()
                    val rowsArr = table?.optJSONArray("rows")
                    if (rowsArr != null) {
                        for (r in 0 until rowsArr.length()) {
                            rowsArr.optJSONArray(r)?.let { rows += jsonStringList(it) }
                        }
                    }
                    blocks += ContentBlock.Chart(
                        id = "ch$number-chart-$flowIdx",
                        flowIndex = flowIdx++,
                        tag = p.optString("tag", "Chart node"),
                        headers = headers,
                        rows = rows,
                        caption = p.optString("caption", ""),
                        nodeName = p.optString("node").takeIf { it.isNotEmpty() },
                    )
                } else {
                    val keys = jsonStringList(p.optJSONArray("keyPhrases"))
                    blocks += ContentBlock.Paragraph(
                        id = "ch$number-p$paraIdx",
                        flowIndex = flowIdx++,
                        paraIndex = paraIdx++,
                        text = p.optString("text", ""),
                        keyPhrases = keys,
                        enNote = p.optString("enNote").takeIf { it.isNotEmpty() },
                        nodeName = p.optString("node").takeIf { it.isNotEmpty() },
                    )
                }
                }
            }
        }
        val nodes = mutableListOf<ReviewNode>()
        if (c.has("reviewNodes")) {
            val ns = c.getJSONArray("reviewNodes")
            for (i in 0 until ns.length()) {
                // One malformed node must not lose the chapter's other nodes.
                runCatching {
                    val n = ns.getJSONObject(i)
                val name = n.optString("name", "")
                val isChart = n.optString("kind", "") == "chart"
                // Resolve jump target: match node name against block nodeName.
                val target = blocks.firstOrNull {
                    when (it) {
                        is ContentBlock.Paragraph -> it.nodeName == name
                        is ContentBlock.Chart -> it.nodeName == name
                    }
                }
                val flow = when (target) {
                    is ContentBlock.Paragraph -> target.flowIndex
                    is ContentBlock.Chart -> target.flowIndex
                    null -> 0
                }
                val para = (target as? ContentBlock.Paragraph)?.paraIndex
                nodes += ReviewNode(
                    id = n.optString("id", "ch$number-n$i"),
                    chapterId = "ch$number",
                    blockId = when (target) {
                        is ContentBlock.Paragraph -> target.id
                        is ContentBlock.Chart -> target.id
                        null -> ""
                    },
                    originalName = name,
                    name = name,
                    deleted = false,
                    isChart = isChart,
                    paraIndex = para,
                    flowIndex = flow,
                )
                }
            }
        }
        val endCard = c.optJSONObject("endCard")
        val shortZh = "第${cnNum(number)}章"
        val shortEn = "Ch. $number"
        return Chapter(
            id = "ch$number",
            bookId = bookId,
            index = number - 1,
            number = number,
            titleZh = titleZh,
            titleEn = titleEn,
            shortZh = shortZh,
            shortEn = shortEn,
            headingEn = headingEn,
            paragraphsClaimed = if (c.has("paragraphsClaimed")) c.optInt("paragraphsClaimed") else null,
            hasSampleContent = hasSample,
            inPreview = inPreview,
            blocks = blocks,
            nodes = nodes,
            endCardHeadingZh = endCard?.optString("headingZh", null),
            endCardHeadingEn = endCard?.optString("headingEn", null),
            endCardNextLineZh = endCard?.optString("nextLineZh", null),
            endCardNextLineEn = endCard?.optString("nextLineEn", null),
        )
    }

    private fun jsonStringList(arr: org.json.JSONArray?): List<String> {
        if (arr == null) return emptyList()
        val out = mutableListOf<String>()
        for (i in 0 until arr.length()) out += arr.optString(i, "")
        return out
    }

    private fun cnNum(n: Int): String = when (n) {
        1 -> "一"; 2 -> "二"; 3 -> "三"; 4 -> "四"; 5 -> "五"
        6 -> "六"; 7 -> "七"; 8 -> "八"; 9 -> "九"; 10 -> "十"
        else -> n.toString()
    }

}
