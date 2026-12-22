package com.legion.orion.rebuild.ui

import androidx.compose.runtime.mutableStateOf
import com.legion.orion.rebuild.shell.ShellWindow
import java.io.File

/** Keep pending selections with their draft across view changes, never in Android saved state. */
internal class AgentAttachments {
    private data class Owner(val agent: Agent, val project: String?, val root: File?, val build: String?)
    private val selections = mutableMapOf<Owner, androidx.compose.runtime.MutableState<List<String>>>()

    fun forChat(window: ShellWindow, agent: Agent, root: File?) =
        selections.getOrPut(Owner(agent, window.projectId, root, window.ui["agentBuild"])) {
            mutableStateOf(emptyList())
        }
}

/** Attachment paths are explicit. Never fall back to a basename search or silently omit a file. */
internal fun attachmentFiles(paths: List<String>, resolve: (String) -> File?): List<File>? {
    val files = ArrayList<File>(paths.size)
    for (path in paths) {
        if (!attachmentPath(path)) return null
        val file = resolve(path)?.takeIf { it.isFile && it.canRead() } ?: return null
        files.add(file)
    }
    return files
}

internal fun attachmentPath(path: String) = path.isNotBlank() && !path.startsWith('/') &&
    path.none { it == '\n' || it == '\r' || it == '\u0000' } &&
    path.split('/').none { it.isEmpty() || it == "." || it == ".." }
