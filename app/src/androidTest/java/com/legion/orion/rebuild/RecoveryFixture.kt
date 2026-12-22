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
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.*
import java.io.File
import java.util.UUID

/** Two instrumentation processes. Persist a synthetic pending review, never a live approval. */
internal fun Instrumentation.runRecoveryFixture(id: String, seed: Boolean) {
    check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
    val name = "qa-recovery-" + UUID.fromString(id)
    val home = File(targetContext.cacheDir, name)
    val isolated = object : ContextWrapper(targetContext) {
        override fun getSharedPreferences(key: String, mode: Int) =
            baseContext.getSharedPreferences(name, Context.MODE_PRIVATE)
    }
    val persistence = ShellPersistence(isolated)
    val report = Bundle()
    var result = Activity.RESULT_CANCELED
    val scope = CoroutineScope(Dispatchers.Main.immediate + SupervisorJob())
    val files = DraftFiles(home)
    val drafts = AgentDrafts(scope, files) { error(it) }
    val session = customSessionKey("chat", "offline", "Fixture", "orbit")
    val turn = "synthetic-turn"
    val older = "older-turn"
    val original = "Interrupted Orbit request"
    val newer = "Newer Orbit draft"
    val editorId = "chat\u0000$session"
    val olderId = "$editorId\u0000interrupted:$older"
    val recoveryId = "$editorId\u0000interrupted:$turn"
    try {
        val initial = ShellStore.get(targetContext).state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        runBlocking {
            withTimeout(135_000) {
                if (seed) {
                    check(home.mkdir())
                    val job = ShellJob("job", "chat", "drive", JobKind.Agent, "Orion Agent", "Working",
                        OrionJobState.Running, 1, 1, mapOf("provider" to "Orion", CUSTOM_TURN to turn))
                    val window = ShellWindow("chat", WindowType.Agent, "drive", job.title, jobIds = listOf(job.id),
                        ui = mapOf("provider" to "Orion", "customProject" to "orbit"))
                    val waiting = ShellState(windows = listOf(window), jobs = listOf(job))
                        .beginReview(job.id, "orbit", "never-restore", 2)
                    check(waiting.jobs.single().reviewPending)
                    files.write(editorId, original)
                    withContext(Dispatchers.Main) {
                        val editor = drafts.forWindow("chat", session)
                        while (!editor.loaded) delay(20)
                        editor.checkpoint(turn, original)
                        editor.update(newer)
                        editor.flushPending()
                    }
                    while (files.read(editorId) != newer) delay(20)
                    check(files.read(recoveryId) == original)
                    // Simulate a second interrupted send with the editor clear still outstanding.
                    files.write(olderId, newer)
                    val prior = job.copy(id = "prior", state = OrionJobState.Interrupted,
                        details = job.details + (CUSTOM_TURN to older))
                    persistence.save(waiting.copy(jobs = waiting.jobs + prior))
                    val snapshot = isolated.getSharedPreferences("orion-shell", 0).getString("snapshot", "")!!
                    check(listOf(original, newer, "never-restore").none { snapshot.contains(it) })
                    check(File(home, "agent-drafts").listFiles()!!.none { it.readText().contains("Orbit") })
                    report.putString("seed", "pending snapshot and three encrypted texts")
                } else {
                    check(home.isDirectory)
                    val recovered = persistence.load().afterProcessRestart(3)
                    val job = recovered.jobs.single { it.id == "job" }
                    check(job.state == OrionJobState.Interrupted && !job.active && !job.reviewPending)
                    check(job.input == null && job.requestId == null && job.reviewProjectId == null)
                    val turns = recovered.interruptedCustomTurns("chat")
                    check(turns.toSet() == setOf(turn, older))
                    check(recovered.interruptedCustomTurns("other").isEmpty())
                    val done = CompletableDeferred<Unit>()
                    val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
                    withContext(Dispatchers.Main) {
                        val sources = turns.map { drafts.interrupted("chat", session, it) }
                        val source = sources[turns.indexOf(turn)]
                        val duplicate = sources[turns.indexOf(older)]
                        val editor = drafts.forWindow("chat", session)
                        val other = drafts.forWindow("chat", customSessionKey("chat", "offline", "Fixture", "other"))
                        while (!duplicate.loaded || !source.loaded || !editor.loaded || !other.loaded) delay(20)
                        check(!other.reviewFrom(source).allowed)
                        activity.addContentView(ComposeView(activity).apply {
                            setContent {
                                val text by editor
                                val remaining by source
                                val copy by duplicate
                                OrionTheme {
                                    Surface {
                                        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(12.dp)) {
                                            Text("Editor: $text")
                                            InterruptedRequests(sources, editor, "Fixture", "Orbit", "orbit", busy = false)
                                            if (text == newer && copy.isEmpty()) PillButton("Empty test editor", { editor.update("") })
                                            if (text == original && remaining.isEmpty()) {
                                                PillButton("Verify recovery", { done.complete(Unit) })
                                            }
                                        }
                                    }
                                }
                            }
                        }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
                    }
                    done.await()
                    while (files.read(recoveryId).isNotEmpty() || files.read(olderId).isNotEmpty()) delay(20)
                    check(files.read(editorId) == original)
                    check(ShellStore.get(targetContext).state.value.jobs == initial.jobs)
                    report.putString("recovered", "no approval, duplicate resolved, occupied draft protected, scoped transfer saved")
                    files.write(editorId, "")
                    File(home, "agent-drafts").delete()
                    home.delete()
                    targetContext.deleteSharedPreferences(name)
                }
            }
        }
        report.putInt("pid", android.os.Process.myPid())
        result = Activity.RESULT_OK
    } catch (error: Exception) {
        report.putString("failure", error.toString())
    } finally { scope.cancel() }
    finish(result, report)
}
