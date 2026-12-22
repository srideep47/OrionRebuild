package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.runtime.*
import androidx.compose.foundation.layout.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.theme.PillButton
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.OrionTheme
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow

/** The synthetic queue advances as soon as the first edit is typed. */
internal fun Instrumentation.runQueuedEditFixture(recover: Boolean = false) {
    val report = Bundle()
    val outcome = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        val item = UserMessage("synthetic", "Orbit", queued = true)
        var calls = 0
        val fake = object : NativeAgentChat {
            override val state = MutableStateFlow(AgentChatState(Agent.Codex, listOf(item), connected = true))
            override fun start(): Job = error("No provider")
            override fun sendWithMedia(text: String, mediaFiles: List<java.io.File>): Boolean { calls++; return false }
            override fun editQueued(key: String, text: String): Boolean { calls++; return false }
            override fun sendNow(request: QueuePromotion) = error("No sends")
            override fun choose(itemKey: String, optionId: String) = error("No permissions")
            override fun cancel() = Unit
            override fun close() = Unit
        }
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val done = CompletableDeferred<String>()
        runOnMainSync {
            if (recover) fake.state.value = fake.state.value.disconnected(true)
            val edit = MessageEdit(item, if (recover) null else fake)
            activity.addContentView(ComposeView(activity).apply {
                setContent {
                    val frame by fake.state.collectAsState()
                    LaunchedEffect(edit.text) {
                        if (!recover && edit.text != item.text) {
                            fake.state.value = frame.copy(items = listOf(item.copy(queued = false)))
                        }
                    }
                    OrionTheme {
                        var opened by remember { mutableStateOf(!recover) }
                        if (!opened) UnsentMessage(frame.unsent.single()) { opened = true }
                        else MessageEditSheet(edit, fake, frame, apply = { edit.applyTo(fake) },
                            stage = { done.complete(it) }, close = { done.complete("") })
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        val result = runBlocking { withTimeout(120_000) { done.await() } }
        check(result == (if (recover) "Orbit" else "OrbitZ") && calls == 0 && store.state.value.jobs == initial.jobs)
    }
    report.putString("queuedEdit", outcome.exceptionOrNull()?.toString() ?: "Exact local draft, zero adapter calls")
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** A synthetic queue exercises the real message bubble without starting any provider. */
internal fun Instrumentation.runPromotionFixture() {
    val report = Bundle()
    val outcome = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        val active = UserMessage("active", "First")
        val second = UserMessage("two", "Orbit second", true)
        val third = UserMessage("three", "Orbit third", true)
        val queue = ArrayDeque(listOf(second, third))
        val initialFrame = AgentChatState(Agent.Codex, connected = true).startTurn(active)
        val stale = QueuePromotion(second, initialFrame)
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val done = CompletableDeferred<Boolean>()
        runOnMainSync {
            var frame by mutableStateOf(initialFrame)
            var accepted = 0
            activity.addContentView(ComposeView(activity).apply {
                setContent {
                    OrionTheme {
                        Column(Modifier.fillMaxWidth().statusBarsPadding()) {
                            val displayed = frame
                            for (message in listOf(second, third)) {
                                UserBubble(message, onEdit = { done.complete(false) }, next = displayed.nextMessageKey == message.key,
                                    onSendNow = if (displayed.nextMessageKey != null) null else ({
                                        val tap = QueuePromotion(message, displayed)
                                        if (queue.promote(tap, frame) { it }) {
                                            accepted++
                                            frame = frame.copy(nextMessageKey = message.key)
                                        }
                                    }))
                            }
                            if (displayed.nextMessageKey != null) PillButton("Verify queue", {
                                val once = !queue.promote(stale, frame) { it }
                                val started = frame.finishTurn().startTurn(queue.removeFirst())
                                done.complete(once && accepted == 1 && started.activeMessageKey == third.key &&
                                    !queue.promote(stale, started) { it } && queue.single() == second)
                            })
                        }
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        check(runBlocking { withTimeout(120_000) { done.await() } })
        check(store.state.value.jobs == initial.jobs)
    }
    report.putString("promote", outcome.exceptionOrNull()?.toString() ?: "Selected third once, second retained, stale taps rejected")
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Run in two independent instrumentations using a new UUID and no real project. */
internal fun Instrumentation.runQueueBackup(token: String, seed: Boolean) {
    val report = Bundle()
    val outcome = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val home = java.io.File(targetContext.cacheDir, "queue-" + java.util.UUID.fromString(token))
        val files = DraftFiles(home)
        val identity = "orbit" + 0.toChar() + "queue:test"
        runBlocking {
            withTimeout(10000) {
                val drafts = AgentDrafts(this, files) { error(it) }
                val backup = drafts.queue(identity)
                if (seed) {
                    check(files.read(identity).isEmpty())
                    val observer = QueueObserver(null, { true }, { it == token }, { backup })
                    val message = UserMessage("test", "Original", true)
                    val frame = AgentChatState(Agent.Codex, connected = true)
                        .startTurn(UserMessage("active", "Active")).withQueued(message)
                    observer.observe(null, frame)
                    check(observer.backup == null)
                    repeat(1000) { observer.observe(token, frame.copy(model = it.toString())) }
                    observer.observe(token, frame.withQueued(message.copy(text = "Synthetic Orbit edit")))
                    files.write("composer", "Newer draft")
                    while ("Synthetic Orbit edit" !in files.read(identity)) delay(10)
                    check(home.walk().filter { it.isFile }.none { "Synthetic Orbit edit" in it.readText() })
                } else {
                    while (backup.recovered.isEmpty()) delay(10)
                    val card = backup.recovered.single()
                    check(card.text == "Synthetic Orbit edit" && card.key != "test")
                    check(files.read(identity + "other").isEmpty())
                    backup.dismiss(card)
                    while (files.read(identity).isNotEmpty()) delay(10)
                }
            }
        }
    }
    report.putString("queue", outcome.exceptionOrNull()?.toString() ?: "seed=$seed pid=" + android.os.Process.myPid())
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Read a queueSeed checkpoint in another process and try recovery over a newer draft. */
internal fun Instrumentation.runQueueReview(token: String) {
    val report = Bundle()
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    val outcome = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val home = java.io.File(targetContext.cacheDir, "queue-" + java.util.UUID.fromString(token))
        val files = DraftFiles(home)
        val identity = "orbit" + 0.toChar() + "queue:test"
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val done = CompletableDeferred<Unit>()
        runOnMainSync {
            val drafts = AgentDrafts(scope, files) { done.completeExceptionally(IllegalStateException(it)) }
            val observer = QueueObserver(token, { true }, { error("Unexpected bind") }, { drafts.queue(identity) })
            val frame = AgentChatState(Agent.Codex, connected = true)
            observer.observe(token, frame)
            val backup = checkNotNull(observer.backup)
            val editor = drafts.forWindow("composer")
            var draft by editor
            activity.addContentView(ComposeView(activity).apply {
                setContent {
                    OrionTheme {
                        val card = backup.recovered.singleOrNull()
                        var edit by remember { mutableStateOf<MessageEdit?>(null) }
                        var blocked by remember { mutableStateOf(false) }
                        if (card != null && editor.loaded) {
                            UnsentMessage(card, dismiss = {
                                check(blocked && draft == "Newer draft")
                                backup.dismiss(card)
                                done.complete(Unit)
                            }) { edit = MessageEdit(card, null) }
                            edit?.let { review ->
                                MessageEditSheet(review, null, frame, apply = { error("No send") },
                                    stage = { text ->
                                        check(text == "Synthetic Orbit edit" && draft == "Newer draft")
                                        blocked = !editor.stageIfEmpty(text)
                                        !blocked
                                    }, close = { edit = null })
                            }
                        }
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        runBlocking {
            withTimeout(90000) {
                done.await()
                while (files.read(identity).isNotEmpty()) delay(10)
                check(files.read("composer") == "Newer draft")
            }
        }
    }
    scope.cancel()
    report.putString("queueReview", outcome.exceptionOrNull()?.toString()
        ?: "Newer draft protected, backup dismissed, pid=" + android.os.Process.myPid())
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}

/** Local synthetic decisions. No connected agent or tool handler. */
internal fun Instrumentation.runApprovalScopeFixture(compact: Boolean = false) {
    val report = Bundle()
    val outcome = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val done = CompletableDeferred<String>()
        val request = PermissionItem("local", "Synthetic Orbit review", listOf(
            PermissionOption("forever", "Allow every future request for this tool", "allow_always"),
            PermissionOption("no", "Deny once", "reject_once")))
        runOnMainSync {
            activity.addContentView(ComposeView(activity).apply {
                setContent {
                    OrionTheme {
                        val guard = remember { ApprovalGuard() }
                        var second by remember { mutableStateOf(false) }
                        val card = remember(second) {
                            if (!second) request else PermissionItem("another", "Second Orbit review", listOf(
                                PermissionOption("yes", "Allow once", "allow_once"),
                                PermissionOption("no", "Deny once", "reject_once")))
                        }
                        key(card.key) {
                            Box(if (compact) Modifier.wrapContentWidth().width(268.dp) else Modifier.fillMaxWidth()) {
                                PendingApprovalCard(card, if (compact && !second) 2 else 1, compact, guard = guard) {
                                    if (compact && !second) {
                                        if (it == "forever") second = true else done.complete("unexpected")
                                    } else done.complete(it)
                                }
                            }
                        }
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.WRAP_CONTENT))
        }
        check(runBlocking { withTimeout(150000) { done.await() } } == "no")
        check(store.state.value.jobs == initial.jobs)
    }
    report.putString("scope", outcome.exceptionOrNull()?.toString() ?: "Denied once, no job")
    finish(if (outcome.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
