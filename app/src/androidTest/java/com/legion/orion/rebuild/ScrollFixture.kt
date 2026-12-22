package com.legion.orion.rebuild

import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.io.File
import java.io.OutputStream
import java.util.concurrent.Semaphore
import java.util.concurrent.TimeUnit

internal class ScrollFeed {
    private val next = Semaphore(0)
    fun advance() = next.release()
    fun release() = next.release(4)
    fun write(output: OutputStream, index: Int) {
        fun send(text: String) {
            val content = JSONObject.quote(text)
            output.write(("data: {\"choices\":[{\"delta\":{\"content\":" + content + "}}]}\n\n").toByteArray())
            output.flush()
        }
        fun page(start: Int) = (start until start + 45).joinToString("\n", postfix = "\n") { "Orbit line $it" }
        if (index == 1) {
            send(page(301) + "Cancel here")
            return
        }
        for (start in listOf(1, 46, 91)) {
            send(page(start))
            if (!next.tryAcquire(90, TimeUnit.SECONDS)) return
        }
        send("End of Orbit")
        output.write("data: [DONE]\n\n".toByteArray())
        output.flush()
    }
}

internal suspend fun exerciseScroll(panel: ComposeView, config: CustomAgentConfig,
                                    history: AgentTranscriptStore, root: File, feed: ScrollFeed) =
    withContext(Dispatchers.Main) {
        val drafts = AgentDrafts(this, DraftFiles(root)) { error(it) }
        val done = CompletableDeferred<Unit>()
        var session by mutableStateOf(CustomModelSession("synthetic", history, null))
        var compact by mutableStateOf(false)
        var turn: Job? = null
        var reopened = false
        var beforeCancel: ModelSessionState? = null
        panel.setContent {
            OrionTheme {
                Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                    Column {
                        Row {
                            PillButton("More", feed::advance)
                            PillButton("Size", { compact = !compact })
                            PillButton("Reopen", {
                                if (!session.state.value.busy) {
                                    session = CustomModelSession("synthetic", history, null)
                                    reopened = true
                                }
                            })
                            PillButton("Finish", { done.complete(Unit) })
                        }
                        Box(if (compact) Modifier.size(310.dp, 250.dp) else Modifier.fillMaxSize()) {
                            key(session) {
                                CustomModelWindow("scroll", config, WorkspaceUiState(), true, null, {}, {}, {},
                                    { session }, { drafts.forWindow("scroll", it) }, { emptyList() },
                                    { _, _, _ -> error("No manual sends") },
                                    { current, target ->
                                        if (target != null && current.acceptsStop(target)) turn?.cancel()
                                    })
                            }
                        }
                        if (compact) PillButton("Follow up", {
                            val client = session
                            if (reopened && !client.state.value.busy) {
                                beforeCancel = client.state.value
                                turn = launch { client.turn(config, "cancel", false) }
                            }
                        })
                    }
                }
            }
        }
        session.restore()
        val live = session
        val streamedKey = async(start = CoroutineStart.UNDISPATCHED) {
            live.state.first { it.partial.isNotEmpty() }.partialKey
        }
        session.turn(config, "long", false)
        val finalKey = checkNotNull(streamedKey.await())
        check(live.state.value.items.last().key == finalKey && live.state.value.partialKey == null)
        done.await()
        check(reopened && !session.state.value.busy && session.state.value.items.size == 2)
        // TranscriptCodec assigns local saved-N keys on reopen. Cancellation must
        // restore that exact session, while the text must survive the round trip.
        check(session.state.value.items == checkNotNull(beforeCancel).items)
        check(session.state.value.partialKey == null)
        check(session.state.value.items.last().messageText() == live.state.value.items.last().messageText())
        check(history.read("synthetic").last().messageText()!!.endsWith("End of Orbit"))
        val restored: String by drafts.forWindow("scroll", "synthetic")
        check(restored == "cancel")
        panel.disposeComposition()
    }
