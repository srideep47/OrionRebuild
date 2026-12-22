package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.WindowAction
import com.legion.orion.rebuild.shell.restoreReturnPoint
import com.legion.orion.rebuild.shell.focusWindow
import com.legion.orion.rebuild.shell.navigateWindow
import com.legion.orion.rebuild.shell.setDesktopMode
import com.legion.orion.rebuild.shell.pairDesktopWindows
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test

class AssistantSplitTest {
    private val left = ShellWindow("a", WindowType.Editor, "project", "Editor",
        ui = mapOf("group" to "pair", "mode" to "left", "splitShare" to ".45"))
    private val right = ShellWindow("b", WindowType.Preview, "project", "Preview",
        ui = mapOf("group" to "pair", "mode" to "right"))
    private val state = ShellState(windows = listOf(right, left), activeId = right.id)
    private val pair = requireNotNull(state.focusedPair())
    private val layout = WindowSpace(DesktopArea(400f, 801f), 3f, DesktopDisplay(0, 0), 0)

    @Test fun jumpBackRestoresContentButKeepsCurrentPlacement() {
        val source = right.copy(scroll = 41, ui = right.ui + ("document" to "original"))
        val away = state.copy(windows = listOf(source, left)).focusWindow(left.id, true)
        val detached = away.setDesktopMode(right.id, "pair", "float")
        val changed = detached.copy(windows = detached.windows.map {
            if (it.id != right.id) it else it.copy(scroll = 0,
                ui = it.ui + mapOf("document" to "other", "widthShare" to ".7"))
        }).focusWindow(left.id, false)
        val back = changed.restoreReturnPoint()
        val active = back.activeWindow!!
        assertNull(back.returnPoint)
        assertEquals(right.id, active.id)
        assertEquals(41, active.scroll)
        assertEquals("original", active.ui["document"])
        assertEquals(".7", active.ui["widthShare"])
        assertEquals("float", active.ui["mode"])
        assertFalse(active.ui.containsKey("group"))
    }

    @Test fun pairingTwoGroupsLeavesNoOrphanTilesOrPartialState() {
        val c = left.copy(id = "c", ui = left.ui + ("group" to "other"))
        val d = right.copy(id = "d", ui = right.ui + mapOf("group" to "other", "min" to "1"))
        val both = state.copy(windows = state.windows + c + d)
        val result = both.pairDesktopWindows("a", "d", "right")
        assertEquals("a", result.activeId)
        assertEquals(listOf("a", "d"), result.windows.take(2).map { it.id })
        val current = result.focusedPair()!!
        assertEquals("d", current.first.id)
        assertEquals("a", current.second.id)
        assertEquals(".45", current.first.share)
        assertEquals(".45", current.second.share)
        assertTrue(result.windows.drop(2).all { it.ui["mode"] == "max" && it.ui["group"] == null })
        assertEquals(current.group, result.pairDesktopWindows("a", "d", "left").focusedPair()!!.group)
        val closed = both.copy(windows = listOf(left, right, c, d.copy(open = false)))
        assertSame(closed, closed.pairDesktopWindows("a", "d", "right"))
        assertSame(both, both.pairDesktopWindows("a", "a", "left"))
        assertSame(both, both.pairDesktopWindows("a", "d", "max"))
    }

    @Test fun reviewedSwapPreservesFractionFocusAndOriginalShareStrings() {
        val review = state.reviewSplitAction(SplitAction.Swap, layout)!!
        val swapped = review.apply(state, layout)!!
        assertEquals(pair.swapped(), swapped.focusedPair())
        assertEquals("b", swapped.activeId)
        assertEquals(pair.fraction(layout), swapped.focusedPair()!!.fraction(layout))
        assertEquals(state, swapped.replacePair(pair.swapped(), pair))
        assertNull(review.apply(swapped, layout))
        assertNull(review.apply(state.copy(activeId = "a"), layout))
        assertNull(review.apply(state, layout.copy(topInsetPx = 17)))
        assertNull(review.apply(state.replacePair(pair, pair.ratio(.60f))!!, layout))
    }

