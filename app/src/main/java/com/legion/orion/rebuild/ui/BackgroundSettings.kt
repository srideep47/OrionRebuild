package com.legion.orion.rebuild.ui

import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.widget.Toast
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.legion.orion.rebuild.shell.BackgroundExecutionStatus
import com.legion.orion.rebuild.shell.ChildProcessMonitoring
import com.legion.orion.rebuild.ui.theme.ListCard
import com.legion.orion.rebuild.ui.theme.OrionRow
import com.legion.orion.rebuild.ui.theme.OrionType
import com.legion.orion.rebuild.ui.theme.PillButton
import com.legion.orion.rebuild.ui.theme.PillStyle
import com.legion.orion.rebuild.ui.theme.SectionHeader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val LocalBackgroundStatus = compositionLocalOf<BackgroundExecutionStatus?> { null }

@Composable
internal fun ProvideBackgroundStatus(content: @Composable () -> Unit) {
    val context = LocalContext.current.applicationContext
    val lifecycle = LocalLifecycleOwner.current.lifecycle
    var status by remember(context) { mutableStateOf<BackgroundExecutionStatus?>(null) }
    LaunchedEffect(context, lifecycle) {
        lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            status = withContext(Dispatchers.IO) { BackgroundExecutionStatus.read(context) }
        }
    }
    CompositionLocalProvider(LocalBackgroundStatus provides status, content = content)
}

private val ChildProcessMonitoring.label: String get() = when (this) {
    ChildProcessMonitoring.Unsupported -> "Not applicable"
    ChildProcessMonitoring.Enabled -> "On"
    ChildProcessMonitoring.Disabled -> "Off"
    ChildProcessMonitoring.SystemDefault -> "System default"
    ChildProcessMonitoring.Unknown -> "Unavailable"
}

private val ChildProcessMonitoring.guidance: String get() = when (this) {
    ChildProcessMonitoring.Unsupported -> "Android introduced this monitor in Android 12."
    ChildProcessMonitoring.Disabled -> "Android reports that child process monitoring is off."
    ChildProcessMonitoring.Enabled -> "Android can stop child processes used by builds, servers and agents."
    ChildProcessMonitoring.SystemDefault -> "Android reports no explicit setting. The phone’s default may limit child processes."
    ChildProcessMonitoring.Unknown -> "Orion couldn’t read this phone’s child process setting."
}

private const val developerGuidance =
    "In Developer options, turn on “Disable child process restrictions” if your phone offers it. This setting applies to all apps."

private fun Context.childProcessCardVisible(monitoring: ChildProcessMonitoring) =
    monitoring != ChildProcessMonitoring.Disabled && monitoring != ChildProcessMonitoring.Unsupported &&
        !getSharedPreferences("background_setup", Context.MODE_PRIVATE).getBoolean("child_process_card_dismissed", false)

@Composable
internal fun ChildProcessSetupCard() {
    val monitoring = LocalBackgroundStatus.current?.childMonitoring ?: return
    val context = LocalContext.current
    val prefs = remember(context) { context.getSharedPreferences("background_setup", Context.MODE_PRIVATE) }
    var dismissed by remember(prefs, monitoring) { mutableStateOf(!context.childProcessCardVisible(monitoring)) }
    if (dismissed) return
    ListCard {
        Column(Modifier.padding(horizontal = 14.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Text("Keep Linux jobs running", style = OrionType.rowTitle)
            Text("${monitoring.guidance} $developerGuidance", style = OrionType.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PillButton("Developer options", { context.openDeveloperOptions() }, style = PillStyle.Tinted)
                PillButton("Dismiss", {
                    dismissed = true
                    prefs.edit().putBoolean("child_process_card_dismissed", true).apply()
                }, style = PillStyle.Plain)
            }
        }
    }
}

@Composable
internal fun BackgroundLimitsSettings() {
    val context = LocalContext.current
    val status = LocalBackgroundStatus.current
    val monitoring = status?.childMonitoring
    SectionHeader("Android limits")
    ListCard {
        OrionRow("Child process monitoring", value = monitoring?.label ?: "Checking…", divider = true)
        if (monitoring != null && monitoring != ChildProcessMonitoring.Unsupported) {
            OrionRow("Open Developer options", divider = true, onClick = { context.openDeveloperOptions() })
        }
        val batteryLabel = when {
            status == null -> "Checking…"
            status.batteryExempt == true -> "Exempt"
            status.batteryExempt == false -> "Optimized"
            else -> "Unavailable"
        }
        OrionRow("Battery optimization", value = batteryLabel, divider = status != null)
        if (status != null) {
            val request = status.batteryExempt == false
            OrionRow(if (request) "Request battery exemption" else "Review battery settings", onClick = {
                context.openBatterySettings(request)
            })
        }
    }
    // The card above already explains this until it is dismissed.
    val explained = monitoring != null && remember(context) { context.childProcessCardVisible(monitoring) }
    if (monitoring != null && !explained) {
        val explanation = if (monitoring == ChildProcessMonitoring.Disabled || monitoring == ChildProcessMonitoring.Unsupported)
            monitoring.guidance else "${monitoring.guidance} $developerGuidance"
        Text(explanation, style = OrionType.secondary)
    }
    Text("A battery exemption allows Orion to use the CPU and network during Doze. Long-running jobs can use more battery.",
        style = OrionType.secondary)
}

// Users of this sideloaded workstation can explicitly request Doze access for interactive, long-running Linux jobs.
@SuppressLint("BatteryLife")
private fun Context.openBatterySettings(request: Boolean) {
    val appUri = Uri.fromParts("package", packageName, null)
    val intents = buildList {
        if (request) add(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, appUri))
        add(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
        add(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, appUri))
    }
    openSystemSettings(intents, "Open Android Settings and look for Orion under battery optimization.")
}

private fun Context.openDeveloperOptions() = openSystemSettings(
    listOf(Intent(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS)),
    "Open Android Settings and search for Developer options.",
)

private fun Context.openSystemSettings(intents: List<Intent>, unavailable: String) {
    for (intent in intents) {
        try {
            startActivity(intent)
            return
        } catch (_: ActivityNotFoundException) {
            // Some vendors only expose a parent settings screen.
        } catch (_: SecurityException) {
            // A manufacturer or managed device can restrict a particular entry point.
        }
    }
    Toast.makeText(this, unavailable, Toast.LENGTH_LONG).show()
}
