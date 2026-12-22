package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import org.junit.Assert.*
import org.junit.Test

class AssistantWindowsTest {
    private val display = DesktopDisplay(1, 0)
    private val original = WindowSpace(DesktopArea(400f, 720f, true), 2.5f, display, 85)

    @Test fun geometryGuardRejectsStaleBoundsTargetScaleAndWorkArea() {
        val space = original
        val bounds = WindowPixels(100, 0, 900, 500)
        val revision = space.revision("one", bounds)
        assertTrue(revision.matches(Regex("g1_[A-Za-z0-9_-]{43}")))
        space.checkRevision("one", bounds, null)
        space.copy().checkRevision("one", bounds.copy(), revision)
        fun stale(layout: WindowSpace, id: String, b: WindowPixels) {
            assertThrows(IllegalArgumentException::class.java) { layout.checkRevision(id, b, revision) }
        }
        stale(space, "two", bounds)
        stale(space, "one", bounds.copy(width = 899))
        stale(space, "one", bounds.copy(y = 1))
        stale(space.copy(density = 2.51f), "one", bounds)
        stale(space.copy(area = space.area.copy(width = 401f)), "one", bounds)
        stale(space.copy(area = space.area.copy(forceDesk = false)), "one", bounds)
    }

    @Test fun frameConfirmationRequiresTheRightWindowAndAllFourDimensions() = kotlinx.coroutines.runBlocking {
        val exact = WindowPixels(50, 70, 540, 700)
        val check = FrameCheck("a", exact, original)
        assertFalse(check.observe("b", exact, original))
        assertFalse(check.observe("a", exact.copy(x = 51), original))
        assertFalse(check.observe("a", exact.copy(y = 71), original))
        assertFalse(check.observe("a", exact.copy(width = 541), original))
        assertFalse(check.observe("a", exact.copy(height = 701), original))
        assertTrue(check.observe("a", exact, original))
        check.interrupt()
        assertTrue(check.verified())
    }

    @Test fun delayedFrameCannotReviveAnInterruptedRequest() = kotlinx.coroutines.runBlocking {
        val exact = WindowPixels(50, 70, 540, 700)
        val check = FrameCheck("a", exact, original)
        check.interrupt()
        assertFalse(check.observe("a", exact, original))
        assertFalse(check.verified())
    }

    @Test fun equalBoundsOnAnotherDisplayCannotConfirmOrReuseARevision() = kotlinx.coroutines.runBlocking {
        val bounds = WindowPixels(40, 80, 641, 800)
        val revision = original.revision("a", bounds)
        val check = FrameCheck("a", bounds, original)
        val changed = listOf(original.copy(display = display.copy(id = 2)),
            original.copy(display = display.copy(rotation = 2)), original.copy(topInsetPx = 84),
            original.copy(area = original.area.copy(height = 625f)), original.copy(density = 3f))
        for (next in changed) {
            assertFalse(check.observe("a", bounds, next))
            assertThrows(IllegalArgumentException::class.java) { next.checkRevision("a", bounds, revision) }
        }
        assertFalse(check.observe("a", bounds, original.onDisplay(null)))
        assertFalse(check.observe("a", bounds, original.onDisplay(DesktopDisplay(2, 0))))
        assertTrue(check.observe("a", bounds, original.copy()))
        assertTrue(check.verified())
    }

    @Test fun keyboardFreezesOnlyTheSameAttachedDisplay() {
        val resized = original.copy(area = original.area.copy(height = 350f))
        assertSame(original, original.stableSpace(resized, freeze = true))
        assertSame(resized, original.stableSpace(resized, freeze = false))
        assertNull(original.stableSpace(null, freeze = true))
        assertNull(original.stableSpace(original.copy(display = display.copy(id = 2)), freeze = true))
        assertNull(original.stableSpace(original.copy(display = display.copy(rotation = 2)), freeze = true))
    }

    @Test fun undoRequiresTheOriginalDesktopAndUnmodifiedPlacement() {
        val before = mapOf("widthShare" to "0.50")
        val after = mapOf("widthShare" to "0.51", "topShare" to "0.25")
        val change = WindowChange("a", original, before, after)
        val window = ShellWindow("a", WindowType.Editor, "project", "Editor",
            ui = after + ("document" to "work.txt"))
        assertEquals(before + ("document" to "work.txt"), change.restore(original, window))
        assertNull(change.restore(null, window))
        assertNull(change.restore(original.copy(display = display.copy(id = 5)), window))
        assertNull(change.restore(original.copy(topInsetPx = 0), window))
        assertNull(change.restore(original, window.copy(ui = before)))
        assertNull(change.restore(original, window.copy(ui = after + ("heightShare" to "0.34"))))
        assertNull(change.restore(original, window.copy(ui = after + ("min" to "1"))))
        assertNull(change.restore(original, window.copy(open = false)))
        assertNull(change.restore(original, window.copy(id = "b")))
    }

