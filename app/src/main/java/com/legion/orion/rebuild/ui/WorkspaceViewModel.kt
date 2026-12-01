package com.legion.orion.rebuild.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.compose.runtime.mutableStateMapOf
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.legion.orion.rebuild.runtime.AgentInstaller
import com.legion.orion.rebuild.runtime.LinuxRuntime
import com.legion.orion.rebuild.runtime.LinuxVm
import com.legion.orion.rebuild.runtime.ShellResult
import com.legion.orion.rebuild.runtime.VmGuest
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.workspace.ProjectCommands
import com.legion.orion.rebuild.workspace.Projects
import com.legion.orion.rebuild.workspace.Starter
import com.legion.orion.runtime.buildtools.ApkInstaller
import com.legion.orion.runtime.buildtools.BuildToolchain
import com.legion.orion.runtime.buildtools.GradleBuildRunner
import com.legion.orion.runtime.buildtools.OfflineAndroidBuilder
import com.legion.orion.runtime.buildtools.ToolchainInstaller
import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI

/** Owns front ends and child processes for the lifetime of the Orion application process. */
class WorkspaceViewModel private constructor(private val app: Application) {
    companion object {
        @Volatile private var instance: WorkspaceViewModel? = null
        fun get(app: Application): WorkspaceViewModel = instance ?: synchronized(this) {
            instance ?: WorkspaceViewModel(app).also { instance = it }
        }
    }

    private data class Target(val project: Project, val key: String) {
        val id get() = project.id
        val root get() = project.root
        val name get() = project.name
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val shell = ShellStore.get(app)
    private val transcripts = JobTranscripts(app.filesDir)
    fun jobLog(job: ShellJob): String = transcripts.read(job.id)

    private val projects = Projects(app)
    private val linux = LinuxRuntime(app)
    private val vm = LinuxVm(app)
    private val tools = BuildToolchain(app)
    private val buildLock = Mutex()
    private val fileRequests = mutableMapOf<String, Long>()
    private val _state = MutableStateFlow(WorkspaceUiState(ubuntuDesktopInstalled = vm.ubuntuInstalled))
    val state = _state.asStateFlow()

    init {
        scope.launch { linux.watchDns() }
        val records = allProjects()
        _state.update { it.copy(projects = records) }
        (records.firstOrNull { it.id == projects.selected } ?: records.firstOrNull())?.let(::select)
        scope.launch {
            shell.state.map { snapshot ->
                snapshot.windows.filter { it.open }.mapTo(mutableSetOf()) { it.id }.apply {
                    snapshot.jobs.filter { it.active }.forEach { add(it.windowId) }
                }
            }.distinctUntilChanged().collect { retained ->
                _state.update { state ->
                    val keys = retained + state.projects.map { it.id }
                    state.copy(sessions = state.sessions.filterKeys { it in keys })
                }
                fileRequests.keys.retainAll(retained)
            }
        }
        prepare()
    }

    fun prepare() {
        _state.update { it.copy(setupFailed = false, setup = "Preparing ARM64 Linux") }
        scope.launch {
            try {
                linux.prepare { message -> _state.update { it.copy(setup = message) } }
                withContext(Dispatchers.IO) { listOf("Projects", "Documents", "Downloads").forEach { File(linux.drive, it).mkdirs() } }
                _state.update { it.copy(ready = true, setup = "Ubuntu 24.04 · ARM64", projects = allProjects()) }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.update { it.copy(setup = error.message ?: "Linux setup failed.", setupFailed = true) }
            }
        }
    }

    fun notice(message: String?) { _state.update { it.copy(notice = message) } }

    fun select(project: Project) {
        projects.selected = project.id
        initialize(Target(project, project.id))
        _state.update { it.copy(selected = project, focusedWindowId = null) }
    }

    private fun initialize(target: Target, window: ShellWindow? = null) {
        if (target.key in _state.value.sessions) return
        val apk = File(app.filesDir, "outputs/${target.id}/app-debug.apk").takeIf { it.isFile }
        val saved = window?.ui.orEmpty()
        update(target) { it.copy(apk = apk, commands = projects.commands(target.project),
            canBuildApk = hasAndroidBuild(target), directory = saved["directory"].orEmpty(),
            selectedPath = saved["path"]?.ifEmpty { null }) }
        saved["document"]?.takeIf { it.isNotEmpty() }?.let { path ->
            runAction {
                val value = withContext(Dispatchers.IO) { projects.read(target.project, path) }
                update(target) { if (it.document == null) it.copy(document = WorkspaceDocument(path, value)) else it }
            }
        }
    }

    private fun target(window: ShellWindow): Target? {
        val project = _state.value.projects.find { it.id == window.projectId } ?: return null
        return Target(project, window.id).also { initialize(it, window) }
    }

    fun focusWindow(window: ShellWindow, startTerminal: Boolean = true) {
        val target = target(window)
        _state.update { it.copy(selected = target?.project ?: it.selected, focusedWindowId = window.id) }
        if (target != null) projects.selected = target.id
        prepareWindow(window, startTerminal)
    }

    fun prepareWindow(window: ShellWindow, startTerminal: Boolean) {
        val target = target(window) ?: return
        when (window.type) {
            WindowType.Terminal -> if (startTerminal && session(target).terminal == null &&
                shell.state.value.windows.find { it.id == window.id }?.jobIds?.isEmpty() == true) {
                startShell(window)
            }
            WindowType.Files, WindowType.Editor -> refreshFiles(target)
            WindowType.Git -> {
                val path = _state.value.sessions[target.id]?.selectedPath
                if (path != null) update(target) { it.copy(selectedPath = path) }
                refreshGit(target)
            }
            WindowType.Build -> {
                val commands = projects.commands(target.project)
                update(target) { it.copy(commands = commands) }
                refreshApkAvailability(target)
            }
            else -> Unit
        }
    }

