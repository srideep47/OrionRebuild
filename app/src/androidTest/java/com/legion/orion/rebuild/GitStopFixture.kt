package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.os.Build
import android.os.Bundle
import com.legion.orion.rebuild.runtime.GitAccount
import com.legion.orion.rebuild.runtime.prepareGitCommand
import com.legion.orion.rebuild.runtime.openGitCredential
import com.legion.orion.rebuild.ui.captureCommand
import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.*
import kotlin.system.measureTimeMillis

/** Disposable shell children only. No guest, user account, repository or network. */
internal fun Instrumentation.runGitStopFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val account = GitAccount(label = "Orbit", host = "code.example", secret = "synthetic")
        var released = false
        suspend fun child(script: String, started: CompletableDeferred<TerminalSession>? = null) =
            captureCommand { record ->
                TerminalSession.command(listOf("/system/bin/sh", "-c", script),
                    System.getenv(), targetContext.cacheDir, record).also { started?.complete(it) }
            }
        runBlocking { withTimeout(20000) {
            val entering = CompletableDeferred<Unit>()
            val release = java.util.concurrent.CountDownLatch(1)
            val holder = async {
                captureCommand { record ->
                    entering.complete(Unit)
                    check(release.await(3, java.util.concurrent.TimeUnit.SECONDS))
                    TerminalSession.command(listOf("/system/bin/true"), System.getenv(), targetContext.cacheDir, record)
                }
            }
            entering.await()
            var launched = false
            val queued = launch {
                captureCommand { launched = true; error("Cancelled command launched") }
            }
            delay(100)
            queued.cancelAndJoin()
            release.countDown()
            check(!launched && holder.await().exitCode == 0)
            val started = CompletableDeferred<TerminalSession>()
            val ready = CompletableDeferred<TerminalSession>()
            val sibling = async { child("sleep 2; printf sibling; exit 7", ready) }
            var completed = false
            val stopped = launch {
                prepareGitCommand({ token ->
                    val lease = openGitCredential(targetContext.cacheDir, token)
                    com.legion.orion.rebuild.runtime.GitCredentialLease(lease.path, lease.nonce) {
                        lease.close()
                        released = true
                    }
                }, account, listOf("fetch"), true).use {
                    child("printf waiting; exec sleep 12", started)
                    completed = true
                }
            }
            val target = started.await()
            val other = ready.await()
            delay(250)
            check(target.isRunning && other.isRunning)
            check(!released)
            val elapsed = measureTimeMillis { stopped.cancelAndJoin() }
            check(stopped.isCancelled && !completed && !target.isRunning && other.isRunning)
            check(released && elapsed < 1500)
            val kept = sibling.await()
            check(kept.exitCode == 7 && kept.output == "sibling")
            val large = child("head -c 650000 /dev/zero")
            check(large.exitCode == 0 && large.output == "\u0000".repeat(240000) + "\n[Output truncated]")
            val plain = child("if [ -t 1 ] || read line; then exit 42; fi; printf 'left\\n'; printf 'right\\n' >&2")
            check(plain.exitCode == 0 && plain.output == "left\nright\n")
            val marker = "orbit-stop-" + java.util.UUID.randomUUID()
            val signal = targetContext.cacheDir.resolve(marker)
            val inherited = CompletableDeferred<TerminalSession>()
            val waiting = launch {
                child("(echo ready > $marker; sleep 2; echo survived >> $marker) & wait", inherited)
            }
            val parent = inherited.await()
            withTimeout(2000) {
                while (!signal.isFile || signal.length() == 0L) delay(25)
            }
            check(parent.isRunning)
            val inheritedMs = measureTimeMillis { waiting.cancelAndJoin() }
            val closed = CompletableDeferred<TerminalSession>()
            val silent = launch { child("exec 1>&- 2>&-; exec sleep 12", closed) }
            val quiet = closed.await()
            delay(250)
            check(quiet.isRunning)
            val silentMs = measureTimeMillis { silent.cancelAndJoin() }
            check(silentMs < 1500 && quiet.exitCode == 137)
            delay(2100)
            check(signal.readText().trim() == "ready") { "Descendant survived stop" }
            check(signal.delete())
            report.putString("step", "Closed pipe $silentMs ms, descendant stopped. Direct $elapsed ms, inherited pipe $inheritedMs ms, lease released, sibling returned 7, 650000 bytes drained.")
            check(!parent.isRunning && waiting.isCancelled && parent.exitCode == 137) { "Parent alive = " + parent.isRunning }
            check(inheritedMs < 1500) { "Redirected descendant held the output pipe." }
        } }
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