    @Test fun absolutePlacementAndProportionalResizingUseDesktopUnits() {
        val start = WindowPixels(50, 70, 540, 705)
        fun adjusted(input: String) = start.adjust(requireNotNull(parseWindowCommand(input)), 2.5f)
        assertEquals(start.copy(x = 0, y = 48), adjusted("Move this window to 0, 48 pixels"))
        assertEquals(start.copy(x = 25, y = 50), adjusted("Move preview to 10 and 20 dp"))
        assertEquals(start.copy(width = 750, height = 1000), adjusted("Resize preview to 300 by 400 dp"))
        assertEquals(start.copy(width = 640, height = 800), adjusted("Resize this window to 640x800px"))
        assertEquals(start.copy(width = 594), adjusted("Make this window 10% wider"))
        assertEquals(start.copy(height = 634), adjusted("Make this window 10 percent shorter"))
        assertNull(adjusted("Resize this window to 0 by 500 px"))
        assertNull(parseWindowCommand("Move this window to 10dp, 50px"))
        assertNull(parseWindowCommand("Resize this window to 640x800px and open files"))
        assertNull(parseWindowCommand("Make this window 10% wider and send a message"))
    }

    @Test fun deviceActionsRequireAnExplicitLocalCommand() {
        assertEquals(DeviceAction.Status, deviceAction("How is my phone doing?"))
        assertEquals(DeviceAction.Display, deviceAction("Open display settings"))
        assertEquals(DeviceAction.AndroidSettings, deviceAction("Open Android settings"))
        assertNull(deviceAction("Open settings"))
        assertNull(deviceAction("Open display settings and change the brightness"))
        assertNull(deviceAction("Open android.settings.WIFI_SETTINGS"))
        assertNull(deviceAction("Turn off Bluetooth"))
    }

    @Test fun acceptsPreciseRequestsOnly() {
        assertEquals(WindowCommand("preview", "wider", 1, false),
            parseWindowCommand("Orion, make that preview one pixel wider."))
        assertEquals(WindowCommand("terminal", "left", 15, false),
            parseWindowCommand("Move the terminal 15 pixels to the left"))
        assertEquals(WindowCommand("window", "down", 2, true),
            parseWindowCommand("Move this window down by 2 dp"))
        assertEquals(WindowCommand("window", "wider", 1, false),
            parseWindowCommand("Increase this window’s width by exactly one pixel."))
        assertEquals(WindowCommand("preview", "shorter", 2, false),
            parseWindowCommand("Decrease the preview height by 2px"))
        assertNull(parseWindowCommand("write a script to move this window 1px left"))
        assertNull(parseWindowCommand("make preview 1px wider and open the project"))
    }

    @Test fun onePixelKeepsOtherEdgesAtFractionalScales() {
        for (density in listOf(1f, 2.625f, 3.01875f, 3.9375f)) {
            val space = WindowSpace(DesktopArea(411.4f, 780.3f, true), density, display, 0)
            val original = space.pixels(emptyMap())
            var actual = original
            for (direction in listOf("wider", "narrower")) repeat(10) {
                val delta = if (direction == "wider") 1 else -1
                val wanted = actual.adjust(WindowCommand("window", direction, 1, false), density)!!
                val result = space.pixels(space.save(wanted)!!)
                assertEquals(actual.copy(width = actual.width + delta), result)
                actual = result
            }
            assertEquals(original, actual)
        }
    }

    @Test fun resizingLandscapeDoesNotPersistItsClampedHeightInPortrait() {
        val landscape = WindowSpace(DesktopArea(862f, 383f, true), 2.625f, display.copy(rotation = 1), 0)
        val portrait = WindowSpace(DesktopArea(411.4f, 862f, true), 2.625f, display, 0)
        val ui = mapOf("leftShare" to "0.0909091", "topShare" to "0.05464481",
            "widthShare" to "0.5925926", "heightShare" to "0.3533569")
        val before = landscape.pixels(ui)
        assertEquals(420, before.height)
        val wanted = before.copy(width = before.width + 1)
        val updated = ui + requireNotNull(landscape.placementUpdate(ui, before, wanted))
        assertEquals(wanted, landscape.pixels(updated))
        assertEquals(ui["heightShare"], updated["heightShare"])
        assertEquals(ui["topShare"], updated["topShare"])
        assertEquals(portrait.pixels(ui).height, portrait.pixels(updated).height)
        assertEquals(portrait.pixels(ui).y, portrait.pixels(updated).y)
    }

