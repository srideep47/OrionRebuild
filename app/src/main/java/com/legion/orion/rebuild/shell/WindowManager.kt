package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState
import java.util.UUID

class WindowManager internal constructor(private val store: ShellStore) {
    // Freeze the swipe sequence until a different navigation gesture changes the MRU order.
    private var swipeOrder: List<String> = emptyList()

    fun open(type: WindowType, projectId: String?, title: String = type.label, background: Boolean = false,
             initialUi: Map<String, String> = emptyMap()): ShellWindow = synchronized(store) {
        val name = store.snapshot().uniqueTitle(type, projectId, title)
        val ui = if (type == WindowType.Agent && initialUi[ASK_ORION] == "1")
            initialUi + (ASSISTANT_CREATED to System.currentTimeMillis().toString()) else initialUi
        val window = ShellWindow(UUID.randomUUID().toString(), type, projectId, name, ui = ui)
        store.change { s ->
            swipeOrder = emptyList()
            if (background) s.copy(windows = s.windows + window)
            else s.copy(windows = listOf(window) + s.windows, activeId = window.id, returnPoint = null,
                navigationVersion = s.navigationVersion + 1)
        }
        window
    }

    /** Reuse a reviewed window or open Files for a project without a resumable view. */
    internal fun jumpToProject(projectId: String, windowId: String?) = store.change { state ->
        swipeOrder = emptyList()
        if (windowId != null) {
            require(state.windows.any { it.id == windowId && it.open && it.projectId == projectId })
            state.focusWindow(windowId, jump = true)
        } else {
            val files = ShellWindow(UUID.randomUUID().toString(), WindowType.Files, projectId,
                state.uniqueTitle(WindowType.Files, projectId, WindowType.Files.label))
            state.copy(windows = state.windows + files).focusWindow(files.id, jump = true)
        }
    }

    internal fun pairDesktop(primary: String, partner: String, mode: String) = store.change { state ->
        val paired = state.pairDesktopWindows(primary, partner, mode)
        if (paired !== state) swipeOrder = emptyList()
        paired
    }

    internal fun setDesktopMode(window: ShellWindow, mode: String) = store.change { state ->
        val next = state.setDesktopMode(window.id, window.ui["group"], mode)
        if (next !== state) swipeOrder = emptyList()
        next
    }

    fun focus(id: String, jump: Boolean = false) = store.change { s ->
        swipeOrder = emptyList()
        s.focusWindow(id, jump)
    }

