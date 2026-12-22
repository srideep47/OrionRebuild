package com.legion.orion.rebuild.shell

/** Immutable identity and consequences shown for a single assistant close request. */
internal data class WindowCloseReview(
    val target: ShellWindow,
    val navigationVersion: Long,
    val activeJobs: Map<String, JobStopTarget>,
    val partners: Set<String>,
) {
    val retained get() = target.isAssistantWindow || target.jobIds.isNotEmpty()
}

internal fun ShellState.reviewClose(): WindowCloseReview? {
    val target = activeWindow?.takeUnless { it.ui["min"] == "1" } ?: return null
    val group = target.ui["group"]?.takeIf { it.isNotEmpty() }
    val partners = if (group == null) emptySet() else windows.asSequence()
        .filter { it.open && it.id != target.id && it.ui["group"] == group }.map { it.id }.toSet()
    val active = jobs.asSequence().filter { it.active && (it.windowId == target.id || it.id in target.jobIds) }
        .associate { it.id to it.reviewIdentity() }
    return WindowCloseReview(target, navigationVersion, active, partners)
}

/** Reject stale confirmations before changing any other pane. */
internal fun ShellState.closeReviewed(review: WindowCloseReview): ShellState {
    if (reviewClose() != review) return this
    return closeWindows(setOf(review.target.id)).copy(navigationVersion = navigationVersion + 1)
}

/** A receipt expires on reopen, replacement, or eviction. Never reconstruct a window by type. */
internal data class CloseReceipt(val retained: ShellWindow?)

internal fun ShellState.undoReviewedClose(receipt: CloseReceipt): ShellState {
    val closed = receipt.retained ?: return this
    if (closed.open || windows.none { it === closed }) return this
    return focusWindow(closed.id, jump = false)
}
