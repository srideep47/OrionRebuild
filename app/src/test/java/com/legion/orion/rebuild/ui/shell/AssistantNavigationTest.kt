package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.*
import org.junit.Assert.*
import org.junit.Test

class AssistantNavigationTest {
    private val one = ShellWindow("11111111-1111-1111-1111-111111111111", WindowType.Agent, "a", "Codex",
        ui = mapOf("provider" to "Codex"))
    private val two = one.copy(id = "2", title = "Codex 2", ui = one.ui + ("min" to "1"))
    private val files = ShellWindow("3", WindowType.Files, "b", "Notes")
    private val state = ShellState(windows = listOf(one, two, files), activeId = one.id)

    @Test fun qualifiedTypesAndProvidersNeverFallThroughToAnotherWindow() {
        val preview = files.copy(type = WindowType.Preview, title = "First")
        val second = preview.copy(id = "4", title = "Second")
        val misleading = files.copy(id = "5", title = "Preview")
        val desktop = state.copy(windows = listOf(one, two, preview, second, misleading), activeId = preview.id)
        for (prefix in listOf("this", "active", "focused", "current", "the focused")) {
            val target = "$prefix preview"
            assertEquals(listOf(preview), desktop.navigationRequest("minimize $target")!!.matches)
            assertEquals(listOf(preview), desktop.targets(parseWindowCommand("make $target 1px wider")!!.target))
            assertTrue(desktop.copy(activeId = misleading.id).targets(target).isEmpty())
            assertTrue(desktop.copy(activeId = one.id).navigationRequest("focus $target")!!.matches.isEmpty())
        }
        assertEquals(listOf(preview, second), desktop.targets("the preview"))
        assertEquals(listOf(one), state.targets("this codex"))
        assertTrue(desktop.targets("this codex").isEmpty())
        assertTrue(state.copy(activeId = two.id).targets("this window").isEmpty())
    }

    @Test fun exactIdsAndDevelopmentRequestsAreUnambiguous() {
        val imposter = files.copy(title = one.id)
        val current = state.copy(windows = listOf(one, imposter))
        val target = parseWindowCommand("Move window " + one.id + " 1px right")!!.target
        assertEquals(listOf(one), current.targets(target))
        assertTrue(current.copy(windows = listOf(imposter)).targets(target).isEmpty())
        assertNull(state.navigationRequest("restore this deleted file"))
        assertNull(state.windowMatches(parseWindowCommand("make this button one pixel wider")!!.target, true))
        assertNotNull(state.windowMatches("missing window", true))
    }

    @Test fun displayedWindowIdIsLocalExplicitAndCannotMatchATitle() {
        val id = one.id.take(8)
        val fake = files.copy(title = id)
        val display = state.copy(windows = listOf(one, fake))
        assertEquals(listOf(one), display.navigationRequest("focus window $id")!!.matches)
        assertEquals(listOf(fake), display.navigationRequest("focus $id")!!.matches)
        assertTrue(display.copy(windows = listOf(fake)).navigationRequest("float window $id")!!.matches.isEmpty())
        assertFalse(incompleteWindowReference("focus window $id"))
        assertFalse(incompleteWindowReference("move window $id 1px left"))
        assertTrue(incompleteWindowReference("move window $id"))
        assertNull(display.navigationRequest("write a test for window $id"))
        assertFalse(incompleteWindowReference("write a test for window $id"))
        assertEquals(listOf(one), display.targets(parseWindowCommand("move window $id 1px left")!!.target))
    }

    @Test fun duplicatePrefixesRequireAChoiceEvenAcrossProjects() {
        val duplicate = files.copy(id = "11111111-2222-2222-2222-222222222222")
        val display = state.copy(windows = listOf(one, duplicate))
        assertEquals(listOf(one, duplicate), display.navigationRequest("minimize window 11111111")!!.matches)
        assertEquals(listOf(one, duplicate), display.targets("window 11111111"))
        val minimized = display.copy(windows = listOf(one, duplicate.copy(ui = mapOf("min" to "1"))))
        assertTrue(minimized.targets("window 11111111").isEmpty())
        assertEquals(2, minimized.navigationRequest("restore window 11111111")!!.matches.size)
        assertEquals(listOf(one), minimized.targets("window ${one.id}"))
    }

    @Test fun clippedWindowIdsStayInTheComposerWithoutCapturingCodingRequests() {
        val uuid = one.id
        for (text in listOf("store window 8728f6fd-0265-42", "restore window 8728f6fd-",
            "focus the window 8728f6fd-0265", "move window $uuid", "window $uuid", "ore window $uuid")) {
            assertTrue(text, incompleteWindowReference(text))
        }
        for (text in listOf("restore window $uuid", "move window $uuid 1px right",
            "focus the window $uuid", "explain window 8728f6fd-0265-42", "restore deleted files",
            "write a test for window $uuid", "move this window one pixel right")) {
            assertFalse(text, incompleteWindowReference(text))
        }
    }

    @Test fun distinguishNamesIdsAndMinimizedWindows() {
        assertEquals(listOf(one, two), state.navigationRequest("Focus Codex")!!.matches)
        assertEquals(listOf(two), state.navigationRequest("please restore the Codex 2 window.")!!.matches)
        assertEquals(listOf(one), state.navigationRequest("focus window ${one.id}")!!.matches)
        assertEquals(listOf(files), state.navigationRequest("switch to files")!!.matches)
        assertEquals(listOf(files), state.navigationRequest("bring Notes to the front")!!.matches)
        assertEquals(NavigationRequest(WindowAction.Minimize, listOf(one)), state.navigationRequest("Minimise this window"))
        assertEquals(emptyList<ShellWindow>(), state.navigationRequest("Focus Terminal")!!.matches)
    }

