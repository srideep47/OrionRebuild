package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import java.net.ServerSocket
import java.net.InetAddress
import kotlin.concurrent.thread
import java.util.concurrent.CopyOnWriteArrayList
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder

class CustomModelTest {
    @get:Rule val tmp = TemporaryFolder()
    private val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    private val config = CustomAgentConfig("http://127.0.0.1:" + server.localPort + "/v1", "test", "fake")
    private val requests = CopyOnWriteArrayList<JSONObject>()
    private fun serve(vararg responses: String) {
        thread(isDaemon = true) {
            for (response in responses) {
                val socket = try { server.accept() } catch (_: java.net.SocketException) { return@thread }
                socket.use {
                    it.soTimeout = 3000
                    val input = it.getInputStream().buffered()
                    fun line() = buildString {
                        while (true) {
                            val b = input.read()
                            check(b >= 0)
                            if (b == 10) break
                            if (b != 13) append(b.toChar())
                        }
                    }
                    check(line().startsWith("POST /v1/chat/completions "))
                    val headers = generateSequence { line().ifEmpty { null } }.toList()
                    val size = headers.first { h -> h.startsWith("Content-Length:", true) }.substringAfter(':').trim().toInt()
                    val body = ByteArray(size)
                    java.io.DataInputStream(input).readFully(body)
                    requests.add(JSONObject(body.decodeToString()))
                    val type = if (response.startsWith("data:")) "text/event-stream" else "application/json"
                    val bytes = response.toByteArray()
                    val head = "HTTP/1.1 200 OK\r\nContent-Type: $type\r\nContent-Length: " + bytes.size + "\r\nConnection: close\r\n\r\n"
                    it.getOutputStream().write(head.toByteArray() + bytes)
                }
            }
        }
    }
    @After fun stop() = server.close()

    @Test fun checkpointFailureStopsBeforeHttp() = runBlocking {
        val session = CustomModelSession("safe", testTranscriptStore(tmp.root), null)
        session.restore()
        serve("""{"choices":[{"message":{"content":"unexpected"}}]}""")
        val failure = runCatching {
            session.turn(config, "hello", false, beforeRequest = { error("storage unavailable") })
        }.exceptionOrNull()
        assertEquals("storage unavailable", failure?.message)
        assertFalse(session.state.value.busy)
        assertTrue(session.state.value.items.isEmpty())
        assertTrue(requests.isEmpty())
    }

    @Test fun retriesOnlyTheLocalWriteAfterFinalReply() = runBlocking {
        var fail = true
        val history = AgentTranscriptStore(tmp.root, testBox) { temp, target ->
            if (fail) throw java.io.IOException()
            java.nio.file.Files.move(temp.toPath(), target.toPath())
        }
        val session = CustomModelSession("retry", history, null)
        session.restore()
        serve("""{"choices":[{"message":{"content":"done"}}]}""")
        session.turn(config, "hello", false)
        assertTrue(session.state.value.savePending)
        assertEquals("done", session.state.value.items.last().messageText())
        fail = false
        session.retrySave()
        assertFalse(session.state.value.savePending)
        assertEquals("done", history.read("retry").last().messageText())
        assertEquals(1, requests.size)
    }

    @Test fun failedRestoreCanBeRetriedWithoutStartingAnEmptyThread() = runBlocking {
        val file = tmp.newFolder("agent-transcripts").resolve("retry.json")
        file.writeText("[")
        val session = CustomModelSession("retry", testTranscriptStore(tmp.root), null)
        session.restore()
        assertFalse(session.state.value.loaded)
        assertNotNull(session.state.value.error)
        file.writeText("""[{"user":false,"text":"recovered"}]""")
        session.restore()
        assertTrue(session.state.value.loaded)
        assertNull(session.state.value.error)
        assertEquals("recovered", session.state.value.items.last().messageText())
    }

    @Test fun rejectsAmbiguousDestinations() {
        listOf("file:///path", "https://user@example.org", "http://example.org", "https://a.invalid?t=key").forEach {
            assertThrows(IllegalArgumentException::class.java) { CustomModelClient.endpoint(it) }
        }
    }

