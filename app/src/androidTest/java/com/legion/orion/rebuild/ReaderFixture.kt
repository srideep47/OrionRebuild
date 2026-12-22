package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.foundation.layout.*
import androidx.compose.material3.Surface
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.OrionTheme
import com.legion.orion.rebuild.ui.theme.PillButton
import java.io.File
import java.nio.file.Files
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit

internal fun Instrumentation.runReaderFixture() {
    val report = Bundle()
    var result = Activity.RESULT_CANCELED
    try {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val store = ShellStore.get(targetContext)
        val before = store.state.value
        check(before.jobs.none { it.active } && before.windows.any { it.title.contains("Orbit") })
        check(before.windows.none { it.open && it.ui["min"] != "1" })
        val root = Files.createTempDirectory(targetContext.cacheDir.toPath(), "reader-").toFile()
        val files = AgentTranscriptStore(root)
        val ok = File(root, "agent-transcripts/sample.json")
        val bad = File(root, "agent-transcripts/broken.json")
        try {
            files.save("sample", buildList {
                add(UserMessage("a", "Orbit question"))
                add(AgentText("b", "Hidden needle", true))
                add(UserMessage("c", "Queued needle", true))
                repeat(45) { add(AgentText("row$it", "Reply number $it", false)) }
                add(AgentText("last", "Final Needle answer", false))
            })
            check(!ok.readText().contains("Needle"))
            val saved = files.read("sample")
            check(saved.savedMessages("needle").size == 1)
            bad.writeText("incomplete")
            val broken = try {
                files.read("broken")
                error("corrupt transcript accepted")
            } catch (e: TranscriptUnavailable) {
                listOf(ChatNotice("transcript-unavailable", e.message.orEmpty(), true))
            }
            val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
            val done = CountDownLatch(1)
            runOnMainSync {
                activity.addContentView(ComposeView(activity).apply {
                    setContent {
                        OrionTheme {
                            Surface {
                                var damaged by remember { mutableStateOf(false) }
                                Column(Modifier.fillMaxSize().safeDrawingPadding()) {
                                    Row {
                                        PillButton("Invalid sample", { damaged = true })
                                        if (damaged) PillButton("Finish test", { done.countDown() })
                                    }
                                    key(damaged) {
                                        SavedChatReader("Codex", false, "Draft line\n".repeat(8) + "Draft tail",
                                            if (damaged) broken else saved)
                                    }
                                }
                            }
                        }
                    }
                }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            }
            check(done.await(180, TimeUnit.SECONDS))
            check(bad.readText() == "incomplete")
            check(store.state.value.jobs == before.jobs)
            check(store.state.value.windows.map { it.id }.toSet() == before.windows.map { it.id }.toSet())
            report.putString("reader", "Encrypted round trip, corrupt file preserved, no job or window changes")
            result = Activity.RESULT_OK
        } finally {
            ok.delete()
            bad.delete()
            ok.parentFile?.delete()
            root.delete()
        }
    } catch (e: Exception) { report.putString("error", e.toString()) }
    finish(result, report)
}
