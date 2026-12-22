package com.legion.orion.rebuild.runtime

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.PowerManager
import com.legion.orion.rebuild.shell.JobKind
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.runtime.buildtools.BuildLimits
import com.legion.orion.runtime.buildtools.BuildResources
import com.legion.orion.runtime.buildtools.WorkstationProfile

/** Cheap launch-time sampling. Never alter affinity, clocks or the limits of an already running command. */
internal object WorkstationBudget {
    val profile = WorkstationProfile.identify(Build.MODEL, Build.DEVICE)

    fun sample(context: Context, snapshot: ShellState): BuildResources =
        read(context).limits(snapshot).resources

    fun read(context: Context): WorkstationReading {
        val memory = ActivityManager.MemoryInfo()
        context.getSystemService(ActivityManager::class.java).getMemoryInfo(memory)
        val power = context.getSystemService(PowerManager::class.java)
        val thermal = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            when (power.currentThermalStatus) {
                PowerManager.THERMAL_STATUS_NONE -> DeviceHeat.Cool
                PowerManager.THERMAL_STATUS_LIGHT -> DeviceHeat.Warm
                PowerManager.THERMAL_STATUS_MODERATE -> DeviceHeat.Moderate
                in PowerManager.THERMAL_STATUS_SEVERE..Int.MAX_VALUE -> DeviceHeat.Severe
                else -> null
            }
        } else null
        return WorkstationReading(profile, Runtime.getRuntime().availableProcessors(),
            memory.totalMem, memory.availMem, memory.threshold, memory.lowMemory, power.isPowerSaveMode, thermal)
    }
}

private const val MIB = 1024 * 1024L

internal enum class DeviceHeat(val label: String) {
    Cool("Cool"), Warm("Warm"), Moderate("Moderate load"), Severe("Throttled")
}

/** One sample feeds both device telemetry and the managed launch policy. */
internal data class WorkstationReading(
    val profile: WorkstationProfile,
    val cores: Int,
    val totalBytes: Long,
    val availableBytes: Long,
    val thresholdBytes: Long,
    val lowMemory: Boolean,
    val powerSaver: Boolean,
    val thermal: DeviceHeat?,
) {
    val hot get() = thermal == DeviceHeat.Moderate || severeHeat
    val severeHeat get() = thermal == DeviceHeat.Severe

    // A launch samples after registering its job. A status query has no registered build of its own.
    fun limits(snapshot: ShellState, additionalBuild: Boolean = false): BuildLimits {
        val preview = snapshot.windows.any {
            it.open && it.ui["min"] != "1" && (it.type == WindowType.Preview || it.type == WindowType.Browser)
        }
        val active = snapshot.jobs.filter { it.active }
        val extra = if (additionalBuild) 1 else 0
        return BuildResources.limits(
            cpuCount = cores,
            totalMemoryMib = totalBytes / MIB,
            availableMemoryMib = availableBytes / MIB,
            reservedMemoryMib = maxOf(thresholdBytes / MIB, 512),
            sharingDevice = preview || active.size + extra > 1 || active.any { it.kind == JobKind.Vm },
            powerConstrained = powerSaver || hot,
            workloads = active.count { it.kind == JobKind.Build || it.kind == JobKind.Agent || it.kind == JobKind.Vm } + extra,
            profile = profile,
            severePressure = lowMemory || severeHeat,
        )
    }
}
