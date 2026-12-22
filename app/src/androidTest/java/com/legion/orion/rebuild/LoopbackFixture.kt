package com.legion.orion.rebuild

import android.app.Activity
import android.content.Intent
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.theme.OrionTheme
import com.legion.orion.rebuild.ui.theme.PillButton
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.ActivitySheet
import com.legion.orion.rebuild.ui.shell.AssistantTimeline
import com.legion.orion.rebuild.ui.shell.handoffUi
import com.legion.orion.rebuild.ui.shell.TaskRoute
import com.legion.orion.rebuild.ui.theme.OrionJobState
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import com.legion.orion.rebuild.ui.shell.ConnectionInUse
import com.legion.orion.rebuild.ui.shell.DesktopPrefs
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.first
import java.io.DataInputStream
import java.io.File
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.util.concurrent.CopyOnWriteArrayList
import kotlin.concurrent.thread
import kotlin.system.measureTimeMillis

/** Only the local HTTP transport and a temporary synthetic workspace are used. */
internal fun Instrumentation.runLoopbackFixture(interactive: Boolean = false, keyboard: Boolean = false, routes: Boolean = false, stale: Boolean = false, voice: Boolean = false, production: Boolean = false, revoke: Boolean = false, edges: Boolean = false, scroll: Boolean = false, direct: Boolean = false) {
    check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
    val report = Bundle()
    var result = Activity.RESULT_CANCELED
    val root = Files.createTempDirectory(targetContext.cacheDir.toPath(), "loopback-").toFile()
    val server = ServerSocket(0, 4, InetAddress.getByName("127.0.0.1"))
    val config = CustomAgentConfig("http://127.0.0.1:" + server.localPort + "/v1", "fixture")
    val requests = CopyOnWriteArrayList<String>()
    val note = File(root, "note.txt")
    val tool = """{"choices":[{"message":{"tool_calls":[{"id":"same","function":{"name":"orion_read_file","arguments":"{\"path\":\"note.txt\"}"}}]}}]}"""
    val partial = "data: {\"choices\":[{\"delta\":{\"content\":\"partial\"}}]}\n\n"
    val complete = partial + "data: [DONE]\n\n"
    val feed = if (scroll) ScrollFeed() else null
    val replies = when {
        direct -> listOf("First answer", "Second answer", "Fresh answer").map { complete.replace("partial", it) }
        scroll -> listOf(partial, partial)
        edges -> edgeReplies(partial, complete)
        revoke -> listOf(complete, tool, "data: " + tool.replace("message", "delta") + "\n\n", tool, tool, complete)
        voice -> listOf(complete.replace("partial", "Orbit answer"), partial, complete.replace("partial", "Retry answer"))
        keyboard -> listOf(tool, tool, complete)
        else -> listOf(tool, tool, tool, partial, partial, complete)
    }
    val serving = thread(isDaemon = true) {
        try {
            for ((index, reply) in replies.withIndex()) server.accept().use { socket ->
                socket.soTimeout = 5000
                val input = DataInputStream(socket.getInputStream())
                fun line() = buildString {
                    while (true) {
                        val n = input.read()
                        check(n >= 0)
                        if (n == 10) break
                        if (n != 13) append(n.toChar())
                    }
                }
                check(line().startsWith("POST /v1/chat/completions "))
                val headers = generateSequence { line().ifEmpty { null } }.toList()
                check(headers.none { it.startsWith("Authorization:", true) })
                val size = headers.first { it.startsWith("Content-Length:", true) }.substringAfter(':').trim().toInt()
                check(size in 1..65536)
                val bytes = ByteArray(size)
                input.readFully(bytes)
                requests.add(bytes.decodeToString())
                val type = if (reply.startsWith("data:")) "text/event-stream" else "application/json"
                val hold = when {
                    scroll -> true
                    edges -> index == 0 || index == 6
                    revoke -> index == 2
                    voice -> index == 1
                    else -> index == 4
                }
                val length = if (hold) "" else "Content-Length: " + reply.toByteArray().size + "\r\n"
                val head = "HTTP/1.1 200 OK\r\nContent-Type: $type\r\n" + length + "Connection: close\r\n\r\n"
                socket.getOutputStream().apply {
                    write(head.toByteArray())
                    if (feed != null) {
                        feed.write(this, index)
                        return@apply
                    }
                    val payload = reply.toByteArray()
                    if (edges && index == 0) {
                        val split = payload.indexOf(0xf0.toByte()) + 2
                        check(split > 2)
                        write(payload, 0, split)
                        flush()
                        Thread.sleep(60)
                        write(payload, split, payload.size - split)
                    } else {
                        if (edges && index == 4) payload[payload.indexOf('~'.code.toByte())] = 0xff.toByte()
                        write(payload)
                    }
                    flush()
                }
                if (hold && !(scroll && index == 0)) {
                    if (voice || scroll) socket.soTimeout = 90000
                    runCatching { input.read() }
                }
            }
        } catch (_: java.net.SocketException) { /* fixture teardown */ }
    }
    try {
        note.writeText("fixture-value")
        val history = AgentTranscriptStore(root)
        val tools = OrionWorkspaceTools(root) { error("No command expected") }
        var current = true
        val client = CustomModelSession("synthetic", history, tools) { current }
        val panel = if (interactive) {
            val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            runBlocking(Dispatchers.Main) { ComposeView(activity).also {
                activity.addContentView(it, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            } }
        } else null
        runBlocking {
            withTimeout(if (interactive) 180_000L else 25_000L) {
                suspend fun review(call: ModelCall, prompt: String): String {
                    val answer = CompletableDeferred<String>()
                    withContext(Dispatchers.Main) {
                        requireNotNull(panel).setContent {
                            OrionTheme {
                                Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                                    key(call) {
                                        CustomToolReview(call, "Orbit", config, prompt,
                                            answer = { answer.complete(if (it) "allow" else "deny") },
                                            stop = { answer.complete("stop") })
                                    }
                                }
                            }
                        }
                    }
                    return answer.await()
                }
                if (direct) {
                    SyntheticConnections(targetContext).use { isolated ->
                        exerciseDirectChat(requireNotNull(panel).context as MainActivity, isolated, config, requests)
                    }
                    report.putString("conversation", "Follow-up kept context, new chat isolated, stale send rejected.")
                    return@withTimeout
                }
                if (feed != null) {
                    exerciseScroll(requireNotNull(panel), config, history, root, feed)
                    check(requests.size == 2)
                    report.putString("scroll", "Long reply saved, reopened and follow-up cancelled")
                    return@withTimeout
                }
                if (edges) {
                    exerciseStreamEdges(config, client, history, requests, report)
                    return@withTimeout
                }
                if (revoke) {
                    exerciseToolRevocation(config, history, tools, requests, report)
                    return@withTimeout
                }
                if (voice) {
                    SyntheticConnections(targetContext).use { isolated ->
                        exerciseVoiceLoop(requireNotNull(panel), isolated, config, history, requests, production)
                    }
                    report.putString("voice", if (production) "Production panel staged, occupied draft protected, stopped and retried." else "Edited voice sent once, typed draft separate, reply restored, cancel and retry passed.")
                    return@withTimeout
                }
                client.restore()
                suspend fun pending() = withTimeout(4000) { client.state.first { it.pending != null }.pending!! }
                if (routes) {
                    val job = ShellJob("turn", "agent", "drive", JobKind.Agent, "Orion Agent", "Running",
                        OrionJobState.Running, 1, 1, mapOf("provider" to "Orion"))
                    val owner = ShellWindow("agent", WindowType.Agent, "drive", "Orion Agent",
                        jobIds = listOf("turn"), ui = mapOf("provider" to "Orion", "customProject" to "orbit", "min" to "1"))
                    var shell = ShellState(windows = listOf(owner), jobs = listOf(job))
                    val projects = listOf(Project("orbit", "Orbit", root))
                    val task = async {
                        client.turn(config, "review twice", true) {
                            val token = java.util.UUID.randomUUID().toString()
                            shell = shell.beginReview(job.id, "orbit", token, System.currentTimeMillis())
                            val finish: () -> Unit = {
                                shell = shell.endReview(job.id, token, System.currentTimeMillis())
                            }
                            finish
                        }
                    }
                    var previous: ModelCall? = null
                    for (step in 1..2) {
                        val call = withTimeout(4000) {
                            client.state.first { it.pending != null && it.pending !== previous }.pending!!
                        }
                        previous = call
                        val snapshot = shell
                        val selected = CompletableDeferred<ShellJob>()
                        var staleTap by mutableStateOf(stale)
                        val choose: (ShellJob) -> ReviewFailure? = { expected ->
                            val current = if (staleTap && step == 1) snapshot.copy(windows = emptyList()) else snapshot
                            val navigation = current.reviewNavigation(expected)
                            if (staleTap) {
                                check(navigation.failure == if (step == 1) ReviewFailure.Unavailable else ReviewFailure.Changed)
                                check(navigation.state === current && client.state.value.pending === call)
                                staleTap = false
                            } else {
                                check(navigation.failure == null)
                                selected.complete(expected)
                            }
                            navigation.failure
                        }
                        withContext(Dispatchers.Main) {
                            requireNotNull(panel).setContent {
                                OrionTheme {
                                    if (step == 1) ActivitySheet(snapshot, projects, 0, {}, choose, {},
                                        { _, _ -> error("Unexpected inline approval") }, {}, {})
                                    else Surface {
                                        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                                            val child = ShellWindow("linked", WindowType.Agent, "orbit", "Linked check",
                                                jobIds = listOf("done"), ui = handoffUi(owner, "Codex"))
                                            val done = job.copy(id = "done", windowId = child.id,
                                                state = OrionJobState.Finished, details = mapOf("provider" to "Codex"))
                                            val visible = if (staleTap) snapshot.jobs.map {
                                                it.copy(reviewGeneration = it.reviewGeneration - 1)
                                            } else snapshot.jobs
                                            val linked = snapshot.copy(windows = snapshot.windows + child, jobs = visible + done)
                                            AssistantTimeline(linked, projects, {}, choose, TaskRoute.Pending) {
                                                error("Expected review route")
                                            }
                                        }
                                    }
                                }
                            }
                        }
                        val focused = shell.reviewNavigation(selected.await()).state
                        check(focused.activeWindow?.id == owner.id && client.state.value.pending === call)
                        check(review(call, "Review from route $step") == "deny")
                        client.respond(call, false)
                    }
                    task.await()
                    check(shell.jobs.single().state == OrionJobState.Running && shell.jobs.single().requestId == null)
                    check(requests.size == 3 && requests.none { it.contains("fixture-value") })
                    report.putString("routes", "Activity and Recent tasks opened matching reviews, cleared on denial")
                    return@withTimeout
                }
                if (keyboard) {
                    val long = ModelCall("example", OrionWorkspaceTools.EXECUTE,
                        org.json.JSONObject().put("argv", org.json.JSONArray(listOf("echo", "review ".repeat(480) + "tail"))).toString())
                    check(review(long, "End of long review") == "deny")
                    val task = async { client.turn(config, "review twice", true) }
                    val firstCall = pending()
                    val firstStop = requireNotNull(client.state.value.stopTarget)
                    check(client.acceptsStop(firstStop))
                    check(review(firstCall, "First read") == "deny")
                    client.respond(firstCall, false)
                    check(!client.acceptsStop(firstStop))
                    val next = withTimeout(4000) {
                        client.state.first { it.pending != null && it.pending !== firstCall }.pending!!
                    }
                    check(!client.acceptsStop(firstStop))
                    check(review(next, "Second read") == "deny")
                    client.respond(next, false)
                    task.await()
                    check(requests.size == 3 && requests.none { it.contains("fixture-value") })
                    check(requests.last().contains("did not authorize"))
                    check(history.read("synthetic").last().messageText() == "partial")
                    report.putString("keyboard", "two denials, stale stop rejected, no file contents, continued")
                    return@withTimeout
                }
                val first = launch { client.turn(config, "cancel", true) }
                val old = pending()
                if (interactive) check(review(old, "Cancel the synthetic request") == "stop")
                first.cancelAndJoin()
                check(client.state.value.retryPrompt == "cancel" && requests.size == 1)
                val second = async { runCatching { client.turn(config, "stale", true) } }
                val fresh = pending()
                client.respond(old, true)
                yield()
                check(client.state.value.pending === fresh)
                current = false
                client.respond(fresh, true)
                check(second.await().exceptionOrNull()?.message.orEmpty().contains("Workspace changed"))
                check(requests.size == 2)
                report.putString("approval", "cancelled, stale and changed workspace rejected")
                current = true
                val approved = async { runCatching { client.turn(config, "read", true) } }
                val read = pending()
                if (interactive) check(review(read, "Review note.txt") == "allow")
                client.respond(read, true)
                check(approved.await().isFailure && client.state.value.retryPrompt == "read")
                check(requests.size == 4 && requests.last().contains("fixture-value"))
                check(history.read("synthetic").isEmpty())
                if (panel != null) {
                    val files = DraftFiles(root)
                    files.write("fixture", "Newer text")
                    val editors = AgentDrafts(this, files) { error(it) }
                    val draft = editors.forWindow("fixture")
                    val verified = CompletableDeferred<Unit>()
                    withContext(Dispatchers.Main) {
                        panel.setContent {
                            OrionTheme {
                                Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                                    var recreated by remember { mutableStateOf(false) }
                                    key(recreated) {
                                        val status by client.state.collectAsState()
                                        val text by draft
                                        RecoverCustomPrompt(client, draft, status.retryPrompt)
                                        Column(Modifier.padding(12.dp).verticalScroll(rememberScrollState())) {
                                            Text("Draft: " + text)
                                            status.retryPrompt?.let { PreviousCustomRequest(it, draft, client) }
                                            if (!recreated) PillButton("Recreate panel", { recreated = true })
                                            else if (text == "Newer text" && status.retryPrompt == "read") {
                                                PillButton("Empty test draft", { draft.update("") })
                                            } else if (text == "read" && status.retryPrompt == null) {
                                                PillButton("Verify recovery", { verified.complete(Unit) })
                                            }
                                        }
                                    }
                                }
                            }
                        }
                    }
                    verified.await()
                    draft.flushPending()
                    withTimeout(3000) { while (files.read("fixture") != "read") delay(50) }
                    report.putString("recovery", "newer draft retained across recreation, empty draft restored")
                    files.write("fixture", "")
                    File(root, "agent-drafts").delete()
                }
                SyntheticConnections(targetContext).use { sandbox ->
                    withContext(Dispatchers.Main) {
                        val sender = DesktopPrefs(sandbox)
                        val settings = DesktopPrefs(sandbox)
                        sender.unlockAgent()
                        check(sender.saveCustomAgent(config, 0))
                        settings.unlockAgent()
                        val reviewed = sender.connectionRevision
                        val replacement = config.copy(model = "replacement")
                        val draftFiles = DraftFiles(root)
                        val editorId = "connection-test"
                        withContext(Dispatchers.IO) { draftFiles.write(editorId, "never send") }
                        val editor = AgentDrafts(this, draftFiles) { error(it) }.forWindow(editorId)
                        while (!editor.loaded) delay(5)
                        val resumeSend = CompletableDeferred<Unit>()
                        val delayed = async(start = CoroutineStart.UNDISPATCHED) {
                            resumeSend.await()
                            sender.withCurrentConnection(reviewed, config) {
                                client.turn(config, "never send", false,
                                    beforeRequest = { editor.checkpoint("late", "never send") })
                            }
                        }
                        check(settings.saveCustomAgent(replacement, reviewed))
                        check(settings.saveCustomAgent(config, reviewed + 1))
                        resumeSend.complete(Unit)
                        check(!delayed.await() && requests.size == 4)
                        val text by editor
                        check(text == "never send")
                        withContext(Dispatchers.IO) {
                            check(draftFiles.read(editorId) == text)
                            draftFiles.write(editorId, "")
                            File(root, "agent-drafts").delete()
                        }
                        val revision = sender.connectionRevision
                        check(!sender.withCurrentConnection(revision, replacement) { error("wrong model") })
                        check(!sender.withCurrentConnection(revision, config.copy(apiKey = "synthetic")) {
                            error("wrong key")
                        })
                        val failed = runCatching {
                            sender.withCurrentConnection(revision, config) { error("synthetic failure") }
                        }
                        check(failed.exceptionOrNull()?.message == "synthetic failure")
                        val hanging = launch {
                            sender.withCurrentConnection(revision, config) { client.turn(config, "wait", true) }
                        }
                        client.state.first { it.partial == "partial" }
                        suspend fun blocked() {
                            val change = runCatching { settings.saveCustomAgent(replacement, revision) }
                            check(change.exceptionOrNull() is ConnectionInUse)
                        }
                        // Two simultaneous readers. Finishing one must not release the other.
                        check(settings.withCurrentConnection(revision, config) { blocked() })
                        blocked()
                        val elapsed = measureTimeMillis { hanging.cancelAndJoin() }
                        report.putLong("cancelMs", elapsed)
                        check(elapsed < 3000 && client.state.value.retryPrompt == "wait")
                        check(settings.saveCustomAgent(config, revision))
                        check(settings.withCurrentConnection(revision + 1, config) {
                            client.turn(config, "final", false)
                        })
                        check(settings.saveCustomAgent(config, revision + 1))
                        check(requests.none { it.contains("never send") })
                        report.putString("connection", "draft preserved, stale send blocked, concurrent readers, failure and cancellation released")
                    }
                }
                check(requests.size == 6 && requests.count { it.contains("fixture-value") } == 1)
                check(history.read("synthetic").map { it.messageText() } == listOf("final", "partial"))
                report.putString("history", "only completed turn restored, no automatic replay")
            }
        }
        result = Activity.RESULT_OK
    } catch (e: Exception) {
        report.putString("failure", e.toString() + " at " + e.stackTrace.firstOrNull() + " after " + requests.size + " requests")
    } finally {
        feed?.release()
        server.close()
        serving.join(5500)
        note.delete()
        File(root, "agent-transcripts/synthetic.json").delete()
        if (voice) File(root, "agent-transcripts/" + voiceLoopKey(config) + ".json").delete()
        File(root, "agent-transcripts").delete()
        root.delete()
    }
    finish(result, report)
}
