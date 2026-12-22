package com.legion.orion.rebuild.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.legion.orion.rebuild.runtime.SecretBox
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.nio.file.NoSuchFileException
import java.nio.file.StandardCopyOption
import java.util.UUID
import kotlin.reflect.KProperty
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Keep the same identity for transcript storage, the visible editor and Ask Orion staging. */
internal fun customSessionKey(window: String, endpoint: String, model: String, project: String?): String {
    val identity = listOf(window, endpoint, model, project.orEmpty()).joinToString("\u0000")
    return "custom-" + UUID.nameUUIDFromBytes(identity.toByteArray())
}

internal const val MAX_AGENT_DRAFT_UNITS = 400_000

/** First messages the user already sent, by window, waiting for their agent to connect. Never kept across a restart. */
internal object FirstMessages {
    val waiting = androidx.compose.runtime.mutableStateMapOf<String, String>()
}

/** Per-window text only. No queued sends, decisions, credentials or attachment permissions. */
internal class DraftFiles(home: File, private val box: SecretBox = SecretBox.device) {
    private val directory = File(home, "agent-drafts")
    private fun digest(value: String) = UUID.nameUUIDFromBytes(value.toByteArray()).toString()
    // Keep the original filename for unscoped drafts. Pruning an expired window drops all its scopes.
    private fun name(id: String): String {
        val owner = digest(id.substringBefore('\u0000'))
        return if ('\u0000' in id) owner + "." + digest(id) + ".draft" else owner + ".draft"
    }

    fun read(id: String): String {
        // An atomic replacement or clear can race a separate exists/length/read sequence.
        // Only a missing file at open means empty. Never hide an IO or decryption failure.
        val channel = try {
            Files.newByteChannel(File(directory, name(id)).toPath())
        } catch (_: NoSuchFileException) {
            return ""
        }
        val sealed = channel.use {
            val length = it.size()
            check(length in 1L..2_000_000L)
            val bytes = ByteBuffer.allocate(length.toInt())
            while (bytes.hasRemaining()) check(it.read(bytes) > 0)
            String(bytes.array(), Charsets.UTF_8)
        }
        return box.open("draft:" + id, sealed)
    }

