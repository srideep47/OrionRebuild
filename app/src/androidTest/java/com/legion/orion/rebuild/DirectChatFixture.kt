package com.legion.orion.rebuild

import android.content.Context
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.shell.*
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject

/** Disposable emulator only. Check the wire payload, not just the rendered transcript. */
internal suspend fun exerciseDirectChat(host: MainActivity, isolated: Context, config: CustomAgentConfig,
                                        requests: List<String>) {
    val model = WorkspaceViewModel.load(host.application)
    val store = ShellStore.get(host)
    withContext(Dispatchers.Main) {
        val prefs = DesktopPrefs(isolated)
        prefs.unlockAgent()
        check(prefs.saveCustomAgent(config, 0))
        check(prefs.updateAssistantProvider("Orion"))
        check(prefs.selectAssistant("Orion", NEW_ORION_CHAT))
        fun selected() = store.state.value.assistantHistory("Orion").assistantConversation(prefs.assistantSelection("Orion"))
        suspend fun send(text: String): String {
            val before = prefs.draftDestination(store.state.value)
            val message = sendOrionTurn(store, model, prefs, before, selected(), text) { true }
            check(message == null) { message.orEmpty() }
            val owner = checkNotNull(selected())
            check(owner.directChat("Orion"))
            withTimeout(12_000L) {
                store.state.first { state ->
                    state.jobs.any { it.windowId == owner.id } &&
                        state.jobs.none { it.windowId == owner.id && it.active }
                }
            }
            val completed = store.state.value.jobs.first { it.windowId == owner.id }
            check(completed.state == com.legion.orion.rebuild.ui.theme.OrionJobState.Finished) { completed.summary }
            return owner.id
        }
        fun messages(index: Int): List<String> {
            val body = JSONObject(requests[index])
            check(!body.has("tools"))
            val messages = body.getJSONArray("messages")
            return (0 until messages.length()).map { messages.getJSONObject(it) }
                .filter { it.optString("role") != "system" }.map { it.getString("content") }
        }
        val original = send("Orbit question")
        check(send("Follow up") == original)
        check(messages(1) == listOf("Orbit question", "First answer", "Follow up"))
        val previous = selected()
        val destination = prefs.draftDestination(store.state.value)
        check(prefs.selectAssistant("Orion", NEW_ORION_CHAT))
        check(selected() == null)
        check(sendOrionTurn(store, model, prefs, destination, previous, "Wrong recipient") { true } != null)
        check(send("Clean slate") != original)
        check(requests.size == 3 && messages(2) == listOf("Clean slate"))
        check(store.state.value.assistantHistory("Orion").any { it.id == original })
    }
}
