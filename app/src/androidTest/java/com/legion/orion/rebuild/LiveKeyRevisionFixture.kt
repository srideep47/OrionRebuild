package com.legion.orion.rebuild

import android.app.Activity
import android.app.Instrumentation
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.view.ViewGroup.LayoutParams
import androidx.compose.runtime.*
import androidx.compose.ui.platform.ComposeView
import com.legion.orion.rebuild.ui.VoicePermission
import com.legion.orion.rebuild.ui.shell.LiveKeyDialog
import com.legion.orion.rebuild.ui.shell.LiveKeyStore
import com.legion.orion.rebuild.ui.theme.OrionTheme
import kotlinx.coroutines.*

/** Uses only synthetic strings, a fake permission result and a fake socket callback. */
internal fun Instrumentation.runLiveKeyRevisionFixture() {
    val report = Bundle()
    val result = runCatching {
        check(Build.SUPPORTED_ABIS.first().startsWith("x86"))
        val host = startActivitySync(Intent(targetContext, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)) as MainActivity
        var value = "synthetic-A"
        var failRemoval = true
        val store = LiveKeyStore({ value }, {
            value = it
            if (it.isEmpty() && failRemoval) {
                failRemoval = false
                error("Synthetic failed commit")
            }
        })
        val permission = VoicePermission<LiveKeyStore.Revision>()
        val done = CompletableDeferred<Unit>()
        runOnMainSync {
            val panel = ComposeView(host)
            host.addContentView(panel, LayoutParams(LayoutParams.MATCH_PARENT, LayoutParams.MATCH_PARENT))
            panel.setContent {
                OrionTheme {
                    var step by remember { mutableIntStateOf(0) }
                    key(step) {
                        LiveKeyDialog(store, start = { selected ->
                            if (step == 0) {
                                check(permission.request(selected) {})
                                check(store.update(selected, "synthetic-B")!!.canStart)
                                check(!permission.finish()!!.start { error("Stale start") })
                            } else {
                                check(!failRemoval && selected.start { check(it == "Fixture145") })
                                done.complete(Unit)
                            }
                        }, close = { step++ })
                    }
                }
            }
        }
        runBlocking { withTimeout(180_000) { done.await() } }
        report.putString("step", "Delayed result rejected. Failed removal blocked start. Verified recovery reached fake callback.")
    }
    result.exceptionOrNull()?.let { report.putString("error", it.stackTraceToString().take(700)) }
    finish(if (result.isSuccess) Activity.RESULT_OK else Activity.RESULT_CANCELED, report)
}
