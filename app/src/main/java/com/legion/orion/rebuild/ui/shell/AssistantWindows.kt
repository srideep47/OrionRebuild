package com.legion.orion.rebuild.ui.shell

import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import com.legion.orion.rebuild.shell.CloseReceipt
import com.legion.orion.rebuild.shell.WindowCloseReview
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.WindowAction
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.shell.ShellWindow
import kotlin.math.roundToInt
import org.json.JSONArray
import org.json.JSONObject

internal data class WindowCommand(
    val target: String, val direction: String, val amount: Int, val dp: Boolean,
    val second: Int? = null, val percent: Boolean = false,
)

private const val DISTANCE = """([0-9]{1,6}|one)\s*(px|pixels?|dp)"""
private val position = Regex("""move (.+?) to ([0-9]{1,6})(?:, *| and )([0-9]{1,6})\s*(px|pixels?|dp)""")
private val size = Regex("""resize (.+?) to ([0-9]{1,6})\s*(?:x|×|by)\s*([0-9]{1,6})\s*(px|pixels?|dp)""")
private val percentChange = Regex("""make (.+?) (?:by )?([0-9]{1,3})\s*(?:%|percent) (wider|narrower|taller|shorter)""")
private val dimensionChange = Regex("""(increase|decrease) (.+?)(?:'s)? (width|height) by $DISTANCE""")
private val moveWindow = Regex("""move (.+?) (?:by )?$DISTANCE (left|right|up|down)""")
private val resizeWindow = Regex("""make (.+?) (?:by )?$DISTANCE (wider|narrower|taller|shorter)""")
private val directionFirst = Regex("""(?:move|resize) (.+?) (left|right|up|down|wider|narrower|taller|shorter) (?:by )?$DISTANCE""")

internal fun parseWindowCommand(input: String): WindowCommand? {
    val text = input.trim().lowercase().trimEnd('.', '!').replace(Regex("""\s+"""), " ")
        .removePrefix("orion, ").removePrefix("please ").replace(" to the ", " ").replace(" exactly ", " ")
        .replace('’', '\'')
    val move = position.matchEntire(text)
    (move ?: size.matchEntire(text))?.let { match ->
        val (name, first, second, units) = match.destructured
        return WindowCommand(windowName(name), if (move != null) "position" else "size",
            first.toInt(), units == "dp", second.toInt())
    }
    percentChange.matchEntire(text)?.let { match ->
        val (name, change, direction) = match.destructured
        return WindowCommand(windowName(name), direction, change.toInt(), dp = false, percent = true)
    }
    dimensionChange.matchEntire(text)?.let { match ->
        val (verb, name, dimension, count, units) = match.destructured
        val direction = when (dimension) {
            "width" -> if (verb == "increase") "wider" else "narrower"
            else -> if (verb == "increase") "taller" else "shorter"
        }
        return WindowCommand(windowName(name), direction, count.toIntOrNull() ?: 1, units == "dp")
    }
    val direct = moveWindow.matchEntire(text) ?: resizeWindow.matchEntire(text)
    val parts = (direct ?: directionFirst.matchEntire(text) ?: return null).groupValues
    val target = windowName(parts[1])
    val index = if (direct != null) 2 else 3
    return WindowCommand(target, parts[if (direct != null) 4 else 2],
        parts[index].toIntOrNull() ?: 1, parts[index + 1] == "dp")
}

private fun windowName(name: String): String {
    val target = name.removePrefix("the ").removePrefix("my ").removePrefix("that ")
    return when (target) {
        "this window", "active window", "focused window", "current window" -> "window"
        else -> target
    }
}

internal data class AdjustmentPreview(val description: String, val enabled: Boolean)

