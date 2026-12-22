package com.legion.orion.rebuild.ui.shell

import org.json.JSONObject
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.WindowAction
import com.legion.orion.rebuild.shell.navigateWindow
import com.legion.orion.rebuild.shell.setDesktopMode

internal enum class SplitAction { Swap, Unsplit }

private val words = Regex("""\s+""")

internal fun splitAction(input: String): SplitAction? =
    when (input.trim().lowercase().trimEnd('.', '!').replace(words, " ")
        .removePrefix("orion, ").removePrefix("please ")) {
        "swap panes", "swap split panes", "swap the panes", "swap this split" -> SplitAction.Swap
        "unsplit", "unsplit panes", "unsplit this window", "unsplit this pair", "exit split screen" -> SplitAction.Unsplit
        else -> null
    }

/** Capture the exact pair and focus the user is reviewing. No editor or job contents. */
internal data class SplitReview(
    val action: SplitAction,
    val pair: DesktopPair,
    val active: String,
    val firstTitle: String,
    val secondTitle: String,
    val layout: WindowSpace,
) {
    val activeTitle get() = if (active == pair.first.id) firstTitle else secondTitle
    val otherTitle get() = if (active == pair.first.id) secondTitle else firstTitle

    fun apply(state: ShellState, current: WindowSpace?): ShellState? {
        if (current != layout || state.reviewSplitAction(action, current) != this) return null
        return when (action) {
            SplitAction.Swap -> state.replacePair(pair, pair.swapped())
            SplitAction.Unsplit -> state.setDesktopMode(active, pair.group, "max")
        }
    }
}

internal fun ShellState.reviewSplitAction(action: SplitAction, layout: WindowSpace): SplitReview? {
    val pair = focusedPair() ?: return null
    if (!pair.visibleIn(this, layout)) return null
    return SplitReview(action, pair, activeId ?: return null, windows.single { it.id == pair.first.id }.title,
        windows.single { it.id == pair.second.id }.title, layout)
}

/** The caller must specify the pane that will keep focus, including when it is second. */
internal fun ShellState.reviewProjectAction(
    project: String, layout: WindowSpace, action: SplitAction, request: JSONObject,
): SplitReview {
    val pair = requireNotNull(projectPair(project, layout)) { "Focus a visible split in this project." }
    require(request.opt("reference") == activeId && request.opt("revision") == pair.revision(layout)) {
        "Focus or split changed. Review window.list."
    }
    return requireNotNull(reviewSplitAction(action, layout))
}

internal fun SplitReview.matchesResult(state: ShellState, current: WindowSpace?): Boolean =
    layout == current && active == state.activeId && when (action) {
        SplitAction.Swap -> state.focusedPair() == pair.swapped() && pair.visibleIn(state, layout)
        SplitAction.Unsplit -> DetachedSplit(this).matches(state, layout)
    }

internal data class DetachedSplit(val review: SplitReview) : PlacementUndo {
    fun matches(state: ShellState, layout: WindowSpace?): Boolean {
        val pair = review.pair
        if (review.action != SplitAction.Unsplit || layout != review.layout || state.activeId != review.active ||
            state.windows.any { it.open && it.ui["group"] == pair.group }) return false
        for (pane in listOf(pair.first, pair.second)) {
            val w = state.windows.singleOrNull { it.open && it.id == pane.id } ?: return false
            if (w.projectId != pane.project || w.ui["mode"] != "max" || w.ui["min"] == "1" ||
                !w.ui["group"].isNullOrBlank() || w.ui["splitShare"] != pane.share) return false
        }
        return true
    }

    fun restore(state: ShellState, layout: WindowSpace?): ShellState? {
        if (!matches(state, layout)) return null
        val pair = review.pair
        val joined = state.copy(windows = state.windows.map { w ->
            val mode = when (w.id) {
                pair.first.id -> "left"
                pair.second.id -> "right"
                else -> return@map w
            }
            w.copy(ui = w.ui + mapOf("mode" to mode, "group" to pair.group))
        })
        return joined.navigateWindow(review.active, WindowAction.Focus)
    }
}
