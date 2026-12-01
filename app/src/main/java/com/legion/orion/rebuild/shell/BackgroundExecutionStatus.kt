package com.legion.orion.rebuild.shell

import android.content.Context
import android.os.Build
import android.os.PowerManager
import android.provider.Settings

internal enum class ChildProcessMonitoring {
    Unsupported, Enabled, Disabled, SystemDefault, Unknown
}

internal data class BackgroundExecutionStatus(
    val childMonitoring: ChildProcessMonitoring,
    val batteryExempt: Boolean?,
) {
    companion object {
        fun read(context: Context): BackgroundExecutionStatus {
            val monitoring = if (Build.VERSION.SDK_INT < 31) ChildProcessMonitoring.Unsupported else try {
                val rawValue = Settings.Global.getString(context.contentResolver, "settings_enable_monitor_phantom_procs")
                when {
                    rawValue.isNullOrEmpty() -> ChildProcessMonitoring.SystemDefault
                    rawValue.equals("false", ignoreCase = true) -> ChildProcessMonitoring.Disabled
                    rawValue.equals("true", ignoreCase = true) -> ChildProcessMonitoring.Enabled
                    else -> ChildProcessMonitoring.Unknown
                }
            } catch (_: RuntimeException) {
                // Some Android builds restrict access to this non-SDK setting.
                ChildProcessMonitoring.Unknown
            }
            val batteryExempt = try {
                context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName)
            } catch (_: RuntimeException) {
                null
            }
            return BackgroundExecutionStatus(monitoring, batteryExempt)
        }
    }
}
