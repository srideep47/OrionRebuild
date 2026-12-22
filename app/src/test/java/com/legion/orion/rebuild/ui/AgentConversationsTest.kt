package com.legion.orion.rebuild.ui

import java.io.File
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class AgentConversationsTest {
    @get:Rule val temporary = TemporaryFolder()

    private val session = "01959422-8100-74d4-b596-1aa0177e026e"
    private val fresh = "09959422-8100-74d4-b596-1aa0177e026e"

    @Test fun producesExactProviderResumeCommands() {
        assertEquals(listOf("resume", session), Agent.Codex.terminalConversationArgs(session, null))
        assertEquals(listOf("--resume", session), Agent.Claude.terminalConversationArgs(session, fresh))
        assertEquals(listOf("--session-id", fresh), Agent.Grok.terminalConversationArgs(null, fresh))
        assertEquals(listOf("--conversation=42"), Agent.Antigravity.terminalConversationArgs("42", null))
        assertEquals(emptyList<String>(), Agent.Antigravity.terminalConversationArgs("--help", null))
    }

    @Test fun readsCodexResumeHintAfterSplitPtyWrites() {
        val hint = AgentTerminalResumeHint(Agent.Codex)
        hint.accept(ByteArray(9000) { 'a'.code.toByte() })
        hint.accept("\r\n\u001b[1mTo continue this session, run:\u001b[0m\r\n  codex res".toByteArray())
        hint.accept("ume $session\r\n".toByteArray())
        assertEquals(session, hint.conversationId())
    }

    @Test fun rejectsIncidentalTerminalTextAndUnsafeIds() {
        val hint = AgentTerminalResumeHint(Agent.Grok)
        hint.accept("Coding agent mentioned grok --resume $session\r\n".toByteArray())
        assertNull(hint.conversationId())
        hint.accept("Resume this session with:\r\n  grok --resume --help\r\n".toByteArray())
        assertNull(hint.conversationId())
        hint.accept("Resume this session with:\r\n  grok --minimal --resume $session\r\n".toByteArray())
        assertEquals(session, hint.conversationId())
    }

    @Test fun readsOnlyClaudeMessagesInTheExactProject() {
        val projects = temporary.newFolder("projects")
        val workspace = "/root/Projects/my work"
        val other = "/root/Projects/my-work"
        val encoded = File(projects, "-root-Projects-my-work").apply { mkdir() }
        File(encoded, "$session.jsonl").writeText(listOf(
            frame(workspace, "user", "u1", "Run the local app"),
            frame(workspace, "assistant", "a1", "The server is listening."),
            frame(workspace, "assistant", "s1", "Subagent output", sidechain = true),
        ).joinToString("\n"))
        File(encoded, "$fresh.jsonl").writeText(frame(other, "user", "other", "Unrelated project"))
        val history = ClaudeConversationHistory(projects)
        assertEquals(listOf(session), history.list(workspace).map { it.id })
        assertEquals(listOf("Run the local app"), history.list(workspace).map { it.title })
        assertEquals(listOf(UserMessage("u1", "Run the local app"), AgentText("a1", "The server is listening.", false)),
            history.messages(workspace, session))
        assertEquals(emptyList<ChatItem>(), history.messages(workspace, fresh))
    }

    private fun frame(cwd: String, role: String, key: String, text: String, sidechain: Boolean = false): String =
        JSONObject().put("cwd", cwd).put("type", role).put("uuid", key).put("isSidechain", sidechain)
            .put("message", JSONObject().put("content", text)).toString()
}