    internal fun navigate(id: String, action: WindowAction, project: String? = null): ShellState = synchronized(store) {
        store.change { current ->
            val next = current.navigateWindow(id, action, project)
            swipeOrder = emptyList()
            next
        }
        store.snapshot()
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

    internal fun closeReviewed(review: WindowCloseReview): CloseReceipt? {
        var receipt: CloseReceipt? = null
        store.change { state ->
            val next = state.closeReviewed(review)
            if (next !== state) {
                swipeOrder = emptyList()
                receipt = CloseReceipt(next.windows.singleOrNull { it.id == review.target.id && !it.open })
            }
            next
        }
        return receipt
    }

    internal fun undoReviewedClose(receipt: CloseReceipt): Boolean {
        var restored = false
        store.change { state ->
            val next = state.undoReviewedClose(receipt)
            restored = next !== state
            if (restored) swipeOrder = emptyList()
            next
        }
        return restored
    }

    fun close(id: String) = closeMany(setOf(id))

    fun closeMany(ids: Set<String>) {
        if (ids.isEmpty()) return
        store.change { s -> closeWindowsInState(s, ids) }
    }

    fun closeAll(exceptIds: Set<String> = emptySet()) = store.change { s ->
        val toClose = s.windows.filter { it.open && it.id !in exceptIds }.mapTo(mutableSetOf()) { it.id }
        if (toClose.isEmpty()) s else closeWindowsInState(s, toClose)
    }

    private fun closeWindowsInState(s: ShellState, ids: Set<String>): ShellState {
        val next = s.closeWindows(ids)
        if (next !== s) swipeOrder = emptyList()
        return next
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

    fun setSplit(ids: List<String>, fraction: Float = .5f) = store.change { it.withSplit(ids, fraction) }

    internal fun openReview(expected: ShellJob): ReviewFailure? = synchronized(store) {
        val result = store.snapshot().reviewNavigation(expected)
        if (result.failure == null) {
            swipeOrder = emptyList()
            store.change { result.state }
        }
        result.failure
    }

    fun openJob(jobId: String, jump: Boolean = true) = synchronized(store) {
        val job = store.snapshot().jobs.find { it.id == jobId } ?: return@synchronized
        if (job.reviewPending) {
            openReview(job)
            return@synchronized
        }
        store.change { s ->
            swipeOrder = emptyList()
            val focused = s.focusWindow(job.windowId, jump)
            focused.updateWindow(job.windowId) { it.copy(ui = it.ui + ("jobId" to jobId)) }
        }
        if (job.state != OrionJobState.Interrupted) store.jobs.markSeen(jobId)
    }

    fun returnToPoint() = store.change { s ->
        swipeOrder = emptyList()
        s.restoreReturnPoint()
    }

    /** An app window that was opened without a folder gets one once the user picks it. */
    fun assignProject(id: String, projectId: String, title: String? = null) = store.change { s ->
        s.updateWindow(id) { w -> w.copy(projectId = projectId,
            title = title?.let { s.uniqueTitle(w.type, projectId, it, id) } ?: w.title) }
    }

    /** Minimized windows keep running and stay in the Dock; the next window comes forward. */
    fun minimize(id: String) = store.change { s ->
        swipeOrder = emptyList()
        if (s.windows.any { it.open && it.id == id }) s.navigateWindow(id, WindowAction.Minimize) else s
    }

    /** Show the desktop: minimize every window. */
    fun minimizeAll() = store.change { s ->
        swipeOrder = emptyList()
        s.copy(windows = s.windows.map { if (it.open) it.copy(ui = it.ui + ("min" to "1")) else it }, activeId = null,
            navigationVersion = s.navigationVersion + 1)
    }

    fun dismissRecovery() = store.change { it.copy(recoveryPending = false) }
    internal fun dismissInterrupted(reviewed: List<ShellJob>) = store.change { it.dismissInterrupted(reviewed) }
    internal fun requestOverview() = store.change {
        it.copy(overviewRequested = true, navigationVersion = it.navigationVersion + 1)
    }
    fun consumeOverviewRequest() = store.change { it.copy(overviewRequested = false) }
}

internal fun ShellState.withSplit(ids: List<String>, fraction: Float): ShellState {
    val openIds = windows.filter { it.open }.mapTo(mutableSetOf()) { it.id }
    val pair = ids.distinct().filter { it in openIds }.take(2)
    if (pair.size < 2) return copy(split = null)
    val focused = if (activeId in pair) this else focusWindow(pair.first(), false)
    return focused.copy(split = SplitLayout(pair, fraction.takeIf { it.isFinite() }?.coerceIn(.25f, .75f) ?: .5f))
}

internal fun ShellState.splitPanes(): List<ShellWindow> {
    val pair = split?.windowIds.orEmpty().distinct().mapNotNull { id -> windows.find { it.id == id && it.open } }.take(2)
    return pair.takeIf { it.size == 2 && it.any { window -> window.id == activeId } }.orEmpty()
}

private val placementKeys = setOf("mode", "group", "min", "splitShare", "x", "y", "w", "h",
    "leftShare", "topShare", "widthShare", "heightShare")

/** Return to the saved content without resurrecting a detached group or undoing a resize. */
internal fun ShellState.restoreReturnPoint(): ShellState {
    val point = returnPoint ?: return this
    if (windows.none { it.open && it.id == point.windowId }) return copy(returnPoint = null)
    return focusWindow(point.windowId, false).updateWindow(point.windowId) { live ->
        live.copy(scroll = point.scroll, ui = (point.ui - placementKeys) + live.ui.filterKeys { it in placementKeys })
    }.copy(returnPoint = null)
}

internal fun ShellState.focusWindow(id: String, jump: Boolean): ShellState {
    val window = windows.find { it.id == id } ?: return this
    val source = activeWindow
    val point = if (jump && source != null && source.id != id)
        ReturnPoint(source.id, source.scroll, source.ui) else returnPoint
    if (window.open && !window.ui["group"].isNullOrBlank()) {
        return navigateWindow(id, WindowAction.Focus).copy(returnPoint = point)
    }
    return copy(activeId = id, returnPoint = point, windows = listOf(window.copy(open = true, ui = window.ui - "min" - ASSISTANT_CLOSED - SESSION_ARCHIVED)) + windows.filterNot { it.id == id },
        navigationVersion = navigationVersion + 1)
}

internal fun ShellState.updateWindow(id: String, change: (ShellWindow) -> ShellWindow): ShellState =
    copy(windows = windows.map { if (it.id == id) change(it) else it })

internal fun ShellState.closeWindows(ids: Set<String>, now: Long = System.currentTimeMillis()): ShellState {
    val closable = windows.filter { it.id in ids && it.open }.mapTo(mutableSetOf()) { it.id }
    if (closable.isEmpty()) return this
    val groups = windows.asSequence().filter { it.id in closable }
        .mapNotNull { it.ui["group"]?.takeIf(String::isNotBlank) }.toSet()
    val remaining = windows.mapNotNull { original ->
        val w = if (original.open && original.ui["group"] in groups)
            original.copy(ui = original.ui + mapOf("group" to "", "mode" to "max"))
        else original
        when {
            w.id !in closable -> w
            w.isAssistantWindow -> w.closedAssistant(now)
            w.jobIds.isEmpty() && w.ui[SESSION_ARCHIVED] != "1" -> null
            else -> w.copy(open = false, pinned = false)
        }
    }
    val splitPartner = split?.windowIds?.takeIf { it.any { id -> id in closable } }?.firstOrNull { other ->
        other !in closable && remaining.any { it.id == other && it.open && it.ui["min"] != "1" }
    }
    val nextId = if (activeId in closable) splitPartner ?: remaining.firstOrNull { it.open && it.ui["min"] != "1" }?.id else activeId
    val nextSplit = split?.let { layout ->
        val kept = layout.windowIds.filterNot { it in closable }
        if (kept.size < 2) null else layout.copy(windowIds = kept)
    }
    return copy(
        windows = remaining.boundArchive(),
        activeId = nextId,
        split = nextSplit,
        returnPoint = returnPoint?.takeUnless { it.windowId in closable },
    )
}

internal fun ShellState.uniqueTitle(type: WindowType, projectId: String?, title: String, except: String? = null): String {
    val used = windows.filter { it.id != except && it.type == type && it.projectId == projectId }.map { it.title }.toSet()
    if (title !in used) return title
    return generateSequence(2) { it + 1 }.map { "$title $it" }.first { it !in used }
}
