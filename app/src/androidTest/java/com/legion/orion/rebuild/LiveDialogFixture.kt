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
import com.legion.orion.rebuild.ui.shell.LiveControlSlot
import com.legion.orion.rebuild.ui.shell.LocalLiveControls
import com.legion.orion.rebuild.ui.shell.Vision
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.*

/** No document launcher, transfer, credential store or media capture in this fixture. */
internal fun Instrumentation.runLiveDialogFixture() {
    val report = Bundle()
    var result = Activity.RESULT_CANCELED
    try {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val shell = ShellStore.get(targetContext)
        val initial = shell.state.value
        check(initial.jobs.none { it.active } && initial.windows.any { it.title.contains("Orbit") })
        check(initial.windows.none { it.open && it.ui["min"] != "1" })
        val done = CompletableDeferred<Unit>()
        val slot = LiveControlSlot()
        val actions = mutableListOf<String>()
        // Only the presentation slot. Never construct a media controller or open a socket.
        fun publish(muted: Boolean, source: Vision) {
            slot.install(true, muted, source,
                mute = {
                    actions.add(if (muted) "unmute" else "mute")
                    publish(!muted, source)
                },
                stopSharing = {
                    actions.add("stop")
                    publish(muted, Vision.Off)
                },
                end = { actions.add("end") })
        }
        val activity = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        runOnMainSync {
            publish(false, Vision.Screen)
            activity.addContentView(ComposeView(activity).apply {
                setContent {
                    var step by remember { mutableIntStateOf(0) }
                    val dismiss = { step += 1 }
                    val unexpected = { done.completeExceptionally(IllegalStateException("Unexpected confirmation")); Unit }
                    OrionTheme {
                        CompositionLocalProvider(LocalLiveControls provides slot) {
                            Surface(Modifier.fillMaxSize().safeDrawingPadding()) {
                                Column {
                                    key(step) {
                                        when (step) {
                                            0 -> ForgetConnectionSheet(dismiss, unexpected)
                                            1 -> BackupProjectPicker(listOf(Project("orbit", "Orbit", activity.cacheDir)),
                                                dismiss) { unexpected() }
                                            2, 3 -> BackupPassphraseSheet(step == 3, true, dismiss) { _, _ -> unexpected() }
                                            else -> PillButton("Verify cancellations", { done.complete(Unit) })
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
        }
        runBlocking { withTimeout(180_000) { done.await() } }
        report.putString("controls", actions.joinToString())
        check(actions == listOf("mute", "unmute", "stop", "end") && slot.current == null)
        check(shell.state.value.jobs == initial.jobs)
        report.putString("dialogs", "four cancellations, no confirmation or job")
        result = Activity.RESULT_OK
    } catch (error: Exception) {
        report.putString("failure", error.toString())
    }
    finish(result, report)
}
