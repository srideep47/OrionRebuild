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
import com.legion.orion.rebuild.ui.GitPromptReview
import com.legion.orion.rebuild.ui.GitAccountPromptState
import com.legion.orion.rebuild.runtime.GitDestinations
import com.legion.orion.rebuild.ui.theme.OrionTheme
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

/** Exercises the real review sheet with an in-memory account swap and a recording submit callback. */
internal fun Instrumentation.runGitReviewFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val signal = targetContext.cacheDir.resolve("orbit-review-change")
        check(!signal.exists())
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val ended = CountDownLatch(1)
        val first = GitAccount(label = "Orbit personal", host = "code.example", secret = "synthetic-A")
        val second = first.copy(label = "Orbit work", secret = "synthetic-B")
        val added = first.copy(id = "new", label = "Orbit added", secret = "synthetic-C")
        var accounts by mutableStateOf(listOf(first))
        val listing = (1..14).joinToString("") { "r$it\thttps://code.example/team/repo-$it (push)\n" } +
            "origin\thttps://sample@code.example/a (push)\norigin\thttps://fetch.example/b (fetch)\n"
        val prompt = GitAccountPromptState(title = "Agent request: git push", projectName = "Orbit sample",
            projectId = "sample", actionSummary = "git push origin " + "long-branch-".repeat(9) + "end-of-command",
            destinations = GitDestinations(listing, true).review, fromAgent = true, allowLocalFallback = true)
        var submissions = 0
        var correct = false
        runOnMainSync {
            val panel = ComposeView(host)
            host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            panel.setContent {
                OrionTheme {
                    GitPromptReview(prompt, accounts, cancel = { ended.countDown() },
                        add = { accounts = listOf(second, added) }, local = { ended.countDown() },
                        submit = { chosen, remember ->
                            submissions++
                            correct = chosen == added && !remember
                            ended.countDown()
                        })
                }
            }
        }
        val deadline = android.os.SystemClock.elapsedRealtime() + 240000
        while (!signal.exists() && ended.count > 0 && android.os.SystemClock.elapsedRealtime() < deadline)
            Thread.sleep(250)
        check(signal.exists() && submissions == 0)
        check(signal.delete())
        runOnMainSync { accounts = listOf(second) }
        check(ended.await(120, TimeUnit.SECONDS))
        waitForIdleSync()
        check(correct && submissions == 1)
        report.putString("step", "Added account submitted once, remember off. No Git execution.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