    @Test fun movingLegacyWindowOnlyWritesChangedAxis() {
        val ui = mapOf("x" to "7", "y" to "10", "w" to "250.4", "h" to "300.9")
        val before = original.pixels(ui)
        val requested = before.copy(y = before.y + 1)
        val change = requireNotNull(original.placementUpdate(ui, before, requested))
        assertEquals(setOf("topShare"), change.keys)
        assertEquals(requested, original.pixels(ui + change))
    }

    @Test fun neverSlideOppositeEdgeToForceResize() {
        val space = original
        assertNull(space.save(WindowPixels(100, 0, 901, 500)))
        assertNull(space.save(WindowPixels(-1, 0, 900, 500)))
        assertNull(space.save(WindowPixels(0, 0, 499, 500)))
        assertNull(space.save(WindowPixels(0, 0, 900, 399)))
        assertNotNull(space.save(WindowPixels(100, 0, 900, 500)))
    }

    @Test fun resumeOnlyAssistantWindowsOfTheSelectedProvider() {
        val tagged = ShellWindow("a", WindowType.Agent, "project", "Codex",
            ui = mapOf(ASSISTANT_ORIGIN to "1", "provider" to "Codex", "min" to "1"))
        val state = ShellState(windows = listOf(tagged.copy(id = "b", open = false),
            tagged.copy(id = "c", ui = mapOf("provider" to "Codex")), tagged))
        assertEquals(tagged, state.assistantHistory("Codex").assistantConversation())
        assertNull(state.assistantHistory("Claude").assistantConversation())
    }

    @Test fun selectedChatSurvivesReorderingAndRetainedSessionsRequireSelection() {
        val first = ShellWindow("a", WindowType.Agent, "project", "Codex",
            ui = mapOf(ASSISTANT_ORIGIN to "1", "provider" to "Codex"))
        val second = first.copy(id = "b")
        val closed = first.copy(id = "c", open = false, jobIds = listOf("job"))
        val state = ShellState(windows = listOf(closed, second, first, closed.copy(id = "d", jobIds = emptyList())))
        assertEquals(listOf(closed, second, first), state.assistantHistory("Codex"))
        assertEquals(first, state.assistantHistory("Codex").assistantConversation("a"))
        assertEquals(second, state.assistantHistory("Codex").assistantConversation())
        assertNull(state.assistantHistory("Codex").assistantConversation(NEW_ORION_CHAT))
        assertNull(state.assistantHistory("Codex").assistantConversation("deleted"))
        assertEquals(closed, state.assistantHistory("Codex").assistantConversation("c"))
        assertNull(state.assistantHistory("Claude").assistantConversation("c"))
        assertNull(state.copy(windows = listOf(closed)).assistantHistory("Codex").assistantConversation())
        assertEquals(closed, state.assistantTarget("Codex", closed))
        assertNull(state.assistantTarget("Claude", first))
        assertNull(state.assistantTarget("Codex", first.copy(projectId = "other")))
        assertNull(state.assistantTarget("Codex", first.copy(ui = first.ui + ("customProject" to "new"))))
        assertNull(state.assistantTarget("Codex", first.copy(ui = first.ui + ("jobId" to "new"))))
        assertNull(state.assistantTarget("Codex", closed.copy(open = true)))
    }

    @Test fun staleArchiveAndSwitchedViewsCannotReceiveDrafts() {
        val chat = ShellWindow("a", WindowType.Agent, "project", "Codex",
            ui = mapOf(ASSISTANT_ORIGIN to "1", "provider" to "Codex", "view" to "chat"))
        val archived = chat.copy(open = false, ui = chat.ui + ("assistantClosedAt" to "42"))
        val state = ShellState(windows = listOf(archived))
        assertEquals(archived, state.assistantTarget("Codex", archived))
        assertNull(state.assistantTarget("Codex", archived.copy(ui = archived.ui + ("assistantClosedAt" to "12"))))
        assertNull(state.assistantTarget("Codex", archived.copy(ui = archived.ui + ("view" to "terminal"))))
        assertNull(listOf(chat, chat).assistantConversation(chat.id))
    }

    @Test fun reviewedChoicePinsWindowProjectVisibilityAndDesktop() {
        val one = ShellWindow("a", WindowType.Preview, "first", "Preview")
        val two = one.copy(id = "b", projectId = "second")
        val desktop = ShellState(windows = listOf(one, two), activeId = one.id)
        val choice = AdjustmentChoice(WindowCommand("preview", "wider", 1, false), listOf(one, two), original, desktop.onScreenIds(original))
        assertTrue(choice.preview(two).enabled)
        assertFalse(choice.preview(two.copy(ui = mapOf("mode" to "max"))).enabled)
        assertFalse(choice.copy(command = choice.command.copy(amount = 4000)).preview(two).enabled)
        assertEquals(two, choice.resolve(desktop.copy(windows = listOf(two, one)), original, "b"))
        assertNull(choice.resolve(desktop, original.copy(topInsetPx = 1), "b"))
        assertNull(choice.resolve(desktop, null, "b"))
        for (changed in listOf(two.copy(open = false), two.copy(title = "Renamed"), two.copy(projectId = "third"), two.copy(id = "c"),
            two.copy(ui = mapOf("min" to "1")), two.copy(ui = mapOf("mode" to "max")),
            two.copy(ui = mapOf("widthShare" to "0.53")))) {
            assertNull(choice.resolve(desktop.copy(windows = listOf(one, changed)), original, "b"))
        }
    }

