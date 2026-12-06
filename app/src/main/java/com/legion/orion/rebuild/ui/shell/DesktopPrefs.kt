package com.legion.orion.rebuild.ui.shell

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import java.util.Locale

internal data class CustomAgentConfig(
    val endpoint: String = "",
    val model: String = "",
    val apiKey: String = "",
    val temperature: String = "0.2",
) {
    val configured: Boolean get() = endpoint.isNotBlank() && model.isNotBlank()
}

@Stable
internal class DesktopPrefs(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("desktop", Context.MODE_PRIVATE)
    private val agentPrefs = context.applicationContext.getSharedPreferences("orion_agent", Context.MODE_PRIVATE)

    var layoutMode by mutableStateOf(
        DeskLayoutMode.entries.getOrElse(prefs.getInt("desk_layout_mode", 0)) { DeskLayoutMode.Auto }
    )
        private set

    var deskScale by mutableFloatStateOf(
        prefs.getFloat("desk_scale", 1f).takeIf { it in 0.85f..1.75f } ?: 1f
    )
        private set

    var dockPinned by mutableStateOf(prefs.getBoolean("dock_pinned", true))
        private set

    var showWidgets by mutableStateOf(prefs.getBoolean("show_widgets", true))
        private set

    var pinnedWorkbenchIds by mutableStateOf(prefs.getStringSet("pinned_workbench", emptySet()).orEmpty().toSet())
        private set

    var assistantProvider by mutableStateOf(prefs.getString("assistant_provider", "Claude").orEmpty().ifBlank { "Claude" })
        private set

    var customAgent by mutableStateOf(loadCustomAgent())
        private set

    fun updateLayoutMode(mode: DeskLayoutMode) {
        layoutMode = mode
        prefs.edit().putInt("desk_layout_mode", mode.ordinal).apply()
    }

    fun updateDeskScale(scale: Float) {
        val clamped = scale.coerceIn(0.85f, 1.75f)
        deskScale = clamped
        prefs.edit().putFloat("desk_scale", clamped).apply()
    }

    fun updateDockPinned(pinned: Boolean) {
        dockPinned = pinned
        prefs.edit().putBoolean("dock_pinned", pinned).apply()
    }

    fun updateShowWidgets(show: Boolean) {
        showWidgets = show
        prefs.edit().putBoolean("show_widgets", show).apply()
    }

    fun togglePinnedWorkbench(id: String) {
        val next = if (id in pinnedWorkbenchIds) pinnedWorkbenchIds - id else pinnedWorkbenchIds + id
        pinnedWorkbenchIds = next
        prefs.edit().putStringSet("pinned_workbench", next).apply()
    }

    fun updateAssistantProvider(name: String) {
        assistantProvider = name
        prefs.edit().putString("assistant_provider", name).apply()
    }

    fun saveCustomAgent(config: CustomAgentConfig) {
        customAgent = config
        agentPrefs.edit()
            .putString("endpoint", config.endpoint.trim())
            .putString("model", config.model.trim())
            .putString("api_key", config.apiKey.trim())
            .putString("temperature", config.temperature.trim())
            .apply()
    }

    private fun loadCustomAgent() = CustomAgentConfig(
        endpoint = agentPrefs.getString("endpoint", "").orEmpty(),
        model = agentPrefs.getString("model", "").orEmpty(),
        apiKey = agentPrefs.getString("api_key", "").orEmpty(),
        temperature = agentPrefs.getString("temperature", "0.2").orEmpty().ifBlank { "0.2" },
    )
}

@Composable
internal fun rememberDesktopPrefs(): DesktopPrefs {
    val context = LocalContext.current
    return remember(context) { DesktopPrefs(context) }
}

internal data class SystemTelemetry(
    val usedRamGb: String,
    val totalRamGb: String,
    val freeStorageGb: String,
    val cores: Int,
    val batteryPct: Int,
    val thermalLabel: String?,
)

internal fun readSystemTelemetry(context: Context): SystemTelemetry {
    val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
    val mem = ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }
    val total = mem.totalMem
    val used = (total - mem.availMem).coerceAtLeast(0L)
    val freeStorage = runCatching { StatFs(context.filesDir.path).availableBytes }.getOrDefault(0L)
    val batteryIntent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
    val level = batteryIntent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
    val scale = batteryIntent?.getIntExtra(BatteryManager.EXTRA_SCALE, 100) ?: 100
    val pct = if (level >= 0 && scale > 0) level * 100 / scale else -1
    val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
        val power = context.getSystemService(PowerManager::class.java)
        when (power.currentThermalStatus) {
            PowerManager.THERMAL_STATUS_NONE -> "Cool"
            PowerManager.THERMAL_STATUS_LIGHT -> "Warm"
            PowerManager.THERMAL_STATUS_MODERATE -> "Moderate load"
            PowerManager.THERMAL_STATUS_SEVERE,
            PowerManager.THERMAL_STATUS_CRITICAL,
            PowerManager.THERMAL_STATUS_EMERGENCY,
            PowerManager.THERMAL_STATUS_SHUTDOWN -> "Throttled"
            else -> null
        }
    } else null
    fun gb(bytes: Long) = String.format(Locale.US, "%.1f GB", bytes / 1_073_741_824.0)
    return SystemTelemetry(
        usedRamGb = gb(used),
        totalRamGb = gb(total),
        freeStorageGb = gb(freeStorage),
        cores = Runtime.getRuntime().availableProcessors(),
        batteryPct = pct,
        thermalLabel = thermal,
    )
}
