package com.legion.orion.rebuild.ui

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.runBlocking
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
        fun initialize(tools: Boolean = false) {
            val init = receive("initialize")
            if (tools) assertTrue(init.getJSONObject("params").getJSONObject("capabilities").getBoolean("experimentalApi"))
            reply(init, "{}")
            receive("initialized")
        }
        fun connect(sandbox: String = "readOnly", tools: Boolean = false) {
            initialize(tools)
            reply(receive("model/list"), """{"data":[{"model":"gpt-6.1-sol"},{"model":"gpt-6.2-sol","defaultReasoningEffort":"medium","supportedReasoningEfforts":[{"reasoningEffort":"medium"},{"reasoningEffort":"high"}]}]}""")
            val start = receive("thread/start")
            assertEquals("gpt-6.2-sol", start.getJSONObject("params").getString("model"))
            assertEquals("user", start.getJSONObject("params").getString("approvalsReviewer"))
            if (tools) {
                assertEquals("workspace-write", start.getJSONObject("params").getString("sandbox"))
                assertEquals(4, start.getJSONObject("params").getJSONArray("dynamicTools").length())
            } else {
                assertFalse(start.getJSONObject("params").has("sandbox"))
            }
            reply(start, """{"model":"gpt-6.2-sol","sandbox":{"type":"$sandbox"},"thread":{"id":"local"}}""")
        }
        fun notify(method: String, params: String) = write("""{"method":"$method","params":$params}""")
    }

    private fun exercise(
        tools: OrionWorkspaceTools? = null,
        initialItems: List<ChatItem> = emptyList(),
        resumeThreadId: String? = null,
        onThreadIdentified: (String) -> Unit = {},
        defaults: Map<String, String> = emptyMap(), body: (Peer, CodexAppChat) -> Unit,
    ) {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val peer = Peer()
        val events = object : ChatEvents {
            override fun turnStarted(summary: String) {}
            override fun turnEnded(summary: String, failed: Boolean) {}
            override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) {}
            override fun permissionSettled() {}
        }
        val chat = CodexAppChat(scope, "/workspaces/test", { peer }, events, tools,
            initialItems, resumeThreadId, onThreadIdentified, defaults)
        try { chat.start(); body(peer, chat) } finally { chat.close(); scope.cancel() }
    }

    private fun awaitState(check: () -> Boolean) {
        val deadline = System.nanoTime() + 3_000_000_000L
        while (!check() && System.nanoTime() < deadline) Thread.sleep(5)
        assertTrue(check())
    }

    @Test(timeout = 8_000) fun resumesSameThreadAndReplacesCachedPreviewWithVendorHistory() {
        var identified: String? = null
        exercise(initialItems = listOf(UserMessage("cache", "Original prompt")), resumeThreadId = SAVED_ID,
            onThreadIdentified = { identified = it }) { peer, chat ->
            peer.initialize()
            peer.reply(peer.receive("model/list"), """{"data":[{"model":"gpt-6.1-terra"}]}""")
            val read = peer.receive("thread/read")
            assertEquals(SAVED_ID, read.getJSONObject("params").getString("threadId"))
            peer.reply(read, """{"thread":{"id":"$SAVED_ID","cwd":"/workspaces/test"}}""")
            val resume = peer.receive("thread/resume")
            assertEquals(SAVED_ID, resume.getJSONObject("params").getString("threadId"))
            assertFalse(resume.getJSONObject("params").has("model"))
            peer.reply(resume, """{"model":"gpt-6.1-sol","reasoningEffort":"high","sandbox":{"type":"workspaceWrite"},
                "thread":{"id":"$SAVED_ID","cwd":"/workspaces/test","turns":[{"id":"old-turn","items":[
                {"id":"prompt","type":"userMessage","content":[{"type":"text","text":"Original prompt"}]},
                {"id":"reply","type":"agentMessage","text":"Reply from Terminal"}]}]}}""".replace("\n", ""))
            awaitState { chat.state.value.connected }
            assertEquals(SAVED_ID, identified)
            assertEquals("gpt-6.1-sol", chat.state.value.model)
            assertEquals("high", chat.state.value.effort)
            assertEquals("Original prompt", chat.state.value.items.filterIsInstance<UserMessage>().single().text)
            assertEquals("Reply from Terminal", chat.state.value.items.filterIsInstance<AgentText>().single().text)

            chat.send("Continue in UI")
            val turn = peer.receive("turn/start").getJSONObject("params")
            assertEquals(SAVED_ID, turn.getString("threadId"))
            assertFalse(turn.has("model"))
        }
    }

    @Test(timeout = 8_000) fun paginatedResumeLoadsEveryPageBeforeSendingQueuedPrompts() =
        exercise(resumeThreadId = SAVED_ID) { peer, chat ->
            peer.initialize()
            peer.reply(peer.receive("model/list"), """{"data":[]}""")
            peer.reply(peer.receive("thread/read"),
                """{"thread":{"id":"$SAVED_ID","cwd":"/workspaces/test","historyMode":"paginated"}}""")
            val resume = peer.receive("thread/resume")
            assertTrue(resume.getJSONObject("params").getBoolean("excludeTurns"))
            peer.reply(resume, """{"sandbox":{"type":"workspaceWrite"},"thread":{"id":"$SAVED_ID","cwd":"/workspaces/test"}}""")
            val first = peer.receive("thread/turns/list")
            assertEquals("full", first.getJSONObject("params").getString("itemsView"))
            chat.send("Continue")
            assertTrue(chat.state.value.items.filterIsInstance<UserMessage>().single().queued)
            peer.reply(first, """{"nextCursor":"page-two","data":[{"id":"turn-1","items":[
                {"id":"a","type":"agentMessage","text":"First reply"}]}]}""".replace("\n", ""))
            val next = peer.receive("thread/turns/list")
            assertEquals("page-two", next.getJSONObject("params").getString("cursor"))
            peer.reply(next, """{"data":[{"id":"turn-2","items":[{"id":"a","type":"agentMessage","text":"Second reply"}]}]}""")
            assertEquals(SAVED_ID, peer.receive("turn/start").getJSONObject("params").getString("threadId"))
            assertEquals(listOf("First reply", "Second reply"), chat.state.value.items.filterIsInstance<AgentText>().map { it.text })
            assertFalse(chat.state.value.items.filterIsInstance<UserMessage>().single().queued)
        }

    @Test(timeout = 8_000) fun resumeErrorsKeepCachedTranscriptAndEndTheConnection() =
        exercise(initialItems = listOf(UserMessage("cache", "Original prompt")), resumeThreadId = SAVED_ID) { peer, chat ->
            peer.initialize()
            peer.reply(peer.receive("model/list"), """{"data":[]}""")
            peer.reply(peer.receive("thread/read"), """{"thread":{"id":"$SAVED_ID","cwd":"/workspaces/test"}}""")
            val resume = peer.receive("thread/resume")
            peer.write("""{"id":${resume.getInt("id")},"error":{"code":-32000,"message":"Thread unavailable"}}""")
            awaitState { chat.state.value.ended }
            assertFalse(chat.state.value.connected)
            assertEquals("Original prompt", chat.state.value.items.filterIsInstance<UserMessage>().single().text)
            assertEquals("Could not resume this Codex chat. Thread unavailable",
                chat.state.value.items.filterIsInstance<ChatNotice>().single().text)
        }

    @Test(timeout = 8_000) fun resumeStillChecksProjectIdentityWhenCatalogIsUnavailable() =
        exercise(resumeThreadId = SAVED_ID) { peer, chat ->
            peer.initialize()
            val catalog = peer.receive("model/list")
            peer.write("""{"id":${catalog.getInt("id")},"error":{"code":-32000,"message":"Catalog unavailable"}}""")
            peer.reply(peer.receive("thread/read"), """{"thread":{"id":"$SAVED_ID","cwd":"/different/project"}}""")
            awaitState { chat.state.value.ended }
            assertFalse(chat.state.value.connected)
            assertEquals("Could not resume this Codex chat. The saved chat does not belong to this project folder.",
                chat.state.value.items.filterIsInstance<ChatNotice>().single().text)
        }

    @Test(timeout = 8_000) fun listsCodexCliAndAppServerThreadsInTheSelectedFolder() = runBlocking {
        val peer = Peer()
        val sessions = async(Dispatchers.IO) { listCodexSessions({ peer }, "/workspaces/test") }
        try {
            peer.initialize()
            val first = peer.receive("thread/list")
            val params = first.getJSONObject("params")
            assertEquals("/workspaces/test", params.getString("cwd"))
            val sources = params.getJSONArray("sourceKinds")
            assertTrue((0 until sources.length()).map(sources::getString).containsAll(listOf("cli", "appServer")))
            peer.reply(first, """{"nextCursor":"more","data":[
                {"id":"$SAVED_ID","cwd":"/workspaces/test","preview":"Saved prompt","updatedAt":42},
                {"id":"$OTHER_ID","cwd":"/other","name":"Other project","updatedAt":43}]}""".replace("\n", ""))
            val next = peer.receive("thread/list")
            assertEquals("more", next.getJSONObject("params").getString("cursor"))
            peer.reply(next, """{"data":[{"id":"$OTHER_ID","cwd":"/workspaces/test","name":"Next saved chat","updatedAt":41}]}""")
            assertEquals(listOf(AgentConversation(SAVED_ID, "Saved prompt", 42_000),
                AgentConversation(OTHER_ID, "Next saved chat", 41_000)), sessions.await())
        } finally {
            peer.destroy()
        }
    }

    @Test(timeout = 8_000) fun newThreadExplicitlySendsSol62High() = exercise { peer, chat ->
        peer.connect()
        awaitState { chat.state.value.connected }
        assertTrue(chat.send("check"))
        val params = peer.receive("turn/start").getJSONObject("params")
        assertEquals("gpt-6.2-sol", params.getString("model"))
        assertEquals("high", params.getString("effort"))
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
        org.junit.Assert.assertTrue(chat.acceptDraft("Second"))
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

    @Test(timeout = 8_000) fun promotionInterruptsOnceAndStartsTheSelectedMessageNext() = exercise { peer, chat ->
        peer.connect()
        chat.send("First")
        peer.reply(peer.receive("turn/start"), """{"turn":{"id":"first"}}""")
        chat.send("Second")
        chat.send("Third")
        val frame = chat.state.value
        val queued = frame.items.filterIsInstance<UserMessage>().filter { it.queued }
        val tap = QueuePromotion(queued.last(), frame)
        assertTrue(chat.sendNow(tap))
        assertFalse(chat.sendNow(tap))
        assertFalse(chat.sendNow(QueuePromotion(queued.first(), frame)))
        assertEquals(queued.last().key, chat.state.value.nextMessageKey)
        val interrupt = peer.receive("turn/interrupt")
        assertEquals("first", interrupt.getJSONObject("params").getString("turnId"))
        peer.reply(interrupt, "{}")
        peer.notify("turn/completed", """{"threadId":"local","turn":{"id":"first","status":"interrupted"}}""")
        val start = peer.receive("turn/start")
        assertEquals("Third", start.getJSONObject("params").getJSONArray("input").getJSONObject(0).getString("text"))
        assertEquals(null, chat.state.value.nextMessageKey)
        assertEquals("Second", chat.state.value.items.filterIsInstance<UserMessage>().single { it.queued }.text)
    }

    @Test(timeout = 8_000) fun delayedStopPreservesReplacementTurnAndItsQueue() = exercise { peer, chat ->
        peer.connect()
        chat.send("First")
        peer.reply(peer.receive("turn/start"), """{"turn":{"id":"first"}}""")
        val original = chat.state.value.items.filterIsInstance<UserMessage>().first().key
        fun currentKey() = chat.state.value.items.filterIsInstance<UserMessage>().last { !it.queued }.key
        chat.send("Second")
        chat.send("Third")
        val shown = chat.state.value
        val lateTap = QueuePromotion(shown.items.filterIsInstance<UserMessage>().last(), shown)
        peer.notify("turn/completed", """{"threadId":"local","turn":{"id":"first","status":"completed"}}""")
        peer.reply(peer.receive("turn/start"), """{"turn":{"id":"second"}}""")
        assertFalse(chat.sendNow(lateTap))
        assertFalse(chat.cancelIfCurrent { currentKey() == original })
        assertEquals("Third", chat.state.value.items.filterIsInstance<UserMessage>().single { it.queued }.text)
        val second = currentKey()
        assertTrue(chat.cancelIfCurrent { currentKey() == second })
        assertEquals("second", peer.receive("turn/interrupt").getJSONObject("params").getString("turnId"))
        assertFalse(chat.state.value.items.any { it is UserMessage && it.queued })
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
        peer.write("""{"id":"why","method":"item/commandExecution/requestApproval","params":{"threadId":"local","turnId":"t1","command":"rm old.txt","cwd":"/workspaces/test","reason":"May I tidy up?"}}""")
        awaitState { chat.state.value.items.filterIsInstance<PermissionItem>().size == 2 }
        val asked = chat.state.value.items.filterIsInstance<PermissionItem>().last()
        assertEquals("May I tidy up?", asked.title); assertTrue("rm old.txt" in asked.detail && "/workspaces/test" in asked.detail)
        chat.choose(asked.key, "decline"); assertEquals("why", peer.receive().getString("id"))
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

    @Test(timeout = 8_000) fun aNewChatStartsWithTheOwnersLastChoiceOfAccess() {
        val tools = OrionWorkspaceTools(folder.newFolder("remembered")) { error("No command expected") }
        exercise(tools, defaults = mapOf("sandbox" to "dangerFullAccess", "model" to "no-longer-offered")) { peer, chat ->
            peer.connect(sandbox = "workspaceWrite", tools = true)
            awaitState { chat.state.value.connected }
            assertEquals("dangerFullAccess", chat.state.value.settings.first { it.id == "sandbox" }.current)
            chat.send("Go")
            assertEquals("never", peer.receive("turn/start").getJSONObject("params").getString("approvalPolicy"))
        }
    }

    private companion object {
        const val SAVED_ID = "00000000-0000-4000-8000-000000000001"
        const val OTHER_ID = "00000000-0000-4000-8000-000000000002"
    }
}
