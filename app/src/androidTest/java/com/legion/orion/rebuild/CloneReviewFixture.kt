package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.runtime.GitAccount
import com.legion.orion.rebuild.ui.NewProjectDialog
import com.legion.orion.rebuild.ui.theme.OrionTheme
import com.legion.orion.rebuild.workspace.Starter
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Exercises the real review sheet with an in-memory account swap and a recording submit callback. */
internal fun Instrumentation.runCloneReviewFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val signal = targetContext.cacheDir.resolve("orbit-clone-change")
        check(!signal.exists())
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val ended = CountDownLatch(1)
        val first = GitAccount(label = "Orbit personal", host = "code.example", secret = "synthetic-A")
        val second = first.copy(label = "Orbit work", secret = "synthetic-B")
        val other = first.copy(id = "other", host = "other.example", label = "Wrong host")
        var accounts by mutableStateOf(listOf(first, other))
        var submissions = 0
        var correct = false
        runOnMainSync {
            val panel = ComposeView(host)
            host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            panel.setContent {
                OrionTheme {
                    NewProjectDialog({ ended.countDown() }, "Orbit sample", accounts, { }) { name, starter, review, init ->
                        submissions++
                        correct = name == "Orbit sample" && starter == Starter.Empty && !init &&
                            review?.remote?.url == "https://code.example/team/orbit.git" &&
                            review.account == second && review.rememberAccount && review.current(accounts)
                        ended.countDown()
                    }
                }
            }
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + 240000
        while (!signal.exists() && ended.count > 0 && android.os.SystemClock.elapsedRealtime() < deadline)
            Thread.sleep(250)
        check(signal.exists() && submissions == 0)
        runOnMainSync { accounts = listOf(second, other) }
        check(ended.await(120, TimeUnit.SECONDS))
        waitForIdleSync()
        check(correct && submissions == 1)
        report.putString("step", "One reviewed clone request with the replacement account. No Git execution.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
