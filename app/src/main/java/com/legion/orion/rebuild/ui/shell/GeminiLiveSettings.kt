package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.ui.theme.OrionColors
import com.legion.orion.rebuild.ui.theme.OrionSwitch
import com.legion.orion.rebuild.ui.theme.OrionType
import com.legion.orion.rebuild.ui.theme.PillButton
import com.legion.orion.rebuild.ui.theme.PillStyle
import androidx.compose.ui.unit.sp
import android.content.Context
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.SecureFlagPolicy
import com.legion.orion.rebuild.runtime.SecretBox
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal object GeminiLiveKey {
    private var instance: LiveKeyStore? = null

    @Synchronized fun get(context: Context): LiveKeyStore = instance ?: LiveKeyStore(
        read = {
            val prefs = context.getSharedPreferences("orion-live-private", Context.MODE_PRIVATE)
            val saved = prefs.getString(PURPOSE, null)
            if (saved != null) SecretBox.device.open(PURPOSE, saved)
            else if (prefs.getBoolean(REMOVED, false)) ""
            else {
                // An optional personal build carries only ciphertext from this installation.
                // Import once so a normal update without the asset keeps working.
                val packaged = try {
                    context.assets.open(ASSET).bufferedReader().use { it.readText().trim() }
                } catch (_: java.io.FileNotFoundException) { "" }
                val value = try {
                    SecretBox.device.open(PURPOSE, packaged)
                } catch (_: javax.crypto.AEADBadTagException) { "" }
                if (value.isNotBlank()) check(prefs.edit().putString(PURPOSE, packaged).commit())
                value
            }
        },
        write = { value ->
            val editor = context.getSharedPreferences("orion-live-private", Context.MODE_PRIVATE).edit()
            if (value.isEmpty()) editor.remove(PURPOSE).putBoolean(REMOVED, true)
            else editor.putString(PURPOSE, SecretBox.device.seal(PURPOSE, value)).remove(REMOVED)
            check(editor.commit())
        },
    ).also { instance = it }

    const val PURPOSE = "gemini-live.api-key.v1"
    const val ASSET = "orion-private/live-v1.sealed"
    private const val REMOVED = "gemini-live.removed"
}

@Composable
internal fun GeminiLiveSettings(start: (LiveKeyStore.Revision) -> Unit, close: () -> Unit) {
    val context = LocalContext.current
    val key = remember(context) { GeminiLiveKey.get(context.applicationContext) }
    LiveKeyDialog(key, start, close)
}

@Composable
internal fun LiveKeyDialog(key: LiveKeyStore, start: (LiveKeyStore.Revision) -> Unit, close: () -> Unit) {
    val scope = rememberCoroutineScope()
    var draft by remember { mutableStateOf("") }
    var revision by remember(key) { mutableStateOf<LiveKeyStore.Revision?>(null) }
    val latest by key.revisions.collectAsState()
    var busy by remember { mutableStateOf(true) }
    var message by remember { mutableStateOf("") }
    var removing by remember { mutableStateOf(false) }
    var manageKey by remember { mutableStateOf(false) }
    val selected = revision
    val stale = !busy && selected !== latest
    val unreadable = selected?.status == LiveKeyStore.Status.Unavailable
    val stored = selected != null && selected.status != LiveKeyStore.Status.Empty
    LaunchedEffect(key) {
        revision = withContext(Dispatchers.IO) { key.load() }
        busy = false
    }
    fun update(value: String) {
        if (busy || selected == null || !selected.current) return
        busy = true
        scope.launch {
            val result = withContext(Dispatchers.IO) { key.update(selected, value) }
            if (result != null) {
                revision = result
                if (result.status != LiveKeyStore.Status.Unavailable) {
                    draft = ""
                    manageKey = false
                    message = if (value.isNotEmpty()) "Saved on this device. Connection untested." else "Key removed."
                }
            }
            removing = false
            busy = false
        }
    }
    Dialog(onDismissRequest = { if (!busy) close() },
        properties = DialogProperties(securePolicy = SecureFlagPolicy.SecureOn)) {
        Surface(shape = androidx.compose.foundation.shape.RoundedCornerShape(28.dp), color = OrionColors.surface1, contentColor = OrionColors.label) {
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.fillMaxWidth(), contentAlignment = androidx.compose.ui.Alignment.Center) {
                    VoiceHalo(92)
                }
                Text("Gemini Live", Modifier.fillMaxWidth(), textAlign = androidx.compose.ui.text.style.TextAlign.Center, style = MaterialTheme.typography.titleLarge)
                if (busy && selected == null) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    return@Column
                }
                if (stale) {
                    Text("The key changed in another window. Reopen Gemini Live to review it.")
                    TextButton(close) { Text("Done") }
                    return@Column
                }
                if (unreadable) Text("Cannot verify the saved key. Replace or remove it before starting voice.")
                if (selected != null && selected.canStart && !manageKey && !removing && draft.isEmpty()) {
                    val context = LocalContext.current
                    var trusted by remember { mutableStateOf(OwnerAccess.enabled(context)) }
                    Row(Modifier.fillMaxWidth(), verticalAlignment = androidx.compose.ui.Alignment.CenterVertically) {
                        Text("Full control of Orion", Modifier.weight(1f), style = OrionType.rowTitle)
                        OrionSwitch(trusted, { trusted = it; OwnerAccess.set(context, it) })
                    }
                    Text(if (trusted) "Voice and text can operate Orion, change project files, run developer commands and delegate tasks. Results can go to Gemini, along with project names and which jobs are running, so Orion can speak up. Stop control pauses access."
                        else "Control starts off. Enable it during a call to use reviewed workspace actions.",
                        style = OrionType.secondary)
                    Text("Voice sends audio to Google and may incur API charges. Sharing is optional. The call goes on when you leave Orion, until you end it or it stays quiet for three minutes.",
                        style = OrionType.secondary.copy(fontSize = 12.5.sp))
                    if (message.isNotBlank()) Text(message)
                    PillButton("Start voice", { if (!busy && selected.canStart && draft.isEmpty() && !removing) start(selected) },
                        Modifier.fillMaxWidth(), enabled = !busy, style = PillStyle.Primary)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        TextButton({ manageKey = true }, enabled = !busy) { Text("Manage key") }
                        TextButton(close, enabled = !busy) { Text("Done") }
                    }
                    return@Column
                }
                Text("Your Google AI Studio key is encrypted on this device. Saving it starts no calls or sharing.",
                    style = MaterialTheme.typography.bodyMedium)
                if (!removing) {
                    OutlinedTextField(value = draft, onValueChange = { draft = it; message = "" },
                        modifier = Modifier.fillMaxWidth(), singleLine = true, enabled = !busy,
                        label = { Text(if (stored) "Replace Gemini API key" else "Gemini API key") },
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        visualTransformation = PasswordVisualTransformation())
                } else Text("Remove the saved Gemini Live key from this device?")
                if (!unreadable && message.isNotBlank()) Text(message)
                if (removing) {
                    Button({ update("") }, enabled = !busy) { Text("Confirm removal") }
                    TextButton({ removing = false }, enabled = !busy) { Text("Cancel") }
                } else {
                    val value = draft.trim()
                    Button({ update(value) }, enabled = !busy && value.isNotEmpty() && value.none { it.isWhitespace() }) {
                        Text(if (stored) "Replace key" else "Save key")
                    }
                    if (stored) TextButton({ removing = true; message = "" }, enabled = !busy) { Text("Remove key") }
                    TextButton(close, enabled = !busy) { Text("Done") }
                }
            }
        }
    }
}