    @Test fun streamsAndRestoresWithoutResubmission() = runBlocking {
        serve("data: {\"choices\":[{\"delta\":{\"content\":\"test\"}}]}\n\ndata: {\"choices\":[{\"delta\":{\"content\":\" ok\"}}]}\n\ndata: [DONE]\n\n")
        val history = testTranscriptStore(tmp.root)
        val client = CustomModelSession("test", history, null)
        client.restore()
        client.turn(config, "hello", false)
        val restored = CustomModelSession("test", history, null)
        restored.restore()
        assertEquals(listOf("hello", "test ok"), restored.state.value.items.map { it.messageText() })
        assertEquals(1, requests.size)
        assertFalse(requests.single().has("tools"))
        assertFalse(requests.single().toString().contains("fake"))
    }

    @Test fun toolRequiresDecisionAndOnlyApprovedResultIsSent() = runBlocking {
        val call = """{"choices":[{"message":{"tool_calls":[{"id":"1","function":{"name":"orion_read_file","arguments":"{\"path\":\"note.txt\"}"}}]}}]}"""
        val answer = """{"choices":[{"message":{"content":"done"}}]}"""
        serve(call, answer, call, answer)
        tmp.newFile("note.txt").writeText("fixture-content")
        val operations = OrionWorkspaceTools(tmp.root) { error("No command expected") }
        val client = CustomModelSession("tools", testTranscriptStore(tmp.root), operations)
        client.restore()
        for (allow in listOf(false, true)) {
            val task = async { client.turn(config, "read", true) }
            val pending = withTimeout(3000) { client.state.first { it.pending != null } }
            assertFalse(requests.last().toString().contains("fixture-content"))
            client.respond(requireNotNull(pending.pending), allow)
            task.await()
            assertEquals(allow, requests.last().toString().contains("fixture-content"))
        }
    }

    @Test fun cancelWhilePendingDoesNotRunCommand() = runBlocking {
        serve("""{"choices":[{"message":{"tool_calls":[{"id":"1","function":{"name":"orion_run_command","arguments":"{\"argv\":[\"true\"]}"}}]}}]}""")
        val operations = OrionWorkspaceTools(tmp.root) { error("No command expected") }
        val client = CustomModelSession("cancel", testTranscriptStore(tmp.root), operations)
        client.restore()
        val task = launch { client.turn(config, "run", true) }
        withTimeout(3000) { client.state.first { it.pending != null } }
        task.cancelAndJoin()
        assertFalse(client.state.value.busy)
        assertNull(client.state.value.pending)
        assertEquals(1, requests.size)
    }
    @Test fun repeatedCallNeedsNewDecisionAndOriginalWorkspace() = runBlocking {
        val call = """{"choices":[{"message":{"tool_calls":[{"id":"same","function":{"name":"orion_write_file","arguments":"{\"path\":\"out.txt\",\"content\":\"test\"}"}}]}}]}"""
        serve(call, call)
        var current = true
        val tools = OrionWorkspaceTools(tmp.root) { error("unexpected command") }
        val client = CustomModelSession("scope", testTranscriptStore(tmp.root), tools) { current }
        client.restore()
        val first = launch { client.turn(config, "first", true) }
        val old = withTimeout(3000) { client.state.first { it.pending != null }.pending!! }
        val oldStop = requireNotNull(client.state.value.stopTarget)
        assertTrue(client.acceptsStop(oldStop))
        first.cancelAndJoin()
        assertFalse(client.acceptsStop(oldStop))
        assertEquals("first", client.state.value.retryPrompt)
        val second = async { runCatching { client.turn(config, "second", true) } }
        val fresh = withTimeout(3000) { client.state.first { it.pending != null }.pending!! }
        assertNotEquals(old, fresh)
        assertFalse(client.acceptsStop(oldStop))
        client.respond(old, true)
        current = false
        client.respond(fresh, true)
        assertTrue(second.await().exceptionOrNull()?.message.orEmpty().contains("Workspace changed"))
        assertFalse(tmp.root.resolve("out.txt").exists())
        assertEquals(2, requests.size)
        client.promptRestored("first")
        assertEquals("second", client.state.value.retryPrompt)
        client.promptRestored("second")
        assertNull(client.state.value.retryPrompt)
    }

