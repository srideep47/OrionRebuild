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
import com.legion.orion.rebuild.ui.GitAccountPromptChoice
import com.legion.orion.rebuild.ui.GitPromptQueue
import com.legion.orion.rebuild.ui.theme.OrionTheme
import kotlinx.coroutines.*

/** Concurrent UI reviews with no real jobs, credentials or repository access. */
internal fun Instrumentation.runGitQueueFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        val account = GitAccount(label = "Orbit test", host = "code.example")
        var visible by mutableStateOf<GitAccountPromptState?>(null)
        val queue = GitPromptQueue { visible = it }
        runOnMainSync {
            val panel = ComposeView(host)
            host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            panel.setContent {
                OrionTheme {
                    visible?.let { prompt ->
                        key(prompt.id) {
                            GitPromptReview(prompt, listOf(account), cancel = { queue.respond(prompt.id, null) },
                                add = {}, local = { queue.respond(prompt.id, GitAccountPromptChoice(null)) },
                                submit = { chosen, remember ->
                                    queue.respond(prompt.id, GitAccountPromptChoice(chosen, remember))
                                })
                        }
                    }
                }
            }
        }
        runBlocking {
            withTimeout(180000) {
                withContext(Dispatchers.Main.immediate) {
                    val jobs = (1..4).map { index ->
                        async(start = CoroutineStart.UNDISPATCHED) {
                            queue.await(GitAccountPromptState(id = "q$index", title = "Git review",
                                projectId = "p$index", projectName = "Orbit $index", actionSummary = "git fetch",
                                allowLocalFallback = true, fromAgent = true))
                        }
                    }
                    jobs[1].cancelAndJoin()
                    check(visible?.waiting == 2 && visible?.id == "q1")
                    check(!queue.respond("q3", null))
                    val choice = checkNotNull(jobs[0].await())
                    check(choice.account == account && !choice.remember)
                    check(!queue.respond("q1", choice) && visible?.id == "q3")
                    check(jobs[2].await() == null)
                    check(!queue.respond("q3", choice) && visible?.id == "q4")
                    check(jobs[3].await()?.useLocalFallback == true)
                    check(visible == null)
                }
            }
        }
        report.putString("step", "Four projects. Queued cancellation, account, cancel, local. Three stale or early replies rejected.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(600)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
