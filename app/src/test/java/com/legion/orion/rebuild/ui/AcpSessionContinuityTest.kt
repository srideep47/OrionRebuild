package com.legion.orion.rebuild.ui

import java.io.ByteArrayOutputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.time.Instant
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AcpSessionContinuityTest {
    private val workspace = "/workspaces/stevie"

    @Test fun resumesExactSessionAndReplacesCachedPreviewWithProviderReplay() = runBlocking {
        val session = "test-session"
        val cli = AcpProcess { request ->
            when (request.getString("method")) {
                "initialize" -> listOf(result(request))
                "session/load" -> {
                    val params = request.getJSONObject("params")
                    assertEquals(session, params.getString("sessionId"))
                    assertEquals(workspace, params.getString("cwd"))
                    listOf(
                        chunk(session, "user_message_chunk", "Run ", promptIndex = 1),
                        chunk(session, "user_message_chunk", "the app", promptIndex = 1),
                        chunk(session, "user_message_chunk", "Internal event", hidden = true),
                        chunk(session, "user_message_chunk", "Use the test profile.", promptIndex = 2),
                        chunk("other-session", "agent_message_chunk", "Unrelated output"),
                        chunk(session, "agent_message_chunk", "The app is running."),
                        result(request),
                    )
                }
                else -> error("Unexpected request: $request")
            }
        }
        val ids = CopyOnWriteArrayList<String>()
        val chat = AcpChat(Agent.Grok, this, workspace, { cli }, events = null,
            initialItems = listOf(UserMessage("cached", "Run the app")),
            resumeSessionId = session, onSessionId = { ids.add(it) })
        try {
            withTimeout(5_000) { chat.start().join() }
            val state = chat.state.value
            assertTrue(state.items.toString(), state.connected)
            assertEquals(listOf(session), ids.toList())
            assertEquals(listOf("Run the app", "Use the test profile."), state.items.filterIsInstance<UserMessage>().map { it.text })
            assertEquals(listOf("The app is running."), state.items.filterIsInstance<AgentText>().map { it.text })
        } finally {
            chat.close()
        }
    }

    @Test fun missingProviderSessionLeavesCachedMessagesReadable() = runBlocking {
        val cli = AcpProcess { request ->
            when (request.getString("method")) {
                "initialize" -> listOf(result(request))
                "session/load" -> listOf(JSONObject().put("jsonrpc", "2.0").put("id", request.getInt("id"))
                    .put("error", JSONObject().put("message", "Conversation not found")))
                else -> error("Unexpected request: $request")
            }
        }
        val cached = UserMessage("cached", "Saved prompt")
        val chat = AcpChat(Agent.Antigravity, this, workspace, { cli }, events = null, initialItems = listOf(cached),
            resumeSessionId = "deleted-session", onSessionId = { error("must only identify a successful session") })
        try {
            withTimeout(5_000) { chat.start().join() }
            val state = chat.state.value
            assertTrue(state.ended)
            assertEquals(listOf(cached), state.items.filterIsInstance<UserMessage>())
            assertEquals("Conversation not found", state.items.filterIsInstance<ChatNotice>().single().text)
        } finally {
            chat.close()
        }
    }

    @Test fun listsPagedConversationHistoryForTheSelectedFolder() = runBlocking {
        val cli = AcpProcess { request ->
            when (request.getString("method")) {
                "initialize" -> listOf(result(request, JSONObject("""
                    {"agentCapabilities":{"sessionCapabilities":{"list":{}}}}
                """)))
                "session/list" -> {
                    val params = request.getJSONObject("params")
                    assertEquals(workspace, params.getString("cwd"))
                    if (!params.has("cursor")) {
                        listOf(result(request, JSONObject().put("nextCursor", "page-2")
                            .put("sessions", JSONArray().put(entry("a", workspace, "First", "2026-12-08T00:00:00Z"))
                                .put(entry("other", "/workspaces/other", "Other Project", "2026-12-09T09:00:00Z")))))
                    } else {
                        assertEquals("page-2", params.getString("cursor"))
                        listOf(result(request, JSONObject().put("sessions", JSONArray()
                            .put(entry("b", workspace, "Second", "2026-12-09T00:00:00Z")))))
                    }
                }
                else -> error("Unexpected request: $request")
            }
        }
        val sessions = withTimeout(5_000) { listAcpSessions(Agent.Antigravity, workspace) { cli } }
        assertEquals(listOf(
            AgentConversation("b", "Second", Instant.parse("2026-12-09T00:00:00Z").toEpochMilli()),
            AgentConversation("a", "First", Instant.parse("2026-12-08T00:00:00Z").toEpochMilli()),
        ), sessions)
    }

    private fun entry(id: String, cwd: String, title: String, time: String) = JSONObject().put("sessionId", id)
        .put("cwd", cwd).put("title", title).put("updatedAt", time)

    private fun result(request: JSONObject, body: JSONObject = JSONObject()) = JSONObject().put("jsonrpc", "2.0")
        .put("id", request.getInt("id")).put("result", body)

    private fun chunk(session: String, kind: String, text: String, promptIndex: Int? = null, hidden: Boolean = false): JSONObject {
        val content = JSONObject().put("type", "text").put("text", text)
        val update = JSONObject().put("sessionUpdate", kind).put("content", content)
        val meta = JSONObject().put("hideFromScrollback", hidden)
        promptIndex?.let { meta.put("promptIndex", it) }
        update.put("_meta", meta)
        return JSONObject().put("jsonrpc", "2.0").put("method", "session/update")
            .put("params", JSONObject().put("sessionId", session).put("update", update))
    }

    private class AcpProcess(respond: (JSONObject) -> List<JSONObject>) : Process() {
        private val stdout = PipedInputStream(16_384)
        private val server = PipedOutputStream(stdout)
        private val stdin = object : ByteArrayOutputStream() {
            override fun flush() {
                val input = toString("UTF-8")
                reset()
                for (line in input.lineSequence().filter(String::isNotBlank)) {
                    for (message in respond(JSONObject(line))) {
                        server.write((message.toString() + "\n").toByteArray())
                    }
                }
                server.flush()
            }
        }

        override fun getInputStream() = stdout
        override fun getErrorStream() = byteArrayOf().inputStream()
        override fun getOutputStream() = stdin
        override fun waitFor() = 0
        override fun exitValue() = 0
        override fun destroy() = server.close()
    }
}
