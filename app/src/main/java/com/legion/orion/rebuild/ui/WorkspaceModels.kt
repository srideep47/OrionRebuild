package com.legion.orion.rebuild.ui

import com.legion.orion.rebuild.runtime.GitAccount
import com.legion.orion.rebuild.runtime.VmGuest
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.workspace.ProjectCommands
import com.legion.orion.terminal.TerminalSession
import java.io.File
import java.util.UUID

enum class Panel(val label: String) {
    Agents("Agents"), Files("Files"), Terminal("Terminal"), Git("Git"), Build("Build")
}

data class WorkspaceEntry(
    val name: String,
    val isDirectory: Boolean,
    val relativePath: String,
    val sizeBytes: Long = 0L,
    val lastModifiedMs: Long = 0L,
    val childCount: Int = -1,
)
data class WorkspaceDocument(
    val relativePath: String,
    val text: String,
    val savedText: String = text,
    val file: File? = null,
    val isBinary: Boolean = false,
    val format: PreviewFormat = classifyFileFormat(relativePath),
    val recovery: EditorRecovery? = null,
    // Copies retain identity across keystrokes. Reopening the path starts a different buffer.
    internal val bufferId: UUID = UUID.randomUUID(),
) {
    val isDirty: Boolean get() = !isBinary && text != savedText
}

enum class ProjectAction(val label: String) { Build("Build"), Run("Run") }

data class ProjectTask(
    val action: ProjectAction,
    val terminal: TerminalSession? = null,
    val stopping: Boolean = false,
    val exitCode: Int? = null,
) {
    val active: Boolean get() = exitCode == null
}

data class TerminalTabState(
    val id: String,
    val label: String,
    val android: Boolean,
    val session: TerminalSession? = null,
)

data class ProjectState(
    val panel: Panel = Panel.Agents,
    val directory: String = "",
    val entries: List<WorkspaceEntry> = emptyList(),
    val openDocuments: List<WorkspaceDocument> = emptyList(),
    val activeDocumentPath: String? = null,
    val document: WorkspaceDocument? = null,
    val selectedPath: String? = null,
    val gitStatus: String = "",
    val gitDiff: String = "",
    /** `git diff --numstat` for unstaged then staged changes. */
    val gitNumstat: String = "",
    /** Recent commits as `hash<TAB>age<TAB>author<TAB>subject` lines. */
    val gitLog: String = "",
    /** Local branches as `*|space<TAB>name<TAB>upstream tracking` lines. */
    val gitBranches: String = "",
    val gitBusy: Boolean = false,
    val commands: ProjectCommands = ProjectCommands(),
    val projectTask: ProjectTask? = null,
    val canBuildApk: Boolean = false,
    val buildLog: String = "",
    val building: Boolean = false,
    val apk: File? = null,
    val terminal: TerminalSession? = null,
    val extraTerminals: List<TerminalTabState> = emptyList(),
    val tools: TerminalSession? = null,
    val agent: TerminalSession? = null,
    val agentName: String? = null,
    val graphicalSocket: File? = null,
)

data class GitAccountPromptState(
    val id: String = UUID.randomUUID().toString(),
    val title: String,
    val actionSummary: String,
    val destinations: com.legion.orion.rebuild.runtime.GitDestinationReview? = null,
    val waiting: Int = 0,
    val projectId: String,
    val projectName: String,
    val preselectedAccountId: String? = null,
    val allowLocalFallback: Boolean = false,
    val fromAgent: Boolean = false,
)

data class WorkspaceUiState(
    val projects: List<Project> = emptyList(),
    val selected: Project? = null,
    val focusedWindowId: String? = null,
    val sessions: Map<String, ProjectState> = emptyMap(),
    val gitAccounts: List<GitAccount> = emptyList(),
    val projectGitBindings: Map<String, String?> = emptyMap(),
    val gitAccountPrompt: GitAccountPromptState? = null,
    val setup: String = "Preparing ARM64 Linux",
    val ready: Boolean = false,
    val setupFailed: Boolean = false,
    val startup: StartupSetup = StartupSetup(),
    val creating: Boolean = false,
    val demo: DemoProgress? = null,
    val vmSession: TerminalSession? = null,
    val vmGuest: VmGuest = VmGuest.Debian,
    val vmDisplay: File? = null,
    val ubuntuDesktopInstalled: Boolean = false,
    val vmMessage: String = "",
    val vmPreparing: Boolean = false,
    val vmRunning: Boolean = false,
    val notice: String? = null,
) {
    val current: ProjectState get() = sessions[focusedWindowId ?: selected?.id] ?: ProjectState()
}

/**
 * Providers with an [acpCommand] use the shared Agent Client Protocol client for chat.
 */
enum class Agent(val label: String, val binary: String, val documentation: String, val launchArgs: List<String> = emptyList(),
                 val acpCommand: List<String>? = null) {
    Claude("Claude Code", "claude", "https://code.claude.com/docs/en/setup"),
    // PRoot cannot report process start times, so Codex's pid-managed background server fails to start.
    Codex("Codex", "codex", "https://developers.openai.com/codex/cli/", listOf("--no-daemon", "--ask-for-approval", "on-request")),
    Grok("Grok Build", "grok", "https://docs.x.ai/build/overview", acpCommand = listOf("grok", "agent", "stdio")),
    Antigravity("Antigravity CLI", "agy", "https://antigravity.google/docs/getting-started?tab=cli",
        acpCommand = listOf("agy", "acp"));

    internal fun sessionOptions(packageName: String, sourceBuild: Boolean = false): List<String> = when {
        this == Claude && packageName == "com.legion.orion.rebuild.honorqa" -> listOf("--model", "haiku", "--effort", "low")
        this == Grok && sourceBuild -> listOf("--no-auto-update", "--leader-socket", "/tmp/orion-grok-src.sock")
        else -> emptyList()
    }
}