    @Test fun desktopStackIncludesOnlyInteractiveWindowsThroughTheFirstCover() {
        val front = ShellWindow("a", WindowType.Editor, "own", "Editor", ui = mapOf("mode" to "float"))
        val cover = ShellWindow("b", WindowType.Files, "other", "Files", ui = mapOf("mode" to "max"))
        val rear = front.copy(id = "c")
        val stack = ShellState(windows = listOf(cover.copy(id = "d", open = false),
            cover.copy(id = "e", ui = cover.ui + ("min" to "1")), front, cover, rear))
        assertEquals(setOf("a", "b"), stack.onScreenIds(original))
        val choice = AdjustmentChoice(WindowCommand("editor", "wider", 1, false), listOf(front, rear),
            original, stack.onScreenIds(original))
        assertTrue(choice.preview(front).enabled)
        assertFalse(choice.preview(rear).enabled)
        assertTrue(choice.preview(rear).description.contains("Focus"))
        assertNull(choice.resolve(stack, original, "c"))
        val reordered = stack.copy(windows = listOf(rear, cover, front))
        assertNull(choice.resolve(reordered, original, "a"))
        assertNull(choice.resolve(reordered, original, "c"))
        assertEquals(front, choice.resolve(stack, original, "a"))
    }

    @Test fun inventoryKeepsForeignCoverPrivateAndRechecksVisibilityAfterFocus() {
        val cover = ShellWindow("private-id", WindowType.Files, "other", "private-title", ui = mapOf("mode" to "max"))
        val editor = ShellWindow("ours", WindowType.Editor, "own", "Editor", ui = mapOf("mode" to "float"))
        val snapshot = ShellState(windows = listOf(cover, editor), activeId = cover.id)
        val paused = snapshot.windowInventory("own", original, placementReady = false)
        assertFalse(paused.getBoolean("placementReady"))
        val pausedItems = paused.getJSONArray("windows")
        for (i in 0 until pausedItems.length()) assertFalse(pausedItems.getJSONObject(i).getBoolean("adjustable"))
        val result = snapshot.windowInventory("own", original)
        assertTrue(result.getBoolean("placementReady"))
        assertFalse(result.toString().contains("private-"))
        val windows = result.getJSONArray("windows")
        assertEquals(1, windows.length())
        val item = windows.getJSONObject(0)
        assertTrue(item.getBoolean("floating"))
        assertFalse(item.getBoolean("onScreen"))
        assertFalse(item.getBoolean("adjustable"))
        val focused = snapshot.copy(windows = listOf(editor, cover), activeId = editor.id)
            .windowInventory("own", original).getJSONArray("windows").getJSONObject(0)
        assertTrue(focused.getBoolean("onScreen"))
        assertTrue(focused.getBoolean("adjustable"))
        assertTrue(focused.getBoolean("active"))
    }

    @Test fun phoneOverrideAndMinimizedCoverUseTheSameStackAsRendering() {
        val first = ShellWindow("a", WindowType.Files, "project", "Files")
        val second = first.copy(id = "b", ui = mapOf("mode" to "float"))
        val phone = original.copy(compact = true)
        val state = ShellState(windows = listOf(first, second))
        assertEquals(setOf("a", "b"), state.onScreenIds(original))
        assertEquals(setOf("a"), state.onScreenIds(phone))
        assertEquals(setOf("b"), state.copy(windows = listOf(first.copy(ui = mapOf("min" to "1")), second))
            .onScreenIds(phone))
        val bounds = original.pixels(second.ui)
        assertNotEquals(original.revision("b", bounds), phone.revision("b", bounds))
    }

    @Test fun distinguishDuplicateAndHiddenWindows() {
        val one = ShellWindow("1", WindowType.Files, null, "Docs")
        val two = one.copy(id = "2", title = "Images")
        val state = ShellState(windows = listOf(one, two, one.copy(id = "3", open = false),
            one.copy(id = "4", ui = mapOf("min" to "1"))), activeId = "2")
        assertEquals(listOf(one, two), state.targets("files"))
        assertEquals(listOf(two), state.targets("window"))
        assertEquals(listOf(one), state.targets("docs"))
    }
}