    fun create(name: String, starter: Starter, remote: String = "", initializeGit: Boolean = true) {
        if (_state.value.creating) return
        val clone = remote.trim().takeIf(String::isNotEmpty)
        val sourceWindow = shell.state.value.activeId
        libraryOperation(if (clone != null) "Clone project" else null, name) { log ->
            _state.update { it.copy(creating = true) }
            try {
                val project = withContext(Dispatchers.IO) {
                    if (clone != null) {
                        val uri = URI(clone)
                        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null) {
                            "Use an HTTPS Git URL without credentials. For SSH, run git clone in the terminal."
                        }
                    }
                    projects.create(name, starter) {
                        if (clone != null) cloneRepository(it, clone, requireNotNull(log))
                        else if (initializeGit) git(it, "init", "--initial-branch=main").requireSuccess()
                    }
                }
                if (shell.state.value.activeId == sourceWindow) select(project)
            } finally {
                _state.update { it.copy(creating = false, projects = allProjects()) }
            }
        }
    }

    // ---------------------------------------------------------------------------------------------
    // The Orion drive: one root folder, like a PC's C: drive. Any folder on it can be opened by an app.

    // A function, not a property: init {} reads it before later properties are initialized.
    private val drivePrefs get() = app.getSharedPreferences("drive", android.content.Context.MODE_PRIVATE)

    private fun recentFolders(): List<String> =
        drivePrefs.getString("recent", "").orEmpty().split('\n').filter(String::isNotBlank)

    private fun folderProject(relative: String) = Project(FOLDER_PREFIX + relative,
        relative.substringAfterLast('/').ifEmpty { "Orion" }, File(linux.drive, relative))

    private fun allProjects(): List<Project> {
        val drive = if (linux.drive.isDirectory) listOf(Project(DRIVE_ID, "Orion", linux.drive)) +
            recentFolders().map(::folderProject).filter { it.root.isDirectory } else emptyList()
        return drive + projects.list()
    }

    /** Opens a folder on the drive as a workspace for an app, and remembers it as recent. */
    fun openFolder(relative: String): Project {
        val clean = relative.trim('/')
        if (clean.isEmpty()) return Project(DRIVE_ID, "Orion", linux.drive)
        val recent = (listOf(clean) + recentFolders().filterNot { it == clean }).take(24)
        drivePrefs.edit().putString("recent", recent.joinToString("\n")).apply()
        val project = folderProject(clean)
        _state.update { it.copy(projects = allProjects()) }
        return project
    }

    fun createFolder(relative: String): Project? {
        val clean = relative.trim('/')
        val name = clean.substringAfterLast('/')
        if (name.isBlank() || name.startsWith(".")) { notice("Choose a folder name."); return null }
        val dir = File(linux.drive, clean)
        if (!dir.isDirectory && !dir.mkdirs()) { notice("Could not create $name."); return null }
        return openFolder(clean)
    }

    /** Visible folders on the drive: everything in Projects, then the top level. */
    fun driveFolders(): List<String> {
        val top = linux.drive.listFiles().orEmpty().filter { it.isDirectory && !it.name.startsWith(".") }.map { it.name }.sorted()
        val inProjects = File(linux.drive, "Projects").listFiles().orEmpty()
            .filter { it.isDirectory && !it.name.startsWith(".") }.map { "Projects/" + it.name }.sorted()
        return inProjects + top
    }

    /** The drive folder a Files window is showing, as a workspace other apps can open. */
    fun folderAt(projectId: String?, directory: String): Project? {
        val base = when {
            projectId == DRIVE_ID -> ""
            projectId?.startsWith(FOLDER_PREFIX) == true -> projectId.removePrefix(FOLDER_PREFIX)
            else -> return _state.value.projects.find { it.id == projectId }?.takeIf { directory.isEmpty() }
        }
        return openFolder(listOf(base, directory).filter(String::isNotEmpty).joinToString("/"))
    }

    fun importProject(uri: Uri) {
        if (_state.value.creating) return
        val sourceWindow = shell.state.value.activeId
        libraryOperation("Import project", "Reading project ZIP") {
            _state.update { it.copy(creating = true) }
            try {
                val project = withContext(Dispatchers.IO) {
                    projects.importArchive(uri) {
                        if (!File(it.root, ".git").exists()) git(it, "init", "--initial-branch=main").requireSuccess()
                    }
                }
                if (shell.state.value.activeId == sourceWindow) select(project)
            } finally {
                _state.update { it.copy(creating = false, projects = allProjects()) }
            }
        }
    }

    fun exportProject(uri: Uri, projectId: String? = null) {
        val current = _state.value
        val project = if (projectId == null) current.selected else current.projects.find { it.id == projectId }
        if (project == null) return
        libraryOperation("Export project", project.name) {
            withContext(Dispatchers.IO) { projects.exportArchive(project, uri) }
            notice("Exported ${project.name}")
        }
    }

    private fun libraryOperation(title: String?, summary: String, work: suspend (JobTranscripts.Writer?) -> Unit) {
        if (title == null) {
            runAction { work(null) }
            return
        }
        val current = shell.state.value.activeWindow?.takeIf { it.type == WindowType.Projects }
        val origin = current ?: shell.windows.open(WindowType.Projects, null, background = true)
        tracked(origin.id, JobKind.Task, title, emptyMap(), summary) { log ->
            work(log)
            0
        }
        if (current == null) shell.windows.close(origin.id)
    }

    fun importFiles(uris: List<Uri>, origin: ShellWindow? = null) = current(origin) { project ->
        val folder = session(project).directory
        runAction {
            try {
                withContext(Dispatchers.IO) { uris.forEach { projects.importFile(project.project, folder, it) } }
            } finally {
                refreshFiles(project, folder)
            }
        }
    }

