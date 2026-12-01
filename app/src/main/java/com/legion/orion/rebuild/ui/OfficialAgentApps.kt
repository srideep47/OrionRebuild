package com.legion.orion.rebuild.ui

import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.widget.Toast
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.platform.LocalContext
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.theme.OrionRow
import com.legion.orion.rebuild.ui.theme.OrionSheet
import com.legion.orion.rebuild.ui.theme.SegmentedControl

internal enum class OfficialAgentApp(val agent: Agent, val title: String, val url: String) {
    ChatGPT(Agent.Codex, "ChatGPT", "https://chatgpt.com/"),
    Codex(Agent.Codex, "Codex on the web", "https://chatgpt.com/codex"),
    Claude(Agent.Claude, "Claude Code", "https://claude.ai/code"),
    Grok(Agent.Grok, "Grok", "https://grok.com/"),
    Antigravity(Agent.Antigravity, "Antigravity", "https://antigravity.google.com/"),
    ;

    fun openInAndroid(context: Context) {
        try {
            context.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(context, "No app can open $title on this device.", Toast.LENGTH_SHORT).show()
        }
    }
}

@Composable
internal fun OfficialAgentApps(projectId: String?, provider: Agent? = null, openSourceTerminal: (() -> Unit)? = null,
                              dismiss: () -> Unit) {
    val context = LocalContext.current
    var android by rememberSaveable { mutableStateOf(false) }
    OrionSheet("Official apps", dismiss) {
        SegmentedControl(listOf("Orion window", "Android app or browser"), if (android) 1 else 0, { android = it == 1 })
        OfficialAgentApp.entries.filter { provider == null || it.agent == provider }.forEach { app ->
            OrionRow(app.title, value = Uri.parse(app.url).host, onClick = {
                dismiss()
                if (android) app.openInAndroid(context)
                else ShellStore.get(context).windows.open(WindowType.Browser, projectId, app.title,
                    initialUi = mapOf("officialApp" to app.name, "url" to app.url))
            })
        }
        if (openSourceTerminal != null) OrionRow("Source-built terminal", onClick = { dismiss(); openSourceTerminal() })
    }
}
