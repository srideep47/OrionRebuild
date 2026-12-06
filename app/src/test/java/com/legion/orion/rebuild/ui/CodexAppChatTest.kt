package com.legion.orion.rebuild.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import com.legion.orion.rebuild.runtime.ShellResult
import java.io.File
import java.io.ByteArrayInputStream
import java.io.PipedInputStream
import java.io.PipedOutputStream
import java.util.concurrent.CountDownLatch

class CodexAppChatTest {
    @get:Rule val folder = TemporaryFolder()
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
        fun connect(sandbox: String = "readOnly", tools: Boolean = false) {
            val init = receive("initialize")
            if (tools) assertTrue(init.getJSONObject("params").getJSONObject("capabilities").getBoolean("experimentalApi"))
            reply(init, "{}")
            receive("initialized")
            reply(receive("model/list"), """{"data":[{"model":"gpt-6.1-terra"}]}""")
            val start = receive("thread/start")
            assertEquals("gpt-6.1-terra", start.getJSONObject("params").getString("model"))
            assertEquals("user", start.getJSONObject("params").getString("approvalsReviewer"))
            if (tools) {
                assertEquals("workspace-write", start.getJSONObject("params").getString("sandbox"))
                assertEquals(4, start.getJSONObject("params").getJSONArray("dynamicTools").length())
            } else {
                assertFalse(start.getJSONObject("params").has("sandbox"))
            }
            reply(start, """{"model":"gpt-6.1-terra","sandbox":{"type":"$sandbox"},"thread":{"id":"local"}}""")
        }
        fun notify(method: String, params: String) = write("""{"method":"$method","params":$params}""")
    }

    private fun exercise(tools: OrionWorkspaceTools? = null, body: (Peer, CodexAppChat) -> Unit) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val peer = Peer()
        val events = object : ChatEvents {
            override fun turnStarted(summary: String) {}
            override fun turnEnded(summary: String, failed: Boolean) {}
            override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) {}
            override fun permissionSettled() {}
        }
        val chat = CodexAppChat(scope, "/workspaces/test", { peer }, events, tools)
        try { chat.start(); body(peer, chat) } finally { chat.close(); scope.cancel() }
    }

    private fun awaitState(check: () -> Boolean) {
        val deadline = System.nanoTime() + 3_000_000_000L
        while (!check() && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue(check())
    }

    @Test(timeout = 8_000) fun modelAndEffortUseTheProviderCatalogAndReachTheNextTurn() = exercise { peer, chat ->
        peer.reply(peer.receive("initialize"), "{}")
        peer.receive("initialized")
        peer.reply(peer.receive("model/list"), """{"data":[{"model":"gpt-6.1-terra","displayName":"Terra"}],"nextCursor":"later"}""")
        val nextPage = peer.receive("model/list")
        assertEquals("later", nextPage.getJSONObject("params").getString("cursor"))
        val secondPage = JSONObject("""
            {"data":[{"model":"qa-model","displayName":"QA model","defaultReasoningEffort":"high",
            "supportedReasoningEfforts":[{"reasoningEffort":"high"},{"reasoningEffort":"low"}]}]}
        """.trimIndent())
        peer.reply(nextPage, secondPage.toString())
        peer.reply(peer.receive("thread/start"), """{"model":"gpt-6.1-terra","sandbox":{"type":"readOnly"},"thread":{"id":"local"}}""")
        awaitState { chat.state.value.settings.any { it.id == "model" } }
        assertEquals("Terra", chat.state.value.model)
        chat.setOption("model", "qa-model")
        assertEquals("High", chat.state.value.effort)
        chat.setOption("effort", "unavailable")
        assertEquals("High", chat.state.value.effort)
        chat.setOption("effort", "low")
        chat.send("Check model settings")
        val params = peer.receive("turn/start").getJSONObject("params")
        assertEquals("qa-model", params.getString("model"))
        assertEquals("low", params.getString("effort"))
    }

    @Test(timeout = 8_000) fun projectToolsWriteWithinScopeAndRunOnlyAfterOneTimeApproval() {
        val root = folder.newFolder("project")
        val tools = OrionWorkspaceTools(root) { argv -> ShellResult(0, argv.joinToString(" ")) }
        exercise(tools) { peer, chat ->
            peer.connect(sandbox = "workspaceWrite", tools = true)
            chat.send("Test the project")
            peer.reply(peer.receive("turn/start"), """{"turn":{"id":"t1"}}""")
            fun call(id: String, name: String, args: String) = peer.write("""{"id":"$id","method":"item/tool/call","params":{"threadId":"local","turnId":"t1","tool":"$name","arguments":$args}}""")
            call("write", OrionWorkspaceTools.WRITE, """{"path":"check.py","content":"print(42)"}""")
            assertTrue(peer.receive().getJSONObject("result").getBoolean("success"))
            assertEquals("print(42)", File(root, "check.py").readText())
            call("escape", OrionWorkspaceTools.WRITE, """{"path":"../outside.py","content":"blocked"}""")
            assertFalse(peer.receive().getJSONObject("result").getBoolean("success"))
            assertFalse(File(root.parentFile, "outside.py").exists())

            call("deny", OrionWorkspaceTools.EXECUTE, """{"argv":["python3","check.py"]}""")
            awaitState { chat.state.value.items.filterIsInstance<PermissionItem>().any { it.chosen == null } }
            chat.choose(chat.state.value.items.filterIsInstance<PermissionItem>().single().key, "decline")
            assertFalse(peer.receive().getJSONObject("result").getBoolean("success"))
            call("allow", OrionWorkspaceTools.EXECUTE, """{"argv":["python3","check.py"]}""")
            awaitState { chat.state.value.items.filterIsInstance<PermissionItem>().any { it.chosen == null } }
            chat.choose(chat.state.value.items.filterIsInstance<PermissionItem>().single { it.chosen == null }.key, "accept")
            val ran = peer.receive().getJSONObject("result")
            assertTrue(ran.getBoolean("success"))
            assertTrue(ran.getJSONArray("contentItems").getJSONObject(0).getString("text").contains("python3 check.py"))
        }
    }

    @Test(timeout = 8_000) fun workspaceToolsRespectReadOnlyThreads() {
        val root = folder.newFolder("readonly")
        exercise(OrionWorkspaceTools(root) { error("Read-only cannot run commands") }) { peer, chat ->
            peer.connect(tools = true)
            chat.send("Test read only")
            peer.reply(peer.receive("turn/start"), """{"turn":{"id":"r1"}}""")
            peer.write("""{"id":"write","method":"item/tool/call","params":{"threadId":"local","turnId":"r1","tool":"orion_write_file","arguments":{"path":"blocked.txt","content":"x"}}}""")
            assertFalse(peer.receive().getJSONObject("result").getBoolean("success"))
            assertFalse(File(root, "blocked.txt").exists())
        }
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

    @Test(timeout = 8_000) fun fullAccessExecutesWorkspaceCommandsWithoutPromptAndSendsNeverApprovalPolicy() {
        val root = folder.newFolder("fullaccess")
        val tools = OrionWorkspaceTools(root) { argv -> ShellResult(0, "ran:${argv.joinToString(" ")}") }
        exercise(tools) { peer, chat ->
            peer.connect(sandbox = "workspaceWrite", tools = true)
            awaitState { chat.state.value.settings.any { it.id == "sandbox" } }
            chat.setOption("sandbox", "dangerFullAccess")
            assertEquals("dangerFullAccess", chat.state.value.settings.first { it.id == "sandbox" }.current)

            chat.send("Run build check")
            val turnStart = peer.receive("turn/start")
            val params = turnStart.getJSONObject("params")
            assertEquals("never", params.getString("approvalPolicy"))
            assertEquals("dangerFullAccess", params.getJSONObject("sandboxPolicy").getString("type"))
            peer.reply(turnStart, """{"turn":{"id":"t1"}}""")

            peer.write("""{"id":"cmd1","method":"item/tool/call","params":{"threadId":"local","turnId":"t1","tool":"${OrionWorkspaceTools.EXECUTE}","arguments":{"argv":["echo","ok"]}}}""")
            val ran = peer.receive().getJSONObject("result")
            assertTrue(ran.getBoolean("success"))
            assertTrue(ran.getJSONArray("contentItems").getJSONObject(0).getString("text").contains("ran:echo ok"))
            assertTrue(chat.state.value.items.none { it is PermissionItem })
        }
    }
}