    fun panel(panel: Panel) = current { project ->
        update(project) { it.copy(panel = panel) }
        when (panel) {
            Panel.Terminal -> ensureShell(project)
            Panel.Files -> refreshFiles(project)
            Panel.Git -> refreshGit(project)
            Panel.Build -> refreshApkAvailability(project)
            else -> Unit
        }
    }

    fun refreshFiles(origin: ShellWindow? = null) = current(origin) { refreshFiles(it) }

    private fun refreshFiles(project: Target, directory: String? = null) {
        val path = directory ?: session(project).directory
        val request = (fileRequests[project.key] ?: 0L) + 1
        fileRequests[project.key] = request
        runAction {
            val entries = withContext(Dispatchers.IO) {
                val root = projects.resolve(project.project, path)
                val hideDotFiles = project.id == DRIVE_ID || project.id.startsWith(FOLDER_PREFIX)
                root.listFiles().orEmpty().filter { it.name != ".git" && !(hideDotFiles && it.name.startsWith(".")) }.map { file ->
                    val relative = listOf(path, file.name).filter(String::isNotEmpty).joinToString("/")
                    WorkspaceEntry(file.name, file.isDirectory, relative)
                }.sortedWith(compareBy<WorkspaceEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
            }
            if (fileRequests[project.key] != request) return@runAction
            update(project) { it.copy(directory = path, entries = entries) }
            shell.windows.saveUi(project.key, mapOf("directory" to path))
        }
    }

    fun up() = current { project ->
        refreshFiles(project, session(project).directory.substringBeforeLast('/', ""))
    }

    fun openEntry(entry: WorkspaceEntry, origin: ShellWindow? = null) = current(origin) { project ->
        if (entry.isDirectory) refreshFiles(project, entry.relativePath)
        else if (session(project).document?.isDirty == true) notice("Save or close the current file first.")
        else runAction {
            val value = withContext(Dispatchers.IO) { projects.read(project.project, entry.relativePath) }
            update(project) {
                it.copy(document = WorkspaceDocument(entry.relativePath, value), selectedPath = entry.relativePath)
            }
            update(Target(project.project, project.id)) { it.copy(selectedPath = entry.relativePath) }
            shell.windows.saveUi(project.key, mapOf("document" to entry.relativePath, "path" to entry.relativePath))
        }
    }

    fun newEntry(name: String, folder: Boolean, origin: ShellWindow? = null) = current(origin) { project ->
        val path = session(project).directory
        runAction {
            withContext(Dispatchers.IO) { projects.createEntry(project.project, path, name, folder) }
            refreshFiles(project, path)
        }
    }

    fun rename(entry: WorkspaceEntry, name: String, origin: ShellWindow? = null) = current(origin) { project ->
        runAction {
            withContext(Dispatchers.IO) { projects.renameEntry(project.project, entry.relativePath, name) }
            val parent = entry.relativePath.substringBeforeLast('/', "")
            val replacement = listOf(parent, name.trim()).filter(String::isNotEmpty).joinToString("/")
            update(project) {
                val selected = it.selectedPath
                if (selected != null && (selected == entry.relativePath || selected.startsWith(entry.relativePath + "/"))) {
                    it.copy(selectedPath = replacement + selected.removePrefix(entry.relativePath))
                } else it
            }
            refreshFiles(project)
        }
    }

    fun delete(entry: WorkspaceEntry, origin: ShellWindow? = null) = current(origin) { project ->
        runAction {
            withContext(Dispatchers.IO) { projects.deleteEntry(project.project, entry.relativePath) }
            update(project) {
                val selected = it.selectedPath
                if (selected == entry.relativePath || selected?.startsWith(entry.relativePath + "/") == true) {
                    it.copy(selectedPath = null)
                } else it
            }
            refreshFiles(project)
        }
    }

    fun edit(text: String, origin: ShellWindow? = null) = current(origin) { project ->
        update(project) { it.copy(document = it.document?.copy(text = text)) }
    }

    fun closeDocument(origin: ShellWindow? = null) = current(origin) { project ->
        update(project) { it.copy(document = null) }
        shell.windows.saveUi(project.key, mapOf("document" to ""))
    }

    fun save(origin: ShellWindow? = null) = current(origin) { project ->
        val document = session(project).document ?: return@current
        runAction {
            withContext(Dispatchers.IO) {
                projects.save(project.project, document.relativePath, document.savedText, document.text)
            }
            update(project) {
                val open = it.document
                if (open?.relativePath == document.relativePath && open.savedText == document.savedText) {
                    it.copy(document = open.copy(savedText = document.text))
                } else it
            }
            notice("Saved ${document.relativePath}")
        }
    }

    private fun window(target: Target, type: WindowType): ShellWindow =
        shell.state.value.windows.find { it.id == target.key && it.type == type }
            ?: shell.windows.open(type, target.id)

    private fun hasLiveJob(windowId: String) = shell.state.value.jobs.any { it.windowId == windowId && it.active }

    private fun launchWindow(existing: ShellWindow): ShellWindow =
        if (hasLiveJob(existing.id)) shell.windows.open(existing.type, existing.projectId,
            background = shell.state.value.activeId != existing.id) else existing

    fun openShell() = current { startShell(window(it, WindowType.Terminal)) }
    fun ensureShell() = current { ensureShell(it) }
    private fun ensureShell(target: Target) {
        val window = window(target, WindowType.Terminal)
        if (window.jobIds.isEmpty()) startShell(window)
    }

    fun startShell(window: ShellWindow, android: Boolean = false) {
        val origin = launchWindow(window)
        val target = target(origin) ?: return
        val title = if (android) "Android shell" else "Ubuntu terminal"
        tracked(origin.id, JobKind.Terminal, title, mapOf("shell" to if (android) "android" else "ubuntu"),
            "Interactive session in ${target.name}") { log ->
            if (!android) linux.prepare {}
            terminalJob({
                if (android) linux.androidTerminal(target.root, log::append)
                else linux.terminal(target.root, record = log::append)
            }) { next -> update(target) { it.copy(terminal = next) } }
        }
    }

    fun agent(agent: Agent, origin: ShellWindow? = null) = current(origin) { startAgent(window(it, WindowType.Agent), agent) }

    private val chats = mutableStateMapOf<String, NativeAgentChat>()

    private fun sourceBuildPath(agent: Agent): String? = when (agent) {
        Agent.Codex, Agent.Grok -> "/opt/orion/source-builds/${agent.binary}/bin/${agent.binary}"
        else -> null
    }

    internal fun hasSourceBuild(agent: Agent): Boolean = sourceBuildPath(agent)?.let {
        val file = linux.guestFile(it)
        file.isFile && file.canExecute()
    } == true

    internal fun openSourceTerminal(window: ShellWindow, agent: Agent) {
        if (!hasSourceBuild(agent)) { notice("The source-built executable is unavailable."); return }
        val terminal = shell.windows.open(WindowType.Agent, window.projectId, "${agent.label} (source)",
            initialUi = mapOf("provider" to agent.name, "view" to "terminal", "agentBuild" to "source"))
        startAgent(terminal, agent)
    }

    private fun executable(window: ShellWindow, agent: Agent): String =
        if (window.ui["agentBuild"] == "source") sourceBuildPath(agent) ?: agent.binary else agent.binary

    /** The native chat running in a window, if any. */
    internal fun chat(windowId: String): NativeAgentChat? = chats[windowId]

    /**
     * Starts the provider's chat client for this window. Each turn is a job, so a
     * running reply, a permission request and a finished answer appear on Home, in Activity and as
     * notifications like any other work.
     */
    internal fun startChat(window: ShellWindow, agent: Agent) {
        if (chats[window.id]?.state?.value?.ended == false) return
        chats.remove(window.id)?.close()
        val project = _state.value.projects.find { it.id == window.projectId }
            ?: run { notice("Choose a project first."); return }
        shell.windows.saveUi(window.id, mapOf("provider" to agent.name, "view" to "chat"))
        var jobId: String? = null
        val events = object : ChatEvents {
            override fun turnStarted(summary: String) {
                val current = jobId
                if (current != null && shell.state.value.jobs.any { it.id == current && it.active }) shell.jobs.updateSummary(current, summary)
                else jobId = runCatching {
                    shell.jobs.start(window.id, JobKind.Agent, agent.label, summary, mapOf("provider" to agent.name)) {
                        chats[window.id]?.cancel()
                    }
                }.getOrNull()
            }
            override fun turnEnded(summary: String, failed: Boolean) {
                jobId?.let { shell.jobs.finish(it, if (failed) 1 else 0, summary) }
                jobId = null
            }
            override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) {
                jobId?.let { id -> shell.jobs.awaitInput(id, JobInput.Approval, title) { value -> if (value == "allow") allow() else deny(); true } }
            }
            override fun permissionSettled() {
                // Answered in the chat itself: move the job back to running.
                jobId?.let { shell.jobs.respond(it, "allow") }
            }
        }
        val launch: suspend (List<String>) -> Process = { command ->
            linux.prepare {}
            val argv = if (window.ui["agentBuild"] == "source" && command.firstOrNull() == agent.binary)
                listOf(executable(window, agent)) + agent.sessionOptions(app.packageName, sourceBuild = true) + command.drop(1) else command
            linux.process(project.root, argv)
        }
        val workspace = linux.workspacePath(project.root)
        val chat = when (agent) {
            Agent.Codex -> CodexAppChat(scope, workspace, launch, events)
            Agent.Claude -> ClaudeCliChat(scope, launch, events, agent.sessionOptions(app.packageName))
            Agent.Antigravity, Agent.Gemini, Agent.Grok -> AcpChat(agent, scope, workspace, launch, events)
        }
        chats[window.id] = chat
        chat.start()
    }

