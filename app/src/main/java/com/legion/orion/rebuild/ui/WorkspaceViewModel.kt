package com.legion.orion.rebuild.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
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
        val records = projects.list()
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
                _state.update { it.copy(ready = true, setup = "Ubuntu 24.04 · ARM64") }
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
        if (target == null) return
        projects.selected = target.id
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
                _state.update { it.copy(creating = false, projects = projects.list()) }
            }
        }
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
                _state.update { it.copy(creating = false, projects = projects.list()) }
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

    fun importFiles(uris: List<Uri>) = current { project ->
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

    fun refreshFiles() = current { refreshFiles(it) }

    private fun refreshFiles(project: Target, directory: String? = null) {
        val path = directory ?: session(project).directory
        val request = (fileRequests[project.key] ?: 0L) + 1
        fileRequests[project.key] = request
        runAction {
            val entries = withContext(Dispatchers.IO) {
                val root = projects.resolve(project.project, path)
                root.listFiles().orEmpty().filter { it.name != ".git" }.map { file ->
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

    fun openEntry(entry: WorkspaceEntry) = current { project ->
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

    fun newEntry(name: String, folder: Boolean) = current { project ->
        val path = session(project).directory
        runAction {
            withContext(Dispatchers.IO) { projects.createEntry(project.project, path, name, folder) }
            refreshFiles(project, path)
        }
    }

    fun rename(entry: WorkspaceEntry, name: String) = current { project ->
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

    fun delete(entry: WorkspaceEntry) = current { project ->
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

    fun edit(text: String) = current { project ->
        update(project) { it.copy(document = it.document?.copy(text = text)) }
    }

    fun closeDocument() = current { project ->
        update(project) { it.copy(document = null) }
        shell.windows.saveUi(project.key, mapOf("document" to ""))
    }

    fun save() = current { project ->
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

    fun agent(agent: Agent) = current { startAgent(window(it, WindowType.Agent), agent) }

    fun startAgent(window: ShellWindow, agent: Agent) {
        val script = """
            if command -v "$1" >/dev/null 2>&1; then
                exec "$1"
            fi
            printf '%s is not installed. Follow its setup page, then launch it again.\n' "$1"
            exit 127
        """.trimIndent()
        openAgent(window, agent.label, listOf("/bin/bash", "-c", script, "orion", agent.binary),
            mapOf("provider" to agent.name))
    }

    fun customAgent(command: String) = current { project ->
        if (command.isBlank()) notice("Enter the command for your cloud agent.")
        else openAgent(window(project, WindowType.Agent), "Custom agent", listOf("/bin/bash", "-c", command), emptyMap())
    }

    fun installAgent(agent: Agent) = current { project ->
        openAgent(window(project, WindowType.Agent), "${agent.label} setup", AgentInstaller.command(agent),
            mapOf("provider" to agent.name, "setup" to "true"))
    }

    private fun openAgent(window: ShellWindow, name: String, commands: List<String>, details: Map<String,String>) {
        val origin = launchWindow(window)
        val target = target(origin) ?: return
        tracked(origin.id, JobKind.Agent, name, details, "Agent terminal in ${target.name}") { log ->
            linux.prepare {}
            terminalJob({ linux.terminal(target.root, commands, log::append) }) { next ->
                update(target) { it.copy(agent = next, agentName = name) }
            }
        }
    }

    fun closeAgent() = current { shell.windows.close(it.key) }

    fun packageCommand(command: String, packages: String = "") = current { project ->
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

    fun refreshGit() = current { refreshGit(it) }

    private fun refreshGit(project: Target) {
        gitAction(project) { }
    }

    fun stage(all: Boolean) = current { project ->
        val file = session(project).selectedPath
        if (all) gitAction(project) { git(project.project, "add", "-A", "--", ".").requireSuccess() }
        else if (file == null) notice("Open a file to stage it.")
        else gitAction(project) { git(project.project, "add", "--", file).requireSuccess() }
    }

    fun commit(message: String) = current { project ->
        if (message.isBlank()) notice("Enter a commit message.")
        else gitAction(project) { git(project.project, "commit", "-m", message).requireSuccess() }
    }

    private fun gitAction(project: Target, action: suspend () -> Unit) {
        if (session(project).gitBusy) return
        update(project) { it.copy(gitBusy = true) }
        runAction {
            try {
                val (status, diff) = withContext(Dispatchers.IO) {
                    action()
                    git(project.project, "status", "--short", "--branch", "--untracked-files=all").requireSuccess() to
                        (git(project.project, "diff", "--no-ext-diff").requireSuccess() +
                            git(project.project, "diff", "--cached", "--no-ext-diff").requireSuccess())
                }
                update(project) { it.copy(gitStatus = status, gitDiff = diff) }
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

    fun saveCommands(commands: ProjectCommands) = current { project ->
        projects.saveCommands(project.project, commands)
        val ids = shell.state.value.windows.filter { it.projectId == project.id }.map { it.id }.toSet() + project.id
        _state.update { state -> state.copy(sessions = state.sessions.mapValues { (key, value) ->
            if (key in ids) value.copy(commands = commands) else value
        }) }
    }

    fun runProjectCommand(action: ProjectAction) = current { runProjectCommand(it, action) }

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

    fun stopProjectCommand() = current { target ->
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

    fun build() = current { build(it) }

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

    fun install() = current { project ->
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

    fun launchApk() = current { project ->
        val apk = session(project).apk ?: return@current
        val packageName = app.packageManager.getPackageArchiveInfo(apk.path, 0)?.packageName
        val intent = packageName?.let { app.packageManager.getLaunchIntentForPackage(it) }
        if (intent == null) notice("Install the APK first.")
        else app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
    }

    fun exportApk(uri: Uri) = current { project ->
        val apk = session(project).apk ?: return@current
        runAction {
            withContext(Dispatchers.IO) {
                val output = app.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the destination.")
                output.use { apk.inputStream().use { input -> input.copyTo(it) } }
            }
            notice("Saved ${apk.name}")
        }
    }

    fun openDocs(url: String) {
        try {
            app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: ActivityNotFoundException) {
            notice("Open $url in your browser.")
        }
    }

    fun bootVm(guest: VmGuest, image: Uri? = null) {
        val active = shell.state.value.activeWindow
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

    fun openVmProject() = current { project ->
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

    private fun current(action: (Target) -> Unit) {
        val state = _state.value
        state.selected?.let { action(Target(it, state.focusedWindowId ?: it.id)) }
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
                shell.jobs.finish(id, code, if (code == 0) "Completed" else "Exited with status $code")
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
