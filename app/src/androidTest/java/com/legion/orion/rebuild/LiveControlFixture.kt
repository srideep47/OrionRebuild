package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import android.view.ViewGroup.LayoutParams
import android.view.accessibility.AccessibilityNodeInfo
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.shell.*
import com.legion.orion.rebuild.ui.theme.OrionTheme
import java.io.File
import com.legion.orion.rebuild.ui.AgentText
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.*

/** Opt-in Redmi QA. Send only a full-window test card and two synthetic speech clips.
 * Exercise the production host, screen capture, socket, speech gate, tool response and real shell.
 * Never open AudioRecord or play the response aloud. */
internal fun Instrumentation.runLiveControlFixture(typed: Boolean = false, delegate: Boolean = false, cli: Boolean = false) {
    val report = Bundle()
    val app = targetContext.applicationContext
    val store = ShellStore.get(app)
    val received = AtomicInteger()
    val session = CompletableDeferred<GeminiDuplex>()
    val begin = SystemClock.elapsedRealtime()
    fun mark(name: String) = report.putLong(name, SystemClock.elapsedRealtime() - begin)
    fun waitFor(step: String, timeout: Long = 15000, ready: () -> Boolean) {
        val until = SystemClock.elapsedRealtime() + timeout
        while (true) {
            if (android.os.Build.VERSION.SDK_INT >= 33) uiAutomation.clearCache()
            if (ready()) break
            check(SystemClock.elapsedRealtime() < until) { step }
            Thread.sleep(120)
        }
        mark(step)
    }
    fun find(node: AccessibilityNodeInfo?, label: String): AccessibilityNodeInfo? {
        if (node == null) return null
        if (node.text?.toString() == label || node.contentDescription?.toString() == label) return node
        for (i in 0 until node.childCount) find(node.getChild(i), label)?.let { return it }
        return null
    }
    fun button(label: String) {
        waitFor(label) {
            val root = uiAutomation.rootInActiveWindow ?: return@waitFor false
            if (root.packageName != app.packageName) return@waitFor false
            var node = find(root, label)
            while (node != null && !node.isClickable) node = node.parent
            node != null && node.isEnabled && node.performAction(AccessibilityNodeInfo.ACTION_CLICK)
        }
    }
    // Everything but mute and end lives in the pill's one menu.
    fun option(label: String) {
        button("Live options")
        button(label)
        Thread.sleep(350)
    }
    val outcome = runCatching {
        check(app.packageName == "com.legion.orion.rebuild.honorqa")
        val before = store.state.value
        check(before.jobs.none { it.active } && before.windows.none { it.open && it.ui["min"] != "1" })
        check(OwnerAccess.enabled(app))
        val revision = GeminiLiveKey.get(app).load()
        check(revision.canStart)
        val clips = if (typed) emptyList() else (if (delegate) listOf("delegate") else listOf("card", "home")).map {
            File(app.cacheDir, "live-$it.pcm").readBytes().also { bytes -> check(bytes.size in 32000..400000) }
        }
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        waitFor("desktop") {
            var ready = false
            runOnMainSync { ready = host.hasWindowFocus() && host.liveDesktopAvailable?.invoke() == true }
            ready
        }
        if (typed) {
            val project = "OrionQA" + System.currentTimeMillis()
            lateinit var dir: File
            lateinit var filesId: String
            runOnMainSync {
                val model = checkNotNull(host.desktopModel)
                val folder = checkNotNull(model.createFolder("Projects/$project"))
                dir = folder.root
                filesId = store.windows.open(WindowType.Files, folder.id).id
                val panel = ComposeView(host)
                host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                panel.setContent {
                    OrionTheme {
                        OrionLiveHost(host) {
                            Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
                                Text("QA workspace", color = Color.Black)
                            }
                            val start = LocalStartDesk.current
                            LaunchedEffect(Unit) {
                                start(revision, if (cli) "In this project use terminal to run exactly pwd and tell me the last folder name from its output. Do not use inspect or list projects."
                                    else "Use create_file in the current active project. Create proof.txt containing only ORIONPASS and no newline.")
                            }
                        }
                    }
                }
            }
            try {
                waitFor("ownerNoShare") {
                    val root = uiAutomation.rootInActiveWindow
                    find(root, "Owner mode") != null && find(root, "View only") == null
                }
                Thread.sleep(650)
                button("Send")
                if (cli) {
                    waitFor("ranUbuntu", 30000) {
                        store.state.value.jobs.any { j -> j.details["ownerCommand"] == "1" && !j.active &&
                            j.projectId == store.state.value.windows.first { it.id == filesId }.projectId }
                    }
                    waitFor("verifiedReply", 30000) {
                        val root = uiAutomation.rootInActiveWindow
                        fun includes(node: AccessibilityNodeInfo?): Boolean {
                            if (node == null) return false
                            if (node.text?.toString()?.contains(project, ignoreCase = true) == true) return true
                            return (0 until node.childCount).any { includes(node.getChild(it)) }
                        }
                        includes(root)
                    }
                    check(store.state.value.activeId == filesId)
                } else {
                    waitFor("verified", 25000) { dir.resolve("proof.txt").takeIf { it.isFile }?.readText() == "ORIONPASS" }
                }
                Thread.sleep(1000)
                option("Stop control")
                waitFor("paused") { find(uiAutomation.rootInActiveWindow, "Text only") != null }
                button("End call")
                report.putString("typed", if (cli) "CLI output returned with no screen frames" else "Created proof.txt without review")
            } finally {
                runOnMainSync {
                    val extra = store.state.value.windows.filter { w -> w.open && before.windows.none { it.id == w.id } }
                    if (store.state.value.jobs.none { it.active }) store.windows.closeMany(extra.map { it.id }.toSet())
                }
                Thread.sleep(700)
            }
            return@runCatching
        }
        val target = listOf(WindowType.Settings, WindowType.TaskManager).random()
        val marker = "PROOF" + java.util.UUID.randomUUID().toString().take(6)
        var workId: String? = null
        val label = if (delegate) "Project ready" else target.label
        report.putString("card", label)
        runOnMainSync {
            if (delegate) {
                val projectName = "VoiceQA" + System.currentTimeMillis()
                val project = checkNotNull(host.desktopModel?.createFolder("Projects/$projectName"))
                val file = project.root.resolve("proof.txt")
                check(file.createNewFile())
                file.writeText(marker)
                workId = store.windows.open(WindowType.Files, project.id).id
                report.putString("testFolder", projectName)
            }
            val panel = ComposeView(host)
            host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            panel.setContent {
                OrionTheme {
                    OrionLiveHost(host, audio = {
                        session.complete(this)
                        output.drain({}) { _, _, size -> received.addAndGet(size); size }
                    }) {
                        Box(Modifier.fillMaxSize().background(Color.White), contentAlignment = Alignment.Center) {
                            Text(label, color = Color.White, fontSize = 36.sp,
                                modifier = Modifier.background(Color(0xff1541c1)).padding(22.dp))
                        }
                        val start = LocalStartLive.current
                        LaunchedEffect(Unit) { start(revision) }
                    }
                }
            }
        }
        waitFor("connected", 25000) { session.isCompleted }
        val call = runBlocking { session.await() }
        try {
            waitFor("stage") { find(uiAutomation.rootInActiveWindow, "Orion Live") != null }
            if (!delegate) button("Share Orion") else button("Minimize call")
            waitFor("ownerReady") { find(uiAutomation.rootInActiveWindow, "Owner mode") != null }
            option("Move down")
            mark("enabled")
            Thread.sleep(1300)
            fun say(pcm: ByteArray) = runBlocking {
                withTimeout(16000) {
                    val token = call.captureToken()
                    val data = ByteArray(6400) + pcm + ByteArray(41600)
                    val start = SystemClock.elapsedRealtime()
                    for (i in data.indices step 1280) {
                        check(call.active)
                        val block = data.copyOfRange(i, minOf(i + 1280, data.size))
                        call.speech(token, block, block.size)
                        delay(start + (i + block.size) / 32 - SystemClock.elapsedRealtime())
                    }
                }
            }
            mark("firstStart")
            say(clips.first())
            mark("firstEnd")
            if (delegate) {
                fun agentWindow() = store.state.value.windows.singleOrNull { w ->
                    w.open && w.type == WindowType.Agent && before.windows.none { it.id == w.id }
                }
                waitFor("agentWindow", 45000) { agentWindow() != null }
                val id = checkNotNull(agentWindow()).id
                check(store.state.value.activeId == workId)
                waitFor("verifiedAgentAnswer", 80000) {
                    var verified = false
                    runOnMainSync {
                        val state = host.desktopModel?.chat(id)?.state?.value
                        verified = state?.items?.filterIsInstance<AgentText>()
                            ?.any { !it.thought && it.text.trim().contains(marker, ignoreCase = true) } == true
                        if (verified) {
                            report.putString("model", state?.settings?.find { it.id == "model" }?.current)
                            report.putString("effort", state?.settings?.find { it.id == "effort" }?.current)
                        }
                    }
                    verified
                }
                option("Stop control")
                check(report.getString("model") == "gpt-6.2-sol" && report.getString("effort") == "high")
                check(find(uiAutomation.rootInActiveWindow, "View only") == null)
                button("End call")
                waitFor("finished", 20000) { store.state.value.jobs.none { it.active } }
                runOnMainSync { store.windows.closeMany(setOfNotNull(id, workId)) }
                Thread.sleep(850)
                return@runCatching
            }
            waitFor("opened") { store.state.value.activeWindow?.type == target }
            waitFor("voiceReply") { received.get() > 0 }
            Thread.sleep(2200)
            val initial = received.get()
            report.putInt("firstReplyBytes", initial)
            mark("secondStart")
            say(clips.last())
            mark("secondEnd")
            waitFor("returnedHome") { store.state.value.windows.none { it.open && it.ui["min"] != "1" } }
            waitFor("secondReply") { received.get() > initial }
            option("Move up")
            option("Stop control")
            option("Stop sharing")
            button("End call")
            waitFor("ended") { !call.active }
        } finally {
            report.putInt("delayed", call.control.delayedCalls)
            report.putInt("denied", call.control.deniedCalls)
            report.putString("lastOutcome", call.control.lastOutcome)
            report.putBoolean("stillActive", call.active)
            call.end()
            if (store.state.value.activeWindow?.type == target) runOnMainSync { store.windows.minimizeAll() }
        }
    }
    report.putInt("pcmReplyBytes", received.get())
    outcome.exceptionOrNull()?.let {
        report.putString("error", it.javaClass.simpleName + " at " + it.stackTrace.firstOrNull { f ->
            f.fileName == "LiveControlFixture.kt" && f.methodName != "runLiveControlFixture\$waitFor"
        }?.lineNumber)
        if (it is IllegalStateException && it.message?.matches(Regex("[a-zA-Z ]{1,35}")) == true)
            report.putString("step", it.message)
    }
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Offline routing check. No network, microphone or screen capture. Only manipulate two
 * scratch windows created by this fixture and leave the original taskbar untouched. */
