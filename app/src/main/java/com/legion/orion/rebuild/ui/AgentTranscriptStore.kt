package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.SecretBox
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.StandardCopyOption
import java.util.concurrent.CancellationException

internal class TranscriptUnavailable(cause: Exception) : IllegalStateException(
    "Could not open the saved conversation. The original file has been kept.", cause,
)

/** One local reading copy per conversation. A failed read must never become an empty chat. */
internal class AgentTranscriptStore(
    files: File,
    private val box: SecretBox = SecretBox.device,
    private val publish: (File, File) -> Unit = { temp, target ->
        Files.move(temp.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE)
    },
) {
    private val directory = File(files, "agent-transcripts")

    private fun file(id: String): File {
        require(ID.matches(id))
        return File(directory, "$id.json")
    }

    private fun purpose(id: String) = "agent-transcript-v1\u0000$id"

    fun read(id: String): List<ChatItem> = synchronized(lock(id)) {
        val target = file(id)
        val stored = readExisting(id, target) ?: return@synchronized emptyList()
        if (stored.legacy) {
            // Preserve the entire original document on migration. No retention pass on reads.
            try {
                commit(id, target, stored.text, verify = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // The readable original remains in place. Retry migration on the next open.
            }
        }
        stored.items
    }

    fun save(id: String, messages: List<ChatItem>) = synchronized(lock(id)) {
        val target = file(id)
        val text = TranscriptCodec.encode(messages) ?: return@synchronized
        // Authenticate an existing record before replacing it, even after a provider switch.
        val existing = readExisting(id, target)
        if (existing?.text == text && !existing.legacy) return@synchronized
        commit(id, target, text, verify = false)
    }

    private data class Stored(val text: String, val items: List<ChatItem>, val legacy: Boolean)

    private fun readExisting(id: String, target: File): Stored? {
        try {
            val path = target.toPath()
            if (Files.notExists(path, NOFOLLOW_LINKS)) return null
            require(Files.isRegularFile(path, NOFOLLOW_LINKS))
            val length = Files.size(path)
            require(length in 1..MAX_STORED_BYTES)
            val bytes = ByteArray(length.toInt())
            target.inputStream().use { stream ->
                java.io.DataInputStream(stream).readFully(bytes)
                require(stream.read() == -1)
            }
            val raw = bytes.decodeToString(throwOnInvalidSequence = true)
            val legacy = !raw.startsWith(PREFIX)
            val text = if (legacy) {
                require(length <= MAX_LEGACY_BYTES && raw.trimStart().startsWith("["))
                raw
            } else box.open(purpose(id), raw.substring(PREFIX.length))
            return Stored(text, TranscriptCodec.decode(text), legacy)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            throw TranscriptUnavailable(e)
        }
    }

    private fun commit(id: String, target: File, text: String, verify: Boolean) {
        val payload = box.seal(purpose(id), text)
        if (verify) check(box.open(purpose(id), payload) == text)
        check(directory.isDirectory || directory.mkdirs())
        val temp = File.createTempFile("writing-", ".tmp", directory)
        try {
            temp.outputStream().use { out ->
                out.write(PREFIX.toByteArray())
                out.write(payload.toByteArray())
                out.fd.sync()
            }
            publish(temp, target)
        } finally {
            temp.delete()
        }
    }

    private companion object {
        const val PREFIX = "ORION-CHAT-1\n"
        const val MAX_LEGACY_BYTES = 8L * 1024 * 1024
        const val MAX_STORED_BYTES = 12L * 1024 * 1024
        val ID = Regex("[A-Za-z0-9_-]+")
        val locks = Array(16) { Any() }
        fun lock(id: String) = locks[id.hashCode() and 15]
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