internal data class AdjustmentChoice(
    val command: WindowCommand,
    val matches: List<ShellWindow>,
    val layout: WindowSpace,
    val onScreen: Set<String>,
) {
    fun preview(window: ShellWindow): AdjustmentPreview {
        if (window.id !in onScreen) return AdjustmentPreview("Covered. Focus this window first", false)
        if (!window.floating(layout)) return AdjustmentPreview("Switch to floating mode first", false)
        val before = layout.pixels(window.ui)
        val next = before.adjust(command, layout.density)
        return when {
            next == before -> AdjustmentPreview("Already at these bounds", false)
            next == null || layout.placementUpdate(window.ui, before, next) == null ->
                AdjustmentPreview("Outside desktop limits", false)
            else -> AdjustmentPreview("${next.width} \u00d7 ${next.height} px at ${next.x}, ${next.y}", true)
        }
    }

    fun resolve(current: ShellState, space: WindowSpace?, id: String): ShellWindow? {
        if (space != layout || id !in onScreen || id !in current.onScreenIds(layout)) return null
        val selected = matches.singleOrNull { it.id == id } ?: return null
        return current.targets(command.target).singleOrNull {
            selected.sameTarget(it) &&
                it.floating(layout) && selected.floating(layout) &&
                layout.pixels(it.ui) == layout.pixels(selected.ui)
        }
    }
}

internal data class WindowPixels(val x: Int, val y: Int, val width: Int, val height: Int) {
    fun adjust(command: WindowCommand, density: Float): WindowPixels? {
        fun pixels(value: Int) = if (command.dp) (value * density).roundToInt() else value
        command.second?.let { other ->
            val a = pixels(command.amount)
            val b = pixels(other)
            return when (command.direction) {
                "position" -> copy(x = a, y = b).takeIf { a >= 0 && b >= 0 }
                "size" -> copy(width = a, height = b).takeIf { a > 0 && b > 0 }
                else -> null
            }
        }
        val n = if (command.percent) {
            val dimension = when (command.direction) {
                "wider", "narrower" -> width
                "taller", "shorter" -> height
                else -> return null
            }
            (dimension * (command.amount / 100.0)).roundToInt()
        } else pixels(command.amount)
        if (n <= 0) return null
        return when (command.direction) {
            "left" -> copy(x = x - n)
            "right" -> copy(x = x + n)
            "up" -> copy(y = y - n)
            "down" -> copy(y = y + n)
            "wider" -> copy(width = width + n)
            "narrower" -> copy(width = width - n)
            "taller" -> copy(height = height + n)
            "shorter" -> copy(height = height - n)
            else -> null
        }
    }
}

internal data class DesktopDisplay(val id: Int, val rotation: Int)

internal data class WindowSpace(
    val area: DesktopArea,
    val density: Float,
    val display: DesktopDisplay,
    val topInsetPx: Int,
    val compact: Boolean = area.compact,
    val stacked: Boolean = area.stacked,
) {
    // Keyboard and assistant overlays can temporarily resize the same desktop.
    // Never carry those frozen bounds across a move, a rotation or a detached view.
    fun stableSpace(measured: WindowSpace?, freeze: Boolean): WindowSpace? = when {
        !freeze -> measured
        measured?.display != display -> null
        else -> this
    }

    fun onDisplay(current: DesktopDisplay?): WindowSpace? = takeIf { display == current }

    fun pixels(ui: Map<String, String>) = with(area.floating(ui)) {
        WindowPixels((x * density).roundToInt(), (y * density).roundToInt(),
            (width * density).roundToInt(), (height * density).roundToInt())
    }

    // Optimistic geometry check, never an authorization token. The workspace scope is checked separately.
    fun revision(id: String, b: WindowPixels): String {
        val snapshot = "$id|${display.id}|${display.rotation}|$topInsetPx|$compact|${area.width.toBits()}|${area.height.toBits()}|${area.forceDesk}|${density.toBits()}|" +
            "${b.x}|${b.y}|${b.width}|${b.height}"
        val digest = java.security.MessageDigest.getInstance("SHA-256").digest(snapshot.toByteArray())
        return "g1_" + java.util.Base64.getUrlEncoder().withoutPadding().encodeToString(digest)
    }

    fun checkRevision(id: String, bounds: WindowPixels, expected: String?) {
        require(expected == null || expected == revision(id, bounds)) {
            "The window or desktop changed. Read window.list and review the current bounds."
        }
    }

    // A short landscape desk can clamp height to the minimum. A horizontal change must
    // not persist that temporary height or the portrait window will also grow.
    fun placementUpdate(ui: Map<String, String>, before: WindowPixels, exact: WindowPixels): Map<String, String>? {
        val saved = save(exact) ?: return null
        val changed = saved.filterKeys { key ->
            when (key) {
                "widthShare" -> before.width != exact.width
                "heightShare" -> before.height != exact.height
                "leftShare" -> before.x != exact.x || before.width != exact.width
                "topShare" -> before.y != exact.y || before.height != exact.height
                else -> false
            }
        }
        return changed.takeIf { pixels(ui + it) == exact }
    }

    fun save(exact: WindowPixels): Map<String, String>? = with(exact) {
        val saved = area.save(DesktopBounds(x / density, y / density, width / density, height / density))
        // Reject clamping, including a resize that would also shift the opposite edge.
        saved.takeIf { pixels(it) == exact }
    }
}

