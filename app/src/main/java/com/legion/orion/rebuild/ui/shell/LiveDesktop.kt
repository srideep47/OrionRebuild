package com.legion.orion.rebuild.ui.shell

import android.view.WindowManager.LayoutParams.FLAG_SECURE
import androidx.lifecycle.Lifecycle
import com.legion.orion.rebuild.MainActivity
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.ui.Agent
import org.json.JSONArray
import org.json.JSONObject

internal val liveAgents = listOf(Agent.Codex, Agent.Claude, Agent.Grok, Agent.Antigravity)
    .associateBy { it.name.lowercase() }

internal val liveApps = mapOf(
    "settings" to WindowType.Settings, "files" to WindowType.Files, "editor" to WindowType.Editor,
    "git" to WindowType.Git, "build" to WindowType.Build, "browser" to WindowType.Browser,
    "taskmanager" to WindowType.TaskManager, "terminal" to WindowType.Terminal, "linux" to WindowType.Desktop,
) + liveAgents.mapValues { WindowType.Agent }

/** A grant belongs to one focused Orion session. Never send titles, paths, job output or
 * persistence IDs. Handles remain stable across reordering and die when control is released. */
internal class LiveDesktop(private val host: MainActivity, private val capture: LiveVisionGate.Capture? = null) {
    private val store = ShellStore.get(host)
    private val handles = mutableMapOf<String, String>()
    private fun handle(w: ShellWindow) = handles.getOrPut(w.id) { "w${handles.size + 1}" }

    fun blockReason(): String? = when {
        capture != null && !capture.valid -> "Sharing stopped"
        capture != null && !capture.freshScreen() -> "Waiting for a current frame"
        !host.hasWindowFocus() -> "Return to Orion"
        host.window.attributes.flags and FLAG_SECURE != 0 -> "Private window"
        !host.lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED) -> "Orion is not in front"
        host.liveDesktopAvailable?.invoke() != true -> "Close the desktop menu"
        store.signingIn.value != null -> "Finish signing in"
        else -> null
    }
    fun available() = blockReason() == null
    fun waitingForFrame() = capture != null && capture.valid && !capture.freshScreen()

    fun window(key: String) = store.snapshot().windows.singleOrNull { it.open && handles[it.id] == key }

    fun perform(command: LiveCommand): JSONObject {
        if (!available())
            return liveDenied("Return to the Orion desktop and repeat")
        return synchronized(store) { applyCommand(command) }
    }

    private fun applyCommand(command: LiveCommand): JSONObject {
        val before = store.snapshot()
        val manager = store.windows
        val windows = before.windows.filter { it.open }
        fun find(key: String?) = windows.singleOrNull { key != null && handles[it.id] == key }
        val target = find(command.window)
        val message = when (command.action) {
            "list" -> "Checked windows"
            "home" -> {
                manager.minimizeAll()
                "Showing Home"
            }
            "open" -> {
                val type = liveApps[command.app] ?: return liveDenied("Unsupported app")
                val agent = liveAgents[command.app]
                val current = windows.firstOrNull {
                    it.type == type && LINUX_APP_ID !in it.ui && "deskCommand" !in it.ui && (agent == null || it.ui["provider"] == agent.name)
                }
                if (current != null) manager.focus(current.id)
                else if (agent != null) {
                    // Same unbound project picker as the launcher. Never start a chat or a job.
                    manager.open(type, null, agent.label, initialUi = mapOf("provider" to agent.name))
                } else {
                    val drive = type in listOf(WindowType.Files, WindowType.Editor, WindowType.Git, WindowType.Build, WindowType.Terminal)
                    manager.open(type, if (drive) DRIVE_ID else null)
                }
                "Showing ${agent?.label ?: type.label}"
            }
            else -> {
                if (target == null) return liveDenied("Unknown window. List windows again.")
                when (command.action) {
                    "focus" -> { manager.focus(target.id); "Showing ${target.type.label}" }
                    "minimize" -> { manager.minimize(target.id); "Minimized ${target.type.label}" }
                    "split" -> {
                        val partner = find(command.partner) ?: return liveDenied("Unknown partner. List windows again.")
                        if (target == partner) return liveDenied("Choose two distinct windows")
                        manager.pairDesktop(target.id, partner.id, "left")
                        "Paired ${target.type.label} and ${partner.type.label}"
                    }
                    "float", "maximize" -> {
                        val floating = command.action == "float"
                        manager.setDesktopMode(target, if (floating) "float" else "max")
                        if (floating) "Floated ${target.type.label}" else "Maximized ${target.type.label}"
                    }
                    else -> return liveDenied("Unsupported action")
                }
            }
        }
        val state = store.snapshot()
        val result = JSONObject().put("ok", true).put("message", message)
            .put("active", state.activeWindow?.let(::handle) ?: "home")
        if (command.action == "list") {
            val items = JSONArray()
            for (w in windows.take(80)) {
                val label = if (w.type == WindowType.Agent)
                    liveAgents.values.firstOrNull { it.name == w.ui["provider"] }?.label else null
                items.put(JSONObject().put("window", handle(w)).put("app", label ?: w.type.label)
                    .put("minimized", w.ui["min"] == "1")
                    .put("mode", w.ui["mode"]?.takeIf { it in setOf("left", "right", "float") } ?: "max"))
            }
            result.put("windows", items).put("openCount", windows.size)
                .put("activeJobs", state.jobs.count { it.active })
                .put("waitingForUser", state.jobs.count { it.active && it.input != null })
        }
        return result
    }
}
