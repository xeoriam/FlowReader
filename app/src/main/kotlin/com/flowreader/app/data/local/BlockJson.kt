package com.flowreader.app.data.local

import org.json.JSONArray
import org.json.JSONObject

/**
 * The serialised shape of one content block in [ChapterEntity.blocksJson].
 *
 * This is the persistence form of the spec's `ContentBlock` (§2.2). The UI
 * layer owns the plain `ContentBlock` model classes (data/model/) and maps
 * from [StoredBlock] — [kind] is "paragraph" or "chart".
 *
 * Paragraph fields: [text], [keyPhrases] (bold + accent-underline spans),
 * [enNote] (e.g. "EN · English passage…", null when absent), [nodeName].
 * Chart fields: [headers], [rows], [caption], [nodeName].
 * Every block has a stable [id] (e.g. "sample-ch2-p1") that review nodes
 * point at via [ReviewNodeEntity.blockId].
 */
data class StoredBlock(
    val id: String,
    val kind: String,
    val text: String?,
    val keyPhrases: List<String>,
    val enNote: String?,
    val nodeName: String?,
    val headers: List<String>,
    val rows: List<List<String>>,
    val caption: String?,
) {
    val isChart: Boolean get() = kind == "chart"

    companion object {
        fun paragraph(
            id: String,
            text: String,
            keyPhrases: List<String> = emptyList(),
            enNote: String? = null,
            nodeName: String? = null,
        ) = StoredBlock(id, "paragraph", text, keyPhrases, enNote, nodeName, emptyList(), emptyList(), null)

        fun chart(
            id: String,
            headers: List<String>,
            rows: List<List<String>>,
            caption: String,
            nodeName: String? = null,
        ) = StoredBlock(id, "chart", null, emptyList(), null, nodeName, headers, rows, caption)
    }
}

private fun List<String>.toJsonArray(): JSONArray = JSONArray().apply {
    forEach { put(it) }
}

private fun List<List<String>>.toJsonArrayOfArrays(): JSONArray = JSONArray().apply {
    forEach { row -> put(row.toJsonArray()) }
}

private fun JSONArray.toStringList(): List<String> {
    val out = ArrayList<String>(length())
    for (i in 0 until length()) out += optString(i, "")
    return out
}

private fun JSONArray.toStringMatrix(): List<List<String>> {
    val out = ArrayList<List<String>>(length())
    for (i in 0 until length()) out += optJSONArray(i)?.toStringList().orEmpty()
    return out
}

/** Serialise blocks for the [ChapterEntity.blocksJson] column. */
fun blocksToJson(blocks: List<StoredBlock>): String {
    val arr = JSONArray()
    for (b in blocks) {
        arr.put(
            JSONObject().apply {
                put("id", b.id)
                put("kind", b.kind)
                if (b.text != null) put("text", b.text)
                put("keyPhrases", b.keyPhrases.toJsonArray())
                if (b.enNote != null) put("enNote", b.enNote)
                if (b.nodeName != null) put("nodeName", b.nodeName)
                put("headers", b.headers.toJsonArray())
                put("rows", b.rows.toJsonArrayOfArrays())
                if (b.caption != null) put("caption", b.caption)
            },
        )
    }
    return arr.toString()
}

/**
 * Parse [ChapterEntity.blocksJson]. Corrupt JSON yields an empty list rather
 * than crashing the reader (a damaged chapter shows as empty, not a crash).
 */
fun blocksFromJson(json: String): List<StoredBlock> {
    if (json.isBlank()) return emptyList()
    return try {
        val arr = JSONArray(json)
        val out = ArrayList<StoredBlock>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            out += StoredBlock(
                id = o.optString("id", "block-$i"),
                kind = o.optString("kind", "paragraph"),
                text = if (o.has("text")) o.optString("text") else null,
                keyPhrases = o.optJSONArray("keyPhrases")?.toStringList().orEmpty(),
                enNote = if (o.has("enNote")) o.optString("enNote") else null,
                nodeName = if (o.has("nodeName")) o.optString("nodeName") else null,
                headers = o.optJSONArray("headers")?.toStringList().orEmpty(),
                rows = o.optJSONArray("rows")?.toStringMatrix().orEmpty(),
                caption = if (o.has("caption")) o.optString("caption") else null,
            )
        }
        out
    } catch (_: Exception) {
        emptyList()
    }
}

/** Paragraph-only numbering: the "第 N / M 段" counter counts paragraphs, not charts (spec A3). */
fun List<StoredBlock>.paragraphs(): List<StoredBlock> = filter { !it.isChart }
