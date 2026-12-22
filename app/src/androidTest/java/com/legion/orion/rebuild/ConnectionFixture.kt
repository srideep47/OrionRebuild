package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Context
import android.content.ContextWrapper
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.ForgetConnectionAction
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import com.legion.orion.rebuild.ui.shell.DesktopPrefs
import com.legion.orion.rebuild.ui.shell.draftEndpoint
import com.legion.orion.rebuild.ui.shell.draftDestination
import com.legion.orion.rebuild.ui.shell.ProjectDraft
import com.legion.orion.rebuild.ui.shell.HandoffRequest
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.ui.theme.OrionTheme
import com.legion.orion.rebuild.ui.theme.PillButton
import java.util.UUID
import kotlinx.coroutines.*

/** Two independent preference readers backed only by a unique synthetic store. */
internal fun Instrumentation.runConnectionFixture() {
    var result = Activity.RESULT_CANCELED
    val report = Bundle()
    val sandbox = SyntheticConnections(targetContext)
    try {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val shell = ShellStore.get(targetContext)
        val initial = shell.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        val first = DesktopPrefs(sandbox)
        val other = DesktopPrefs(sandbox)
        val alpha = CustomAgentConfig("http://127.0.0.1:1/v1", "Alpha")
        val beta = alpha.copy(model = "Beta")
        val done = CompletableDeferred<Unit>()
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runBlocking {
            withContext(Dispatchers.Main) {
                first.unlockAgent()
                check(first.saveCustomAgent(alpha, 0))
                other.unlockAgent()
                first.updateAssistantProvider("Orion")
                val project = Project("orbit", "Orbit", targetContext.cacheDir)
                val source = ShellWindow("chat", WindowType.Agent, project.id, "Synthetic",
                    ui = mapOf("provider" to "Orion", "customProject" to project.id))
                val origin = first.draftDestination(source)
                val endpoint = requireNotNull(first.draftEndpoint("Orion"))
                val handoff = HandoffRequest(source, endpoint)
                val draft = ProjectDraft(project, "Orion", "Alpha", "local", endpoint)
                val reviewed = first.connectionRevision
                // Even a replacement that returns to the original values invalidates a review.
                check(other.saveCustomAgent(beta, reviewed))
                check(other.saveCustomAgent(alpha, reviewed + 1))
                check(!first.reviewCurrent(origin.connectionRevision))
                check(!first.reviewCurrent(endpoint.revision))
                check(!first.saveCustomAgent(CustomAgentConfig(), reviewed))
                check(first.connectionRevision == 3L && first.customAgent == alpha)
                val current = first.draftEndpoint("Orion")
                check(origin != first.draftDestination(source))
                check(!handoff.current("Codex", current))
                check(!draft.isCurrent(listOf(project), "Orion", "Alpha", "local", current))
                check(draft.copy(endpoint = current).isCurrent(listOf(project), "Orion", "Alpha", "local", current))
                report.putString("drafts", "old reviews rejected before and after reload, new review accepted")
                val writers = listOf(first, other).map { reader ->
                    async { reader.saveCustomAgent(alpha, 3) }
                }
                check(writers.awaitAll().count { it } == 1)
                check(first.connectionRevision == 4L && other.connectionRevision == 4L)
                activity.addContentView(ComposeView(activity).apply {
                    setContent {
                        val scope = rememberCoroutineScope()
                        var scheduled by remember { mutableStateOf(false) }
                        OrionTheme {
                            Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                                Column {
                                    Text("Current model " + first.customAgent.model)
                                    if (!scheduled) PillButton("Replace in 12 seconds", {
                                        scheduled = true
                                        scope.launch {
                                            delay(12_000)
                                            if (!first.saveCustomAgent(beta, 4)) {
                                                done.completeExceptionally(IllegalStateException("Replacement failed"))
                                            }
                                        }
                                    })
                                    ForgetConnectionAction(first.connectionRevision, first.customAgent.model, true) {
                                        done.completeExceptionally(IllegalStateException("Unexpected confirmation"))
                                    }
                                    if (first.customAgent == beta) PillButton("Verify replacement", { done.complete(Unit) })
                                }
                            }
                        }
                    }
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            withTimeout(120_000) { done.await() }
            withContext(Dispatchers.Main) {
                check(!other.saveCustomAgent(CustomAgentConfig(), 4))
                val reopened = DesktopPrefs(sandbox)
                reopened.unlockAgent()
                check(reopened.connectionRevision == 5L && reopened.customAgent == beta)
            }
        }
        check(shell.state.value.jobs == initial.jobs)
        report.putString("connection", "stale removals rejected, one writer, replacement preserved on reopen")
        result = Activity.RESULT_OK
    } catch (error: Exception) {
        report.putString("failure", error.toString())
    } finally {
        sandbox.close()
    }
    finish(result, report)
}

internal class SyntheticConnections(context: Context) : ContextWrapper(context), java.io.Closeable {
    private val prefix = "qa-connection-" + UUID.randomUUID()
    override fun getApplicationContext(): Context = this
    override fun getSharedPreferences(name: String, mode: Int) =
        baseContext.getSharedPreferences("$prefix-$name", Context.MODE_PRIVATE)

    override fun close() {
        baseContext.deleteSharedPreferences("$prefix-orion_agent")
        baseContext.deleteSharedPreferences("$prefix-desktop")
    }
}
