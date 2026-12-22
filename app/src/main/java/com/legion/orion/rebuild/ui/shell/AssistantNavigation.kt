package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowAction
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.Agent

internal data class NavigationRequest(val action: WindowAction, val matches: List<ShellWindow>, val partial: Boolean = false)

/** Recheck the identity shown in the chooser without treating unrelated job progress as a conflict. */
internal fun ShellWindow.sameTarget(other: ShellWindow): Boolean =
    open && other.open && id == other.id && type == other.type && title == other.title &&
        projectId == other.projectId && assistantProjectId == other.assistantProjectId &&
        ui["provider"] == other.ui["provider"] && ui["group"] == other.ui["group"] &&
        ui["mode"] == other.ui["mode"] && ui["min"] == other.ui["min"]

private val navigation = Regex("""(focus|minimize|minimise|maximize|maximise|float|restore|switch to|bring) (.+)""")
private val stableId = Regex("""[0-9a-f]{8}-(?:[0-9a-f]{4}-){3}[0-9a-f]{12}""")
// Only explicit local "window <eight hex digits>" references use the displayed ID.
private val shortId = Regex("""[0-9a-f]{8}""")
private val spaces = Regex("""\s+""")
private val focusedPrefix = Regex("""^(?:this|current|active|focused) """)
private val uuidToken = Regex("""(?:^| )window ([0-9a-f]{8}(?:-[0-9a-f-]*)?)(?: |$)""")
private val windowVerbs = listOf("restore", "focus", "minimize", "minimise", "bring", "switch to",
    "maximize", "maximise", "float", "move", "resize", "make", "increase", "decrease")

/** Keep an obviously clipped window command editable instead of staging it in a provider chat. */
internal fun incompleteWindowReference(input: String): Boolean {
    val text = input.trim().lowercase().trimEnd('.', '!').replace(spaces, " ")
        .removePrefix("orion, ").removePrefix("please ")
    val match = uuidToken.find(text) ?: return false
    val verb = text.substring(0, match.range.first).removeSuffix(" the")
    if (verb.isNotEmpty() && windowVerbs.none { it.endsWith(verb) }) return false
    val id = match.groupValues[1]
    if (verb !in windowVerbs || (!shortId.matches(id) && !stableId.matches(id))) return true
    return !navigation.matches(text) && parseWindowCommand(text) == null
}

private val currentWindow = setOf("it", "this", "that", "window", "active", "focused", "current")

/** Null leaves ordinary development requests to the chosen agent. Empty means a known but absent target. */
internal fun ShellState.windowMatches(input: String, visibleOnly: Boolean): List<ShellWindow>? {
    val phrase = input.trim().lowercase().replace(spaces, " ").removePrefix("the ").removePrefix("my ")
    val focused = focusedPrefix.containsMatchIn(phrase)
    val subject = phrase.replaceFirst(focusedPrefix, "").removePrefix("that ")
    val name = subject.removeSuffix(" window").removePrefix("window ")
    if (name == "all") return null
    val active = activeWindow?.takeUnless { it.ui["min"] == "1" }
    if (subject in currentWindow) return listOfNotNull(active)
    if (subject == "window $name" && shortId.matches(name)) {
        val candidates = windows.filter { it.open && it.id.startsWith("$name-", ignoreCase = true) }
        return when {
            focused -> candidates.filter { it.id == active?.id }
            !visibleOnly -> candidates
            // A hidden collision must not silently redirect a resize to the visible window.
            candidates.size > 1 && candidates.any { it.ui["min"] == "1" } -> emptyList()
            else -> candidates.filter { it.ui["min"] != "1" }
        }
    }
    val byId = stableId.matches(name)
    val type = WindowType.entries.firstOrNull { it.label.equals(name, true) || it.name.equals(name, true) }
    val agent = Agent.entries.firstOrNull { it.label.equals(name, true) || it.name.equals(name, true) }
    val explicit = subject.startsWith("window ") || subject.endsWith(" window")
    val matches = windows.filter { w ->
        if (!w.open) return@filter false
        when {
            byId -> w.id.equals(name, true)
            type != null -> w.type == type
            agent != null -> w.type == WindowType.Agent && w.ui["provider"] == agent.name
            else -> w.title.equals(name, true)
        }
    }
    if (matches.isEmpty() && !byId && type == null && agent == null && !explicit) return null
    return when {
        focused -> matches.filter { it.id == active?.id }
        visibleOnly -> matches.filter { it.ui["min"] != "1" }
        else -> matches
    }
}

internal fun ShellState.targets(name: String) = windowMatches(name, visibleOnly = true).orEmpty()

internal fun ShellState.navigationRequest(input: String): NavigationRequest? {
    val text = input.trim().lowercase().trimEnd('.', '!').replace(spaces, " ")
        .removePrefix("orion, ").removePrefix("please ")
    val (verb, raw) = navigation.matchEntire(text)?.destructured ?: return null
    if (verb == "bring" && !raw.endsWith(" to the front")) return null
    val action = when (verb) {
        "minimize", "minimise" -> WindowAction.Minimize
        "maximize", "maximise" -> WindowAction.Maximize
        "float" -> WindowAction.Float
        "restore" -> WindowAction.Restore
        else -> WindowAction.Focus
    }
    val phrase = raw.removeSuffix(" to the front")
    val exact = windowMatches(phrase, visibleOnly = false)
    if (!exact.isNullOrEmpty()) return NavigationRequest(action, exact)

    // A project prefix is a hint for the chooser, never permission to act on a guessed title.
    if (action == WindowAction.Float || action == WindowAction.Maximize) {
        val hint = phrase.removePrefix("the ").removePrefix("window ").removeSuffix(" window")
        if (hint.length >= 3 && !focusedPrefix.containsMatchIn(hint) &&
            !stableId.matches(hint) && !shortId.matches(hint) && hint !in currentWindow && hint != "all") {
            val candidates = windows.filter { window ->
                window.open && window.title.substringAfter(" · ", "").startsWith(hint, ignoreCase = true)
            }
            if (candidates.isNotEmpty()) return NavigationRequest(action, candidates, partial = true)
        }
    }
    return exact?.let { NavigationRequest(action, it) }
}