    /** Switches an agent window between Orion's chat view and the tool's own terminal interface. */
    internal fun switchAgentView(window: ShellWindow, agent: Agent, chat: Boolean) {
        shell.windows.saveUi(window.id, mapOf("view" to if (chat) "chat" else "terminal"))
        if (chat) startChat(window, agent)
        else if (_state.value.sessions[window.id]?.agent == null) {
            startAgent(window.copy(ui = window.ui + ("view" to "terminal")), agent)
        }
    }

    fun startAgent(window: ShellWindow, agent: Agent) {
        if (window.ui["view"] != "terminal") {
            startChat(window, agent)
            return
        }
        val script = """
            cmd="$1"; shift
            if command -v "${'$'}cmd" >/dev/null 2>&1; then
                exec "${'$'}cmd" "$@"
            fi
            printf '%s is not installed. Open Agent tools, choose Setup, then launch it again.\n' "${'$'}cmd"
            exit 127
        """.trimIndent()
        val binary = executable(window, agent)
        val options = agent.sessionOptions(app.packageName, sourceBuild = binary != agent.binary)
        openAgent(window, agent.label, listOf("/bin/bash", "-c", script, "orion", binary) + options + agent.launchArgs,
            mapOf("provider" to agent.name))
    }

    fun customAgent(command: String, origin: ShellWindow? = null) = current(origin) { project ->
        if (command.isBlank()) notice("Enter the command for your cloud agent.")
        else openAgent(window(project, WindowType.Agent), "Custom agent", listOf("/bin/bash", "-c", command), emptyMap())
    }

    fun installAgent(agent: Agent, origin: ShellWindow? = null) = current(origin) { project ->
        openAgent(window(project, WindowType.Agent), "${agent.label} setup", AgentInstaller.command(agent),
            mapOf("provider" to agent.name, "setup" to "true"))
    }