internal fun Instrumentation.runLiveDesktopFixture() {
    val report = Bundle()
    val store = ShellStore.get(targetContext)
    val outcome = runCatching {
        check(targetContext.packageName == "com.legion.orion.rebuild.honorqa")
        val before = store.state.value
        check(before.jobs.none { it.active } && before.windows.none { it.open && it.ui["min"] != "1" })
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        var ready = false
        val until = SystemClock.elapsedRealtime() + 15000
        while (!ready && SystemClock.elapsedRealtime() < until) {
            runOnMainSync { ready = host.hasWindowFocus() && host.liveDesktopAvailable?.invoke() == true }
            Thread.sleep(120)
        }
        check(ready)
        var checked: Result<Unit>? = null
        runOnMainSync {
            checked = runCatching {
                val gate = LiveVisionGate()
                gate.focus(true)
                gate.select(Vision.Screen)
                val capture = requireNotNull(gate.capture)
                val desktop = LiveDesktop(host, capture)
                val manager = store.windows
                val a = manager.open(WindowType.Settings, null, "private-fixture-title")
                val b = manager.open(WindowType.TaskManager, null, "private-fixture-title-2")
                try {
                    fun apply(cmd: LiveCommand) = desktop.perform(cmd).also { check(it.getBoolean("ok")) }
                    check(!desktop.perform(LiveCommand("home")).getBoolean("ok"))
                    capture.report(FrameState.Queued, byteArrayOf(1))
                    val listing = apply(LiveCommand("list"))
                    check(listOf(a.id, b.id, "private-fixture-title").none { it in listing.toString() })
                    val windows = listing.getJSONArray("windows")
                    val first = windows.getJSONObject(1).getString("window")
                    val second = windows.getJSONObject(0).getString("window")
                    apply(LiveCommand("focus", window = first))
                    check(store.state.value.activeId == a.id)
                    apply(LiveCommand("split", window = first, partner = second))
                    val pair = store.state.value.windows.filter { it.id == a.id || it.id == b.id }
                    check(pair.map { it.ui["mode"] }.toSet() == setOf("left", "right"))
                    check(pair.map { it.ui["group"] }.distinct().single() != null)
                    apply(LiveCommand("minimize", window = second))
                    check(store.state.value.activeId == null)
                    apply(LiveCommand("maximize", window = first))
                    check(store.state.value.activeWindow?.ui?.get("mode") == "max")
                    apply(LiveCommand("float", window = first))
                    check(store.state.value.activeWindow?.ui?.get("mode") == "float")
                    manager.close(b.id)
                    check(!desktop.perform(LiveCommand("focus", window = second)).getBoolean("ok"))
                    gate.focus(false)
                    gate.focus(true)
                    check(!desktop.perform(LiveCommand("home")).getBoolean("ok"))
                    check(store.state.value.activeId == a.id)
                    report.putString("checks", "list privacy, focus, split, minimize pair, maximize, float, stale ID, focus loss")
                } finally {
                    manager.closeMany(setOf(a.id, b.id))
                }
            }
        }
        requireNotNull(checked).getOrThrow()
        check(store.state.value.windows.filter { it.open }.map { it.id } == before.windows.filter { it.open }.map { it.id })
    }
    outcome.exceptionOrNull()?.let { report.putString("error", it.javaClass.simpleName + " at " +
        it.stackTrace.firstOrNull { frame -> frame.fileName == "LiveControlFixture.kt" }?.lineNumber) }
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