private val placementKeys = setOf("leftShare", "topShare", "widthShare", "heightShare", "x", "y", "w", "h")

private fun ShellWindow.floating(layout: WindowSpace) = ui["min"] != "1" &&
    desktopMode(layout.compact) == "float"

/** Held by the desktop, so closing Ask Orion does not lose the last reversible adjustment. */
internal sealed interface PlacementUndo

internal data class WindowChange(
    val id: String,
    val space: WindowSpace,
    val before: Map<String, String>,
    val after: Map<String, String>,
) : PlacementUndo {
    fun restore(current: WindowSpace?, window: ShellWindow): Map<String, String>? {
        if (current != space || window.id != id || !window.open || !window.floating(space)) return null
        if (window.ui.filterKeys { it in placementKeys } != after) return null
        return (window.ui - placementKeys) + before
    }
}

internal class FrameCheck(
    val id: String,
    val expected: WindowPixels,
    val space: WindowSpace,
    private val partner: Pair<String, WindowPixels>? = null,
    val maximized: Boolean = false,
) {
    private val result = CompletableDeferred<Boolean>()
    private var primaryPlaced = false
    private var partnerPlaced = partner == null
    fun watches(windowId: String) = id == windowId || partner?.first == windowId
    val split get() = partner != null
    suspend fun verified() = result.await()
    fun observe(windowId: String, bounds: WindowPixels, measured: WindowSpace?): Boolean {
        if (measured != space || result.isCompleted) return false
        when (windowId) {
            id -> primaryPlaced = bounds == expected
            partner?.first -> partnerPlaced = bounds == partner?.second
            else -> return false
        }
        return primaryPlaced && partnerPlaced && result.complete(true)
    }
    fun interrupt() = result.complete(false)
}

/** Visibility is global. Only the caller's own open windows may appear in the response. */
internal fun ShellState.windowInventory(project: String, layout: WindowSpace, placementReady: Boolean = true): JSONObject {
    val entries = JSONArray()
    val onScreen = onScreenIds(layout)
    windows.filter { it.open && it.projectId == project }.forEach { w ->
        val item = JSONObject().put("id", w.id).put("type", w.type.name)
            .put("active", w.id == activeId)
            .put("onScreen", w.id in onScreen)
            .put("adjustable", placementReady && w.id in onScreen && w.floating(layout))
            .put("floating", w.floating(layout)).put("minimized", w.ui["min"] == "1")
        if (w.floating(layout)) {
            val b = layout.pixels(w.ui)
            item.put("revision", layout.revision(w.id, b))
            item.put("x", b.x).put("y", b.y).put("width", b.width).put("height", b.height)
        }
        entries.put(item)
    }
    return JSONObject().put("units", "desktop pixels").put("windows", entries)
        .put("placementReady", placementReady)
        .put("split", projectPair(project, layout)?.summary(layout)?.put("active", activeId))
        .put("density", layout.density)
        .put("displayId", layout.display.id).put("rotation", layout.display.rotation)
        .put("topInsetPx", layout.topInsetPx)
        .put("desktopWidth", (layout.area.width * layout.density).roundToInt())
        .put("desktopHeight", (layout.area.height * layout.density).roundToInt())
}

