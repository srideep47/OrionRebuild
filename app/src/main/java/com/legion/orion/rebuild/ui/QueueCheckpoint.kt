package com.legion.orion.rebuild.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.legion.orion.rebuild.shell.ShellWindow
import kotlinx.coroutines.*
import org.json.JSONArray
import java.util.UUID

internal fun queueIdentity(window: ShellWindow, agent: Agent, root: String, session: String): String {
    require(session.isNotBlank())
    val fields = listOf(window.projectId, agent.name, window.ui["agentBuild"], root, session)
    return window.id + "\u0000queue:" + fields.joinToString("") { (it?.length ?: -1).toString() + ":" + it.orEmpty() }
}

/** Main dispatcher. Only text crosses a process boundary. A checkpoint is never a command. */
internal class QueueCheckpoint(
    private val scope: CoroutineScope,
    val identity: String,
    private val read: suspend () -> String?,
    private val write: suspend (String) -> Boolean,
    private val warn: (String) -> Unit,
) {
    var recovered by mutableStateOf(emptyList<UserMessage>())
        private set
    private var waiting = emptyList<UserMessage>()
    private var owner: Any? = null
    private var disposed = false
    private var revision = 0L
    private var writer: Job? = null
    var writeFailed by mutableStateOf(false)
        private set

    fun retryWrite() {
        if (writeFailed && !disposed) persist()
    }

    private val loading = scope.async {
        val raw = read() ?: return@async false
        if (raw.isEmpty()) return@async true
        try {
            val prior = withContext(Dispatchers.Default) {
                val array = JSONArray(raw)
                List(array.length()) { card(array.getString(it)) }
            }
            recovered = prior + recovered
            true
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            warn("Saved queue could not be read. Copy waiting text before leaving.")
            false
        }
    }

    private fun card(text: String) = UserMessage(UUID.randomUUID().toString(), text, queued = true)

    fun update(client: Any, messages: List<UserMessage>) {
        if (disposed) return
        if (owner !== client) {
            // An ended client can leave unsent text. Keep it when a new client connects.
            if (waiting.isNotEmpty()) recovered = recovered + waiting.map { card(it.text) }
            owner = client
            waiting = emptyList()
        }
        if (waiting == messages) return
        waiting = messages
        persist()
    }

    fun dismiss(message: UserMessage) {
        if (disposed || message !in recovered) return
        recovered = recovered - message
        persist()
    }

    private fun persist() {
        writeFailed = false
        revision++
        if (writer?.isActive == true) return
        writer = scope.launch {
            if (!loading.await()) return@launch
            do {
                val expected = revision
                val snapshot = recovered + waiting
                val value = withContext(Dispatchers.Default) {
                    if (snapshot.sumOf { it.text.length.toLong() } > MAX_AGENT_DRAFT_UNITS) null
                    else if (snapshot.isEmpty()) "" else JSONArray(snapshot.map { it.text }).toString()
                }
                val ok = value != null && value.length <= MAX_AGENT_DRAFT_UNITS && write(value)
                if (!ok && expected == revision) {
                    writeFailed = true
                    warn("Queue backup is out of date. Copy waiting text before leaving.")
                }
            } while (expected != revision)
        }
    }

    fun dispose() {
        disposed = true
        loading.cancel()
        writer?.cancel()
    }
}

/** One observer per native client. Accept the session ID even if it arrives between frames. */
internal class QueueObserver(
    resume: String?,
    private val current: () -> Boolean,
    private val bind: (String) -> Boolean,
    private val open: (String) -> QueueCheckpoint,
) {
    private val token = Any()
    private var session = resume
    private var last: List<UserMessage>? = null
    var backup by mutableStateOf<QueueCheckpoint?>(null)
        private set

    fun observe(provider: String?, frame: AgentChatState) {
        if (provider == null || !current()) return
        val waiting = if (frame.ended) frame.unsent else frame.waitingText
        if (session != null && provider != session) {
            // Never move pending text from an identified session to a different one.
            backup = null
            last = null
            return
        }
        if (session == null) {
            if (waiting.isEmpty() || !bind(provider)) return
            session = provider
        }
        if (last === waiting) return
        val store = backup ?: open(provider).also { backup = it }
        store.update(token, waiting)
        last = waiting
    }
}
