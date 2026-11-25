package com.legion.orion.rebuild.ui

import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.net.URI

class WorkspaceViewModel(private val app: Application) : AndroidViewModel(app) {
    private val projects = Projects(app)
    private val linux = LinuxRuntime(app)
    private val vm = LinuxVm(app)
    private val tools = BuildToolchain(app)
    private val buildLock = Mutex()
    private val openingShells = mutableSetOf<String>()
    private val _state = MutableStateFlow(WorkspaceUiState(ubuntuDesktopInstalled = vm.ubuntuInstalled))
    val state = _state.asStateFlow()

    init {
        val records = projects.list()
        _state.update { it.copy(projects = records) }
        (records.firstOrNull { it.id == projects.selected } ?: records.firstOrNull())?.let(::select)
        prepare()
    }

    fun prepare() {
        _state.update { it.copy(setupFailed = false, setup = "Preparing ARM64 Linux") }
        viewModelScope.launch {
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
        if (project.id !in _state.value.sessions) {
            val apk = File(app.filesDir, "outputs/${project.id}/app-debug.apk").takeIf { it.isFile }
            val commands = projects.commands(project)
            update(project) { it.copy(apk = apk, commands = commands) }
        }
        if (session(project).panel == Panel.Build) refreshApkAvailability(project)
        _state.update { it.copy(selected = project) }
        refreshFiles(project)
    }

    fun create(name: String, starter: Starter, remote: String = "") {
        if (_state.value.creating) return
        _state.update { it.copy(creating = true) }
        runAction {
            try {
                val clone = remote.trim().takeIf(String::isNotEmpty)
                val project = withContext(Dispatchers.IO) {
                    if (clone != null) {
                        val uri = URI(clone)
                        require(uri.scheme == "https" && uri.host != null && uri.userInfo == null) {
                            "Use an HTTPS Git URL without credentials. For SSH, run git clone in the terminal."
                        }
                    }
                    projects.create(name, starter) {
                        if (clone == null) git(it, "init", "--initial-branch=main").requireSuccess()
                        else git(it, "clone", "--", clone, ".").requireSuccess()
                    }
                }
                _state.update { it.copy(projects = projects.list()) }
                select(project)
            } finally {
                _state.update { it.copy(creating = false) }
            }
        }
    }

    fun importProject(uri: Uri) {
        if (_state.value.creating) return
        _state.update { it.copy(creating = true) }
        runAction {
            try {
                val project = withContext(Dispatchers.IO) {
                    projects.importArchive(uri) {
                        if (!File(it.root, ".git").exists()) git(it, "init", "--initial-branch=main").requireSuccess()
                    }
                }
                _state.update { it.copy(projects = projects.list()) }
                select(project)
            } finally {
                _state.update { it.copy(creating = false) }
            }
        }
    }

    fun exportProject(uri: Uri) = current { project ->
        runAction {
            withContext(Dispatchers.IO) { projects.exportArchive(project, uri) }
            notice("Exported ${project.name}")
        }
    }

    fun importFiles(uris: List<Uri>) = current { project ->
        val folder = session(project).directory
        runAction {
            try {
                withContext(Dispatchers.IO) { uris.forEach { projects.importFile(project, folder, it) } }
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

    private fun refreshFiles(project: Project, directory: String? = null) {
        val path = directory ?: session(project).directory
        runAction {
            val entries = withContext(Dispatchers.IO) {
                val root = projects.resolve(project, path)
                root.listFiles().orEmpty().filter { it.name != ".git" }.map { file ->
                    val relative = listOf(path, file.name).filter(String::isNotEmpty).joinToString("/")
                    WorkspaceEntry(file.name, file.isDirectory, relative)
                }.sortedWith(compareBy<WorkspaceEntry> { !it.isDirectory }.thenBy { it.name.lowercase() })
            }
            update(project) { it.copy(directory = path, entries = entries) }
        }
    }

    fun up() = current { project ->
        refreshFiles(project, session(project).directory.substringBeforeLast('/', ""))
    }

    fun openEntry(entry: WorkspaceEntry) = current { project ->
        if (entry.isDirectory) refreshFiles(project, entry.relativePath)
        else if (session(project).document?.isDirty == true) notice("Save or close the current file first.")
        else runAction {
            val value = withContext(Dispatchers.IO) { projects.read(project, entry.relativePath) }
            update(project) {
                it.copy(document = WorkspaceDocument(entry.relativePath, value), selectedPath = entry.relativePath)
            }
        }
    }

    fun newEntry(name: String, folder: Boolean) = current { project ->
        val path = session(project).directory
        runAction {
            withContext(Dispatchers.IO) { projects.createEntry(project, path, name, folder) }
            refreshFiles(project, path)
        }
    }

    fun rename(entry: WorkspaceEntry, name: String) = current { project ->
        runAction {
            withContext(Dispatchers.IO) { projects.renameEntry(project, entry.relativePath, name) }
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
            withContext(Dispatchers.IO) { projects.deleteEntry(project, entry.relativePath) }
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

    fun closeDocument() = current { project -> update(project) { it.copy(document = null) } }

    fun save() = current { project ->
        val document = session(project).document ?: return@current
        runAction {
            withContext(Dispatchers.IO) {
                projects.save(project, document.relativePath, document.savedText, document.text)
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

    fun openShell() = current { openShell(it) }

    fun ensureShell() = current(::ensureShell)

    private fun ensureShell(project: Project) {
        if (session(project).terminal == null) openShell(project)
    }

    private fun openShell(project: Project) {
        if (!openingShells.add(project.id)) return
        runAction {
            var pending: TerminalSession? = null
            try {
                val next = withContext(Dispatchers.IO) { linux.terminal(project.root).also { pending = it } }
                session(project).terminal?.close()
                update(project) { it.copy(terminal = next) }
                pending = null
            } finally {
                pending?.close()
                openingShells.remove(project.id)
            }
        }
    }

    fun agent(agent: Agent) = current { project ->
        val script = """
            if command -v "$1" >/dev/null 2>&1; then
                exec "$1"
            fi
            printf '%s is not installed. Follow its setup page, then launch it again.\n' "$1"
            exec /bin/bash -i
        """.trimIndent()
        openAgent(project, agent.label, listOf("/bin/bash", "-c", script, "orion", agent.binary))
    }

    fun customAgent(command: String) = current { project ->
        if (command.isBlank()) notice("Enter the command for your cloud agent.")
        else openAgent(project, "Custom agent", listOf("/bin/bash", "-c", command))
    }

    fun installAgent(agent: Agent) = current { project ->
        openAgent(project, "${agent.label} setup", AgentInstaller.command(agent))
    }

    private fun openAgent(project: Project, name: String, commands: List<String>) {
        runAction {
            val next = withContext(Dispatchers.IO) { linux.terminal(project.root, commands) }
            session(project).agent?.close()
            update(project) { it.copy(agent = next, agentName = name) }
        }
    }

    fun closeAgent() = current { project ->
        session(project).agent?.close()
        update(project) { it.copy(agent = null, agentName = null) }
        refreshFiles(project)
    }

    fun packageCommand(command: String, packages: String = "") = current { project ->
        try {
            val names = packages.trim().split(Regex("\\s+")).filter(String::isNotEmpty)
            val args = when (command) {
                "Install" -> {
                    require(names.isNotEmpty() && names.all { it.matches(Regex("[a-z0-9][a-z0-9+.:=-]{0,127}")) }) {
                        "Enter one or more APT package names separated by spaces."
                    }
                    listOf("install", "--") + names
                }
                "Refresh" -> listOf("update")
                "Upgrade" -> listOf("upgrade")
                else -> listOf("list", "--installed")
            }
            runAction {
                withContext(Dispatchers.IO) { linux.prepare {} }
                val script = """apt "$@"; status=$?; printf '\nAPT exited with status %s\n' "${'$'}status"; exec /bin/bash -i"""
                val next = withContext(Dispatchers.IO) {
                    linux.terminal(project.root, listOf("/bin/bash", "-c", script, "orion") + args)
                }
                session(project).tools?.close()
                update(project) { it.copy(tools = next) }
            }
        } catch (error: IllegalArgumentException) {
            notice(error.message)
        }
    }

    fun refreshGit() = current { refreshGit(it) }

    private fun refreshGit(project: Project) {
        gitAction(project) { }
    }

    fun stage(all: Boolean) = current { project ->
        val file = session(project).selectedPath
        if (all) gitAction(project) { git(project, "add", "-A", "--", ".").requireSuccess() }
        else if (file == null) notice("Open a file to stage it.")
        else gitAction(project) { git(project, "add", "--", file).requireSuccess() }
    }

    fun commit(message: String) = current { project ->
        if (message.isBlank()) notice("Enter a commit message.")
        else gitAction(project) { git(project, "commit", "-m", message).requireSuccess() }
    }

    private fun gitAction(project: Project, action: () -> Unit) {
        if (session(project).gitBusy) return
        update(project) { it.copy(gitBusy = true) }
        runAction {
            try {
                val (status, diff) = withContext(Dispatchers.IO) {
                    action()
                    git(project, "status", "--short", "--branch", "--untracked-files=all").requireSuccess() to
                        (git(project, "diff", "--no-ext-diff").requireSuccess() +
                            git(project, "diff", "--cached", "--no-ext-diff").requireSuccess())
                }
                update(project) { it.copy(gitStatus = status, gitDiff = diff) }
            } finally {
                update(project) { it.copy(gitBusy = false) }
            }
        }
    }

    private fun git(project: Project, vararg args: String) =
        linux.run(project.root, listOf("/usr/bin/git", "-c", "color.ui=false") + args)

    private fun ShellResult.requireSuccess(): String {
        check(exitCode == 0) { output.trim().ifEmpty { "Git exited with status $exitCode." }.take(3000) }
        return output
    }

    fun saveCommands(commands: ProjectCommands) = current { project ->
        projects.saveCommands(project, commands)
        update(project) { it.copy(commands = commands) }
    }

    fun runProjectCommand(action: ProjectAction) = current { project ->
        val state = session(project)
        if (!canStartTask(state)) return@current
        val command = when (action) {
            ProjectAction.Build -> state.commands.build
            ProjectAction.Run -> state.commands.run
        }
        if (command.isBlank()) return@current
        update(project) { it.copy(projectTask = ProjectTask(action)) }
        runAction {
            var terminal: TerminalSession? = null
            try {
                val started = withContext(Dispatchers.IO) {
                    linux.terminal(project.root, listOf("/bin/bash", "-c", command)).also { terminal = it }
                }
                update(project) { it.copy(projectTask = ProjectTask(action, terminal = started)) }
                while (started.isRunning) delay(125)
                val canBuildApk = hasAndroidBuild(project)
                update(project) { it.copy(projectTask = it.projectTask?.copy(exitCode = started.exitCode), canBuildApk = canBuildApk) }
            } finally {
                if (terminal == null) update(project) { it.copy(projectTask = state.projectTask) }
                else if (terminal?.isRunning == true) terminal?.close()
            }
        }
    }

    fun stopProjectCommand() = current { project ->
        val task = session(project).projectTask ?: return@current
        val terminal = task.terminal ?: return@current
        if (task.active && terminal.isRunning) {
            update(project) { it.copy(projectTask = task.copy(stopping = true)) }
            terminal.close()
        }
    }

    private fun canStartTask(state: ProjectState): Boolean {
        if (state.building || state.projectTask?.active == true) return false
        if (state.document?.isDirty == true) {
            notice("Save the open file before building or running.")
            return false
        }
        return true
    }

    private fun hasAndroidBuild(project: Project) =
        File(project.root, "gradle/wrapper/gradle-wrapper.jar").isFile ||
            File(project.root, "app/src/main/AndroidManifest.xml").isFile

    private fun refreshApkAvailability(project: Project) {
        val canBuildApk = hasAndroidBuild(project)
        update(project) { it.copy(canBuildApk = canBuildApk) }
    }

    fun build() = current { project ->
        if (!canStartTask(session(project))) return@current
        update(project) { it.copy(building = true, buildLog = "Waiting for build tools\n", apk = null, projectTask = null) }
        val log: (String) -> Unit = { line ->
            update(project) { it.copy(buildLog = (it.buildLog + line + "\n").takeLast(100_000)) }
        }
        runAction {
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
        if (_state.value.vmPreparing || _state.value.vmRunning) return
        _state.update {
            it.copy(vmGuest = guest, vmSession = null, vmDisplay = null, vmPreparing = true, vmMessage = "Preparing ${guest.label}")
        }
        runAction {
            try {
                val run = vm.boot(guest, image) { message -> _state.update { it.copy(vmMessage = message) } }
                _state.update {
                    it.copy(vmSession = run.console, vmDisplay = run.display, vmRunning = true, vmPreparing = false)
                }
                while (run.console.isRunning) delay(500)
                _state.update { it.copy(vmRunning = false, vmDisplay = null, vmMessage = "VM stopped") }
            } catch (error: Exception) {
                _state.update { it.copy(vmMessage = error.message ?: "The VM could not start.") }
                throw error
            } finally {
                _state.update { it.copy(vmPreparing = false, ubuntuDesktopInstalled = vm.ubuntuInstalled) }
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

    private fun session(project: Project) = _state.value.sessions[project.id] ?: ProjectState()

    private fun update(project: Project, action: (ProjectState) -> ProjectState) {
        _state.update { it.copy(sessions = it.sessions + (project.id to action(it.sessions[project.id] ?: ProjectState()))) }
    }

    private fun current(action: (Project) -> Unit) { _state.value.selected?.let(action) }

    private fun runAction(action: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                action()
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                notice(error.message ?: "The operation could not be completed.")
            }
        }
    }

    override fun onCleared() {
        _state.value.vmSession?.close()
        _state.value.sessions.values.forEach {
            it.terminal?.close()
            it.agent?.close()
            it.tools?.close()
            it.projectTask?.terminal?.close()
        }
    }
}