    @Test fun detachAndUndoRetainNewEditsAndRejectRepurposedPanes() {
        val review = state.reviewSplitAction(SplitAction.Unsplit, layout)!!
        val detached = review.apply(state, layout)!!
        assertNull(detached.focusedPair())
        assertEquals("b", detached.activeId)
        assertTrue(detached.windows.all { it.open && it.ui["mode"] == "max" && it.ui["group"] == null })
        val change = DetachedSplit(review)
        val updated = detached.copy(windows = detached.windows.map { it.copy(ui = it.ui + ("document" to "edited")) })
        val restored = change.restore(updated, layout)!!
        assertEquals(pair, restored.focusedPair())
        assertTrue(restored.windows.all { it.ui["document"] == "edited" })
        assertNull(change.restore(detached, layout.copy(stacked = false)))
        assertNull(change.restore(detached.copy(activeId = "a"), layout))
        val second = detached.windows.last()
        for (modified in listOf(second.copy(open = false), second.copy(projectId = "different"),
            second.copy(ui = second.ui + ("group" to "changed")), second.copy(ui = second.ui + ("min" to "1")),
            second.copy(ui = second.ui + ("mode" to "float")))) {
            assertNull(change.restore(detached.copy(windows = listOf(detached.windows.first(), modified)), layout))
        }
        assertSame(detached, detached.setDesktopMode("b", "old-group", "float"))
    }

    @Test fun restoringEitherPaneBringsThePairForwardTogether() {
        val other = ShellWindow("other", WindowType.Files, "project", "Files", ui = mapOf("mode" to "max"))
        val background = state.copy(windows = state.windows + other)
        val minimized = background.navigateWindow("b", WindowAction.Minimize)
        assertEquals("other", minimized.activeId)
        assertTrue(minimized.windows.take(2).all { it.ui["min"] == "1" })
        val restored = minimized.focusWindow("a", false)
        assertEquals(listOf("a", "b"), restored.windows.take(2).map { it.id })
        assertEquals(pair, restored.focusedPair())
        assertEquals("a", restored.activeId)
    }

    @Test fun onlyExplicitPaneCommandsOpenReview() {
        assertEquals(SplitAction.Swap, splitAction("Please swap split panes."))
        assertEquals(SplitAction.Unsplit, splitAction("Exit split screen"))
        assertNull(splitAction("swap the variables in the panes"))
        assertNull(splitAction("unsplit and close the preview"))
    }

    @Test fun parsingIsSpecificAndDoesNotCaptureCodingPrompts() {
        for (command in listOf("Set split to 60/40", "split 60:40", "split 60 40", "resize split to 60%",
            "Please set the split ratio to 60 percent.", "split 60 by 40")) {
            assertEquals(command, SplitRequest(60, 40), parseSplitCommand(command))
        }
        assertFalse(parseSplitCommand("split 40/70")!!.valid)
        assertFalse(parseSplitCommand("split 0/100")!!.valid)
        assertEquals(SplitRequest(50, 50), parseSplitCommand("Equal panes"))
        assertNull(parseSplitCommand("split the project into 60/40"))
        assertNull(parseSplitCommand("split 60/40 and start a terminal"))
    }

    @Test fun pairOrderingAndUndoAreIndependentOfFocusAndRestoreLegacyShares() {
        assertEquals("a", pair.first.id)
        val next = pair.ratio(.6f)
        val changed = state.replacePair(pair, next)!!
        assertEquals(next, changed.focusedPair())
        assertEquals(listOf("0.6", "0.6"), changed.windows.map { it.ui["splitShare"] })
        assertEquals("b", changed.activeId)
        assertEquals(state, changed.replacePair(next, pair))
        assertEquals(pair, state.copy(activeId = "a").focusedPair())
        assertNull(changed.replacePair(pair, pair.ratio(.7f)))
    }

    @Test fun closedMovedOrAmbiguousPairsCannotBeResized() {
        for (other in listOf(right.copy(open = false), right.copy(id = "c"), right.copy(projectId = "other"),
            right.copy(ui = right.ui + ("group" to "other")), right.copy(ui = right.ui + ("min" to "1")),
            right.copy(ui = right.ui + ("mode" to "left")))) {
            assertNull(state.copy(windows = listOf(left, other), activeId = "a").replacePair(pair, pair.ratio(.6f)))
        }
        assertNull(state.copy(windows = state.windows + left.copy(id = "c")).focusedPair())
        assertThrows(IllegalArgumentException::class.java) { pair.ratio(Float.NaN) }
    }

