package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.SecretBox
import com.legion.orion.rebuild.workspace.Project
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import java.security.MessageDigest
import java.util.Base64
import kotlinx.coroutines.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Null text means unreadable. An empty string is a valid edit. */
data class EditorRecovery(val text: String?, val diskChanged: Boolean)

internal data class EditorKey(val projectId: String, val root: String, val path: String) {
    constructor(project: Project, path: String) : this(project.id, project.root.absolutePath, path)
    val purpose get() = "editor-v1\u0000$projectId\u0000$root\u0000$path"
}

/** Only the encrypted edited text and original content digest are written. No project files are touched. */
internal class EditorCheckpointFiles(home: File, private val box: SecretBox = SecretBox.device) {
    private val directory = File(home, "editor-checkpoints")
    private fun digest(text: String) = Base64.getUrlEncoder().withoutPadding()
        .encodeToString(MessageDigest.getInstance("SHA-256").digest(text.toByteArray()))
    private fun file(key: EditorKey) = File(directory, digest(key.purpose) + ".edit")

    fun exists(key: EditorKey) = file(key).isFile

    fun read(key: EditorKey, disk: String): EditorRecovery? {
        val file = file(key)
        if (!file.exists()) return null
        require(file.length() in 1..1_500_000L) { "Invalid editor checkpoint size." }
        val payload = box.open(key.purpose, file.readText())
        require(payload.indexOf('\n') == 43) { "Invalid editor checkpoint." }
        val text = payload.substringAfter('\n')
        if (text == disk) {
            clear(key)
            return null
        }
        return EditorRecovery(text, payload.substringBefore('\n') != digest(disk))
    }

    fun clear(key: EditorKey) { Files.deleteIfExists(file(key).toPath()) }

    fun write(key: EditorKey, base: String, text: String) {
        if (base == text) return clear(key)
        require(text.toByteArray().size <= 1024 * 1024) { "Draft exceeds 1 MiB." }
        check(directory.isDirectory || directory.mkdirs())
        val target = file(key)
        check(target.exists() || directory.listFiles()?.count { it.extension == "edit" }?.let { it < 24 } == true) {
            "The editor recovery store is full."
        }
        val sealed = box.seal(key.purpose, digest(base) + "\n" + text)
        val temp = File.createTempFile("saving-", ".tmp", directory)
        try {
            temp.outputStream().use { out -> out.write(sealed.toByteArray()); out.fd.sync() }
            Files.move(temp.toPath(), target.toPath(), StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING)
        } finally {
            temp.delete()
        }
    }

    fun cleanTemps() { directory.listFiles()?.filter { it.extension == "tmp" }?.forEach { it.delete() } }
}

/** Create a unique sibling and remove only our partial copy if writing fails. */
internal fun writeRecoveredCopy(original: File, draft: String): String {
    require(original.isFile) { "Original file is unavailable. The draft has been kept." }
    val copy = File.createTempFile("orion-recovered-", ".txt", requireNotNull(original.parentFile))
    try {
        copy.outputStream().use { it.write(draft.toByteArray()); it.fd.sync() }
        return copy.name
    } catch (e: Exception) {
        copy.delete()
        throw e
    }
}

/** Main-thread edit scheduling with serialized file operations and a short typing debounce. */
internal class EditorCheckpoints(
    private val scope: CoroutineScope,
    private val files: EditorCheckpointFiles,
    private val warn: (String) -> Unit,
) {
    private val mutex = Mutex()
    private class Pending(val flush: CompletableDeferred<Unit> = CompletableDeferred(), var job: Job? = null)
    private val pending = mutableMapOf<EditorKey, Pending>()

    init {
        scope.launch(Dispatchers.IO) { mutex.withLock { files.cleanTemps() } }
    }

    fun flush() { pending.values.toList().forEach { it.flush.complete(Unit) } }

    suspend fun withDrafts(project: Project, paths: List<String>): List<String> = withContext(Dispatchers.IO) {
        mutex.withLock { paths.distinct().take(24).filter { files.exists(EditorKey(project, it)) } }
    }

    suspend fun read(key: EditorKey, disk: String): EditorRecovery? {
        pending[key]?.let { it.flush.complete(Unit); it.job?.join() }
        return withContext(Dispatchers.IO) {
            mutex.withLock {
                try {
                    files.read(key, disk)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // Keep the ciphertext and block normal editing until retry or explicit discard.
                    EditorRecovery(null, diskChanged = true)
                }
            }
        }
    }

    /** Explicit discard waits for deletion. Leave the tab accessible on failure. */
    suspend fun discard(key: EditorKey): Boolean {
        pending.remove(key)?.job?.cancel()
        return try {
            mutex.withLock { withContext(Dispatchers.IO) { files.clear(key) } }
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            warn("Could not discard the draft. Check storage and try again.")
            false
        }
    }

    fun update(key: EditorKey, document: WorkspaceDocument?) {
        if (document?.isBinary == true || document?.recovery != null) return
        val next = Pending()
        pending.put(key, next)?.job?.cancel()
        next.job = scope.launch {
            try {
                if (document?.isDirty == true) withTimeoutOrNull(350) { next.flush.await() }
                withContext(Dispatchers.IO) {
                    mutex.withLock {
                        if (document != null) files.write(key, document.savedText, document.text)
                        else files.clear(key)
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                warn("Editor recovery could not update. Save your changes before leaving.")
            } finally {
                if (pending[key] === next) pending.remove(key)
            }
        }
    }
}