    @Test fun unrelatedInstructionsStillReachExistingHandlers() {
        listOf("minimize all", "focus on the build", "restore deleted files", "switch to dark mode",
            "bring the files", "minimize the memory footprint", "focus Codex and run tests").forEach {
            assertNull(it, state.navigationRequest(it))
        }
    }

    @Test fun minimizeAndRestoreNeverCloseOrLaunch() {
        val minimized = state.navigateWindow(one.id, WindowAction.Minimize, "a")
        assertEquals(files.id, minimized.activeId)
        assertSame(minimized, minimized.navigateWindow(one.id, WindowAction.Minimize))
        val restored = minimized.navigateWindow(one.id, WindowAction.Restore, "a")
        assertEquals(one, restored.activeWindow)
        assertEquals(state.windows, restored.windows)
        assertSame(restored, restored.navigateWindow(one.id, WindowAction.Focus))
        assertEquals(state.jobs, restored.jobs)
        assertThrows(IllegalArgumentException::class.java) {
            state.closeWindows(setOf(one.id)).navigateWindow(one.id, WindowAction.Restore)
        }
        assertThrows(IllegalArgumentException::class.java) { state.navigateWindow(files.id, WindowAction.Focus, "a") }
        assertThrows(IllegalArgumentException::class.java) { state.navigateWindow("Codex", WindowAction.Focus, "a") }
    }

    @Test fun splitNavigationIsAtomicAndScoped() {
        val pair = state.copy(windows = listOf(one, two).map { it.copy(ui = it.ui + ("group" to "pair")) } + files)
        val minimized = pair.navigateWindow(one.id, WindowAction.Minimize, "a")
        assertEquals(files, minimized.activeWindow)
        assertEquals(2, minimized.windows.count { it.ui["min"] == "1" })
        assertEquals(1L, minimized.navigationVersion)
        val focused = minimized.navigateWindow(two.id, WindowAction.Focus, "a")
        assertEquals(listOf(two.id, one.id, files.id), focused.windows.map { it.id })
        assertTrue(focused.windows.none { it.ui["min"] == "1" })
        val mixed = pair.updateWindow(one.id) { it.copy(projectId = "other") }
        for (action in WindowAction.entries) assertThrows(IllegalArgumentException::class.java) {
            mixed.navigateWindow(two.id, action, "a")
        }
    }

    @Test fun reviewedVoiceAndTypedModesUseTheSameChooser() {
        val drafts = AssistantDrafts(androidx.compose.runtime.mutableStateOf(""))
        val text = "Orion, please float Codex."
        assertSame(VoiceDecision.Opened, drafts.review(text, DraftDestination("Codex", null, "", ""), null) { true })
        val choice = state.navigationRequest(drafts.current.value)!!
        assertEquals(state.navigationRequest("float Codex"), choice)
        assertEquals(listOf(one, two), choice.matches)
        assertEquals(one.id, state.activeId)
        assertEquals("1", two.ui["min"])
        assertFalse(two.sameTarget(two.copy(ui = two.ui + ("mode" to "max"))))
        assertFalse(two.sameTarget(two.copy(projectId = "b")))
        val floated = state.navigateWindow(two.id, choice.action)
        assertEquals(two.id, floated.activeId)
        assertEquals(two.ui - "min" + ("mode" to "float"), floated.activeWindow!!.ui)
        assertEquals(state.jobs, floated.jobs)
    }

    @Test fun modeChangesKeepBoundsAndRejectPairsAndForeignTargets() {
        val saved = one.copy(ui = one.ui + mapOf("mode" to "float", "x" to "82", "y" to "15"))
        val initial = state.copy(windows = listOf(saved, files))
        val request = initial.navigationRequest("maximise this window")!!
        assertEquals(listOf(saved), request.matches)
        val full = initial.navigateWindow(saved.id, request.action)
        assertEquals(saved.ui + ("mode" to "max"), full.activeWindow!!.ui)
        assertEquals(saved, full.navigateWindow(saved.id, WindowAction.Float).activeWindow)
        val paired = state.copy(windows = listOf(one, files).map { it.copy(ui = it.ui + ("group" to "split")) })
        for (action in listOf(WindowAction.Maximize, WindowAction.Float)) {
            assertThrows(IllegalArgumentException::class.java) { paired.navigateWindow(one.id, action) }
            assertThrows(IllegalArgumentException::class.java) { state.navigateWindow(one.id, action, "b") }
        }
        assertTrue(incompleteWindowReference("float window 8728f6fd-0265"))
        assertTrue(state.navigationRequest("maximize window Unknown")!!.matches.isEmpty())
        assertNull(state.navigationRequest("maximize throughput"))
        assertNull(state.navigationRequest("float a number"))
    }

    @Test fun projectHintsAlwaysRequireAChoiceEvenForOneMatch() {
        val preview = files.copy(title = "Preview · Orbit demo", type = WindowType.Preview)
        val shell = state.copy(windows = listOf(preview, one))
        val hint = shell.navigationRequest("float Orbit")!!
        assertTrue(hint.partial)
        assertEquals(listOf(preview), hint.matches)
        assertFalse(shell.navigationRequest("float preview")!!.partial)
        assertTrue(shell.navigationRequest("maximize this preview")!!.matches.isEmpty())
        val fake = preview.copy(title = "Preview · " + one.id)
        assertTrue(shell.copy(windows = listOf(fake)).navigationRequest("float window " + one.id)!!.matches.isEmpty())
    }
}
