package com.legion.orion.rebuild.shell

import com.legion.orion.rebuild.ui.theme.OrionJobState

enum class WindowType(val label: String) {
    Terminal("Terminal"), Agent("Agents"), Files("Files"), Editor("Editor"), Git("Git"),
    Build("Build & Run"), Packages("Install tool"), Vm("VM console"), Desktop("Linux desktop"),
    Projects("Projects"), Settings("Settings"), Browser("Browser"), Preview("Preview"),
    TaskManager("Task Manager"),
}

enum class JobKind { Terminal, Agent, Build, Server, Vm, Package, Task }
internal const val AGENT_TERMINAL = "agentTerminal"

enum class JobInput { Approval, Reply }

data class ShellWindow(
    val id: String,
    val type: WindowType,
    val projectId: String?,
    val title: String,
    val jobIds: List<String> = emptyList(),
    val open: Boolean = true,
    val pinned: Boolean = false,
    val scroll: Int = 0,
    val ui: Map<String, String> = emptyMap(),
)

data class ShellJob(
    val id: String,
    val windowId: String,
    val projectId: String?,
    val kind: JobKind,
    val title: String,
    val summary: String,
    val state: OrionJobState,
    val startedAt: Long,
    val updatedAt: Long,
    val details: Map<String, String> = emptyMap(),
    val seen: Boolean = false,
    val stopRequested: Boolean = false,
    val input: JobInput? = null,
    internal val requestId: String? = null,
) {
    val active: Boolean get() = state == OrionJobState.Running || state == OrionJobState.NeedsYou
    internal val isOpenEndedSession: Boolean get() = when (kind) {
        JobKind.Terminal, JobKind.Server, JobKind.Vm -> true
        JobKind.Agent -> details[AGENT_TERMINAL] == "true"
        else -> false
    }
}

data class ReturnPoint(val windowId: String, val scroll: Int, val ui: Map<String, String>)

data class SplitLayout(val windowIds: List<String>, val fraction: Float)

data class ShellState(
    val windows: List<ShellWindow> = emptyList(),
    val jobs: List<ShellJob> = emptyList(),
    val activeId: String? = null,
    val returnPoint: ReturnPoint? = null,
    val recoveryPending: Boolean = false,
    val navigationVersion: Long = 0,
    val split: SplitLayout? = null,
    val keepCpuAwake: Boolean = true,
    val overviewRequested: Boolean = false,
    val keepSessionsAwake: Boolean = false,
) {
    val activeWindow: ShellWindow? get() = windows.find { it.id == activeId && it.open }
    internal val requiresWakeLock: Boolean get() = keepCpuAwake && jobs.any { job ->
        job.state == OrionJobState.Running && (keepSessionsAwake || !job.isOpenEndedSession)
    }
}
