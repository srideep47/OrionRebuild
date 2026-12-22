package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.app.PendingIntent
import android.content.Intent
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import java.util.UUID

/** No notification is posted and no PendingIntent is sent. Only synthetic tokens are registered. */
internal fun Instrumentation.runAlertRoutesFixture() {
    val report = Bundle()
    val tokens = mutableSetOf<PendingIntent>()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val id = UUID.randomUUID().toString()
        val owner = ShellWindow("chat", WindowType.Agent, "orbit", "Test", jobIds = listOf(id),
            ui = mapOf("provider" to "Codex", "view" to "chat", "min" to "1"))
        val job = ShellJob(id, owner.id, "orbit", JobKind.Agent, "Test", "private-prompt",
            OrionJobState.NeedsYou, 1, 1, mapOf("provider" to "Codex"), input = JobInput.AgentReview,
            requestId = "private-token", reviewGeneration = 1)
        val shell = ShellState(windows = listOf(owner), jobs = listOf(job))
        fun intent(item: ShellJob) = workspaceIntent(targetContext, WorkNotifications.OPEN_JOB,
            requireNotNull(item.alertIdentity()))
        fun token(value: Intent) = PendingIntent.getActivity(targetContext, 0, value,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE).also { tokens.add(it) }
        val first = intent(job)
        val next = job.copy(reviewGeneration = 2)
        val second = intent(next)
        val failed = job.copy(state = OrionJobState.Failed, input = null, requestId = null)
        val legacy = intent(failed)
        check(!first.toUri(0).contains("private") && !first.toUri(0).contains("orbit"))
        check(token(first) == token(intent(job.copy(updatedAt = 3))))
        check(token(first) != token(second) && token(second) != token(legacy))
        val tap = requireNotNull(first.jobAlert())
        val current = requireNotNull(shell.alertTarget(tap))
        val route = shell.reviewNavigation(current)
        check(route.state.activeId == owner.id && route.state.jobs == shell.jobs)
        check(shell.copy(jobs = listOf(next)).alertTarget(tap) == null)
        check(shell.copy(jobs = listOf(job.copy(stopRequested = true))).alertTarget(tap) == null)
        check(shell.alertTarget(requireNotNull(legacy.jobAlert())) == null)
        check(shell.copy(jobs = listOf(failed)).alertTarget(requireNotNull(legacy.jobAlert())) == failed)
        check(Intent(first).putExtra(WorkNotifications.JOB, "other").jobAlert() == null)
        check(Intent(first).setAction(WorkNotifications.OVERVIEW).jobAlert() == null)
        check(Intent(first).setData(null).jobAlert() == null)
        check(Intent(first).setData(first.data!!.buildUpon().appendPath("extra").build()).jobAlert() == null)
        val store = ShellStore.get(targetContext)
        val before = store.state.value
        check(before.jobs.none { it.active || it.id == id })
        store.handleIntent(first)
        check(first.action == null && store.state.value == before)
        report.putString("step", "Distinct request tokens, exact owner, cancellation and replacement blocked, failure preserved.")
    }
    tokens.forEach { it.cancel() }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