internal class AssistantWindows(
    private val store: ShellStore,
    private val scope: CoroutineScope,
    private val currentDisplay: () -> DesktopDisplay?,
) {
    var pending by mutableStateOf<FrameCheck?>(null)
        private set

    fun clearPreviousResult() {
        if (pending == null) report("")
    }

    fun interrupt() {
        pending?.interrupt()
        if (pending != null) report("Layout unconfirmed. Check the window before retrying.")
        pending = null
    }

    private fun verify(id: String, bounds: WindowPixels, layout: WindowSpace, description: String,
                       partner: Pair<String, WindowPixels>? = null, maximized: Boolean = false) {
        pending?.interrupt()
        val check = FrameCheck(id, bounds, layout, partner, maximized)
        pending = check
        report("Checking layout…")
        scope.launch {
            try {
                val confirmed = withTimeoutOrNull(2500) { check.verified() } == true
                if (pending === check) {
                    pending = null
                    report(if (confirmed && space == check.space) "Verified · $description"
                        else "Layout unconfirmed. Check the window before retrying.")
                }
            } finally {
                check.interrupt()
            }
        }
    }

    private var stable by mutableStateOf<WindowSpace?>(null)
    private val space get() = stable?.onDisplay(currentDisplay())

    // The delayed recovery is only for a new controller. A later IME transition
    // must never replace the bounds used to preview or undo an adjustment.
    fun recoverAfterRotation(measured: WindowSpace) {
        if (stable == null && currentDisplay() == measured.display) updateSpace(measured, freeze = false)
    }

    // Guest calls have no local review step that dismisses the keyboard. Never
    // adjust against saved full-screen bounds while only the typing view is visible.
    private var keyboardVisible = false

    fun updateSpace(measured: WindowSpace?, freeze: Boolean, keyboardUp: Boolean = false) {
        keyboardVisible = keyboardUp
        val previous = stable
        val next = if (previous == null) measured.takeUnless { freeze } else previous.stableSpace(measured, freeze)
        if (next == previous) return
        stable = next
        interrupt()
        if (last != null) {
            last = null
            report("Desktop changed. Check the current placement before adjusting again.")
        }
    }

    private var last by mutableStateOf<PlacementUndo?>(null)
    val status = mutableStateOf("")
    val canUndo get() = last != null
    val undoLabel get() = when (val change = last) {
        is DetachedSplit -> "Restore split"
        is SplitChange -> if (change.before.first.id == change.after.first.id) "Undo split resize" else "Undo swap"
        else -> "Undo resize or move"
    }

    fun close(review: WindowCloseReview) =
        if (pending != null) null else store.windows.closeReviewed(review)

    fun undoClose(receipt: CloseReceipt) =
        store.windows.undoReviewedClose(receipt)

    fun switchProject(choice: ProjectDestination, catalog: List<Project>): Boolean =
        synchronized(store) {
            if (pending != null || !choice.currentIn(store.snapshot(), catalog)) return@synchronized false
            store.windows.jumpToProject(choice.project.id, choice.window?.id)
            true
        }

    fun navigateReviewed(target: ShellWindow, action: WindowAction): ShellState = synchronized(store) {
        require(store.snapshot().windows.any { target.sameTarget(it) })
        navigate(target.id, action)
    }

    private fun navigate(id: String, action: WindowAction, project: String? = null): ShellState {
        check(pending == null) { "Wait for the window measurement to finish." }
        return store.windows.navigate(id, action, project)
    }

    /** The guest can address only an explicit window ID belonging to its workspace. */
    suspend fun handle(project: String, operation: String, request: JSONObject): JSONObject {
        val layout = checkNotNull(space) { "Wait for the Orion desktop to settle." }
        val placementReady = !keyboardVisible && pending == null
        if (operation == "window.list") return store.snapshot().windowInventory(project, layout, placementReady)
        if (operation in setOf("window.adjust", "window.split", "window.swap", "window.unsplit")) {
            check(!keyboardVisible) { "Keyboard visible. Hide it and read window.list again. No layout change was made." }
        }
        if (operation == "window.swap" || operation == "window.unsplit") {
            check(pending == null) { "Another window change is still being measured." }
            val action = if (operation == "window.swap") SplitAction.Swap else SplitAction.Unsplit
            val review = store.snapshot().reviewProjectAction(project, layout, action, request)
            applySplit(review)
            val measurement = checkNotNull(pending) { "Split changed. Review window.list." }
            val confirmed = measurement.verified() && review.matchesResult(store.snapshot(), space)
            return JSONObject().put("windowId", review.active).put("displayId", layout.display.id)
                .put("layoutVerified", confirmed)
                .apply { if (!confirmed) put("warning", "Placement unconfirmed. Read window.list before any further change.") }
        }
        if (operation == "window.split") {
            check(pending == null) { "Another window change is still being measured." }
            val (pair, ratio) = store.snapshot().reviewSplit(project, layout, request)
            resizeSplit(pair, ratio)
            val measurement = checkNotNull(pending) { "Split changed. Review window.list before retrying." }
            val confirmed = measurement.verified() && space == layout &&
                store.snapshot().projectPair(project, layout) == pair.ratio(ratio.first / 100f)
            return JSONObject().put("windowId", pair.first.id).put("firstPercent", ratio.first)
                .put("displayId", layout.display.id).put("layoutVerified", confirmed)
                .apply { if (!confirmed) put("warning", "Split placement unconfirmed. Read window.list before retrying.") }
        }
        val action = when (operation) {
            "window.focus" -> WindowAction.Focus
            "window.minimize" -> WindowAction.Minimize
            "window.restore" -> WindowAction.Restore
            else -> null
        }
        if (action != null) {
            val id = request.getString("reference")
            val updated = navigate(id, action, project)
            val window = updated.windows.single { it.id == id && it.projectId == project }
            return JSONObject().put("windowId", id).put("active", updated.activeId == id)
                .put("minimized", window.ui["min"] == "1")
        }
        require(operation == "window.adjust") { "Unsupported window operation." }
        val id = request.getString("reference")
        val amount = request.opt("amount") as? Int ?: error("Expected an integer pixel count.")
        val expected = if (request.has("revision")) {
            request.opt("revision") as? String ?: error("Expected a window revision from window.list.")
        } else null
        val direction = request.getString("direction")
        require(amount in 1..100000 && direction in setOf("left", "right", "up", "down",
            "wider", "narrower", "taller", "shorter")) { "Invalid window adjustment." }
        check(pending == null) { "Another window change is still being measured." }
        apply(WindowCommand(id, direction, amount, false), project, expected)
        val measurement = checkNotNull(pending)
        val verified = measurement.verified() && space == measurement.space
        val b = measurement.expected
        return JSONObject().put("windowId", id).put("units", "desktop pixels")
            .put("displayId", measurement.space.display.id).put("layoutVerified", verified)
            .apply { if (!verified) put("warning", "Requested bounds only. Check the window before retrying.") }
            .put("x", b.x).put("y", b.y).put("width", b.width).put("height", b.height)
    }

    /** A chooser captures the visible candidates and the layout that the user reviewed. */
    suspend fun adjustLive(target: ShellWindow, direction: String, pixels: Int): Boolean {
        if (pending != null || keyboardVisible || space == null ||
            store.snapshot().windows.singleOrNull { it.id == target.id && it.open } != target) return false
        apply(WindowCommand(target.id, direction, pixels, false))
        val verification = pending ?: return false
        return verification.verified() && space == verification.space
    }

    fun adjustOrChoose(command: WindowCommand): AdjustmentChoice? {
        val layout = space
        val snapshot = store.snapshot()
        val matches = snapshot.targets(command.target)
        if (matches.size > 1 && layout != null) {
            return AdjustmentChoice(command, matches, layout, snapshot.onScreenIds(layout))
        }
        apply(command)
        return null
    }

    fun choose(choice: AdjustmentChoice, id: String) {
        apply(choice.command, choice = choice, chosenId = id)
    }

    private fun apply(
        command: WindowCommand, project: String? = null, expectedRevision: String? = null,
        choice: AdjustmentChoice? = null, chosenId: String? = null,
    ) {
        val layout = space ?: return report("Wait for the desktop to finish resizing.")
        store.change(viewOnly = true) { state ->
            val candidates = when {
                choice != null -> listOfNotNull(choice.resolve(state, layout, requireNotNull(chosenId)))
                project != null -> state.windows.filter { it.open && it.projectId == project && it.id == command.target }
                else -> state.targets(command.target)
            }
            val w = candidates.singleOrNull()
            if (project != null) require(w != null) { "No matching open window in this project." }
            if (w == null) {
                report(if (choice != null) "Window changed or unavailable. Choose a visible floating window again."
                       else if (candidates.isEmpty()) "No matching visible window. Check its title and focus."
                       else "Several windows match. Focus one and say “this window”.")
                return@change state
            }
            if (w.id !in state.onScreenIds(layout)) {
                if (project != null) error("Window covered or minimized. Focus it and read window.list again.")
                report("Window covered. Focus it first, then retry the adjustment.")
                return@change state
            }
            if (!w.floating(layout)) {
                if (project != null) error("The window must be visible and floating.")
                report("Restore the window to floating mode in Desk layout first.")
                return@change state
            }
            val before = layout.pixels(w.ui)
            layout.checkRevision(w.id, before, expectedRevision)
            val requested = before.adjust(command, layout.density)
            val saved = requested?.let { layout.placementUpdate(w.ui, before, it) }
            if (requested == before && project == null) {
                report("The window already has those bounds.")
                return@change state
            }
            if (saved == null || requested == before) {
                if (project != null) error("Window adjustment exceeds workspace bounds.")
                report("That change exceeds the desktop or window limits. Nothing moved.")
                return@change state
            }
            val previous = w.ui.filterKeys { it in placementKeys }
            last = WindowChange(w.id, layout, previous, previous + saved)
            verify(w.id, requested, layout, w.title + " · " + requested.width + " × " + requested.height +
                " px at " + requested.x + ", " + requested.y)
            state.replace(w, w.ui + saved)
        }
    }

    fun stillCurrent(state: ShellState, review: SplitReview): Boolean =
        space == review.layout && state.reviewSplitAction(review.action, review.layout) == review

    fun reviewSplit(state: ShellState, action: SplitAction): SplitReview? {
        val review = space?.let { state.reviewSplitAction(action, it) }
        if (review == null) report("Focus a visible split pair first.")
        return review
    }

    fun applySplit(review: SplitReview) {
        if (pending != null) return report("Wait for the previous change to finish.")
        store.change { state ->
            val updated = review.apply(state, space)
            if (updated == null) {
                report("Split changed. Review the current panes again.")
                return@change state
            }
            when (review.action) {
                SplitAction.Swap -> {
                    val swapped = review.pair.swapped()
                    last = SplitChange(review.pair, swapped, review.layout)
                    verifyPair(swapped, review.layout, "Swapped panes")
                }
                SplitAction.Unsplit -> {
                    last = DetachedSplit(review)
                    verify(review.active, review.layout.panePixels(true, 1f), review.layout,
                        "Full screen " + review.activeTitle, maximized = true)
                }
            }
            updated
        }
    }

    private fun restoreSplit(change: DetachedSplit) {
        val review = change.review
        store.change { state ->
            if (state.activeId != review.active) {
                report("Focus " + review.activeTitle + " to restore this split.")
                return@change state
            }
            val restored = change.restore(state, space)
            last = null
            if (restored == null) {
                report("The panes changed. Kept the newer layout.")
                state
            } else {
                verifyPair(review.pair, review.layout, "Restored split")
                restored
            }
        }
    }

    fun resizeSplit(reviewed: DesktopPair?, request: SplitRequest) {
        if (pending != null) return report("Wait for the previous change to finish.")
        val layout = space ?: return report("Wait for the desktop to finish resizing.")
        if (reviewed == null) return report("Focus a split pair first.")
        if (!request.valid) return report("Choose two percentages adding up to 100.")
        val allowed = layout.allowedSplitPercent()
        val first = if (layout.stacked) "Top" else "Left"
        if (request.first !in allowed) {
            return report("$first pane needs " + allowed.first + " to " + allowed.last + "% on this display.")
        }
        val after = reviewed.ratio(request.first / 100f)
        store.change(viewOnly = true) { state ->
            val updated = state.replacePair(reviewed, after)
            if (updated == null || !reviewed.visibleIn(state, layout)) {
                report("Split changed. Focus the intended pair and try again.")
                return@change state
            }
            val ratio = request.first.toString() + "/" + request.second
            if (reviewed.fraction(layout) == after.fraction(layout)) {
                report("The split is already at $ratio.")
                return@change state
            }
            last = SplitChange(reviewed, after, layout)
            verifyPair(after, layout, "$first pane " + request.first + "% (" + ratio + ")")
            updated
        }
    }

    private fun verifyPair(pair: DesktopPair, layout: WindowSpace, description: String) {
        val fraction = pair.fraction(layout)
        verify(pair.first.id, layout.panePixels(true, fraction), layout, description,
            pair.second.id to layout.panePixels(false, fraction))
    }

    private fun undoSplit(change: SplitChange) {
        store.change(viewOnly = true) { state ->
            if (state.activeId != change.before.first.id && state.activeId != change.before.second.id) {
                report("Focus the original split before undoing the change.")
                return@change state
            }
            val restored = state.replacePair(change.after, change.before)
            last = null
            if (space != change.layout || restored == null || !change.after.visibleIn(state, change.layout)) {
                report("The split changed. Kept the newer layout.")
                state
            } else {
                verifyPair(change.before, change.layout, "Restored split")
                restored
            }
        }
    }

    fun undo() {
        val change = last ?: return report("No window change to undo.")
        if (change is DetachedSplit) return restoreSplit(change)
        if (change is SplitChange) return undoSplit(change)
        check(change is WindowChange)
        store.change(viewOnly = true) { state ->
            val w = state.windows.singleOrNull { it.id == change.id && it.open }
            val layout = space
            if (w != null && layout != null && w.id !in state.onScreenIds(layout)) {
                report("Focus the window before undoing its placement.")
                return@change state
            }
            last = null
            val restored = w?.let { change.restore(layout, it) }
            if (w == null || restored == null) {
                report("The layout changed. Kept the newer position.")
                state
            } else {
                verify(w.id, change.space.pixels(restored), change.space, "Restored " + w.title)
                state.replace(w, restored)
            }
        }
    }

    private fun ShellState.replace(w: ShellWindow, ui: Map<String, String>) =
        copy(windows = windows.map { if (it.id == w.id) w.copy(ui = ui) else it })

    private fun report(message: String) { status.value = message }
}
