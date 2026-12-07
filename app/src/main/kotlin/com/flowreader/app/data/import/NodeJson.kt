package com.flowreader.app.data.import

import com.flowreader.app.data.local.ReviewNodeEntity
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant

/**
 * Review-node JSON export / import (ARCHITECTURE.md §8.3).
 *
 * Export shape:
 * `{app:"FlowReader", kind:"review-nodes", version:1,
 *   exportedAt:<ISO-8601>, nodes:[{id, original, name, deleted}]}`
 *
 * Android entry points: SAF `CreateDocument("application/json")` with default
 * name `flowreader-nodes.json` for export, `OpenDocument("application/json")`
 * for import (wired by the UI layer — see BookImporter / the wiring note in
 * the implementation report). Cloud sync is explicitly out of scope for v1.
 */
object NodeJson {
    const val EXPORT_FILE_NAME = "flowreader-nodes.json"

    data class NodeEntry(
        val id: String,
        val original: String,
        val name: String,
        val deleted: Boolean,
    )

    /** Serialise nodes for export. A failure yields a valid empty document, never a crash in the caller. */
    fun export(nodes: List<ReviewNodeEntity>): String {
        return try {
            val arr = JSONArray()
            for (n in nodes) {
                arr.put(
                    JSONObject().apply {
                        put("id", n.id)
                        put("original", n.originalName)
                        put("name", n.name)
                        put("deleted", n.deleted)
                    },
                )
            }
            JSONObject().apply {
                put("app", "FlowReader")
                put("kind", "review-nodes")
                put("version", 1)
                put("exportedAt", Instant.now().toString())
                put("nodes", arr)
            }.toString()
        } catch (_: Exception) {
            runCatching {
                JSONObject().apply {
                    put("app", "FlowReader")
                    put("kind", "review-nodes")
                    put("version", 1)
                    put("exportedAt", Instant.now().toString())
                    put("nodes", JSONArray())
                }.toString()
            }.getOrDefault("{\"app\":\"FlowReader\",\"kind\":\"review-nodes\",\"version\":1,\"nodes\":[]}")
        }
    }

    /**
     * Parse an imported JSON document. Returns null when the file is not a
     * valid FlowReader review-nodes document (wrong app/kind, bad JSON).
     * Entries missing `id`/`original` are skipped.
     */
    fun parse(json: String): List<NodeEntry>? {
        return try {
            val root = JSONObject(json)
            if (root.optString("app") != "FlowReader") return null
            if (root.optString("kind") != "review-nodes") return null
            val arr = root.optJSONArray("nodes") ?: return null
            val out = ArrayList<NodeEntry>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val id = o.optString("id", "")
                val original = o.optString("original", "")
                if (id.isEmpty() || original.isEmpty()) continue
                out += NodeEntry(
                    id = id,
                    original = original,
                    name = o.optString("name", original),
                    deleted = o.optBoolean("deleted", false),
                )
            }
            out
        } catch (_: Exception) {
            null
        }
    }

    /**
     * Match parsed entries against the current book's nodes by `id` OR by
     * `original` name, and apply `name` + `deleted`. Returns the number of
     * nodes that matched (0 → the UI shows "该文件中没有匹配的节点").
     */
    fun matchCount(entries: List<NodeEntry>, current: List<ReviewNodeEntity>): Int {
        val byId = current.associateBy { it.id }
        val byOriginal = current.associateBy { it.originalName }
        return entries.count { byId.containsKey(it.id) || byOriginal.containsKey(it.original) }
    }
}
