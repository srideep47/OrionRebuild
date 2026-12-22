package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import com.legion.orion.rebuild.ui.shell.LiveControlSlot
import com.legion.orion.rebuild.ui.shell.LocalLiveControls
import com.legion.orion.rebuild.ui.shell.Vision
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import java.io.File
import java.util.UUID
import kotlinx.coroutines.*

/** The real chat window with isolated storage and no provider, tools or credentials. */
internal fun Instrumentation.runScopeFixture(compact: Boolean = false, liveChat: Boolean = false, retryDraft: Boolean = false, retryRead: Boolean = false, shortCompare: Boolean = false) {
    val report = Bundle()
    val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    var result = Activity.RESULT_CANCELED
    try {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val shell = ShellStore.get(targetContext)
        val initial = shell.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        val home = File(targetContext.cacheDir, "qa-scopes-" + UUID.randomUUID())
        check(home.mkdir())
        val multiple = compact && retryRead && !shortCompare
        val earlier = if (multiple || shortCompare) "Earlier Orbit " + "saved text ".repeat(180) else "Earlier Orbit"
        val latest = if (multiple || shortCompare) "Latest Orbit " + "current text ".repeat(180) else "Latest Orbit"
        val failNext = java.util.concurrent.atomic.AtomicBoolean(false)
        val files = if (!retryDraft) DraftFiles(home) else {
            val key = javax.crypto.KeyGenerator.getInstance("AES").generateKey()
            DraftFiles(home, com.legion.orion.rebuild.runtime.SecretBox {
                if (failNext.compareAndSet(true, false)) error("Synthetic write failure")
                key
            })
        }
        var warnings = 0
        val drafts = AgentDrafts(scope, files) { if (retryDraft) warnings++ else error(it) }
        val history = AgentTranscriptStore(home)
        val projects = listOf("Orbit", "Lunar").map { Project(it.lowercase(), it, File(home, it)) }
        val workspace = WorkspaceUiState(projects = projects)
        val endpoint = "http://127.0.0.1:1/v1"
        val id = "fixture"
        val done = CompletableDeferred<Unit>()
        val slot = LiveControlSlot()
        val actions = mutableListOf<String>()
        // Only the presentation slot. Never construct a media controller or open a socket.
        fun publish(muted: Boolean, source: Vision) {
            slot.install(true, muted, source,
                mute = {
                    actions.add(if (muted) "unmute" else "mute")
                    publish(!muted, source)
                },
                stopSharing = {
                    actions.add("stop")
                    publish(muted, Vision.Off)
                },
                end = { actions.add("end") })
        }
        fun keyFor(name: String, project: String?) = customSessionKey(id, endpoint, name, project)
        fun editor(key: String) = "$id\u0000$key"
        val origin = keyFor("Alpha", "orbit")
        val second = keyFor("Beta", "orbit")
        val lunar = keyFor("Alpha", "lunar")
        val checkpoint = editor(origin) + "\u0000interrupted:turn"
        if (retryDraft) files.write(editor(origin), earlier)
        if (compact) files.write(id, "Intake request")
        files.write(checkpoint, "Recover Orbit")
        files.write(editor(second), "Beta draft")
        files.write(editor(lunar), "Lunar draft")
        val labels = mapOf(origin to "Orbit history", second to "Beta history", lunar to "Lunar history")
        labels.forEach { (key, text) -> history.save(key, listOf(UserMessage("question", text))) }
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking {
            withContext(Dispatchers.Main) {
                if (retryDraft) {
                    if (multiple) {
                        failNext.set(true)
                        val intake = drafts.forWindow(id)
                        withTimeout(5000) { while (!intake.readFailed) delay(10) }
                        failNext.set(true)
                        val request = drafts.interrupted(id, origin, "turn")
                        withTimeout(5000) { while (!request.readFailed) delay(10) }
                    }
                    failNext.set(retryRead)
                    val editor = drafts.forWindow(id, origin)
                    if (retryRead) {
                        editor.update(latest)
                        withTimeout(5000) { while (!editor.readFailed) delay(10) }
                        if (shortCompare) {
                            editor.retryRead()
                            withTimeout(5000) { while (editor.recovered == null) delay(10) }
                        }
                    } else {
                        withTimeout(5000) { while (!editor.loaded) delay(10) }
                        failNext.set(true)
                        editor.update(latest)
                        editor.flushPending()
                        withTimeout(5000) { while (editor.saveIssue == null) delay(10) }
                        check(editor.saveIssue == DraftSaveIssue.WriteFailed && warnings == 1)
                    }
                }
                if (liveChat) publish(false, Vision.Screen)
                activity.addContentView(ComposeView(activity).apply {
                    setContent {
                        var selected by remember { mutableStateOf<String?>("orbit") }
                        var name by remember { mutableStateOf("Alpha") }
                        var switched by remember { mutableStateOf(false) }
                        var visited by remember { mutableStateOf(false) }
                        val config = CustomAgentConfig(endpoint, name)
                        OrionTheme {
                            Surface {
                                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                                    if (shortCompare) {
                                        val choice = remember { requireNotNull(drafts.forWindow(id, origin).reviewRecovery()) }
                                        Column(Modifier.size(300.dp, 180.dp)) {
                                            DraftComparison(choice) { done.complete(Unit) }
                                        }
                                        return@Column
                                    }
                                    if (compact && !multiple) PillButton("Verify compact", { done.complete(Unit) })
                                    if (!compact && !retryDraft && !switched) PillButton("Switch in 10 seconds", {
                                        scope.launch {
                                            delay(10_000)
                                            name = "Beta"
                                            switched = true
                                        }
                                    })
                                    if (switched && visited && name == "Alpha" && selected == "orbit") {
                                        PillButton("Verify scopes", { done.complete(Unit) })
                                    }
                                    val bounds = if (compact) Modifier.size(300.dp, 216.dp) else Modifier.fillMaxSize()
                                    Box(bounds) {
                                        CompositionLocalProvider(LocalLiveControls provides slot) {
                                            CustomModelWindow(id, config, workspace, false, selected,
                                            select = { selected = it; if (it == "lunar") visited = true },
                                            settings = { name = if (name == "Alpha") "Beta" else "Alpha" },
                                            accounts = {},
                                            sessionFor = { CustomModelSession(keyFor(name, it?.id), history, null) },
                                            draftFor = { drafts.forWindow(id, it) },
                                            interruptedFor = { listOf(drafts.interrupted(id, it.key, "turn")) },
                                            send = { _, _, _ -> error("Unexpected send") },
                                            stopTurn = { _, _ -> error("Unexpected stop") })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            if (retryDraft) {
                check(files.read(editor(origin)) == earlier)
                withTimeout(if (multiple) 240_000L else 120_000L) { while (files.read(editor(origin)) != latest) delay(200) }
                withContext(Dispatchers.Main) {
                    val restored = AgentDrafts(scope, files) { error(it) }.forWindow(id, origin)
                    withTimeout(5000) { while (!restored.loaded) delay(10) }
                    val text by restored
                    check(text == latest && drafts.forWindow(id, origin).saveIssue == null)
                    if (multiple) {
                        check(drafts.forWindow(id).loaded && drafts.interrupted(id, origin, "turn").loaded)
                        check(files.read(id) == "Intake request")
                    }
                }
                check(shell.state.value.jobs == initial.jobs && warnings == (if (multiple) 3 else 1))
                report.putString("retry", if (retryRead) "Recovered original. Current edits persisted after comparison. Zero sends."
                    else "Earlier draft survived failed write. Latest restored after retry. Zero sends.")
                return@runBlocking
            }
            withTimeout(180_000) { done.await() }
            if (!compact) withTimeout(3000) { while (files.read(checkpoint).isNotEmpty()) delay(20) }
        }
        if (retryDraft) check(files.read(checkpoint) == "Recover Orbit")
        else if (compact) {
            check(files.read(id) == "Intake request" && files.read(checkpoint) == "Recover Orbit")
            check(files.read(editor(origin)).isEmpty())
        } else check(files.read(editor(origin)) == "Recover Orbit")
        check(files.read(editor(second)) == "Beta draft" && files.read(editor(lunar)) == "Lunar draft")
        labels.forEach { (key, text) -> check(history.read(key).single().messageText() == text) }
        check(shell.state.value.jobs == initial.jobs)
        if (liveChat) {
            report.putString("controls", actions.joinToString())
            check(actions == listOf("mute", "unmute", "stop", "end") && slot.current == null)
        }
        report.putString("scopes", "three histories, three drafts, zero sends")
        result = Activity.RESULT_OK
        // Only this fixture's UUID directory contains the disposable encrypted records.
        home.deleteRecursively()
    } catch (error: Exception) {
        report.putString("failure", error.toString())
    } finally { scope.cancel() }
    finish(result, report)
}