    private fun openAgent(window: ShellWindow, name: String, commands: List<String>, details: Map<String,String>,
                          recordOutput: Boolean = true) {
        val origin = launchWindow(window)
        val target = target(origin) ?: return
        tracked(origin.id, JobKind.Agent, name, details, "Agent terminal in ${target.name}") { log ->
            linux.prepare {}
            terminalJob({ linux.terminal(target.root, commands) { if (recordOutput) log.append(it) } }) { next ->
                update(target) { it.copy(agent = next, agentName = name) }
            }
        }
    }

    fun closeAgent() = current { shell.windows.close(it.key) }

    fun packageCommand(command: String, packages: String = "", origin: ShellWindow? = null) = current(origin) { project ->
        val names = packages.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
        val args = when (command) {
            "Install" -> {
                if (names.isEmpty() || names.any { !it.matches(Regex("[a-z0-9][a-z0-9+.:=-]{0,127}")) }) {
                    notice("Enter one or more APT package names separated by spaces.")
                    return@current
                }
                listOf("install", "--") + names
            }
            "Refresh" -> listOf("update")
            "Upgrade" -> listOf("upgrade")
            else -> listOf("list", "--installed")
        }
        val origin = launchWindow(window(project, WindowType.Packages))
        val target = target(origin) ?: return@current
        tracked(origin.id, JobKind.Package, "APT · $command", emptyMap(), "Ubuntu package manager") { log ->
            linux.prepare {}
            terminalJob({ linux.terminal(target.root, listOf("/usr/bin/apt") + args, log::append) }) { next ->
                update(target) { it.copy(tools = next) }
            }
        }
    }

    fun refreshGit(origin: ShellWindow? = null) = current(origin) { refreshGit(it) }

    private fun refreshGit(project: Target) {
        if (!File(project.root, ".git").exists()) return
        gitAction(project) { }
    }

    fun stage(all: Boolean, origin: ShellWindow? = null) = current(origin) { project ->
        val file = session(project).selectedPath
        if (all) gitAction(project) { git(project.project, "add", "-A", "--", ".").requireSuccess() }
        else if (file == null) notice("Open a file to stage it.")
        else gitAction(project) { git(project.project, "add", "--", file).requireSuccess() }
    }

    /** Stage or unstage one file, as the checkboxes in the Git window do. */
    fun stagePath(path: String, stage: Boolean, origin: ShellWindow? = null) = current(origin) { project ->
        gitAction(project) {
            if (stage) git(project.project, "add", "-A", "--", path).requireSuccess()
            else {
                val restored = git(project.project, "restore", "--staged", "--", path)
                // A repository with no commits yet has nothing to restore from, so drop the path from the index.
                if (restored.exitCode != 0) git(project.project, "rm", "--cached", "-q", "--", path).requireSuccess()
            }
        }
    }

    fun pull(origin: ShellWindow? = null) = current(origin) { project ->
        gitAction(project) { remoteGit(project.project, "pull", "--ff-only").requireSuccess(); notice("Pulled") }
    }

    fun push(origin: ShellWindow? = null) = current(origin) { project ->
        gitAction(project) { remoteGit(project.project, "push").requireSuccess(); notice("Pushed") }
    }

    /** Network Git commands must fail rather than wait for a password prompt nobody can see. */
    private suspend fun remoteGit(project: Project, vararg args: String): ShellResult {
        linux.prepare {}
        return linux.run(project.root, listOf("/usr/bin/env", "GIT_TERMINAL_PROMPT=0", "/usr/bin/git") + args)
    }

    fun commit(message: String, origin: ShellWindow? = null) = current(origin) { project ->
        if (message.isBlank()) notice("Enter a commit message.")
        else gitAction(project) { git(project.project, "commit", "-m", message).requireSuccess() }
    }

    private fun gitAction(project: Target, action: suspend () -> Unit) {
        if (session(project).gitBusy) return
        update(project) { it.copy(gitBusy = true) }
        runAction {
            try {
                val sections = withContext(Dispatchers.IO) {
                    action()
                    // One PRoot process for every read: each process start costs noticeable time on a phone.
                    val output = linux.run(project.project.root, listOf("/bin/bash", "-c", GIT_SNAPSHOT)).requireSuccess()
                    output.split(GIT_MARK).drop(1).associate { it.substringBefore('\n') to it.substringAfter('\n') }
                }
                update(project) {
                    it.copy(gitStatus = sections["status"].orEmpty(), gitDiff = sections["diff"].orEmpty(),
                        gitNumstat = sections["numstat"].orEmpty(), gitLog = sections["log"].orEmpty(),
                        gitBranches = sections["branches"].orEmpty())
                }
            } finally {
                update(project) { it.copy(gitBusy = false) }
            }
        }
    }


    private suspend fun git(project: Project, vararg args: String): ShellResult {
        linux.prepare {}
        return linux.run(project.root, listOf("/usr/bin/git", "-c", "color.ui=false") + args)
    }

    private suspend fun cloneRepository(project: Project, remote: String, log: JobTranscripts.Writer) {
        linux.prepare {}
        val code = terminalJob({
            linux.terminal(project.root, listOf("/usr/bin/env", "GIT_TERMINAL_PROMPT=0", "/usr/bin/git",
                "clone", "--", remote, "."), log::append)
        }) {}
        check(code == 0) { "Git clone exited with status $code. See its job output for details." }
    }

    private fun ShellResult.requireSuccess(): String {
        check(exitCode == 0) { output.trim().ifEmpty { "Git exited with status $exitCode." }.take(3000) }
        return output
    }

    fun saveCommands(commands: ProjectCommands, origin: ShellWindow? = null) = current(origin) { project ->
        projects.saveCommands(project.project, commands)
        val ids = shell.state.value.windows.filter { it.projectId == project.id }.map { it.id }.toSet() + project.id
        _state.update { state -> state.copy(sessions = state.sessions.mapValues { (key, value) ->
            if (key in ids) value.copy(commands = commands) else value
        }) }
    }

