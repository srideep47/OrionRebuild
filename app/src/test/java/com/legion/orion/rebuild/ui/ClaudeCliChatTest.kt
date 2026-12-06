package com.legion.orion.rebuild.ui

import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class ClaudeCliChatTest {
    private class Server : Process() {
        private val stdout = PipedInputStream(32_768)
        private val toClient = PipedOutputStream(stdout)
        private val stdin = PipedInputStream(32_768)
        private val fromClient = PipedOutputStream(stdin)
        private val frames = LinkedBlockingQueue<JSONObject>()
        init {
            Thread({
                runCatching { stdin.bufferedReader().forEachLine { frames.put(JSONObject(it)) } }
            }, "claude-test-input").apply { isDaemon = true }.start()
        }
        fun frame(): JSONObject = checkNotNull(frames.poll(4, TimeUnit.SECONDS)) { "Expected CLI input" }
        fun emit(json: String) { toClient.write((json + "\n").toByteArray()); toClient.flush() }
        override fun getOutputStream() = fromClient
        override fun getInputStream() = stdout
        override fun getErrorStream() = byteArrayOf().inputStream()
        override fun waitFor() = 0
        override fun exitValue() = 0
        override fun destroy() { toClient.close(); fromClient.close() }
    }

    @Test fun authErrorExplainsAvailableSignInRoutesAndOtherFailuresKeepProviderText() = runBlocking {
        val server = Server()
        val events = object : ChatEvents {
            override fun turnStarted(summary: String) = Unit
            override fun turnEnded(summary: String, failed: Boolean) = Unit
            override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) = Unit
            override fun permissionSettled() = Unit
        }
        val chat = ClaudeCliChat(CoroutineScope(Dispatchers.IO), { args ->
            assertFalse("--model" in args)
            server
        }, events, Agent.Claude.sessionOptions("com.legion.orion.rebuild"))
        try {
            val launch = chat.start()
            val init = server.frame().getString("request_id")
            server.emit("""{"type":"control_response","response":{"request_id":"$init","subtype":"success","response":{}}}""")
            withTimeout(4_000) { launch.join() }
            for (message in listOf("Not logged in · Please run /login", "Rate limit exceeded")) {
                chat.send("Check connection")
                server.frame()
                server.emit("""{"type":"assistant","message":{"id":"m","content":[{"type":"text","text":"$message"}]}}""")
                server.emit("""{"type":"result","subtype":"success","is_error":true,"result":"$message"}""")
                withTimeout(4_000) { chat.state.first { !it.working } }
            }
            val items = chat.state.value.items
            val notices = items.filterIsInstance<ChatNotice>()
            assertEquals(2, notices.size)
            assertTrue(notices.all { it.error })
            assertTrue(notices.first().text.contains("API key"))
            assertTrue(notices.first().text.contains("Official apps or Terminal"))
            assertEquals("Rate limit exceeded", notices.last().text)
            assertTrue(items.none { it is AgentText })
        } finally { chat.close() }
    }

    @Test fun streamsQueuedTurnsAndHonorsOneTimeApprovalAndStop() = runBlocking {
        val server = Server()
        val approvals = LinkedBlockingQueue<() -> Unit>()
        val events = object : ChatEvents {
            override fun turnStarted(summary: String) = Unit
            override fun turnEnded(summary: String, failed: Boolean) = Unit
            override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) { approvals.add(allow) }
            override fun permissionSettled() = Unit
        }
        val chat = ClaudeCliChat(CoroutineScope(Dispatchers.IO), { args ->
            assertTrue("--bare" in args)
            assertEquals(listOf("--model", "haiku"), args.takeLast(2))
            assertEquals(1, args.count { it == "--model" })
            assertEquals("default", args[args.indexOf("--permission-mode") + 1])
            assertEquals("stdio", args[args.indexOf("--permission-prompt-tool") + 1])
            server
        }, events, Agent.Claude.sessionOptions("com.legion.orion.rebuild.honorqa"))
        try {
            val launch = chat.start()
            chat.send("first")
            val init = server.frame()
            assertEquals("initialize", init.getJSONObject("request").getString("subtype"))
            server.emit("""{"type":"control_response","response":{"request_id":"${init.getString("request_id")}","subtype":"success","response":{}}}""")
            withTimeout(4_000) { launch.join() }
            assertEquals("first", server.frame().getJSONObject("message").getString("content"))
            chat.send("second")
            server.emit("""{"type":"stream_event","event":{"type":"message_start","message":{"id":"m1"}}}""")
            server.emit("""{"type":"stream_event","event":{"type":"content_block_delta","index":0,"delta":{"type":"text_delta","text":"Hello"}}}""")
            server.emit("""{"type":"assistant","message":{"id":"m1","content":[{"type":"text","text":"Hello"},{"type":"tool_use","id":"a","name":"Write","input":{"file_path":"a.txt"}}]}}""")
            server.emit("""{"type":"stream_event","event":{"type":"content_block_delta","index":2,"delta":{"type":"text_delta","text":"Second"}}}""")
            server.emit("""{"type":"assistant","uuid":"second-frame","message":{"id":"m1","content":[{"type":"text","text":"Second part"}]}}""")
            fun approval(id: String) = """{"type":"control_request","request_id":"$id","request":{"subtype":"can_use_tool","tool_name":"Write","input":{"file_path":"$id.txt","content":"hello"}}}"""
            server.emit(approval("a"))
            server.emit(approval("b"))
            val firstAllow = checkNotNull(approvals.poll(4, TimeUnit.SECONDS))
            val two = withTimeout(4_000) { chat.state.first { it.items.filterIsInstance<PermissionItem>().size == 2 } }
            assertEquals(listOf("Hello", "Second part"), two.items.filterIsInstance<AgentText>().map { it.text })
            // Resolve the second card directly. The first Home approval must still target the first request.
            chat.choose("permission-b", "deny")
            val denied = server.frame().getJSONObject("response")
            assertEquals("b", denied.getString("request_id"))
            assertEquals("deny", denied.getJSONObject("response").getString("behavior"))
            firstAllow()
            val allowed = server.frame().getJSONObject("response")
            assertEquals("a", allowed.getString("request_id"))
            assertEquals("a.txt", allowed.getJSONObject("response").getJSONObject("updatedInput").getString("file_path"))
            assertFalse(allowed.getJSONObject("response").has("updatedPermissions"))
            server.emit("""{"type":"user","message":{"role":"user","content":[{"type":"tool_result","tool_use_id":"a","content":"done"}]}}""")
            server.emit("""{"type":"result","is_error":false,"subtype":"success","result":"Hello"}""")
            assertEquals("second", server.frame().getJSONObject("message").getString("content"))
            assertEquals("completed", chat.state.value.items.filterIsInstance<ToolItem>().single().status)
            chat.send("third")
            server.emit(approval("c"))
            withTimeout(4_000) { chat.state.first { s -> s.items.any { it.key == "permission-c" } } }
            chat.cancel()
            assertEquals("deny", server.frame().getJSONObject("response").getJSONObject("response").getString("behavior"))
            assertEquals("interrupt", server.frame().getJSONObject("request").getString("subtype"))
            server.emit("""{"type":"result","subtype":"error_during_execution","is_error":true}""")
            val done = withTimeout(4_000) { chat.state.first { !it.working } }
            assertTrue(done.items.filterIsInstance<ChatNotice>().any { it.text == "Stopped" })
            assertEquals(listOf("first","second"), done.items.filterIsInstance<UserMessage>().map { it.text })
            assertTrue(done.connected)

            chat.setOption("permissions", "bypassPermissions")
            val permReq = server.frame()
            assertEquals("set_permission_mode", permReq.getJSONObject("request").getString("subtype"))
            assertEquals("bypassPermissions", permReq.getJSONObject("request").getString("mode"))
            server.emit("""{"type":"control_response","response":{"request_id":"${permReq.getString("request_id")}","subtype":"success","response":{}}}""")
            withTimeout(4_000) { chat.state.first { !it.configuring } }

            chat.send("auto turn")
            server.frame()
            server.emit("""{"type":"control_request","request_id":"auto1","request":{"subtype":"can_use_tool","tool_name":"Bash","input":{"command":"ls"}}}""")
            val autoResp = server.frame().getJSONObject("response")
            assertEquals("auto1", autoResp.getString("request_id"))
            assertEquals("allow", autoResp.getJSONObject("response").getString("behavior"))
            assertTrue(chat.state.value.items.filterIsInstance<PermissionItem>().none { it.key == "permission-auto1" })
        } finally { chat.close() }
    }
}
