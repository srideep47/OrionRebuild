package com.legion.orion.rebuild.ui

import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener

/** Bound the actual escaped UTF-8 JSON including nested tool output and plan entries. */
internal object TranscriptCodec {
    const val MAX_BYTES = 1_200_000

    fun decode(text: String): List<ChatItem> {
        // JSONTokener descends recursively. Reject implausible legacy nesting before parsing.
        var depth = 0
        var quoted = false
        var escaped = false
        for (char in text) {
            when {
                escaped -> escaped = false
                quoted && char == '\\' -> escaped = true
                char == '"' -> quoted = !quoted
                quoted -> continue
                char == '[' || char == '{' -> { depth++; require(depth <= 8) }
                char == ']' || char == '}' -> { depth--; require(depth >= 0) }
                char == '\'' || char == '/' || char == '#' -> error("Invalid transcript syntax")
            }
        }
        require(depth == 0 && !quoted)
        val input = JSONTokener(text)
        val records = input.nextValue() as JSONArray
        require(input.nextClean().code == 0 && records.length() <= 500)
        return (0 until records.length()).map { index ->
            val item = records.getJSONObject(index)
            val key = "saved-$index"
            when (item.optString("type")) {
                "user" -> UserMessage(key, item.getString("text"))
                "thought" -> AgentText(key, item.getString("text"), thought = true)
                "reply" -> AgentText(key, item.getString("text"), thought = false)
                "notice" -> ChatNotice(key, item.getString("text"), item.optBoolean("error"))
                "permission" -> {
                    val rawOpts = item.optJSONArray("options")
                    val opts = (0 until (rawOpts?.length() ?: 0)).mapNotNull { i ->
                        val o = rawOpts?.optJSONObject(i) ?: return@mapNotNull null
                        PermissionOption(o.optString("id"), o.optString("name"), o.optString("kind"))
                    }
                    PermissionItem(
                        key = key,
                        title = item.optString("title", "Approval"),
                        options = opts,
                        chosen = item.getString("chosen").also { require(it.isNotBlank()) },
                        detail = item.optString("detail"),
                    )
                }
                "plan" -> {
                    val entries = mutableListOf<Pair<String, String>>()
                    val raw = item.optJSONArray("entries")
                    for (i in 0 until (raw?.length() ?: 0)) {
                        val entry = raw?.optJSONObject(i) ?: continue
                        entries += entry.optString("step") to entry.optString("status", "pending")
                    }
                    PlanItem(key, entries)
                }
                "tool" -> {
                    val files = mutableListOf<ToolFileChange>()
                    val rawFiles = item.optJSONArray("files")
                    for (i in 0 until (rawFiles?.length() ?: 0)) {
                        val f = rawFiles?.optJSONObject(i) ?: continue
                        files += ToolFileChange(
                            path = f.optString("path"),
                            changeKind = f.optString("changeKind", "update"),
                            diff = f.optString("diff"),
                            added = f.optInt("added"),
                            removed = f.optInt("removed"),
                        )
                    }
                    ToolItem(
                        key = key,
                        title = item.optString("title", "Tool"),
                        kind = item.optString("kind", "other"),
                        status = item.optString("status", "completed"),
                        detail = item.optString("detail"),
                        added = item.optInt("added"),
                        removed = item.optInt("removed"),
                        diff = item.optString("diff"),
                        output = item.optString("output"),
                        files = files,
                    )
                }
                else -> {
                    require(!item.has("type") && item.has("user"))
                    val text = item.getString("text")
                    if (item.optBoolean("user")) UserMessage(key, text) else AgentText(key, text, thought = false)
                }
            }
        }
    }

    fun encode(messages: List<ChatItem>): String? {
        val records = ArrayDeque<String>()
        var remaining = MAX_BYTES - 2
        for (item in messages.asReversed().take(500)) {
            val obj = when (item) {
                is UserMessage -> if (item.queued) null else {
                    val text = item.text.tail(32_000)
                    JSONObject().put("type", "user").put("user", true).put("text", text)
                }
                is AgentText -> {
                    val text = item.text.tail(32_000)
                    JSONObject().put("type", if (item.thought) "thought" else "reply").put("user", false).put("text", text)
                }
                is ChatNotice -> {
                    val text = item.text.head(2_000)
                    JSONObject().put("type", "notice").put("text", text).put("error", item.error)
                }
                is PlanItem -> {
                    val arr = JSONArray()
                    item.entries.take(100).forEach { (step, status) -> arr.put(JSONObject().put("step", step.head(512)).put("status", status.head(128))) }
                    JSONObject().put("type", "plan").put("entries", arr)
                }
                is ToolItem -> {
                    val detail = item.detail.head(2_000)
                    val diff = item.diff.head(4_000)
                    val output = item.output.head(3_000)
                    val filesArr = JSONArray()
                    item.files.take(20).forEach { f ->
                        filesArr.put(
                            JSONObject().put("path", f.path.head(2048)).put("changeKind", f.changeKind.head(128))
                                .put("diff", f.diff.head(2_000)).put("added", f.added).put("removed", f.removed)
                        )
                    }
                    JSONObject().put("type", "tool").put("title", item.title.head(2_000)).put("kind", item.kind.head(128))
                        .put("status", item.status.head(128)).put("detail", detail).put("added", item.added)
                        .put("removed", item.removed).put("diff", diff).put("output", output).put("files", filesArr)
                }
                is PermissionItem -> if (item.chosen.isNullOrBlank()) null else {
                    val optsArr = JSONArray()
                    item.options.take(64).forEach { o ->
                        optsArr.put(JSONObject().put("id", o.id.head(512)).put("name", o.name.head(512)).put("kind", o.kind.head(128)))
                    }
                    JSONObject().put("type", "permission").put("title", item.title.head(2_000))
                        .put("detail", item.detail.head(2_000)).put("chosen", item.chosen.head(512))
                        .put("options", optsArr)
                }
            } ?: continue
            val record = obj.toString()
            val cost = record.toByteArray().size + if (records.isEmpty()) 0 else 1
            if (cost > remaining) break
            remaining -= cost
            records.addFirst(record)
        }
        if (records.isEmpty()) return null
        return records.joinToString(",", "[", "]")
    }

    private fun String.head(limit: Int): String =
        if (length <= limit) this else substring(0, if (this[limit - 1].isHighSurrogate()) limit - 1 else limit)

    private fun String.tail(limit: Int): String =
        if (length <= limit) this else substring(length - limit + if (this[length - limit].isLowSurrogate()) 1 else 0)
}
