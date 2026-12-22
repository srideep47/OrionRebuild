package com.legion.orion.rebuild.ui

import android.content.SharedPreferences
import androidx.compose.runtime.mutableLongStateOf
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.shell.archivedAt

/** Only presentation changes are harmless while a client is draining or loading history. */
internal fun ShellState.agentHandoffTarget(request: ShellWindow, agent: Agent): ShellWindow? {
    if (request.type != WindowType.Agent) return null
    val expected = request.ui["provider"]
    if (expected != null && expected != agent.name) return null
    return windows.singleOrNull {
        it.id == request.id && it.open && it.type == WindowType.Agent &&
            it.projectId == request.projectId && it.ui["agentBuild"] == request.ui["agentBuild"] &&
            it.ui["view"] == request.ui["view"] &&
            (it.ui["provider"] == expected || (expected == null && it.ui["provider"] == agent.name))
    }
}

/** A picker may intentionally reopen an archive, but only the record the user saw. */
internal fun ShellState.agentPickerTarget(request: ShellWindow, agent: Agent): ShellWindow? {
    if (!ownsAgentBinding(request, agent)) return null
    return windows.singleOrNull {
        it.id == request.id && it.open == request.open && it.archivedAt == request.archivedAt &&
            it.ui["view"] == request.ui["view"] && it.ui["jobId"] == request.ui["jobId"]
    }
}

/** Saved transcripts may finish writing after a close, but never rebind another workspace. */
internal fun ShellState.ownsAgentBinding(request: ShellWindow, agent: Agent): Boolean =
    windows.singleOrNull { it.id == request.id }?.let {
        it.type == WindowType.Agent && it.projectId == request.projectId &&
            it.ui["provider"] == agent.name && it.ui["agentBuild"] == request.ui["agentBuild"]
    } == true

/** Keep the original preference key for upgrades. New writes also bind the workspace and build. */
internal class AgentBindings(private val prefs: SharedPreferences) {
    // Observe writes from every desktop using this preferences file. The pulse causes a
    // re-read, but only the affected window's revision changes its review identity.
    private companion object {
        val pulses = java.util.WeakHashMap<SharedPreferences, androidx.compose.runtime.MutableLongState>()
    }
    private val pulse = synchronized(pulses) { pulses.getOrPut(prefs) { mutableLongStateOf(0) } }

    fun revision(window: ShellWindow, agent: Agent): Long = synchronized(pulse) {
        pulse.longValue
        prefs.getLong("revision:" + window.id + ":" + agent.name, 0L)
    }

    private fun scope(window: ShellWindow): String {
        val project = window.projectId
        return "${project?.length ?: -1}:${project.orEmpty()}:${window.ui["agentBuild"].orEmpty()}"
    }

    fun read(window: ShellWindow, agent: Agent): String? = synchronized(pulse) {
        val key = "${window.id}:${agent.name}"
        val owner = prefs.getString("scope:$key", null)
        if (owner != null && owner != scope(window)) return null
        return agent.conversationId(prefs.getString(key, null))
    }

    // One writer per running chat or terminal. Later results from an older owner cannot
    // overwrite a replacement, even if the same provider session was selected again.
    inner class Writer(private val window: ShellWindow, private val agent: Agent) {
        private var expected = revision(window, agent)
        fun current() = synchronized(pulse) { expected == revision(window, agent) }

        fun bind(state: ShellState, value: String): Boolean = synchronized(pulse) {
            if (!current() || !state.ownsAgentBinding(window, agent)) return false
            val id = agent.conversationId(value) ?: return false
            val key = window.id + ":" + agent.name
            val owner = scope(window)
            val same = read(window, agent) == id
            if (same && prefs.getString("scope:$key", null) == owner) return true
            val edit = prefs.edit().putString(key, id).putString("scope:$key", owner)
            if (!same) edit.putLong("revision:$key", ++expected)
            edit.apply()
            if (!same) pulse.longValue++
            true
        }
    }

    fun bind(state: ShellState, window: ShellWindow, agent: Agent, value: String) =
        Writer(window, agent).bind(state, value)
}
