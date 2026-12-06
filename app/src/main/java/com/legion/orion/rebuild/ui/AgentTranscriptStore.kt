package com.legion.orion.rebuild.ui

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import org.json.JSONArray
import org.json.JSONObject

/** A local reading copy. Reopening it cannot send a prompt or restore a pending approval. */
internal class AgentTranscriptStore(files: File) {
    private val directory = File(files, "agent-transcripts")

    fun read(id: String): List<ChatItem> = runCatching {
        val records = JSONArray(file(id).readText(Charsets.UTF_8))
        (0 until records.length()).mapNotNull { index ->
            val item = records.optJSONObject(index) ?: return@mapNotNull null
            val key = "saved-$index"
            when (item.optString("type")) {
                "user" -> UserMessage(key, item.getString("text"))
                "thought" -> AgentText(key, item.getString("text"), thought = true)
                "reply" -> AgentText(key, item.getString("text"), thought = false)
                "notice" -> ChatNotice(key, item.getString("text"), item.optBoolean("error"))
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
                    val text = item.optString("text")
                    if (item.optBoolean("user")) UserMessage(key, text) else AgentText(key, text, thought = false)
                }
            }
        }
    }.getOrDefault(emptyList())

    fun save(id: String, messages: List<ChatItem>) {
        val records = JSONArray()
        var remaining = 240_000
        for (item in messages.asReversed().take(180)) {
            if (remaining <= 0) break
            val obj = when (item) {
                is UserMessage -> if (item.queued) null else {
                    val text = item.text.takeLast(minOf(remaining, 32_000))
                    remaining -= text.length
                    JSONObject().put("type", "user").put("user", true).put("text", text)
                }
                is AgentText -> {
                    val text = item.text.takeLast(minOf(remaining, 32_000))
                    remaining -= text.length
                    JSONObject().put("type", if (item.thought) "thought" else "reply").put("user", false).put("text", text)
                }
                is ChatNotice -> {
                    val text = item.text.take(minOf(remaining, 2_000))
                    remaining -= text.length
                    JSONObject().put("type", "notice").put("text", text).put("error", item.error)
                }
                is PlanItem -> {
                    val arr = JSONArray()
                    item.entries.forEach { (step, status) -> arr.put(JSONObject().put("step", step).put("status", status)) }
                    remaining -= 256
                    JSONObject().put("type", "plan").put("entries", arr)
                }
                is ToolItem -> {
                    val detail = item.detail.take(2_000)
                    val diff = item.diff.take(minOf(remaining, 4_000))
                    val output = item.output.take(minOf(remaining, 3_000))
                    remaining -= (detail.length + diff.length + output.length + 128)
                    val filesArr = JSONArray()
                    item.files.take(20).forEach { f ->
                        filesArr.put(
                            JSONObject().put("path", f.path).put("changeKind", f.changeKind)
                                .put("diff", f.diff.take(2_000)).put("added", f.added).put("removed", f.removed)
                        )
                    }
                    JSONObject().put("type", "tool").put("title", item.title).put("kind", item.kind)
                        .put("status", item.status).put("detail", detail).put("added", item.added)
                        .put("removed", item.removed).put("diff", diff).put("output", output).put("files", filesArr)
                }
                else -> null
            } ?: continue
            records.put(obj)
        }
        if (records.length() == 0) return
        val ordered = JSONArray().apply {
            for (index in records.length() - 1 downTo 0) put(records.get(index))
        }
        directory.mkdirs()
        val target = file(id)
        val tmp = File(directory, "$id.json.tmp")
        tmp.writeText(ordered.toString(), Charsets.UTF_8)
        runCatching {
            Files.move(tmp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
        }.onFailure {
            if (!tmp.renameTo(target)) {
                target.writeText(ordered.toString(), Charsets.UTF_8)
                tmp.delete()
            }
        }
    }

    private fun file(id: String): File {
        require(id.matches(Regex("[A-Za-z0-9_-]+")))
        return File(directory, "$id.json")
    }
}

internal fun ChatItem.messageText(): String? = when (this) {
    is UserMessage -> text.takeUnless { queued }
    is AgentText -> text.takeUnless { thought }
    else -> null
}

internal fun conversationMarkdown(title: String, agent: Agent, items: List<ChatItem>): String = buildString {
    appendLine("# $title")
    for (item in items) {
        val text = item.messageText() ?: continue
        appendLine()
        appendLine("## ${if (item is UserMessage) "You" else agent.label}")
        appendLine()
        appendLine(text)
    }
}
