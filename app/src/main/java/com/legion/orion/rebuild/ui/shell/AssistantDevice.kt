package com.legion.orion.rebuild.ui.shell

import android.content.Context
import android.content.Intent
import android.provider.Settings
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.runtime.WorkstationReading
import com.legion.orion.rebuild.runtime.WorkstationBudget
import com.legion.orion.runtime.buildtools.BuildResources
import com.legion.orion.runtime.buildtools.WorkerPolicy

/** Only Ask Orion invokes these local actions. No package names or arbitrary URIs from prompts. */
internal enum class DeviceAction {
    Status, AndroidSettings, Wifi, Bluetooth, Display, Storage,
}

internal fun deviceAction(input: String): DeviceAction? =
    when (input.trim().lowercase().trimEnd('.', '?').removePrefix("orion, ").removePrefix("please ")) {
        "device status", "phone status", "system status", "show device status",
        "show phone status", "how is my phone doing", "build budget", "show build budget" -> DeviceAction.Status
        "open android settings", "open phone settings" -> DeviceAction.AndroidSettings
        "open wi-fi settings", "open wifi settings" -> DeviceAction.Wifi
        "open bluetooth settings" -> DeviceAction.Bluetooth
        "open display settings" -> DeviceAction.Display
        "open storage settings" -> DeviceAction.Storage
        else -> null
    }

internal fun SystemTelemetry.summary(shell: ShellState): String = listOfNotNull(
    "$usedRamGb of $totalRamGb RAM used",
    "$freeStorageGb free storage",
    "$cores CPU cores available",
    batteryPct.takeIf { it in 0..100 }?.let { "Battery $it%" },
    thermalLabel?.let { "Thermal status $it" },
    "${shell.windows.count { it.open }} windows",
    "${shell.jobs.count { it.active }} active jobs",
).joinToString(" · ")

internal fun DeviceAction.openPanel(context: Context) {
    val action = when (this) {
        DeviceAction.AndroidSettings -> Settings.ACTION_SETTINGS
        DeviceAction.Wifi -> Settings.ACTION_WIFI_SETTINGS
        DeviceAction.Bluetooth -> Settings.ACTION_BLUETOOTH_SETTINGS
        DeviceAction.Display -> Settings.ACTION_DISPLAY_SETTINGS
        DeviceAction.Storage -> Settings.ACTION_INTERNAL_STORAGE_SETTINGS
        DeviceAction.Status -> error("Status is handled locally")
    }
    context.startActivity(Intent(action))
}

internal fun WorkstationReading.buildEstimate(shell: ShellState): String {
    val limits = limits(shell, additionalBuild = true)
    val budget = limits.resources
    if (!budget.canStartApk) {
        return "APK build blocked · " + budget.jvmHeapMib + " MiB heap budget, " +
            BuildResources.MIN_APK_HEAP_MIB + " MiB required · " + profile.label +
            " profile. Free RAM and check again."
    }
    val reasons = buildList {
        if (lowMemory) add("Android low memory")
        if (hot) add(if (severeHeat) "severe heat" else "heat")
        if (powerSaver) add("battery saver")
        if (limits.policy == WorkerPolicy.Shared && limits.policyWorkers == budget.workers && cores > budget.workers)
            add("shared desktop")
        if (limits.policy == WorkerPolicy.Automatic && limits.policyWorkers == budget.workers && cores > budget.workers)
            add("one core reserved")
        if (limits.workersPerJob == budget.workers && cores > budget.workers) add("concurrent workloads")
        if (limits.memoryWorkers == budget.workers && budget.workers < 8 && cores > budget.workers)
            add("available RAM")
    }
    val workers = if (budget.workers == 1) "1 worker" else budget.workers.toString() + " workers"
    val capacity = "Next Gradle build estimate · $workers · " + budget.jvmHeapMib + " MiB max heap"
    return listOf(capacity, profile.label + " profile").plus(reasons).joinToString(" · ")
}

internal fun readDeviceStatus(context: Context, shell: ShellState): String {
    val reading = WorkstationBudget.read(context)
    return readSystemTelemetry(context, reading).summary(shell) + "\n" + reading.buildEstimate(shell)
}
