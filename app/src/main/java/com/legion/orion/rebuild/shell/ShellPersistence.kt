package com.legion.orion.rebuild.shell

import android.content.Context
import android.util.Log
import com.legion.orion.rebuild.ui.theme.OrionJobState
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject

/** One preferences transaction keeps window links and job metadata in the same generation. */
internal class ShellPersistence(context: Context) {
    private val prefs = context.getSharedPreferences("orion-shell", Context.MODE_PRIVATE)

    fun load(): ShellState {
        val text = prefs.getString("snapshot", null) ?: return ShellState()
        val json = try {
            JSONObject(text)
        } catch (error: JSONException) {
            Log.e("OrionShell", "Could not read the shell snapshot", error)
            prefs.edit().putString("unreadable-snapshot", text).apply()
            return ShellState()
        }
        val windows = json.records("windows") { row ->
            ShellWindow(row.getString("id"), WindowType.valueOf(row.getString("type")), row.nullable("project"),
                row.getString("title"), row.strings("jobs"), row.optBoolean("open", true), row.optBoolean("pinned"),
                row.optInt("scroll"), row.map("ui"))
        }.map { window ->
            if (window.isRetiredAgent) window.copy(open = false, pinned = false) else window
        }
        val windowsById = windows.associateBy { it.id }
        val jobs = json.records("jobs") { row ->
            val window = windowsById[row.getString("window")] ?: return@records null
            // Older snapshots inferred ownership from the window. New jobs retain the
            // original project even if the window later moves to a different workspace.
            val project = if (row.has("project")) row.nullable("project") else window.projectId
            ShellJob(row.getString("id"), window.id, project, JobKind.valueOf(row.getString("kind")),
                row.getString("title"), row.optString("summary"), OrionJobState.valueOf(row.getString("state")),
                row.getLong("start"), row.getLong("update"), row.map("details"), row.optBoolean("seen"))
        }
        val openIds = windows.filter { it.open }.map { it.id }.toSet()
        val point = json.optJSONObject("return")?.takeIf { it.optString("id") in openIds }?.let {
            ReturnPoint(it.getString("id"), it.optInt("scroll"), it.map("ui"))
        }
        val split = json.optJSONObject("split")?.let {
            val ids = it.strings("ids").filter(openIds::contains)
            if (ids.size < 2) null else SplitLayout(ids, it.optDouble("fraction", .5).toFloat().coerceIn(0f, 1f))
        }
        return ShellState(windows.boundArchive(), jobs, json.nullable("active")?.takeIf(openIds::contains), point,
            json.optBoolean("recover"), split = split, keepCpuAwake = json.optBoolean("keepCpuAwake", true),
            keepSessionsAwake = json.optBoolean("keepSessionsAwake"))
    }

    fun save(state: ShellState) {
        val windows = JSONArray()
        for (w in state.windows) windows.put(JSONObject().put("id", w.id).put("type", w.type.name)
            .put("project", w.projectId).put("title", w.title).put("jobs", JSONArray(w.jobIds))
            .put("open", w.open).put("pinned", w.pinned).put("scroll", w.scroll).put("ui", JSONObject(w.ui)))
        val jobs = JSONArray()
        for (j in state.jobs) jobs.put(JSONObject().put("id", j.id).put("window", j.windowId)
            .put("project", j.projectId ?: JSONObject.NULL)
            .put("kind", j.kind.name).put("title", j.title).put("summary", j.summary)
            .put("state", j.state.name).put("start", j.startedAt).put("update", j.updatedAt)
            .put("details", JSONObject(j.details)).put("seen", j.seen))
        val point = state.returnPoint?.let {
            JSONObject().put("id", it.windowId).put("scroll", it.scroll).put("ui", JSONObject(it.ui))
        }
        val split = state.split?.let { JSONObject().put("ids", JSONArray(it.windowIds)).put("fraction", it.fraction.toDouble()) }
        val json = JSONObject().put("version", 1).put("windows", windows).put("jobs", jobs)
            .put("active", state.activeId).put("return", point).put("recover", state.recoveryPending)
            .put("split", split).put("keepCpuAwake", state.keepCpuAwake)
            .put("keepSessionsAwake", state.keepSessionsAwake)
        check(prefs.edit().putString("snapshot", json.toString()).commit()) { "Could not save the Orion workspace" }
    }
}

internal val ShellWindow.isRetiredAgent: Boolean
    get() = type == WindowType.Agent && ui["provider"] == "Gemini"

private fun JSONObject.nullable(key: String): String? = if (isNull(key)) null else getString(key)

private fun JSONObject.strings(key: String): List<String> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { array.opt(it) as? String }
}

private fun JSONObject.map(key: String): Map<String, String> {
    val objectValue = optJSONObject(key) ?: return emptyMap()
    return objectValue.keys().asSequence().associateWith { objectValue.getString(it) }
}

private fun <T> JSONObject.records(key: String, convert: (JSONObject) -> T?): List<T> {
    val array = optJSONArray(key) ?: return emptyList()
    return (0 until array.length()).mapNotNull { index ->
        val item = array.optJSONObject(index) ?: return@mapNotNull null
        try {
            convert(item)
        } catch (error: IllegalArgumentException) {
            Log.w("OrionShell", "Ignoring unknown record in $key", error)
            null
        } catch (error: JSONException) {
            Log.w("OrionShell", "Ignoring unreadable record in $key", error)
            null
        }
    }
}