    fun runProjectCommand(action: ProjectAction, origin: ShellWindow? = null) = current(origin) { runProjectCommand(it, action) }

    private fun runProjectCommand(project: Target, action: ProjectAction) {
        if (!canStartTask(project)) return
        val commands = projects.commands(project.project)
        val command = when (action) {
            ProjectAction.Build -> commands.build
            ProjectAction.Run -> commands.run
        }
        if (command.isBlank()) {
            notice("Configure the project's ${action.label.lowercase()} command first.")
            return
        }
        val origin = window(project, WindowType.Build)
        val target = target(origin) ?: return
        val kind = if (action == ProjectAction.Run) JobKind.Task else JobKind.Build
        tracked(origin.id, kind, action.label, mapOf("action" to action.name), "Configured command in ${target.name}") { log ->
            update(target) { it.copy(projectTask = ProjectTask(action)) }
            var code = -1
            try {
                linux.prepare {}
                code = terminalJob({ linux.terminal(target.root, listOf("/bin/bash", "-c", command), log::append) }) { next ->
                    update(target) { it.copy(projectTask = ProjectTask(action, next)) }
                }
                code
            } finally {
                update(target) { it.copy(projectTask = it.projectTask?.copy(exitCode = it.projectTask.terminal?.exitCode ?: code),
                    canBuildApk = hasAndroidBuild(target)) }
            }
        }
    }

    fun stopProjectCommand(origin: ShellWindow? = null) = current(origin) { target ->
        val job = shell.state.value.jobs.find { it.windowId == target.key && it.active } ?: return@current
        update(target) { it.copy(projectTask = it.projectTask?.copy(stopping = true)) }
        shell.jobs.stop(job.id)
    }

    private fun canStartTask(project: Target): Boolean {
        val state = session(project)
        if (state.building || state.projectTask?.active == true) return false
        val sameProject = shell.state.value.windows.filter { it.projectId == project.id }.map { it.id } + project.id
        if (sameProject.any { _state.value.sessions[it]?.document?.isDirty == true }) {
            notice("Save the open file before building or running.")
            return false
        }
        return true
    }

    private fun hasAndroidBuild(project: Target) =
        File(project.root, "gradle/wrapper/gradle-wrapper.jar").isFile ||
            File(project.root, "app/src/main/AndroidManifest.xml").isFile

    private fun refreshApkAvailability(project: Target) {
        val canBuildApk = hasAndroidBuild(project)
        update(project) { it.copy(canBuildApk = canBuildApk) }
    }

    fun build(origin: ShellWindow? = null) = current(origin) { build(it) }

    private fun build(project: Target) {
        if (!canStartTask(project)) return
        val origin = window(project, WindowType.Build)
        tracked(origin.id, JobKind.Build, "Build APK", mapOf("action" to "apk"), "Debug build of ${project.name}") { transcript ->
            update(project) { it.copy(building = true, buildLog = "Waiting for build tools\n", apk = null, projectTask = null) }
            val log: (String) -> Unit = { line ->
                transcript.append((line + "\n").toByteArray())
                update(project) { it.copy(buildLog = (it.buildLog + line + "\n").takeLast(100_000)) }
            }
            try {
                buildLock.withLock {
                    val wrapper = File(project.root, "gradle/wrapper/gradle-wrapper.jar")
                    check(hasAndroidBuild(project)) { "No Android project found. Set a Linux build command in Commands." }
                    val start = android.os.SystemClock.elapsedRealtime()
                    val status = ToolchainInstaller(tools, app.assets).install(ToolchainInstaller.assetComponents(), log)
                    check(status.provisioned) { status.describe() }
                    val apk = if (wrapper.isFile) {
                        val result = GradleBuildRunner(tools).assembleDebugApk(project.root, onLog = log)
                        check(result.success) { "Gradle exited with status ${result.exitCode}." }
                        requireNotNull(result.apk)
                    } else OfflineAndroidBuilder(tools).build(project.root, File(app.filesDir, "outputs/${project.id}"), log)
                    log("Build finished in ${(android.os.SystemClock.elapsedRealtime() - start) / 1000.0}s")
                    log(apk.name)
                    update(project) { it.copy(apk = apk) }
                }
                0
            } catch (error: Exception) {
                log(error.message ?: "Build failed.")
                throw error
            } finally {
                update(project) { it.copy(building = false) }
            }
        }
    }

