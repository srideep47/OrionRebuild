package com.legion.orion.rebuild.ui

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class AgentChatGroupingTest {

    @Test
    fun buildChatDisplayBlocks_enclosesToolsAndThoughtsBetweenMessages() {
        val items = listOf(
            UserMessage("u1", "Fix the navbar"),
            AgentText("t1", "Inspecting files", thought = true),
            ToolItem("tool1", "Read Header.kt", "read", "completed", detail = "src/Header.kt"),
            ToolItem(
                "tool2",
                "Edit Header.kt",
                "edit",
                "completed",
                detail = "src/Header.kt",
                added = 12,
                removed = 4,
            ),
            AgentText("r1", "Updated the navbar.", thought = false),
        )
        val blocks = buildChatDisplayBlocks(items, working = false)
        assertEquals(3, blocks.size)
        assertTrue(blocks[0] is SingleDisplayBlock)
        val group = blocks[1] as ActivityGroupBlock
        assertEquals(3, group.items.size)
        assertFalse(group.active)
        assertTrue(blocks[2] is SingleDisplayBlock)
        val summary = summarizeActivityGroup(group.items, active = false, stoppedReason = "completed")
        assertTrue(summary, summary.contains("Edited 1 file"))
        assertTrue(summary, summary.contains("+12 −4"))
    }

    @Test
    fun buildChatDisplayBlocks_marksTrailingGroupActiveWhileWorking() {
        val items = listOf(
            UserMessage("u1", "Take screenshot"),
            ToolItem(
                "tool1",
                "Run orionctl screenshot",
                "execute",
                "pending",
                output = "Saved .orion/screenshots/preview-123.png",
            ),
        )
        val workingBlocks = buildChatDisplayBlocks(items, working = true)
        assertEquals(2, workingBlocks.size)
        val activeGroup = workingBlocks[1] as ActivityGroupBlock
        assertTrue(activeGroup.active)
        assertEquals(listOf(".orion/screenshots/preview-123.png"), extractToolImageTargets(activeGroup.items))

        val stoppedBlocks = buildChatDisplayBlocks(items, working = false)
        val stoppedGroup = stoppedBlocks[1] as ActivityGroupBlock
        assertFalse(stoppedGroup.active)
        val stoppedSummary = summarizeActivityGroup(stoppedGroup.items, active = false, stoppedReason = "stopped")
        assertTrue(stoppedSummary.startsWith("Stopped"))
    }

    @Test
    fun editingAnEarlierApprovalRemainsImmediateDuringAStream() {
        val approval = PermissionItem("p1", "Run tests", listOf(PermissionOption("allow", "Allow", "allow_once")))
        val message = UserMessage("u1", "Build the app")
        val partialReply = AgentText("a1", "Done", thought = false)
        val running = AgentChatState(Agent.Antigravity, working = true, items = listOf(message, approval, partialReply))
        val nextReply = partialReply.copy(text = "Done with tests")

        assertTrue(running.isStreamingTextUpdate(running.copy(items = listOf(message, approval, nextReply))))
        assertFalse(running.isStreamingTextUpdate(running.copy(items = listOf(message, approval.copy(chosen = "allow"), nextReply))))
        assertFalse(running.isStreamingTextUpdate(running.copy(working = false, items = listOf(message, approval, nextReply))))
    }

    @Test
    fun separatingCompletedTurnsPreservesTimelineOrderAndActivity() {
        val previous = listOf(UserMessage("u1", "Analyze"), PlanItem("p1", listOf("Inspect" to "completed")))
        val current = listOf(UserMessage("u2", "Fix"), ToolItem("t2", "Edit", "edit", "pending"))
        val earlierBlocks = buildChatDisplayBlocks(previous, working = true, activateTrailing = false)
        val currentBlocks = buildChatDisplayBlocks(current, working = true)

        assertEquals(buildChatDisplayBlocks(previous + current, working = true), chatSlices(earlierBlocks, currentBlocks))
    }

    @Test
    fun transcriptStore_preservesFullChatHistoryIncludingToolsAndApprovals() {
        val dir = Files.createTempDirectory("orion-transcript-test").toFile()
        try {
            val store = testTranscriptStore(dir)
            val items = listOf(
                UserMessage("u1", "Fix the build"),
                AgentText("t1", "Checking Gradle file", thought = true),
                ToolItem("tool1", "Read build.gradle.kts", "read", "completed", detail = "app/build.gradle.kts"),
                PermissionItem(
                    key = "perm1",
                    title = "Run gradle test",
                    options = listOf(PermissionOption("allow", "Allow once", "allow_once")),
                    chosen = "allow",
                    detail = "./gradlew test",
                ),
                PlanItem("plan1", listOf("Fix error" to "completed", "Verify build" to "completed")),
                AgentText("r1", "Fixed and verified.", thought = false),
            )
            store.save("win-1", items)
            val loaded = store.read("win-1")
            assertEquals(items.size, loaded.size)
            assertTrue(loaded[0] is UserMessage)
            assertTrue(loaded[1] is AgentText && (loaded[1] as AgentText).thought)
            assertTrue(loaded[2] is ToolItem)
            assertEquals("allow", (loaded[3] as PermissionItem).chosen)
            assertTrue(loaded[4] is PlanItem)
            assertEquals("Fixed and verified.", (loaded[5] as AgentText).text)
        } finally {
            dir.deleteRecursively()
        }
    }
}
