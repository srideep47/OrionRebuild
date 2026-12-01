package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState
import java.util.UUID

class WindowManager internal constructor(private val store: ShellStore) {
    // Freeze the swipe sequence until a different navigation gesture changes the MRU order.
    private var swipeOrder: List<String> = emptyList()

    fun open(type: WindowType, projectId: String?, title: String = type.label, background: Boolean = false): ShellWindow = synchronized(store) {
        val name = store.snapshot().uniqueTitle(type, projectId, title)
        val window = ShellWindow(UUID.randomUUID().toString(), type, projectId, name)
        store.change { s ->
            swipeOrder = emptyList()
            if (background) s.copy(windows = s.windows + window)
            else s.copy(windows = listOf(window) + s.windows, activeId = window.id, returnPoint = null,
                navigationVersion = s.navigationVersion + 1)
        }
        window
    }

    fun focus(id: String, jump: Boolean = false) = store.change { s ->
        swipeOrder = emptyList()
        s.focusWindow(id, jump)
    }

    /** Going Home ends a jump, so the return chip does not follow the user into unrelated windows. */
    fun home() = store.change { s ->
        swipeOrder = emptyList()
        s.copy(activeId = null, returnPoint = null, navigationVersion = s.navigationVersion + 1)
    }

    fun cycle(direction: Int) = store.change { s ->
        val visible = s.windows.filter { it.open }.map { it.id }
        if (visible.isEmpty()) return@change s
        if (visible.toSet() != swipeOrder.toSet()) swipeOrder = visible
        val current = swipeOrder.indexOf(s.activeId)
        val next = if (current < 0) 0 else Math.floorMod(current + direction, swipeOrder.size)
        s.focusWindow(swipeOrder[next], false)
    }

    fun close(id: String) = store.change { s ->
        val window = s.windows.find { it.id == id && it.open } ?: return@change s
        swipeOrder = emptyList()
        val remaining = if (window.jobIds.isEmpty()) s.windows.filterNot { it.id == id }
            else s.windows.map { if (it.id == id) it.copy(open = false, pinned = false) else it }
        val nextId = if (s.activeId == id) remaining.firstOrNull { it.open }?.id else s.activeId
        val split = s.split?.let { layout ->
            val ids = layout.windowIds.filterNot { it == id }
            if (ids.size < 2) null else layout.copy(windowIds = ids)
        }
        // Closing is not navigation: Overview and other open surfaces stay where they are.
        s.copy(windows = remaining, activeId = nextId, split = split,
            returnPoint = s.returnPoint?.takeUnless { it.windowId == id })
    }

    fun pin(id: String) = store.change { s ->
        s.updateWindow(id) { it.copy(pinned = !it.pinned) }
    }

    fun rename(id: String, title: String) = store.change { s ->
        if (title.isBlank()) s else s.updateWindow(id) { it.copy(title = s.uniqueTitle(it.type, it.projectId, title, id)) }
    }

    fun saveView(id: String, scroll: Int, ui: Map<String, String> = emptyMap()) = store.change(viewOnly = true) { s ->
        s.updateWindow(id) { it.copy(scroll = scroll.coerceAtLeast(0), ui = it.ui + ui) }
    }

    fun saveUi(id: String, values: Map<String, String>) = store.change(viewOnly = true) { s ->
        s.updateWindow(id) { it.copy(ui = it.ui + values) }
    }

    fun setSplit(ids: List<String>, fraction: Float = .5f) = store.change { s ->
        val open = ids.distinct().filter { id -> s.windows.any { it.id == id && it.open } }
        s.copy(split = if (open.size >= 2) SplitLayout(open, fraction.coerceIn(.0f, 1f)) else null)
    }

    fun openJob(jobId: String, jump: Boolean = true) = synchronized(store) {
        val job = store.snapshot().jobs.find { it.id == jobId } ?: return@synchronized
        store.change { s ->
            swipeOrder = emptyList()
            val focused = s.focusWindow(job.windowId, jump)
            focused.updateWindow(job.windowId) { it.copy(ui = it.ui + ("jobId" to jobId)) }
        }
        if (job.state != OrionJobState.Interrupted) store.jobs.markSeen(jobId)
    }

    fun returnToPoint() = store.change { s ->
        val point = s.returnPoint ?: return@change s
        swipeOrder = emptyList()
        s.focusWindow(point.windowId, false).updateWindow(point.windowId) {
            it.copy(scroll = point.scroll, ui = point.ui)
        }.copy(returnPoint = null)
    }

    fun dismissRecovery() = store.change { it.copy(recoveryPending = false) }
    internal fun requestOverview() = store.change {
        it.copy(overviewRequested = true, navigationVersion = it.navigationVersion + 1)
    }
    fun consumeOverviewRequest() = store.change { it.copy(overviewRequested = false) }
}

private fun ShellState.focusWindow(id: String, jump: Boolean): ShellState {
    val window = windows.find { it.id == id } ?: return this
    val source = activeWindow
    val point = if (jump && source != null && source.id != id)
        ReturnPoint(source.id, source.scroll, source.ui) else returnPoint
    return copy(activeId = id, returnPoint = point, windows = listOf(window.copy(open = true)) + windows.filterNot { it.id == id },
        navigationVersion = navigationVersion + 1)
}

internal fun ShellState.updateWindow(id: String, change: (ShellWindow) -> ShellWindow): ShellState =
    copy(windows = windows.map { if (it.id == id) change(it) else it })

private fun ShellState.uniqueTitle(type: WindowType, projectId: String?, title: String, except: String? = null): String {
    val used = windows.filter { it.id != except && it.type == type && it.projectId == projectId }.map { it.title }.toSet()
    if (title !in used) return title
    return generateSequence(2) { it + 1 }.map { "$title $it" }.first { it !in used }
}
