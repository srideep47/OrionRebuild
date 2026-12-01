package com.legion.orion.rebuild.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test
import java.io.ByteArrayInputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch

class CodexAppChatTest {
    private class Peer : Process() {
        private val toApp = PipedInputStream(65_536)
        private val fromApp = PipedInputStream(65_536)
        private val upstream = PipedOutputStream(toApp)
        private val downstream = PipedOutputStream(fromApp)
        private val reader = fromApp.bufferedReader()
        private val stopped = CountDownLatch(1)
        override fun getInputStream() = toApp
        override fun getOutputStream() = downstream
        override fun getErrorStream() = ByteArrayInputStream(byteArrayOf())
        override fun exitValue() = if (stopped.count == 0L) 0 else throw IllegalThreadStateException()
        override fun waitFor(): Int { stopped.await(); return 0 }
        override fun destroy() { stopped.countDown(); upstream.close() }
        fun receive(method: String? = null): JSONObject {
            val msg = JSONObject(reader.readLine())
            if (method != null) assertEquals(method, msg.getString("method"))
            return msg
        }
        fun write(json: String) { upstream.write((json + "\n").toByteArray()); upstream.flush() }
        fun reply(request: JSONObject, result: String) = write("""{"id":${request.getInt("id")},"result":$result}""")
        fun connect() {
            reply(receive("initialize"), "{}")
            receive("initialized")
            reply(receive("model/list"), """{"data":[{"model":"gpt-6.1-terra"}]}""")
            val start = receive("thread/start")
            assertEquals("gpt-6.1-terra", start.getJSONObject("params").getString("model"))
            assertEquals("user", start.getJSONObject("params").getString("approvalsReviewer"))
            reply(start, """{"model":"gpt-6.1-terra","sandbox":{"type":"readOnly"},"thread":{"id":"local"}}""")
        }
        fun notify(method: String, params: String) = write("""{"method":"$method","params":$params}""")
    }

    private fun exercise(body: (Peer, CodexAppChat) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val peer = Peer()
        val events = object : ChatEvents {
            override fun turnStarted(summary: String) {}
            override fun turnEnded(summary: String, failed: Boolean) {}
            override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) {}
            override fun permissionSettled() {}
        }
        val chat = CodexAppChat(scope, "/workspaces/test", { peer }, events)
        try { chat.start(); body(peer, chat) } finally { chat.close(); scope.cancel() }
    }

    private fun awaitState(check: () -> Boolean) {
        val deadline = System.nanoTime() + 3_000_000_000L
        while (!check() && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue(check())
    }

    @Test(timeout = 8_000) fun deltasFinalTextAndQueuedTurnsKeepTheirIdentity() = exercise { peer, chat ->
        chat.send("First")
        peer.connect()
        val start = peer.receive("turn/start")
        assertEquals("First", start.getJSONObject("params").getJSONArray("input").getJSONObject(0).getString("text"))
        peer.reply(start, """{"turn":{"id":"t1"}}""")
        chat.send("Second")
        peer.notify("item/agentMessage/delta", """{"threadId":"other","turnId":"t1","itemId":"item0","delta":"unrelated"}""")
        peer.notify("item/agentMessage/delta", """{"threadId":"local","turnId":"t1","itemId":"item0","delta":"a"}""")
        peer.notify("item/completed", """{"threadId":"local","turnId":"t1","item":{"id":"item0","type":"agentMessage","text":"alpha"}}""")
        val firstDone = """{"threadId":"local","turn":{"id":"t1","status":"completed"}}"""
        peer.notify("turn/completed", firstDone)
        val second = peer.receive("turn/start")
        peer.notify("turn/completed", firstDone)
        peer.reply(second, """{"turn":{"id":"t2"}}""")
        peer.notify("item/agentMessage/delta", """{"threadId":"local","turnId":"t2","itemId":"item0","delta":"beta"}""")
        peer.notify("turn/completed", """{"threadId":"local","turn":{"id":"t2","status":"completed"}}""")
        awaitState { !chat.state.value.working && chat.state.value.items.filterIsInstance<AgentText>().size == 2 }
        assertEquals(listOf("First", "alpha", "Second", "beta"), chat.state.value.items.map { when(it) {
            is UserMessage -> it.text; is AgentText -> it.text; else -> error("Unexpected item")
        } })
    }

    @Test(timeout = 8_000) fun approvalsRequireExplicitChoiceAndStopUsesConfirmedTurn() = exercise { peer, chat ->
        peer.connect(); chat.send("Run a test")
        val start = peer.receive("turn/start")
        peer.reply(start, """{"turn":{"id":"t1"}}""")
        peer.write("""{"id":"ask","method":"item/commandExecution/requestApproval","params":{"threadId":"local","turnId":"t1","command":"pwd","cwd":"/workspaces/test"}}""")
        awaitState { chat.state.value.items.any { it is PermissionItem } }
        val card = chat.state.value.items.filterIsInstance<PermissionItem>().single()
        assertNull(card.chosen); assertTrue(card.title.contains("pwd"))
        chat.choose(card.key, "acceptForSession"); chat.choose(card.key, "decline")
        val answer = peer.receive()
        assertEquals("ask", answer.getString("id")); assertEquals("decline", answer.getJSONObject("result").getString("decision"))
        peer.write("""{"id":"broad","method":"item/permissions/requestApproval","params":{"threadId":"local","turnId":"t1","permissions":{"network":{"enabled":true}}}}""")
        val restricted = peer.receive().getJSONObject("result")
        assertEquals(0, restricted.getJSONObject("permissions").length()); assertEquals("turn", restricted.getString("scope"))
        chat.cancel()
        val stop = peer.receive("turn/interrupt")
        assertEquals("t1", stop.getJSONObject("params").getString("turnId")); peer.reply(stop,"{}")
        peer.notify("turn/completed", """{"threadId":"local","turn":{"id":"t1","status":"interrupted"}}""")
        awaitState { !chat.state.value.working }
        assertTrue(chat.state.value.connected); assertTrue(chat.state.value.items.filterIsInstance<ChatNotice>().any { it.text=="Stopped" })
    }

    @Test(timeout = 8_000) fun stoppingBeforeTurnAcknowledgmentDropsQueueAndProviderErrorsRemainVisible() = exercise { peer, chat ->
        peer.connect()
        chat.send("First")
        val starting = peer.receive("turn/start")
        chat.send("Queued")
        chat.cancel()
        assertFalse(chat.state.value.items.filterIsInstance<UserMessage>().any { it.queued })
        peer.reply(starting, """{"turn":{"id":"delayed"}}""")
        val interrupt = peer.receive("turn/interrupt")
        assertEquals("delayed", interrupt.getJSONObject("params").getString("turnId"))
        peer.reply(interrupt, "{}")
        peer.notify("turn/completed", """{"threadId":"local","turn":{"id":"delayed","status":"interrupted"}}""")
        awaitState { !chat.state.value.working }

        chat.send("Next")
        val next = peer.receive("turn/start")
        peer.write("""{"id":${next.getInt("id")},"error":{"code":-32000,"message":"Provider is unavailable"}}""")
        awaitState { !chat.state.value.working }
        assertTrue(chat.state.value.connected)
        assertTrue(chat.state.value.items.filterIsInstance<ChatNotice>().any { it.error && it.text == "Provider is unavailable" })
    }
}
