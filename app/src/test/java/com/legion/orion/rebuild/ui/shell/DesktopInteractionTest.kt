package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import org.junit.Assert.*
import org.junit.Test

class DesktopInteractionTest {
    @Test fun gitPreviewRequiresARealSnapshotAndIgnoresTheBranchHeader() {
        assertFalse(gitPreview(null).clean)
        assertFalse(gitPreview("").clean)
        assertFalse(gitPreview("fatal: unavailable").clean)
        assertTrue(gitPreview("## main...origin/main").clean)
        val dirty = gitPreview("## main\n M test.txt")
        assertEquals("1 changed file", dirty.label)
        assertEquals(listOf(" M test.txt"), dirty.files)
    }

    @Test fun onlyPassiveWindowsCanStayWarm() {
        val picker = ShellWindow("test", WindowType.Agent, null, "Picker", ui = mapOf("min" to "1"))
        assertTrue(picker.passiveScreen())
        assertTrue(picker.copy(type = WindowType.Settings).passiveScreen())
        assertFalse(picker.copy(open = false).passiveScreen())
        assertFalse(picker.copy(projectId = "project").passiveScreen())
        for (entry in listOf("askOrion" to "1", "jobId" to "1", "view" to "chat",
                "group" to "2", "mode" to "left", "mode" to "float")) {
            assertFalse(picker.copy(ui = picker.ui + entry).passiveScreen())
        }
        WindowType.entries.filterNot { it in listOf(WindowType.Agent, WindowType.Settings) }
            .forEach { assertFalse(picker.copy(type = it).passiveScreen()) }
    }

    @Test fun directChatChecksWorkspaceProviderAndOwnership() {
        val local = ShellWindow("1", WindowType.Agent, "dir:Projects/Orion Assistant", "Orion",
            ui = mapOf("provider" to "Codex", "askOrion" to "1", "view" to "chat", ORION_THREAD to "1"))
        assertTrue(local.directChat("Codex"))
        assertFalse(local.directChat("Claude"))
        assertFalse(local.copy(projectId = "drive").directChat("Codex"))
        assertFalse(local.copy(ui = local.ui - ORION_THREAD).directChat("Codex"))
        assertFalse(local.copy(ui = local.ui + ("view" to "terminal")).directChat("Codex"))
        assertFalse(local.copy(open = false).directChat("Codex"))
    }

    @Test fun compactConversationExcludesReasoningQueueAndRawToolOutput() {
        val user = com.legion.orion.rebuild.ui.UserMessage("1", "Hi")
        val reply = com.legion.orion.rebuild.ui.AgentText("2", "Hello", thought = false)
        val messages = listOf(user, user.copy(queued = true), reply.copy(thought = true),
            com.legion.orion.rebuild.ui.ToolItem("3", "Build", "shell", "done", output = "raw"), reply)
        assertEquals(listOf(reply, user), messages.conversationLines())
    }

    @Test fun micMeterUsesOnlyCompleteSamplesInTheCurrentRead() {
        assertEquals(0f, micLevel(byteArrayOf(0, 0, 0, -128), 2), 0f)
        assertEquals(0f, micLevel(byteArrayOf(-1), 1), 0f)
        assertEquals(1f, micLevel(byteArrayOf(0, -128), 2), 0f)
        assertEquals(.5f, micLevel(byteArrayOf(0, 32), 2), .001f)
    }
}
