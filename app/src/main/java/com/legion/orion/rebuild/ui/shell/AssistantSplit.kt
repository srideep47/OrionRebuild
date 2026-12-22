package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.ShellState
import org.json.JSONArray
import org.json.JSONObject
import kotlin.math.ceil
import kotlin.math.roundToInt

private val splitWords = Regex("""\s+""")
private val splitCommand = Regex(
    """(?:set |resize )?(?:the |this )?split(?: ratio)?(?: to)? (\d{1,3})(?:\s*(?:/|:|-| to | by | )\s*(\d{1,3})|\s*(?:%|percent))"""
)

internal data class SplitRequest(val first: Int, val second: Int) {
    val valid get() = first in 1..99 && first + second == 100
}

internal fun parseSplitCommand(input: String): SplitRequest? {
    val command = input.trim().lowercase().trimEnd('.', '!').replace(splitWords, " ")
        .removePrefix("orion, ").removePrefix("please ")
    if (command in setOf("equal panes", "equalize panes", "equalize split", "equal split")) return SplitRequest(50, 50)
    val (first, second) = splitCommand.matchEntire(command)?.destructured ?: return null
    return SplitRequest(first.toInt(), second.toIntOrNull() ?: (100 - first.toInt()))
}

internal data class Pane(val id: String, val project: String?, val share: String?)
internal data class DesktopPair(val group: String, val first: Pane, val second: Pane) {
    // The split fraction belongs to the divider, even when only the legacy first pane stored it.
    fun swapped() = copy(first = second.copy(share = first.share), second = first.copy(share = second.share))

    fun ratio(value: Float): DesktopPair {
        require(value.isFinite() && value > 0f && value < 1f)
        val share = value.toString()
        return copy(first = first.copy(share = share), second = second.copy(share = share))
    }

    fun fraction(layout: WindowSpace): Float =
        layout.area.splitShare(layout.stacked, first.share?.toFloatOrNull() ?: .5f)

    fun visibleIn(state: ShellState, layout: WindowSpace): Boolean {
        val visible = state.onScreenIds(layout)
        return first.id in visible && second.id in visible
    }
}

internal fun ShellState.focusedPair(): DesktopPair? = desktopPair(activeId)

internal fun ShellState.desktopPair(id: String?): DesktopPair? {
    val target = windows.singleOrNull { it.open && it.id == id } ?: return null
    val group = target.ui["group"]?.takeIf { it.isNotBlank() } ?: return null
    val members = windows.filter { it.open && it.ui["group"] == group }
    if (members.size != 2 || members.any { it.ui["min"] == "1" }) return null
    fun pane(mode: String) = members.singleOrNull { it.ui["mode"] == mode }?.let {
        Pane(it.id, it.projectId, it.ui["splitShare"])
    }
    return DesktopPair(group, pane("left") ?: return null, pane("right") ?: return null)
}

/** The divider, accessibility actions, assistant and undo all publish both shares in one state. */
internal fun ShellState.replacePair(before: DesktopPair, after: DesktopPair, target: String? = activeId): ShellState? {
    if (desktopPair(target) != before || before.group != after.group) return null
    val source = if (before.first.id == after.first.id) before else before.swapped()
    if (source.first.copy(share = after.first.share) != after.first ||
        source.second.copy(share = after.second.share) != after.second) return null
    return copy(windows = windows.map { window ->
        val pane = when (window.id) {
            after.first.id -> after.first
            after.second.id -> after.second
            else -> return@map window
        }
        val values = if (pane.share == null) window.ui - "splitShare" else window.ui + ("splitShare" to pane.share)
        window.copy(ui = values + ("mode" to if (window.id == after.first.id) "left" else "right"))
    })
}

internal data class SplitChange(val before: DesktopPair, val after: DesktopPair, val layout: WindowSpace) : PlacementUndo

internal fun WindowSpace.allowedSplitPercent(): IntRange {
    val min = ceil(area.minimumShare(stacked) * 100 - .0001f).toInt()
    return min..(100 - min)
}

internal fun WindowSpace.panePixels(first: Boolean, fraction: Float) =
    area.panePixels(stacked, first, fraction, density)

// Both panes share a single rounded divider. Independent rounding can lose or duplicate a pixel.
internal fun DesktopArea.panePixels(stacked: Boolean, first: Boolean, fraction: Float, density: Float): WindowPixels {
    val width = (this.width * density).roundToInt()
    val height = (this.height * density).roundToInt()
    val divider = ((if (stacked) height else width) * fraction).roundToInt()
    return if (stacked) {
        if (first) WindowPixels(0, 0, width, divider) else WindowPixels(0, divider, width, height - divider)
    } else {
        if (first) WindowPixels(0, 0, divider, height) else WindowPixels(divider, 0, width - divider, height)
    }
}

/** Do not reveal a partner, its identifier or dimensions across project boundaries. */
internal fun ShellState.projectPair(project: String, layout: WindowSpace): DesktopPair? =
    focusedPair()?.takeIf {
        it.first.project == project && it.second.project == project && it.visibleIn(this, layout)
    }

internal fun DesktopPair.revision(layout: WindowSpace): String {
    val identity = JSONArray().put(group).put(first.id).put(second.id).put(first.project)
        .put(first.share ?: JSONObject.NULL).put(second.share ?: JSONObject.NULL).put(layout.stacked)
    return layout.revision(identity.toString(), layout.panePixels(true, fraction(layout))).replaceFirst("g1_", "s1_")
}

internal fun DesktopPair.summary(layout: WindowSpace): JSONObject {
    val limits = layout.allowedSplitPercent()
    return JSONObject().put("first", first.id).put("second", second.id)
        .put("firstPane", if (layout.stacked) "top" else "left")
        .put("firstPercent", fraction(layout) * 100)
        .put("minimumPercent", limits.first).put("maximumPercent", limits.last)
        .put("revision", revision(layout))
}

internal fun ShellState.reviewSplit(project: String, layout: WindowSpace, request: JSONObject): Pair<DesktopPair, SplitRequest> {
    val pair = requireNotNull(projectPair(project, layout)) { "Focus a visible split with both panes in this project." }
    require(request.opt("reference") == pair.first.id && request.opt("revision") == pair.revision(layout)) {
        "Split changed. Review the focused split in window.list."
    }
    val percent = request.opt("firstPercent") as? Int ?: error("Expected an integer percentage.")
    require(percent in layout.allowedSplitPercent()) { "Percentage outside the split limits shown by window.list." }
    require(pair.fraction(layout) != percent / 100f) { "Split already at the requested ratio." }
    return pair to SplitRequest(percent, 100 - percent)
}