    fun write(id: String, text: String) {
        val file = File(directory, name(id))
        if (text.isEmpty()) {
            Files.deleteIfExists(file.toPath())
            return
        }
        check(text.length <= MAX_AGENT_DRAFT_UNITS)
        val sealed = box.seal("draft:" + id, text)
        check(directory.isDirectory || directory.mkdirs())
        val temp = File.createTempFile("pending", ".tmp", directory)
        try {
            temp.outputStream().use { it.write(sealed.toByteArray()); it.fd.sync() }
            Files.move(temp.toPath(), file.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    fun prune(ids: Set<String>) {
        val live = ids.mapTo(mutableSetOf(), ::digest)
        directory.listFiles()?.forEach {
            if (it.extension == "tmp" || (it.extension == "draft" && it.name.substringBefore('.') !in live)) it.delete()
        }
    }
}

internal enum class DraftSaveIssue { TooLarge, WriteFailed, ClearFailed, Retrying }

/** Caller and in-memory state live on the main dispatcher. I/O is ordered even across cancellation. */
internal class AgentDrafts(
    private val scope: CoroutineScope,
    private val files: DraftFiles,
    private val warn: (String) -> Unit,
) {
    private val drafts = mutableMapOf<String, Draft>()
    private val io = Mutex()

    private suspend fun <T> access(block: () -> T): T? = try {
        withContext(Dispatchers.IO) { io.withLock { block() } }
    } catch (error: Exception) {
        if (error is CancellationException) throw error
        warn("Could not access an encrypted draft. Keep the window open and copy edits before leaving.")
        null
    }

    // Keep recoverable text separate from edits made while a turn runs. Identifiers
    // include the exact editor scope plus a unique invocation, never provider arguments.
    private fun recoveryId(editor: String, turn: String) = editor + "\u0000interrupted:" + turn

    fun interrupted(window: String, session: String, turn: String): Draft {
        val key = recoveryId(window + '\u0000' + session, turn)
        return drafts.getOrPut(key) { Draft(key) }
    }

    inner class Draft(private val id: String) {
        val attachments by lazy(LazyThreadSafetyMode.NONE) { AgentAttachments() }
        private var text by mutableStateOf("")
        private var pending: Job? = null
        private var edited = false
        private var revision by mutableStateOf(0L)
        var transferring by mutableStateOf(false)
            private set
        private var debounce: CompletableDeferred<Unit>? = null

        fun flushPending() { debounce?.complete(Unit) }
        var loaded by mutableStateOf(false)
            private set

        var readFailed by mutableStateOf(false)
            private set
        var recovered by mutableStateOf<String?>(null)
            private set
        private var reading: Job? = null

        init { read(retry = false) }

        fun retryRead() {
            if (readFailed && drafts[id] === this) read(retry = true)
        }

        private fun read(retry: Boolean) {
            readFailed = false
            reading = scope.launch {
                val saved = access { files.read(id) }
                if (saved == null) {
                    readFailed = true
                    return@launch
                }
                // During a failed read, edits remain local. A retry must not silently
                // replace either the recovered record or the user's newer input.
                if (retry && edited && text.isNotEmpty() && saved.isNotEmpty() && saved != text) {
                    recovered = saved
                    return@launch
                }
                loaded = true
                if (!edited || text.isEmpty()) {
                    text = saved
                    revision++
                } else if (saved != text) persistEdit(immediate = true)
            }
        }

        inner class Recovery internal constructor(val saved: String) {
            val local = text
            private val before = revision
            val current get() = drafts[id] === this@Draft && recovered == saved && revision == before
            fun resolve(useSaved: Boolean): Boolean {
                if (!current) return false
                recovered = null
                loaded = true
                revision++
                if (useSaved) text = saved else persistEdit(immediate = true)
                return true
            }
        }

        fun reviewRecovery() = recovered?.let { Recovery(it) }

        operator fun getValue(owner: Any?, property: KProperty<*>) = text
        operator fun setValue(owner: Any?, property: KProperty<*>, value: String) = update(value)

        var saveIssue by mutableStateOf<DraftSaveIssue?>(null)
            private set

        val canStage get() = loaded && !transferring && text.isEmpty() && saveIssue == null

        /** New window only. Wait for both encrypted text and window metadata before
         * acknowledging the source. A competing edit or close invalidates the receipt. */
        suspend fun stageNew(prompt: String, checkpointWindow: suspend () -> Unit): Boolean {
            if (edited || text.isNotEmpty() || transferring || drafts[id] !== this ||
                prompt.isBlank() || prompt.length > MAX_AGENT_DRAFT_UNITS) return false
            update(prompt)
            return confirmStage(prompt, checkpointWindow)
        }

        /** Called immediately after a successful stageIfEmpty or new-window update. */
        suspend fun confirmStage(prompt: String, checkpointWindow: suspend () -> Unit): Boolean {
            if (text != prompt || prompt.isBlank()) return false
            val expected = revision
            reading?.join()
            if (!loaded || readFailed || expected != revision) return false
            flushPending()
            val write = pending ?: return false
            write.join()
            fun current() = !write.isCancelled && saveIssue == null && drafts[id] === this &&
                revision == expected && text == prompt
            if (!current()) return false
            try {
                checkpointWindow()
            } catch (cancelled: CancellationException) {
                throw cancelled
            } catch (_: IllegalStateException) {
                return false
            }
            return current()
        }

        /** The first message of a brand-new session. Saved like any draft, so it survives if the agent cannot start. */
        fun stageFirst(prompt: String) { if (drafts[id] === this) update(prompt) }

        fun stageIfEmpty(prompt: String): Boolean {
            if (drafts[id] !== this || !canStage || prompt.length > MAX_AGENT_DRAFT_UNITS || prompt.isBlank()) return false
            update(prompt)
            return true
        }

        fun update(value: String) {
            if (edited && value == text) return
            edited = true
            revision++
            text = value
            if (loaded) persistEdit(immediate = false)
        }

        private fun persistEdit(immediate: Boolean) {
            val value = text
            pending?.cancel()
            debounce = null
            if (value.length > MAX_AGENT_DRAFT_UNITS) {
                saveIssue = DraftSaveIssue.TooLarge
                return
            }
            saveIssue = null
            save(value, immediate)
        }

        fun retrySave() {
            if (transferring || drafts[id] !== this ||
                (saveIssue != DraftSaveIssue.WriteFailed && saveIssue != DraftSaveIssue.ClearFailed)) return
            saveIssue = DraftSaveIssue.Retrying
            save(text, immediate = true)
        }

        private fun save(value: String, immediate: Boolean) {
            val expected = revision
            val gate = if (!immediate && value.isNotEmpty()) CompletableDeferred<Unit>() else null
            debounce = gate
            pending = scope.launch {
                if (gate != null) withTimeoutOrNull(300) { gate.await() }
                if (debounce === gate) debounce = null
                val written = access { files.write(id, value) }
                if (expected == revision) {
                    saveIssue = when {
                        written != null -> null
                        value.isEmpty() -> DraftSaveIssue.ClearFailed
                        else -> DraftSaveIssue.WriteFailed
                    }
                }
            }
        }

        suspend fun checkpoint(turn: String, prompt: String) {
            val before = revision
            check(loaded && !transferring && text.trim() == prompt && prompt.isNotBlank())
            val original = text
            saveRequest(turn, original)
            if (before == revision && drafts[id] === this) update("")
        }

        // Ask Orion owns a separate composer. Protect the turn under the same session
        // recovery key without reading, replacing or clearing the full chat's draft.
        suspend fun checkpointInline(turn: String, prompt: String) {
            check(drafts[id] === this && prompt.isNotBlank() && prompt.length <= MAX_AGENT_DRAFT_UNITS)
            saveRequest(turn, prompt)
        }

        private suspend fun saveRequest(turn: String, text: String) {
            check(access { files.write(recoveryId(id, turn), text) } != null) {
                "Could not protect this request. Nothing was sent."
            }
        }

        suspend fun retire(turn: String) {
            access { files.write(recoveryId(id, turn), "") }
        }

        // Only the same window's intake or this exact editor's interrupted turn may move here.
        inner class Transfer internal constructor(private val source: Draft) {
            private val before = revision
            private val sourceBefore = source.revision
            private val recovery = '\u0000' in id && source.id.startsWith(id + "\u0000interrupted:")
            private val sameWindow = recovery || (id.substringBefore('\u0000') == source.id && id != source.id)
            val preview = if (sameWindow) source.text else ""
            val current get() = before == revision && sourceBefore == source.revision &&
                drafts[id] === this@Draft && drafts[source.id] === source && !source.transferring
            // A process can exit after the checkpoint write but before clearing the editor.
            // Keep both copies until the user confirms and the editor is durably saved.
            val duplicate get() = recovery && current && loaded && !transferring &&
                source.loaded && preview.isNotBlank() && preview == text
            val allowed get() = preview.length <= MAX_AGENT_DRAFT_UNITS &&
                (duplicate || (sameWindow && current && canStage && source.loaded && preview.isNotBlank()))

            fun confirm(): Boolean {
                if (!allowed) return false
                source.transferring = true
                transferring = true
                edited = true
                revision++
                pending?.cancel()
                // Release both gates even if this editor closes before the write starts.
                pending = scope.launch(start = CoroutineStart.UNDISPATCHED) {
                    try {
                        if (access { files.write(id, preview) } != null && drafts[id] === this@Draft) {
                            saveIssue = null
                            text = preview
                            if (sourceBefore == source.revision && drafts[source.id] === source) source.update("")
                        }
                    } finally {
                        transferring = false
                        source.transferring = false
                    }
                }
                return true
            }
        }

        fun reviewFrom(source: Draft) = Transfer(source)

        fun dispose() { reading?.cancel(); pending?.cancel() }
    }

    fun forWindow(id: String, sessionKey: String? = null): Draft {
        val key = if (sessionKey == null) id else id + '\u0000' + sessionKey
        return drafts.getOrPut(key) { Draft(key) }
    }
    private val queues = mutableMapOf<String, QueueCheckpoint>()

    fun queue(identity: String): QueueCheckpoint = queues.getOrPut(identity) {
        QueueCheckpoint(scope, identity, read = { access { files.read(identity) } },
            write = { value -> access { files.write(identity, value) } != null }, warn = warn)
    }

    @Volatile private var lastRetained: Set<String>? = null

    fun retain(open: Set<String>, archived: Set<String>) {
        val retained = if (archived.isEmpty()) open else open + archived
        if (archived.isNotEmpty()) drafts.forEach { (key, draft) ->
            if (key.substringBefore('\u0000') in archived) draft.flushPending()
        }
        if (lastRetained == retained) return
        lastRetained = retained
        queues.keys.filter { it.substringBefore('\u0000') !in retained }.forEach { queues.remove(it)?.dispose() }
        drafts.keys.filter { it.substringBefore('\u0000') !in retained }.forEach { drafts.remove(it)?.dispose() }
        scope.launch { access { if (lastRetained == retained) files.prune(retained) } }
    }
}
