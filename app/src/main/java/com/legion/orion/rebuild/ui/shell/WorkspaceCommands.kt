package com.legion.orion.rebuild.ui.shell

import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.os.BatteryManager
import android.provider.Settings
import android.os.StatFs
import com.legion.orion.rebuild.runtime.WorkstationBudget
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.workspace.Project
import org.json.JSONArray
import org.json.JSONObject

/** Local read APIs shared by orionctl, the stdio adapter and the in-process assistant.
 * A socket caller only sees windows and jobs belonging to its resolved project. */
internal object WorkspaceCommands {
    val queries = setOf("system.status", "workspace.status", "jobs.list")

    fun resources(context: Context, state: ShellState): JSONObject {
        val reading = WorkstationBudget.read(context)
        val disk = StatFs(context.filesDir.absolutePath)
        val budget = reading.limits(state).resources
        val battery = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val tenths = battery?.getIntExtra(BatteryManager.EXTRA_TEMPERATURE, Int.MIN_VALUE)
        val level = battery?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1)
        val max = battery?.getIntExtra(BatteryManager.EXTRA_SCALE, -1)
        return JSONObject().put("profile", reading.profile.label).put("cores", reading.cores)
            .put("availableMiB", reading.availableBytes / 1048576)
            .put("totalMiB", reading.totalBytes / 1048576)
            .put("freeStorageMiB", disk.availableBytes / 1048576)
            .put("batteryC", tenths?.takeIf { it != Int.MIN_VALUE }?.div(10.0))
            .put("batteryPercent", if (level != null && level >= 0 && max != null && max > 0) level * 100 / max else null)
            .put("thermal", reading.thermal?.label ?: "unavailable")
            .put("lowMemory", reading.lowMemory).put("powerSaver", reading.powerSaver)
            .put("workers", budget.workers).put("jvmHeapMiB", budget.jvmHeapMib)
    }

    fun query(context: Context, state: ShellState, project: Project, operation: String): JSONObject {
        require(operation in queries)
        if (operation == "system.status") return resources(context, state)
        val tasks = state.jobs.filter { it.projectId == project.id }
        val jobs = JSONArray()
        tasks.sortedByDescending { it.updatedAt }.take(24).forEach { job ->
            jobs.put(JSONObject().put("kind", job.kind.name).put("state", job.state.name)
                .put("needsInput", job.input != null).put("updated", job.updatedAt)
                .put("job", job.id.takeIf { job.details.containsKey("bridge") }))
        }
        val result = JSONObject().put("jobs", jobs).put("activeJobs", tasks.count { it.active })
        if (operation == "workspace.status") {
            val windows = state.windows.filter { it.open && it.projectId == project.id }
            result.put("project", project.name).put("windows", JSONArray(windows.take(80).map {
                JSONObject().put("kind", it.type.name).put("focused", it.id == state.activeId)
                    .put("minimized", it.ui["min"] == "1")
            }))
        }
        return result
    }
}

/** No raw package names, URIs, intent actions or extras from an AI provider. */
internal fun devicePanel(app: String, name: String): Intent? = when (name) {
    "wifi" -> Intent(Settings.ACTION_WIFI_SETTINGS)
    "bluetooth" -> Intent(Settings.ACTION_BLUETOOTH_SETTINGS)
    "battery" -> Intent(Settings.ACTION_BATTERY_SAVER_SETTINGS)
    "orion_settings" -> Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", app, null))
    else -> null
}