    @Test fun truncatedStreamRetainsLastCompleteTurnAndFailedPrompt() = runBlocking {
        serve("""{"choices":[{"message":{"content":"saved"}}]}""",
            "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n")
        val history = testTranscriptStore(tmp.root)
        val client = CustomModelSession("resume", history, null)
        client.restore()
        client.turn(config, "initial", false)
        assertTrue(runCatching { client.turn(config, "next", false) }.isFailure)
        assertEquals("next", client.state.value.retryPrompt)
        assertEquals("", client.state.value.partial)
        assertEquals(listOf("initial", "saved"), history.read("resume").map { it.messageText() })
        assertEquals(2, requests.size)
    }
    @Test fun leavingWorkspaceClosesApprovalWithoutWaitingForTimeout() = runBlocking {
        serve("""{"choices":[{"message":{"tool_calls":[{"id":"1","function":{"name":"orion_read_file","arguments":"{}"}}]}}]}""")
        val owner = kotlinx.coroutines.flow.MutableStateFlow(true)
        val tools = OrionWorkspaceTools(tmp.root) { error("No command expected") }
        val client = CustomModelSession("scope", testTranscriptStore(tmp.root), tools, owner) { owner.value }
        client.restore()
        val task = async { runCatching { client.turn(config, "pending", true) } }
        val call = withTimeout(3000) { client.state.first { it.pending != null }.pending!! }
        owner.value = false
        assertTrue(withTimeout(3000) { task.await() }.isFailure)
        owner.value = true
        client.respond(call, true)
        assertEquals("pending", client.state.value.retryPrompt)
        assertNull(client.state.value.pending)
        assertFalse(client.state.value.busy)
        assertEquals(1, requests.size)
    }
    @Test fun stopOnlyMatchesOriginalRunningJob() {
        val target = ModelStop("turn", null)
        val job = com.legion.orion.rebuild.shell.ShellJob("first", "window", null,
            com.legion.orion.rebuild.shell.JobKind.Agent, "Test", "",
            com.legion.orion.rebuild.ui.theme.OrionJobState.Running, 1, 1,
            mapOf("provider" to "Orion", CUSTOM_TURN to "turn"))
        val next = job.copy(id = "next", details = job.details + (CUSTOM_TURN to "next"))
        assertEquals("first", target.jobId("window", listOf(next, job)))
        assertNull(target.jobId("window", listOf(next)))
        assertNull(target.jobId("other", listOf(job)))
        assertNull(target.jobId("window", listOf(job.copy(stopRequested = true))))
        assertNull(target.jobId("window", listOf(job, job.copy(id = "duplicate"))))
    }
    @Test fun reviewLeaseEndsOnTimeoutAndCancellation() = runBlocking {
        val call = """{"choices":[{"message":{"tool_calls":[{"id":"one","function":{"name":"orion_read_file","arguments":"{}"}}]}}]}"""
        serve(call, """{"choices":[{"message":{"content":"continued"}}]}""", call)
        val client = CustomModelSession("review", testTranscriptStore(tmp.root),
            OrionWorkspaceTools(tmp.root) { error("No command expected") })
        client.restore()
        var active = 0
        var finished = 0
        fun begin(): () -> Unit {
            active++
            return { active--; finished++ }
        }
        client.turn(config, "timeout", true, timeoutMs = 50, onReview = ::begin)
        assertEquals(0, active)
        assertEquals(1, finished)
        assertTrue(requests.last().toString().contains("did not authorize"))
        val task = launch { client.turn(config, "cancel", true, onReview = ::begin) }
        withTimeout(3000) { client.state.first { it.pending != null } }
        assertEquals(1, active)
        task.cancelAndJoin()
        assertEquals(0, active)
        assertEquals(2, finished)
        assertNull(client.state.value.pending)
    }
}
