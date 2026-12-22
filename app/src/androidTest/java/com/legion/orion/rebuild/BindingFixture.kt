package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import java.util.UUID

/** Test Android preference round trips without launching providers or modifying real bindings. */
internal fun Instrumentation.runBindingFixture() {
    val report = Bundle()
    var result = Activity.RESULT_CANCELED
    val name = "binding-fixture-" + UUID.randomUUID()
    try {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val prefs = targetContext.getSharedPreferences(name, Context.MODE_PRIVATE)
        val bindings = AgentBindings(prefs)
        for (agent in Agent.entries) {
            val chat = ShellWindow("test", WindowType.Agent, "orbit", agent.label,
                ui = mapOf("provider" to agent.name, "view" to "chat"))
            val id = UUID.randomUUID().toString()
            val key = "test:" + agent.name
            check(bindings.read(chat, agent) == null)
            prefs.edit().putString(key, id).apply()
            check(bindings.read(chat, agent) == id)
            val state = ShellState(windows = listOf(chat))
            bindings.bind(state, chat, agent, id)
            val terminal = chat.copy(ui = chat.ui + ("view" to "terminal"))
            val restored = AgentBindings(prefs)
            val resume = restored.read(terminal, agent)
            check(resume == id && agent.terminalConversationArgs(resume, null).any { it.endsWith(id) })
            check(restored.read(chat.copy(projectId = "other"), agent) == null)
            check(restored.read(chat.copy(ui = chat.ui + ("agentBuild" to "source")), agent) == null)
            check(restored.revision(chat, agent) == 0L)
            val stale = bindings.Writer(chat, agent)
            val next = UUID.randomUUID().toString()
            restored.bind(state.copy(windows = listOf(terminal)), terminal, agent, next)
            restored.bind(state.copy(windows = listOf(chat.copy(projectId = "other"))), chat, agent, id)
            restored.bind(state, chat, agent, "--invalid")
            check(bindings.read(chat, agent) == next)
            check(!stale.bind(state, id) && restored.revision(chat, agent) == 1L)
            check(restored.bind(state, chat, agent, next) && bindings.revision(chat, agent) == 1L)
            check(restored.bind(state, chat, agent, id))
            check(!stale.current() && !stale.bind(state, next))
            check(bindings.revision(chat, agent) == 2L && bindings.read(chat, agent) == id)
            report.putString(agent.name, "legacy, round trip, idempotency, stale writer after A-B-A rejected")
        }
        val fake = object : NativeAgentChat {
            override val state = kotlinx.coroutines.flow.MutableStateFlow(AgentChatState(Agent.Codex, connected = true))
            var offers = 0
            var ready = false
            override fun start(): kotlinx.coroutines.Job = error("No provider")
            override fun sendWithMedia(text: String, mediaFiles: List<java.io.File>): Boolean {
                check(Thread.holdsLock(this))
                check(text == "Orbit" && mediaFiles.single().name == "synthetic.png")
                offers++
                return ready
            }
            override fun editQueued(key: String, text: String) = false
            override fun sendNow(request: QueuePromotion) = error("No queue")
            override fun choose(itemKey: String, optionId: String) = error("No permissions")
            override fun cancel() = Unit
            override fun close() { state.value = state.value.copy(ended = true, connected = false) }
        }
        val media = listOf(java.io.File("synthetic.png"))
        check(!fake.acceptDraft("Orbit", media) && fake.offers == 1)
        fake.ready = true
        check(fake.acceptDraft("Orbit", media) && fake.offers == 2)
        val oldFrame = fake.state.value
        fake.close()
        check(oldFrame.connected && !fake.acceptDraft("Orbit", media) && fake.offers == 2)
        report.putString("acceptance", "Refusal respected, attachment accepted once, stale frame blocked")
        result = Activity.RESULT_OK
    } catch (e: Exception) {
        report.putString("failure", e.toString())
    } finally {
        targetContext.deleteSharedPreferences(name)
    }
    finish(result, report)
}
