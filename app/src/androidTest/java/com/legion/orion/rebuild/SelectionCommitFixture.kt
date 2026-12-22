package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.SharedPreferences
import android.os.Build
import android.os.Bundle
import android.os.Looper
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.*
import kotlinx.coroutines.*
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/** Each wrapper has an independent selection cache over the same synthetic preference file. */
private class CommitContext(context: Context) : ContextWrapper(context) {
    val afterCommit = AtomicReference<(() -> Boolean)?>(null)
    private val file = context.getSharedPreferences("desktop", MODE_PRIVATE)
    private val wrapped = object : SharedPreferences by file {
        override fun edit(): SharedPreferences.Editor {
            val edit = file.edit()
            return object : SharedPreferences.Editor by edit {
                override fun putString(key: String?, value: String?): SharedPreferences.Editor {
                    edit.putString(key, value)
                    return this
                }
                override fun commit(): Boolean {
                    check(Looper.myLooper() != Looper.getMainLooper())
                    return edit.commit() && (afterCommit.getAndSet(null)?.invoke() ?: true)
                }
            }
        }
    }
    override fun getApplicationContext(): Context = this
    override fun getSharedPreferences(name: String, mode: Int) =
        if (name == "desktop") wrapped else super.getSharedPreferences(name, mode)
}

internal fun Instrumentation.runSelectionCommitFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        SyntheticConnections(targetContext).use { isolated ->
            val context = CommitContext(isolated)
            val reader = DesktopPrefs(context)
            val writer = DesktopPrefs(context)
            val file = isolated.getSharedPreferences("desktop", Context.MODE_PRIVATE)
            fun verify(id: String) {
                for (prefs in listOf(reader, writer, DesktopPrefs(CommitContext(isolated)))) {
                    check(prefs.assistantProvider == "Claude" && prefs.assistantSelection("Claude") == id)
                    check(prefs.assistantSelection("Codex") == null)
                }
                check(file.getString("assistant_window_Claude", null) == id)
                check(!file.contains("assistant_window_Codex"))
            }
            runBlocking(Dispatchers.Main) {
                check(reader.selectAssistant("Claude", "original"))
                val valid = AtomicBoolean(true)
                val draft = reader.draftSelection("Claude", "stale") { valid.get() }
                val written = CompletableDeferred<Unit>()
                val release = CountDownLatch(1)
                context.afterCommit.set {
                    written.complete(Unit)
                    release.await(10, TimeUnit.SECONDS)
                }
                val saving = async { draft() }
                try {
                    withTimeout(5000) { written.await() }
                    check(file.getString("assistant_window_Claude", null) == "stale")
                    check(reader.assistantSelection("Claude") == "original")
                    valid.set(false)
                } finally { release.countDown() }
                check(!saving.await())
                verify("original")
                val chat = ShellWindow("removed", WindowType.Agent, null, "Orbit",
                    ui = mapOf(ASK_ORION to "1", "provider" to "Codex"))
                val state = AtomicReference(ShellState(windows = listOf(chat)))
                context.afterCommit.set { state.set(ShellState()); true }
                check(!writer.selectConversation(ConversationSelection(chat)) { state.get() })
                verify("original")
                context.afterCommit.set { false }
                check(!writer.selectAssistant("Codex", "failed"))
                verify("original")
                val started = CompletableDeferred<Unit>()
                val resume = CountDownLatch(1)
                context.afterCommit.set { started.complete(Unit); resume.await(10, TimeUnit.SECONDS) }
                val older = async { reader.selectAssistant("Codex", "superseded") }
                withTimeout(5000) { started.await() }
                val newer = async(start = CoroutineStart.UNDISPATCHED) { writer.selectAssistant("Claude", "manual") }
                resume.countDown()
                check(!older.await() && newer.await())
                verify("manual")
            }
        }
        report.putString("step", "Delayed draft, removed chat, failed commit and manual supersession passed. Live and fresh readers agree.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(750)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
