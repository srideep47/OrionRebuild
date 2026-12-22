package com.legion.orion.rebuild.ui.shell

import org.json.JSONObject
import java.io.File
import java.nio.file.Files

/** Strict wire boundary. Model-supplied paths, labels and commands are never interchangeable. */
internal data class DeskRequest(
    val action: String, val project: String = "", val path: String = "", val text: String = "",
    val agent: String = "", val window: String = "", val direction: String = "", val pixels: Int = 0, val task: String = "",
) {
    companion object {
        fun decode(args: JSONObject): DeskRequest? {
            val action = args.opt("action") as? String ?: return null
            val fields = when (action) {
                "inspect", "projects", "job_status", "resources", "history", "linux_apps" -> emptySet()
                "result", "cancel_task", "launch_linux", "android_panel" -> setOf("text")
                "close" -> setOf("window")
                "follow_up" -> setOf("task", "text")
                "native" -> setOf("project", "text")
                "create_project", "open_project" -> setOf("project")
                "files" -> setOf("project", "path")
                "search", "terminal", "bash" -> setOf("project", "text")
                "delegate" -> setOf("project", "agent", "text")
                "read_file", "open_file", "trash_file" -> setOf("project", "path")
                "create_file", "replace_file" -> setOf("project", "path", "text")
                "browser", "click", "page", "terminal_input", "app", "web" -> setOf("text")
                "adjust" -> setOf("window", "direction", "pixels")
                else -> return null
            }
            for (k in args.keys()) {
                if (k == "action") continue
                if (k !in fields) return null
                if (k == "pixels") {
                    if (args.opt(k) !is Int || args.getInt(k) !in 1..100000) return null
                } else {
                    val v = args.opt(k) as? String ?: return null
                    if (v.length > (if (k == "text") 8192 else 512) ||
                        v.any { it in '\u202a'..'\u202e' || it in '\u2066'..'\u2069' ||
                            (it.isISOControl() && !(k == "text" && it in "\n\t" && action in setOf("delegate","follow_up","create_file","replace_file","bash","app"))) }) return null
                }
            }
            val value = DeskRequest(action, args.optString("project"), args.optString("path"),
                args.optString("text"), args.optString("agent"), args.optString("window"),
                args.optString("direction"), args.optInt("pixels"), args.optString("task"))
            if ("text" in fields && (!args.has("text") || (value.text.isBlank() && !action.endsWith("_file")))) return null
            if ("path" in fields && action != "files" && value.path.isBlank()) return null
            if (action.endsWith("_project") && value.project.isBlank()) return null
            if (action in setOf("result", "cancel_task") && !value.text.matches(Regex("t[1-9][0-9]{0,5}"))) return null
            if (action == "follow_up" && !value.task.matches(Regex("t[1-9][0-9]{0,5}"))) return null
            if (action == "close" && !value.window.matches(Regex("w[1-9][0-9]{0,4}"))) return null
            if (action == "android_panel" && value.text !in setOf("wifi", "bluetooth", "battery", "orion_settings")) return null
            if (action == "native" && value.text !in setOf("doctor", "android.build", "blender.status", "blender.inspect", "workspace.status", "jobs.list")) return null
            if (action == "page" && value.text !in setOf("back","forward","reload","up","down")) return null
            if (action == "delegate" && value.agent !in liveAgents) return null
            if (action == "adjust" && (value.pixels == 0 || !value.window.matches(Regex("w[1-9][0-9]{0,4}")) ||
                    value.direction !in setOf("left","right","up","down","wider","narrower","taller","shorter"))) return null
            return value
        }
    }
}

internal fun safeDeskName(name: String): Boolean {
    val n = name.lowercase()
    return n.isNotBlank() && n == n.trim() && !n.startsWith(".") && '/' !in n && '\\' !in n &&
        n.none { it.isISOControl() } && n !in setOf("id_rsa", "id_ed25519", "local.properties",
            "credentials.json", "secrets.json", "google-services.json", "gradle.properties") &&
        listOf(".key", ".pem", ".jks", ".keystore", ".p12", ".env").none { n.endsWith(it) }
}

internal fun deskFile(root: File, relative: String): File {
    val base = root.canonicalFile
    require(base.isDirectory && base == root.absoluteFile)
    var node = base
    for (part in relative.split('/')) {
        require(safeDeskName(part))
        node = File(node, part)
        require(!Files.isSymbolicLink(node.toPath()))
    }
    require(node.canonicalFile == node)
    return node
}

internal fun deskSearch(root: File, needle: String): List<String> {
    val results = mutableListOf<String>()
    val queue = ArrayDeque<File>()
    queue.add(root)
    var budget = 4000
    while (queue.isNotEmpty() && results.size < 40 && budget > 0) {
        val dir = queue.removeFirst()
        if (dir.canonicalFile != dir) continue
        Files.newDirectoryStream(dir.toPath()).use { entries ->
            for (path in entries) {
                if (--budget <= 0 || results.size == 40) break
                val f = path.toFile()
                if (!safeDeskName(f.name) || Files.isSymbolicLink(path)) continue
                if (f.name.contains(needle, ignoreCase = true)) results.add(f.relativeTo(root).path.take(512))
                if (f.isDirectory && f.name !in setOf("node_modules", "build", "target", "venv")) queue.add(f)
            }
        }
    }
    return results
}