    @Test fun constraintsAndOddPixelSpansRespectBothPanes() {
        assertEquals(23..77, layout.allowedSplitPercent())
        assertEquals(50..50, layout.copy(area = DesktopArea(400f, 300f), stacked = false).allowedSplitPercent())
        for (stacked in listOf(false, true)) {
            val space = layout.copy(area = DesktopArea(921f, 801f), stacked = stacked)
            for (ratio in listOf(.4f, .5f, .6f)) {
                val first = space.panePixels(true, ratio)
                val second = space.panePixels(false, ratio)
                if (stacked) {
                    assertEquals(first.height, second.y)
                    assertEquals(2403, second.y + second.height)
                } else {
                    assertEquals(first.width, second.x)
                    assertEquals(2763, second.x + second.width)
                }
            }
        }
    }

    @Test fun projectSplitRequiresCurrentFirstIdRevisionAndIntegralPercentage() {
        val listing = state.windowInventory("project", layout).getJSONObject("split")
        assertEquals("a", listing.getString("first"))
        assertEquals("top", listing.getString("firstPane"))
        val revision = listing.getString("revision")
        assertTrue(revision.matches(Regex("s1_[A-Za-z0-9_-]{43}")))
        fun request(id: String, percent: Any) = org.json.JSONObject()
            .put("reference", id).put("firstPercent", percent).put("revision", revision)
        val valid = request("a", 60)
        assertEquals(pair to SplitRequest(60, 40), state.reviewSplit("project", layout, valid))
        for (invalid in listOf(request("b", 60), request("a", 20), request("a", 80), request("a", 45),
            request("a", 60.5), request("a", "60"), request("a", 60).put("revision", ""))) {
            assertThrows(RuntimeException::class.java) { state.reviewSplit("project", layout, invalid) }
        }
        val changed = state.replacePair(pair, pair.ratio(.55f))!!
        assertThrows(IllegalArgumentException::class.java) { changed.reviewSplit("project", layout, valid) }
        assertThrows(IllegalArgumentException::class.java) { state.reviewSplit("project", layout.copy(stacked = false), valid) }
        val mixed = state.copy(windows = listOf(left, right.copy(projectId = "other")))
        assertFalse(mixed.windowInventory("project", layout).has("split"))
        assertFalse(mixed.windowInventory("other", layout).has("split"))
        assertThrows(IllegalArgumentException::class.java) { mixed.reviewSplit("project", layout, valid) }
    }

    @Test fun projectActionsRequireTheListedActivePaneAndRejectReplay() {
        val split = state.windowInventory("project", layout).getJSONObject("split")
        assertEquals("b", split.getString("active"))
        val request = org.json.JSONObject().put("reference", split.getString("active"))
            .put("revision", split.getString("revision"))
        for (action in SplitAction.entries) {
            val review = state.reviewProjectAction("project", layout, action, request)
            val updated = requireNotNull(review.apply(state, layout))
            assertTrue(review.matchesResult(updated, layout))
            assertFalse(review.matchesResult(updated, null))
            assertFalse(review.matchesResult(state, layout))
            assertFalse(review.matchesResult(updated.focusWindow("a", false), layout))
            for (invalid in listOf(updated, state.focusWindow("a", false),
                state.copy(windows = listOf(left.copy(projectId = "other"), right)),
                state.navigateWindow("a", WindowAction.Minimize),
                requireNotNull(state.replacePair(pair, pair.ratio(.6f))))) {
                assertThrows(IllegalArgumentException::class.java) {
                    invalid.reviewProjectAction("project", layout, action, request)
                }
            }
            assertThrows(IllegalArgumentException::class.java) {
                state.reviewProjectAction("project", layout.copy(stacked = false), action, request)
            }
            assertThrows(IllegalArgumentException::class.java) {
                state.reviewProjectAction("other", layout, action, request)
            }
        }
    }

    @Test fun verificationNeedsBothCurrentFrames() = runBlocking {
        val a = layout.panePixels(true, .6f)
        val b = layout.panePixels(false, .6f)
        val check = FrameCheck("a", a, layout, "b" to b)
        assertFalse(check.observe("a", a, layout))
        assertFalse(check.observe("a", a.copy(height = 42), layout))
        assertFalse(check.observe("b", b, layout))
        assertFalse(check.observe("a", a, layout.copy(stacked = false)))
        assertTrue(check.observe("a", a, layout))
        assertTrue(check.verified())
    }
}
