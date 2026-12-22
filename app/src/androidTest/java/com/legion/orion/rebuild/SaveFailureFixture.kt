package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.runtime.SecretBox
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.shell.ASSISTANT_ORIGIN
import com.legion.orion.rebuild.ui.AgentDrafts
import com.legion.orion.rebuild.ui.DraftFiles
import com.legion.orion.rebuild.ui.DraftSaveIssue
import com.legion.orion.rebuild.ui.shell.DesktopPrefs
import com.legion.orion.rebuild.ui.shell.draftDestination
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.KeyGenerator
import kotlinx.coroutines.*

/** Private throwaway storage on the disposable emulator. No changes to device keys or permissions. */
internal fun Instrumentation.runSaveFailureFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val initial = store.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { "Orbit" in it.title })
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val drafts = activity.assistantEditors.drafts
        val home = java.nio.file.Files.createTempDirectory(targetContext.cacheDir.toPath(), "save-test").toFile()
        val locked = AtomicBoolean(true)
        val key = KeyGenerator.getInstance("AES").generateKey()
        val files = DraftFiles(home, SecretBox { check(!locked.get()) { "Synthetic failure" }; key })
        val prompt = "Orbit storage recovery"
        runBlocking {
            withTimeout(120_000) {
                withContext(Dispatchers.Main) {
                    while (activity.askOrionShortcut == null) delay(100)
                    val prefs = DesktopPrefs(activity)
                    val target = prefs.draftDestination(store.state.value)
                    val window = store.windows.open(WindowType.Agent, null, "Orbit save recovery", true,
                        mapOf(ASSISTANT_ORIGIN to "1", "provider" to target.provider, "min" to "1"))
                    drafts.edit(drafts.current, prompt, target)
                    lateinit var receipt: (Boolean) -> Unit
                    check(drafts.tryStage(target) { receipt = it.bind(prefs.draftDestination(window)); true })
                    val editor = AgentDrafts(this, files) {}.forWindow("orbit")
                    val saved = editor.stageNew(prompt) { error("Unexpected checkpoint") }
                    check(!saved && editor.saveIssue == DraftSaveIssue.WriteFailed)
                    receipt(saved)
                    check(drafts.unconfirmed && drafts.current.value == prompt)
                    locked.set(false)
                    editor.retrySave()
                    check(editor.confirmStage(prompt) {})
                    check(withContext(Dispatchers.IO) { files.read("orbit") } == prompt)
                    check(activity.askOrionShortcut?.invoke() == true)
                    report.putString("step", "Check destination chat then reopen Ask Orion")
                    while (store.state.value.activeId != window.id) delay(100)
                    check(drafts.current.value == prompt && store.state.value.windows.size == initial.windows.size + 1)
                    check(prefs.assistantSelection(target.provider) != window.id)
                    report.putString("step", "Edit the draft")
                    while (drafts.current.value == prompt) delay(100)
                    check(!drafts.unconfirmed && store.state.value.jobs == initial.jobs)
                }
            }
        }
        report.putString("step", "Failed write preserved source. Encrypted retry read back. Editing cleared warning.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