    fun install(origin: ShellWindow? = null) = current(origin) { project ->
        val apk = session(project).apk ?: return@current
        runAction {
            if (!app.packageManager.canRequestPackageInstalls()) {
                app.startActivity(Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${app.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                notice("Allow installs from Orion, then tap Install APK again.")
            } else {
                ApkInstaller(app).install(apk).getOrThrow()
            }
        }
    }

    fun launchApk(origin: ShellWindow? = null) = current(origin) { project ->
        val apk = session(project).apk ?: return@current
        val packageName = app.packageManager.getPackageArchiveInfo(apk.path, 0)?.packageName
        val intent = packageName?.let { app.packageManager.getLaunchIntentForPackage(it) }
        if (intent == null) notice("Install the APK first.")
        else app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun exportApk(uri: Uri, origin: ShellWindow? = null) = current(origin) { project ->
        val apk = session(project).apk ?: return@current
        runAction {
            withContext(Dispatchers.IO) {
                val output = app.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the destination.")
                output.use { apk.inputStream().use { input -> input.copyTo(it) } }
            }
            notice("Saved ${apk.name}")
        }
    }

    private val _signIn = MutableStateFlow<SignInState?>(null)
    /** The agent sign-in in progress, shown by the sign-in sheet. */
    internal val signIn = _signIn.asStateFlow()
    private var signInAttempt = 0L
    private var signInJob: kotlinx.coroutines.Job? = null
    private var signInTerminal: TerminalSession? = null

    /** True or false from the tool's own saved credentials; null when the tool keeps them somewhere Orion can't see. */
    internal fun isSignedIn(agent: Agent): Boolean? = signedIn(agent, linux::guestFile)

    /** Browser handoffs run in a dedicated visible PTY. Code-based sign-ins use the sign-in sheet. */
    internal fun startSignIn(agent: Agent, origin: ShellWindow? = null) {
        val project = if (origin == null) _state.value.selected else target(origin)?.project
        if (project == null) { notice("Open a project first."); return }
        val plan = agent.signInPlan()
        val script = "if ! command -v ${agent.binary} >/dev/null 2>&1; then " +
            "echo '${agent.label} is not installed yet.'; exit 127; fi\n${plan.command}"
        val command = listOf("/bin/bash", "-c", script)
        if (plan.kind == SignInKind.Interactive) {
            val title = "${agent.label} sign-in"
            val details = mapOf("provider" to agent.name, "setup" to "true")
            val terminal = shell.windows.open(WindowType.Agent, project.id, title,
                initialUi = details + ("view" to "terminal"))
            // Keep provider URLs and any authorization codes out of persistent job transcripts.
            openAgent(terminal, title, command, details, recordOutput = false)
            return
        }
        cancelSignIn()
        val attempt = ++signInAttempt
        _signIn.value = SignInState(agent, attempt)
        signInJob = scope.launch {
            val reader = SignInReader(agent) { url, code ->
                _signIn.update { s -> if (s?.attempt != attempt) s else s.copy(url = url, code = code,
                    phase = if (url != null && s.phase == SignInPhase.Starting) SignInPhase.Waiting else s.phase) }
            }
            try {
                linux.prepare {}
                val code = terminalJob({
                    linux.terminal(project.root, command, reader::append)
                }) { child ->
                    signInTerminal = child
                    child.resize(40, 100)
                }
                _signIn.update { s ->
                    if (s?.attempt != attempt) s else s.copy(
                        phase = if (code == 0) SignInPhase.SignedIn else SignInPhase.Failed,
                        url = null, code = null,
                        message = when (code) {
                            0 -> ""
                            127 -> "${agent.label} is not installed yet. Install it first."
                            else -> "${agent.label} ended sign-in with status $code. Start again for a fresh sign-in link."
                        })
                }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                _signIn.update { s -> if (s?.attempt != attempt) s else s.copy(phase = SignInPhase.Failed,
                    url = null, code = null, message = "Could not start ${agent.label} in Linux.") }
            } finally {
                if (_signIn.value?.attempt == attempt) signInTerminal = null
            }
        }
    }

    /** Types the code from the provider's page into the waiting CLI (Claude Code). */
    internal fun submitSignInCode(code: String): Boolean {
        val state = _signIn.value ?: return false
        if (state.phase != SignInPhase.Waiting || state.agent.signInPlan().kind != SignInKind.PasteCode) return false
        val input = code.trim()
        if (input.isEmpty() || input.length > 4096 || input.any { it.isISOControl() }) return false
        val terminal = signInTerminal?.takeIf { it.isRunning } ?: return false
        terminal.send(input + "\r")
        return true
    }

    internal fun cancelSignIn() {
        _signIn.value = null
        signInJob?.cancel()
        signInJob = null
        signInTerminal = null
    }

    fun openDocs(url: String) {
        try {
            app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            notice("Open $url in your browser.")
        }
    }

    fun bootVm(guest: VmGuest, image: Uri? = null, origin: ShellWindow? = null) {
        val active = origin ?: shell.state.value.activeWindow
        val window = active?.takeIf { it.type in setOf(WindowType.Vm, WindowType.Desktop) }
            ?: shell.windows.open(WindowType.Vm, _state.value.selected?.id)
        bootVm(window, guest, image)
    }

    private fun bootVm(window: ShellWindow, guest: VmGuest, image: Uri?) {
        if (_state.value.vmPreparing || _state.value.vmRunning) return
        tracked(window.id, JobKind.Vm, guest.label, mapOf("guest" to guest.name), "QEMU virtual machine") { log ->
            _state.update { it.copy(vmGuest = guest, vmSession = null, vmDisplay = null, vmPreparing = true,
                vmMessage = "Preparing ${guest.label}") }
            var console: TerminalSession? = null
            try {
                val run = vm.boot(guest, image, log::append, { console = it.console }) { message ->
                    _state.update { it.copy(vmMessage = message) }
                }
                _state.update {
                    it.copy(vmSession = run.console, vmDisplay = run.display, vmRunning = true, vmPreparing = false)
                }
                val code = run.console.awaitExit()
                _state.update { it.copy(vmMessage = "VM stopped (exit $code)") }
                code
            } catch (stopped: CancellationException) {
                _state.update { it.copy(vmMessage = "VM stopped") }
                throw stopped
            } catch (error: Exception) {
                _state.update { it.copy(vmMessage = error.message ?: "The VM could not start.") }
                throw error
            } finally {
                console?.closeAndWait()
                _state.update { it.copy(vmPreparing = false, vmRunning = false, vmDisplay = null,
                    ubuntuDesktopInstalled = vm.ubuntuInstalled) }
            }
        }
    }

    fun stopVm() {
        runAction {
            vm.powerDown()
            _state.update { it.copy(vmMessage = "Shutting down ${it.vmGuest.label}") }
        }
    }

    fun openVmProject(origin: ShellWindow? = null) = current(origin) { project ->
        _state.value.vmSession?.let { vm.openProject(it, project.id) }
    }

    /** Start fresh work only on an explicit recovery action. Secrets and arbitrary commands aren't persisted. */
    fun restartJob(job: ShellJob): Boolean {
        val state = shell.state.value
        val saved = state.jobs.find { it.id == job.id } ?: return false
        if (saved.active || hasLiveJob(saved.windowId)) return false
        val origin = state.windows.find { it.id == saved.windowId } ?: return false
        val project = target(origin)
        when (saved.kind) {
            JobKind.Terminal -> startShell(origin, saved.details["shell"] == "android")
            JobKind.Agent -> {
                val provider = Agent.entries.find { it.name == saved.details["provider"] }
                if (provider == null || saved.details["setup"] == "true") {
                    notice("Open the agent window to choose the setup or enter the custom command again.")
                    return false
                }
                startAgent(origin, provider)
            }
            JobKind.Build, JobKind.Server, JobKind.Task -> {
                if (project == null) {
                    notice("Open Projects to choose the repository or ZIP file again.")
                    return false
                }
                if (saved.details["action"] == "apk") build(project)
                else {
                    val command = ProjectAction.entries.find { it.name == saved.details["action"] } ?: return false
                    runProjectCommand(project, command)
                }
            }
            JobKind.Vm -> {
                val guest = VmGuest.entries.find { it.name == saved.details["guest"] } ?: return false
                bootVm(origin, guest, null)
            }
            JobKind.Package -> {
                notice("Open this window and choose the operation to run again.")
                return false
            }
        }
        val started = shell.state.value.windows.find { it.id == origin.id }?.jobIds != origin.jobIds
        if (started && saved.state == OrionJobState.Interrupted) shell.jobs.acknowledge(saved.id)
        if (started && saved.state == OrionJobState.Failed) shell.jobs.markSeen(saved.id)
        return started
    }

    private fun session(target: Target) = _state.value.sessions[target.key] ?: ProjectState()

    private fun update(target: Target, action: (ProjectState) -> ProjectState) {
        if (target.key != target.id) {
            val snapshot = shell.state.value
            if (snapshot.windows.none { it.id == target.key && it.open } &&
                snapshot.jobs.none { it.windowId == target.key && it.active }) return
        }
        _state.update { it.copy(sessions = it.sessions + (target.key to action(it.sessions[target.key] ?: ProjectState()))) }
    }

    private fun current(origin: ShellWindow? = null, action: (Target) -> Unit) {
        if (origin != null) {
            val open = shell.state.value.windows.firstOrNull { it.id == origin.id && it.open } ?: return
            target(open)?.let(action)
            return
        }
        val state = _state.value
        state.selected?.let { action(Target(it, state.focusedWindowId ?: it.id)) }
    }

    /**
     * The line people need to see when a job fails: the last error line of its output, or the last line
     * it printed. Falls back to the exit status.
     */
    private fun failureSummary(id: String, code: Int): String {
        val lines = transcripts.read(id).lineSequence().map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("[Process exited") }.toList().takeLast(20)
        val line = lines.lastOrNull { Regex("error|not found|failed|denied|cannot", RegexOption.IGNORE_CASE).containsMatchIn(it) }
            ?: lines.lastOrNull()
        return line?.take(200) ?: "Exited with status $code"
    }

    /** Register the stop handle before starting any work. Publish completion after cleanup finishes. */
    private fun tracked(
        windowId: String, kind: JobKind, title: String, details: Map<String, String>, summary: String,
        work: suspend (JobTranscripts.Writer) -> Int,
    ) {
        lateinit var id: String
        val operation = scope.launch(start = CoroutineStart.LAZY) {
            val writer = transcripts.writer(id)
            try {
                val code = work(writer)
                shell.jobs.finish(id, code, if (code == 0) "Completed" else failureSummary(id, code))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = error.message ?: "The operation could not be completed."
                shell.jobs.fail(id, message)
                notice(message)
            } finally {
                writer.close()
            }
        }
        try {
            id = shell.jobs.start(windowId, kind, title, summary, details, onStop = { operation.cancel() })
        } catch (error: Exception) {
            operation.cancel()
            notice(error.message ?: "Could not start the background job.")
            return
        }
        operation.invokeOnCompletion { error ->
            if (error is CancellationException) shell.jobs.finish(id, 130, "Stopped")
        }
        operation.start()
    }

    private suspend fun terminalJob(create: () -> TerminalSession, ready: (TerminalSession) -> Unit): Int {
        var child: TerminalSession? = null
        try {
            val terminal = withContext(Dispatchers.IO) { create().also { child = it } }
            ready(terminal)
            return terminal.awaitExit()
        } finally {
            child?.closeAndWait()
        }
    }

    private suspend fun TerminalSession.closeAndWait() {
        if (isRunning) {
            close()
            withContext(NonCancellable) { awaitExit() }
        }
    }

    private suspend fun TerminalSession.awaitExit(): Int = suspendCancellableCoroutine { continuation ->
        onExit { continuation.resume(it) }
    }

    private fun runAction(action: suspend () -> Unit) {
        scope.launch {
            try {
                action()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                notice(error.message ?: "The operation could not be completed.")
            }
        }
    }

}

/** Marks each section of [GIT_SNAPSHOT]'s output. The record separator never appears in Git output. */
private const val GIT_MARK = "\u001eORION:"
private val GIT_SNAPSHOT = """
    g() { /usr/bin/git -c color.ui=false -c core.quotepath=false "$@"; }
    m() { printf '\036ORION:%s\n' "$1"; }
    m status; g status --short --branch --untracked-files=all || exit $?
    m diff; g diff --no-ext-diff; g diff --cached --no-ext-diff
    m numstat; g diff --numstat; g diff --cached --numstat
    m log; g log -n 40 --format='%h%x09%ar%x09%an%x09%s' 2>/dev/null
    m branches; g branch --format='%(HEAD)%09%(refname:short)%09%(upstream:track)' 2>/dev/null
    exit 0
""".trimIndent()
