package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import java.util.UUID

/** Three separate application processes sharing only an isolated fixture snapshot. */
internal fun Instrumentation.runRestartPersistenceFixture(token: String, phase: String) {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val name = "synthetic-restart-" + UUID.fromString(token)
        val isolated = object : ContextWrapper(targetContext) {
            override fun getSharedPreferences(key: String, mode: Int) =
                baseContext.getSharedPreferences(name, Context.MODE_PRIVATE)
        }
        val disk = ShellPersistence(isolated)
        val tab = ShellJob("a", "win", "orbit", JobKind.Terminal, "Orbit", "Synthetic",
            OrionJobState.Interrupted, 1, 2, mapOf("shell" to "ubuntu", "terminalTab" to "first"))
        val other = tab.copy(id = "separate", details = tab.details + ("terminalTab" to "second"))
        val moved = tab.copy(id = "moved", projectId = "previous", seen = true)
        val detached = tab.copy(id = "detached", projectId = null, seen = true)
        val failed = tab.copy(id = "failed", state = OrionJobState.Failed, details = tab.details + (RESTART_OF to "a"))
        fun child(id: String, parent: String) = tab.copy(id = id, state = OrionJobState.Running,
            details = tab.details + mapOf(RESTART_OF to parent, "terminalTab" to id))
        fun save(jobs: List<ShellJob>) {
            val owner = ShellWindow("win", WindowType.Terminal, "orbit", "Orbit", jobs.map { it.id }.reversed())
            disk.save(ShellState(listOf(owner), jobs, recoveryPending = true))
        }
        fun pending(shell: ShellState) = shell.jobs.filter { !it.seen && it.state == OrionJobState.Interrupted }.map { it.id }
        if (phase == "restartSeed") {
            check(disk.load().jobs.isEmpty())
            save(listOf(child("b", "failed"), failed, detached, moved, other, tab))
            report.putString("step", "Saved active retry with independent tab and failure.")
        } else {
            val raw = disk.load()
            check(raw.jobs.containsAll(listOf(failed, moved, detached, other)))
            val restored = raw.afterProcessRestart(10)
            check(restored.jobs.none { it.active })
            if (phase == "restartAgain") {
                check(pending(restored) == listOf("b", "separate"))
                save(listOf(child("c", "b")) + restored.jobs)
                report.putString("step", "First restore retained two interruptions. Saved another attempt.")
            } else {
                check(pending(restored) == listOf("c", "separate"))
                check(restored.jobs.size == 7)
                val dismissed = restored.dismissInterrupted(restored.jobs)
                disk.save(dismissed)
                check(pending(disk.load().afterProcessRestart(11)).isEmpty())
                report.putString("step", "Second restore kept seven records, two actionable interruptions, dismissal and project identity.")
            }
        }
        report.putInt("pid", android.os.Process.myPid())
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(650)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
