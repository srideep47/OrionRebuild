package com.legion.orion.rebuild.ui

import java.io.File
import java.io.RandomAccessFile
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

internal data class AgentConversation(val id: String, val title: String, val updatedAt: Long)

private val providerId = Regex("[A-Za-z0-9][A-Za-z0-9_-]{0,127}")
private val uuidId = Regex("[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")

internal fun Agent.conversationId(value: String?): String? = value?.takeIf {
    if (this == Agent.Codex || this == Agent.Claude) uuidId.matches(it) else providerId.matches(it)
}

internal fun Agent.terminalConversationArgs(resume: String?, fresh: String?): List<String> {
    val id = conversationId(resume)
    return when (this) {
        Agent.Codex -> id?.let { listOf("resume", it) }.orEmpty()
        Agent.Claude, Agent.Grok -> id?.let { listOf("--resume", it) }
            ?: fresh?.let { listOf("--session-id", it) }.orEmpty()
        Agent.Antigravity -> id?.let { listOf("--conversation=$it") }.orEmpty()
    }
}

internal fun Agent.freshTerminalConversationId(): String? = when (this) {
    Agent.Claude, Agent.Grok -> UUID.randomUUID().toString()
    Agent.Codex, Agent.Antigravity -> null
}

/** Only clean-exit resume hints may identify a terminal conversation Orion did not open by ID. */
internal class AgentTerminalResumeHint(private val agent: Agent) {
    private val output = ByteArray(8192)
    private var nextByte = 0
    private var retainedBytes = 0

    fun accept(bytes: ByteArray) {
        if (agent != Agent.Codex && agent != Agent.Grok) return
        val count = minOf(bytes.size, output.size)
        val from = bytes.size - count
        val first = minOf(count, output.size - nextByte)
        bytes.copyInto(output, nextByte, from, from + first)
        bytes.copyInto(output, 0, from + first, bytes.size)
        nextByte = (nextByte + count) % output.size
        retainedBytes = minOf(output.size, retainedBytes + count)
    }

    fun conversationId(): String? {
        val command = when (agent) {
            Agent.Codex -> CODEX_HINT
            Agent.Grok -> GROK_HINT
            Agent.Claude, Agent.Antigravity -> return null
        }
        val ordered = if (retainedBytes < output.size) output.copyOf(retainedBytes)
            else output.copyOfRange(nextByte, output.size) + output.copyOfRange(0, nextByte)
        val plain = ANSI_CSI.replace(ordered.toString(Charsets.UTF_8), "").replace("\r\n", "\n")
        return command.findAll(plain).lastOrNull()?.groupValues?.get(1)?.let(agent::conversationId)
    }

    private companion object {
        val ANSI_CSI = Regex("\u001b\\[[0-?]*[ -/]*[@-~]")
        val CODEX_HINT = Regex("(?m)^To continue this session, run:[^\\S\\n]*\\n[ \\t]*codex resume ([\\w-]+)[ \\t]*$")
        val GROK_HINT = Regex("(?m)^Resume this session with:[^\\S\\n]*\\n[ \\t]*grok (?:--minimal )?--resume ([\\w-]+)[ \\t]*$")
    }
}

/** Reads the messages Claude persists in its documented local JSONL conversation store. */
internal class ClaudeConversationHistory(private val projects: File) {
    private fun files(workspace: String): List<File> {
        val directory = File(projects, workspace.replace(Regex("[^A-Za-z0-9]"), "-"))
        return directory.listFiles { file -> file.isFile && file.extension == "jsonl" &&
            Agent.Claude.conversationId(file.nameWithoutExtension) != null }.orEmpty().toList()
    }

    fun list(workspace: String): List<AgentConversation> = files(workspace).sortedByDescending(File::lastModified)
        .take(100).mapNotNull { file ->
            val lines = readLines(file, 128 * 1024, fromEnd = false)
            val first = lines.firstNotNullOfOrNull { line ->
                val frame = parseClaudeMessage(line, workspace) as? UserMessage
                frame?.text?.lineSequence()?.firstOrNull { it.isNotBlank() }?.take(120)
            }
            first?.let { AgentConversation(file.nameWithoutExtension, it, file.lastModified()) }
        }

    fun messages(workspace: String, id: String): List<ChatItem> = files(workspace)
        .firstOrNull { it.nameWithoutExtension == id }
        ?.let { file -> readLines(file, 2 * 1024 * 1024, fromEnd = true).mapNotNull { parseClaudeMessage(it, workspace) }.takeLast(500) }
        .orEmpty()

    private fun readLines(file: File, limit: Int, fromEnd: Boolean): List<String> = runCatching {
        RandomAccessFile(file, "r").use { input ->
            val length = input.length()
            val start = if (fromEnd) (length - limit).coerceAtLeast(0) else 0
            val bytes = ByteArray(minOf(length, limit.toLong()).toInt())
            input.seek(start)
            input.readFully(bytes)
            val lines = bytes.toString(Charsets.UTF_8).lines()
            when {
                start > 0 -> lines.drop(1)
                bytes.size < length -> lines.dropLast(1)
                else -> lines
            }
        }
    }.getOrDefault(emptyList())

    private fun parseClaudeMessage(line: String, workspace: String): ChatItem? {
        val frame = runCatching { JSONObject(line) }.getOrNull() ?: return null
        if (frame.optString("cwd") != workspace || frame.optBoolean("isSidechain") || frame.optBoolean("isMeta")) return null
        val kind = frame.optString("type")
        if (kind != "user" && kind != "assistant") return null
        val key = frame.optString("uuid").takeIf(String::isNotBlank) ?: return null
        val raw = frame.optJSONObject("message")?.opt("content")
        val text = when (raw) {
            is String -> raw
            is JSONArray -> (0 until raw.length()).mapNotNull { index ->
                raw.optJSONObject(index)?.takeIf { it.optString("type") == "text" }?.optString("text")
            }.joinToString("\n\n")
            else -> return null
        }.trim().take(32_000)
        if (text.isEmpty()) return null
        return if (kind == "user") UserMessage(key, text) else AgentText(key, text, thought = false)
    }
}
