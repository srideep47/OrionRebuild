package com.legion.orion.rebuild.ui

import android.app.ActivityManager
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.IntentSender
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.PowerManager
import androidx.compose.runtime.mutableStateMapOf
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.theme.OrionJobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlin.coroutines.resume
import com.legion.orion.rebuild.runtime.AgentInstaller
import com.legion.orion.rebuild.runtime.GIT_ACCOUNT_ASK_EVERY_TIME
import com.legion.orion.rebuild.runtime.GitAccount
import com.legion.orion.rebuild.runtime.GitAccountStore
import com.legion.orion.rebuild.runtime.GitAuthKind
import com.legion.orion.rebuild.runtime.GitProvider
import com.legion.orion.rebuild.runtime.LINUX_APP_ERROR
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.runtime.LinuxAppUrlReader
import com.legion.orion.rebuild.runtime.LinuxDesktopApp
import com.legion.orion.rebuild.runtime.LinuxDesktopApps
import com.legion.orion.rebuild.runtime.LinuxRuntime
import com.legion.orion.rebuild.runtime.LinuxVm
import com.legion.orion.rebuild.runtime.ShellResult
import com.legion.orion.rebuild.runtime.VerifiedGitProfile
import com.legion.orion.rebuild.runtime.WorkspaceBridge
import com.legion.orion.rebuild.runtime.VmGuest
import com.legion.orion.rebuild.runtime.normalizeHost
import com.legion.orion.rebuild.runtime.prepareGitCommand
import com.legion.orion.rebuild.runtime.verifyGitTokenOverApi
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.workspace.ProjectCommands
import com.legion.orion.rebuild.workspace.Projects
import com.legion.orion.rebuild.workspace.Starter
import com.legion.orion.runtime.buildtools.ApkInstaller
import com.legion.orion.runtime.buildtools.BuildResources
import com.legion.orion.runtime.buildtools.BuildToolchain
import com.legion.orion.runtime.buildtools.GradleBuildRunner
import com.legion.orion.runtime.buildtools.OfflineAndroidBuilder
import com.legion.orion.runtime.buildtools.ToolchainInstaller
import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.ByteArrayOutputStream
import java.net.URI
import java.util.UUID
import org.json.JSONArray
import org.json.JSONObject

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
    private val agentTranscripts = AgentTranscriptStore(app.filesDir)
    fun jobLog(job: ShellJob): String = transcripts.read(job.id)

    private val projects = Projects(app)
    private val gitAccountStore = GitAccountStore(app.filesDir)
    private data class GitAccountPromptChoice(val accountId: String?, val useLocalFallback: Boolean = false)
    private val gitPromptCallbacks = mutableMapOf<String, CompletableDeferred<GitAccountPromptChoice?>>()
    private val workspaceBridge = WorkspaceBridge(scope, ::handleWorkspaceRequest)
    private val linux = LinuxRuntime(app, workspaceBridge::environment)
    private val vm = LinuxVm(app)
    private val tools = BuildToolchain(app)
    // Managed builds share the toolchain and one resource budget across all windows.
    private val buildLock = Mutex()
    private val agentArtifactRoot by lazy {
        File(app.cacheDir, "workspace-apks").apply {
            mkdirs()
            listFiles { file -> runCatching { UUID.fromString(file.nameWithoutExtension) }.isSuccess && file.extension == "apk" }
                ?.forEach { it.delete() }
        }
    }
    private val agentArtifacts = mutableMapOf<String, Pair<String, File>>()
    private val agentInstalls = mutableMapOf<String, Pair<String, String>>()
    private val fileRequests = mutableMapOf<String, Long>()
    private val setupPreferences = app.getSharedPreferences("startup-setup", android.content.Context.MODE_PRIVATE)
    private var setupJob: Job? = null
    private val _state = MutableStateFlow(WorkspaceUiState(ubuntuDesktopInstalled = vm.ubuntuInstalled,
        startup = StartupSetup(showOnLaunch = !setupPreferences.getBoolean("completed", false))))
    val state = _state.asStateFlow()
    private val installedLinuxApps = MutableStateFlow<List<LinuxDesktopApp>>(emptyList())
    internal val linuxApps = installedLinuxApps.asStateFlow()

    init {
        scope.launch {
            linux.watchDns {
                scope.launch {
                    setupJob?.join()
                    val setup = _state.value.startup
                    if (!setup.running && setup.waitingForNetwork && linux.hasNetwork) prepare()
                }
            }
        }
        scope.launch {
            state.first { it.ready }
            val applications = File(linux.drive, ".local/share/applications")
            withContext(Dispatchers.IO) { applications.mkdirs() }
            LinuxDesktopApps.watch(applications).collect {
                installedLinuxApps.value = withContext(Dispatchers.IO) { LinuxDesktopApps.list(applications, linux.guestFile("/")) }
            }
        }
        val records = allProjects()
        _state.update {
            it.copy(
                projects = records,
                gitAccounts = gitAccountStore.list(),
                projectGitBindings = buildGitBindings(records),
            )
        }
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
        if (setupJob?.isActive == true) return
        _state.update { state ->
            state.copy(setupFailed = false, setup = if (state.ready) state.setup else "Preparing ARM64 Linux",
                startup = state.startup.copy(running = true))
        }
        setupJob = scope.launch {
            try {
                if (!_state.value.ready) {
                    linux.prepare { message -> _state.update { it.copy(setup = message) } }
                    withContext(Dispatchers.IO) {
                        listOf("Projects", "Documents", "Downloads").forEach { File(linux.drive, it).mkdirs() }
                        val probe = linux.run(linux.drive, listOf("/usr/bin/timeout", "12s", "/usr/bin/git", "--version"))
                        check(probe.exitCode == 0) { probe.output.trim().take(260).ifEmpty { "Orion could not start Ubuntu." } }
                    }
                    val records = allProjects()
                    _state.update { it.copy(ready = true, setup = "Ubuntu 24.04 · ARM64", projects = records) }
                    if (_state.value.selected == null) records.firstOrNull()?.let(::select)
                }
                coroutineScope {
                    if (_state.value.startup.android.phase != SetupPhase.Ready) launch { prepareBuildTools() }
                    for (agent in Agent.entries) {
                        if (_state.value.startup.agent(agent).phase != SetupPhase.Ready) prepareAgent(agent)
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                _state.update { it.copy(setup = error.message ?: "Linux setup failed.", setupFailed = true) }
            } finally {
                _state.update { it.copy(startup = it.startup.copy(running = false)) }
                if (_state.value.startup.toolsReady) setupPreferences.edit().putBoolean("completed", true).apply()
            }
        }
    }

    private suspend fun prepareBuildTools() {
        fun progress(step: SetupStep) = _state.update { it.copy(startup = it.startup.copy(android = step)) }
        progress(SetupStep(SetupPhase.Running, "Opening the bundled Android build kit"))
        try {
            buildLock.withLock {
                val components = ToolchainInstaller.assetComponents()
                val status = ToolchainInstaller(tools, app.assets).install(components) { line ->
                    _state.update { state ->
                        val recent = (state.startup.android.output + line.trim()).takeLast(6)
                        state.copy(startup = state.startup.copy(android = SetupStep(SetupPhase.Running, line.trim(), recent)))
                    }
                }
                val missing = withContext(Dispatchers.IO) {
                    components.filterNot { File(tools.root, it.sentinel).isFile }.map { it.name }
                }
                check(status.provisioned && missing.isEmpty()) { "Incomplete Android build kit: ${missing.joinToString().ifEmpty { status.missing.joinToString() }}" }
            }
            progress(SetupStep(SetupPhase.Ready, "Android SDK 34, build tools and OpenJDK 17"))
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            progress(SetupStep(SetupPhase.Failed, error.message ?: "Could not prepare Android build tools.",
                _state.value.startup.android.output))
        }
    }

    private suspend fun prepareAgent(agent: Agent) {
        fun progress(step: SetupStep) = _state.update { state ->
            state.copy(startup = state.startup.copy(agents = state.startup.agents + (agent to step)))
        }
        progress(SetupStep(SetupPhase.Running, "Checking the installed executable"))
        try {
            val probe = withContext(Dispatchers.IO) { linux.run(linux.drive, AgentInstaller.probe(agent)) }
            val version = if (probe.exitCode == 0) probe.output.lineSequence().lastOrNull { it.isNotBlank() }?.trim().orEmpty()
            else {
                if (!linux.hasNetwork) {
                    progress(SetupStep(SetupPhase.WaitingForNetwork, "Connect to the internet to download ${agent.label}."))
                    return
                }
                progress(SetupStep(SetupPhase.Running, "Starting the official installer"))
                val output = SetupOutput { lines ->
                    progress(SetupStep(SetupPhase.Running, lines.lastOrNull() ?: "Installing", lines))
                }
                val exit = withTimeoutOrNull(13 * 60_000L) {
                    terminalJob({ linux.terminal(linux.drive, AgentInstaller.command(agent), output::append) }) { child ->
                        child.resize(40, 118)
                    }
                }
                val lines = output.finish()
                if (exit != 0) {
                    val reason = if (exit == null || exit == 124 || exit == 137) "Installation timed out."
                        else "The installer exited with status $exit."
                    progress(SetupStep(if (linux.hasNetwork) SetupPhase.Failed else SetupPhase.WaitingForNetwork, reason, lines))
                    return
                }
                lines.lastOrNull().orEmpty()
            }
            progress(SetupStep(SetupPhase.Ready, version.take(180).ifBlank { "Executable verified" }))
            shell.state.value.windows.filter { it.open && it.ui["provider"] == agent.name && it.ui["agentSetupPending"] == "1" }
                .forEach { startAgent(it, agent) }
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            val current = _state.value.startup.agent(agent)
            progress(SetupStep(SetupPhase.Failed, error.message ?: "Could not install ${agent.label}.", current.output))
        }
    }

    fun notice(message: String?) {
        _state.update { it.copy(notice = message) }
    }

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
                val doc = WorkspaceDocument(path, value)
                update(target) {
                    val tabs = if (it.openDocuments.any { d -> d.relativePath == path }) it.openDocuments else it.openDocuments + doc
                    it.copy(openDocuments = tabs, activeDocumentPath = path, document = it.document ?: doc)
                }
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
                        if (clone != null) {
                            val (acc, proceed) = pickGitAccountForAction(
                                it,
                                title = "Clone repository",
                                actionSummary = clone,
                                networkCommand = true,
                            )
                            check(proceed) { "Clone cancelled." }
                            cloneRepository(it, clone, requireNotNull(log), acc)
                        } else if (initializeGit) {
                            val acc = gitAccountStore.defaultAccount()
                            runPreparedGit(it, acc, networkCommand = false, "init", "--initial-branch=main").requireSuccess()
                        }
                    }
                }
                if (shell.state.value.activeId == sourceWindow) select(project)
            } finally {
                _state.update {
                    val records = allProjects()
                    it.copy(creating = false, projects = records, projectGitBindings = buildGitBindings(records))
                }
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
                _state.update {
                    val records = allProjects()
                    it.copy(creating = false, projects = records, projectGitBindings = buildGitBindings(records))
                }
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

    fun importFolder(uri: Uri, origin: ShellWindow? = null) = current(origin) { project ->
        val folder = session(project).directory
        val window = window(project, WindowType.Files)
        tracked(window.id, JobKind.Task, "Copy phone folder", emptyMap(), "Copying a folder to ${project.name}") {
            val name = withContext(Dispatchers.IO) { projects.importFolder(project.project, folder, uri) }
            refreshFiles(project, folder)
            notice("Copied $name")
            0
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

    fun resolveProjectFile(project: Project, relativePath: String): File? =
        runCatching { projects.resolve(project, relativePath) }.getOrNull()

    fun findProjectFile(project: Project, rawTarget: String, baseDir: String? = null): Pair<String, File>? {
        val localRel = resolveLocalTarget(rawTarget, project.root) ?: return null
        val direct = runCatching { projects.resolve(project, localRel) }.getOrNull()?.takeIf { it.exists() }
        if (direct != null) return localRel to direct
        val cleanRel = localRel.removePrefix("./").trimStart('/')
        if (!baseDir.isNullOrBlank() && '/' !in cleanRel) {
            val combined = "$baseDir/$cleanRel"
            val inBase = runCatching { projects.resolve(project, combined) }.getOrNull()?.takeIf { it.exists() }
            if (inBase != null) return combined to inBase
        }
        val skippedDirs = setOf(".git", "node_modules", "build", ".gradle", "__pycache__", ".cache")
        val targetName = cleanRel.substringAfterLast('/')
        var bestBySuffix: Pair<String, File>? = null
        var bestByName: Pair<String, File>? = null
        val queue = ArrayDeque<Pair<File, Int>>()
        queue.addLast(project.root to 0)
        var visited = 0
        while (queue.isNotEmpty() && visited < 600) {
            val (dir, depth) = queue.removeFirst()
            val children = dir.listFiles() ?: continue
            for (child in children) {
                if (visited++ >= 600) break
                val name = child.name
                if (child.isDirectory) {
                    if (depth < 5 && name !in skippedDirs) queue.addLast(child to depth + 1)
                } else {
                    val rel = runCatching {
                        child.toRelativeString(project.root).replace('\\', '/')
                    }.getOrNull() ?: continue
                    if (rel.endsWith("/$cleanRel", ignoreCase = true) || rel.equals(cleanRel, ignoreCase = true)) {
                        bestBySuffix = rel to child
                        break
                    }
                    if (bestByName == null && name.equals(targetName, ignoreCase = false)) {
                        bestByName = rel to child
                    }
                }
            }
            if (bestBySuffix != null) break
        }
        return bestBySuffix ?: bestByName
    }

    fun openExternal(file: File) {
        openFileWithAndroidApp(app, file)?.let(::notice)
    }

    fun shareWorkspaceFile(file: File) {
        shareFileFromOrion(app, file)?.let(::notice)
    }

    fun installApkFile(file: File) {
        runAction {
            if (!app.packageManager.canRequestPackageInstalls()) {
                app.startActivity(Intent(
                    android.provider.Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                    Uri.parse("package:${app.packageName}"),
                ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                notice("Allow installs from Orion, then tap Install APK again.")
            } else {
                ApkInstaller(app).install(file).getOrThrow()
            }
        }
    }

    fun openChatTarget(rawTarget: String, origin: ShellWindow? = null, beside: Boolean = true, baseDir: String? = null) {
        val cleaned = rawTarget.trim().removePrefix("<").removeSuffix(">")
        if (cleaned.startsWith("http://", ignoreCase = true) || cleaned.startsWith("https://", ignoreCase = true)) {
            val preview = shell.windows.open(WindowType.Browser, origin?.projectId ?: DRIVE_ID, cleaned.substringAfter("://").substringBefore('/'),
                initialUi = mapOf("url" to cleaned))
            if (beside && origin != null && origin.id != preview.id) pairBeside(origin, preview)
            else shell.windows.focus(preview.id)
            return
        }
        val originProject = origin?.projectId?.let { id -> _state.value.projects.firstOrNull { it.id == id } }
        val localRel = resolveLocalTarget(cleaned, originProject?.root) ?: return
        runAction {
            val resolvedProjectAndRel: Pair<Project, String>? = withContext(Dispatchers.IO) {
                val matched = originProject?.let { p -> findProjectFile(p, cleaned, baseDir)?.let { (rel, _) -> p to rel } }
                if (matched != null) return@withContext matched
                val drive = linux.drive.takeIf { it.isDirectory }?.let { Project(DRIVE_ID, "Orion", it) }
                if (drive != null) {
                    val driveRel = resolveLocalTarget(cleaned, drive.root) ?: localRel.trimStart('/')
                    val inDrive = runCatching { projects.resolve(drive, driveRel) }.getOrNull()?.takeIf { it.exists() }
                    if (inDrive != null) return@withContext drive to driveRel
                }
                null
            }
            if (resolvedProjectAndRel == null) {
                notice("File not found: ${localRel.substringAfterLast('/')}")
                return@runAction
            }
            val (targetProject, targetRel) = resolvedProjectAndRel
            val resolved = withContext(Dispatchers.IO) { projects.resolve(targetProject, targetRel) }
            if (resolved.isDirectory) {
                val filesWin = shell.windows.open(WindowType.Files, targetProject.id, targetRel.substringAfterLast('/').ifBlank { "Files" })
                if (beside && origin != null && origin.id != filesWin.id) pairBeside(origin, filesWin)
                else shell.windows.focus(filesWin.id)
                refreshFiles(Target(targetProject, filesWin.id), targetRel)
            } else {
                openFileInEditor(targetRel, origin, beside = beside, projectOverride = targetProject)
            }
        }
    }

    private fun pairBeside(origin: ShellWindow, companion: ShellWindow) {
        val group = "g" + origin.id.take(8)
        shell.windows.saveUi(origin.id, mapOf("mode" to "left", "group" to group, "splitShare" to ".5"))
        shell.windows.saveUi(companion.id, mapOf("mode" to "right", "group" to group, "splitShare" to ".5"))
        shell.windows.focus(origin.id)
        shell.windows.focus(companion.id)
    }

    fun openEntry(entry: WorkspaceEntry, origin: ShellWindow? = null) = current(origin) { project ->
        if (entry.isDirectory) refreshFiles(project, entry.relativePath)
        else openFileInEditor(entry.relativePath, origin, beside = false)
    }

    fun openFileInEditor(
        relativePath: String,
        origin: ShellWindow? = null,
        beside: Boolean = false,
        projectOverride: Project? = null,
    ) = current(origin) { originTarget ->
        val project = projectOverride?.let { Target(it, originTarget.key) } ?: originTarget
        runAction {
            val resolvedFile = withContext(Dispatchers.IO) { projects.resolve(project.project, relativePath) }
            val format = classifyFileFormat(relativePath)
            val isText = when {
                isTextBackedFormat(format) && format != PreviewFormat.Text -> true
                format == PreviewFormat.Text -> withContext(Dispatchers.IO) { projects.isLikelyText(project.project, relativePath) }
                else -> false
            }
            val doc = if (isText) {
                val value = withContext(Dispatchers.IO) { projects.read(project.project, relativePath) }
                WorkspaceDocument(relativePath, value, savedText = value, file = resolvedFile, isBinary = false, format = format)
            } else {
                WorkspaceDocument(relativePath, "", savedText = "", file = resolvedFile, isBinary = true, format = format)
            }
            val editorWindow = if (origin?.type == WindowType.Editor && origin.projectId == project.id) origin
            else shell.state.value.windows.firstOrNull { it.open && it.type == WindowType.Editor && it.projectId == project.id }
                ?: shell.windows.open(WindowType.Editor, project.id, relativePath.substringAfterLast('/'))
            val editorTarget = Target(project.project, editorWindow.id)
            initialize(editorTarget, editorWindow)
            update(editorTarget) { cur ->
                val tabs = if (cur.openDocuments.any { it.relativePath == relativePath }) {
                    cur.openDocuments.map { if (it.relativePath == relativePath && !it.isDirty) doc else it }
                } else cur.openDocuments + doc
                val active = tabs.first { it.relativePath == relativePath }
                cur.copy(openDocuments = tabs, activeDocumentPath = relativePath, document = active, selectedPath = relativePath)
            }
            update(originTarget) { it.copy(selectedPath = relativePath) }
            shell.windows.saveUi(editorWindow.id, mapOf("document" to relativePath, "path" to relativePath))
            if (beside && origin != null && origin.id != editorWindow.id) pairBeside(origin, editorWindow)
            else shell.windows.focus(editorWindow.id)
        }
    }

    fun selectEditorTab(relativePath: String, origin: ShellWindow? = null) = current(origin) { project ->
        update(project) { cur ->
            val doc = cur.openDocuments.firstOrNull { it.relativePath == relativePath } ?: return@update cur
            cur.copy(activeDocumentPath = relativePath, document = doc, selectedPath = relativePath)
        }
        shell.windows.saveUi(project.key, mapOf("document" to relativePath, "path" to relativePath))
    }

    fun closeEditorTab(relativePath: String, origin: ShellWindow? = null) = current(origin) { project ->
        var nextActivePath = ""
        update(project) { cur ->
            val remaining = cur.openDocuments.filterNot { it.relativePath == relativePath }
            val next = if (cur.activeDocumentPath == relativePath) remaining.lastOrNull() else cur.document
            nextActivePath = next?.relativePath.orEmpty()
            cur.copy(openDocuments = remaining, activeDocumentPath = next?.relativePath, document = next)
        }
        shell.windows.saveUi(project.key, mapOf("document" to nextActivePath))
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

    fun delete(entry: WorkspaceEntry, origin: ShellWindow? = null) = trashEntries(listOf(entry), origin)

    fun copyEntries(entries: List<WorkspaceEntry>, targetDir: String, origin: ShellWindow? = null) = current(origin) { project ->
        runAction {
            withContext(Dispatchers.IO) {
                entries.forEach { projects.copyEntry(project.project, it.relativePath, targetDir) }
            }
            notice("Copied ${entries.size} item(s) to ~/${targetDir.ifEmpty { "root" }}")
            refreshFiles(project)
        }
    }

    fun moveEntries(entries: List<WorkspaceEntry>, targetDir: String, origin: ShellWindow? = null) = current(origin) { project ->
        runAction {
            withContext(Dispatchers.IO) {
                entries.forEach { projects.moveEntry(project.project, it.relativePath, targetDir) }
            }
            notice("Moved ${entries.size} item(s)")
            refreshFiles(project)
        }
    }

    fun compressEntries(entries: List<WorkspaceEntry>, origin: ShellWindow? = null) = current(origin) { project ->
        runAction {
            val names = withContext(Dispatchers.IO) {
                entries.map { projects.compressEntry(project.project, it.relativePath) }
            }
            notice("Created ${names.lastOrNull() ?: "archive"}")
            refreshFiles(project)
        }
    }

    fun extractEntry(entry: WorkspaceEntry, origin: ShellWindow? = null) = current(origin) { project ->
        runAction {
            val folderName = withContext(Dispatchers.IO) { projects.extractArchive(project.project, entry.relativePath) }
            notice("Extracted to $folderName/")
            refreshFiles(project)
        }
    }

    fun trashEntries(entries: List<WorkspaceEntry>, origin: ShellWindow? = null) = current(origin) { project ->
        runAction {
            withContext(Dispatchers.IO) {
                entries.forEach { projects.moveToTrash(project.project, it.relativePath) }
            }
            update(project) {
                val removed = entries.map { it.relativePath }.toSet()
                val selected = it.selectedPath
                if (selected != null && removed.any { r -> selected == r || selected.startsWith("$r/") }) {
                    it.copy(selectedPath = null)
                } else it
            }
            notice("Moved ${entries.size} item(s) to Trash")
            refreshFiles(project)
        }
    }

    suspend fun listTrash(origin: ShellWindow?): List<String> {
        val project = origin?.let(::target) ?: _state.value.selected?.let { Target(it, it.id) } ?: return emptyList()
        return withContext(Dispatchers.IO) { projects.listTrash(project.project) }
    }

    fun restoreTrash(trashName: String, origin: ShellWindow? = null) = current(origin) { project ->
        val dir = session(project).directory
        runAction {
            withContext(Dispatchers.IO) { projects.restoreFromTrash(project.project, trashName, dir) }
            notice("Restored ${trashName.substringAfter('_', trashName)}")
            refreshFiles(project)
        }
    }

    fun exportFileToAndroid(relativePath: String, uri: Uri, origin: ShellWindow? = null) = current(origin) { project ->
        runAction {
            withContext(Dispatchers.IO) { projects.exportFile(project.project, relativePath, uri) }
            notice("Exported ${relativePath.substringAfterLast('/')}")
        }
    }

    fun edit(text: String, origin: ShellWindow? = null) = current(origin) { project ->
        update(project) { cur ->
            val currentDoc = cur.document ?: return@update cur
            val edited = currentDoc.copy(text = text)
            val tabs = cur.openDocuments.map { if (it.relativePath == currentDoc.relativePath) edited else it }
            cur.copy(openDocuments = tabs, document = edited)
        }
    }

    fun closeDocument(origin: ShellWindow? = null) = current(origin) { project ->
        val path = session(project).document?.relativePath
        if (path != null) closeEditorTab(path, origin)
    }

    fun save(origin: ShellWindow? = null) = current(origin) { project ->
        val document = session(project).document?.takeUnless { it.isBinary } ?: return@current
        runAction {
            withContext(Dispatchers.IO) {
                projects.save(project.project, document.relativePath, document.savedText, document.text)
            }
            update(project) { cur ->
                val tabs = cur.openDocuments.map { tab ->
                    if (tab.relativePath == document.relativePath && tab.savedText == document.savedText) tab.copy(savedText = document.text)
                    else tab
                }
                val open = cur.document
                val updatedDoc = if (open?.relativePath == document.relativePath && open.savedText == document.savedText) {
                    open.copy(savedText = document.text)
                } else open
                cur.copy(openDocuments = tabs, document = updatedDoc)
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
        if (!android && window.ui.containsKey(LINUX_APP_ID)) {
            restartLinuxApp(window)
            return
        }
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

    internal fun openLinuxApp(app: LinuxDesktopApp) {
        val type = when {
            app.opensWeb -> WindowType.Preview
            app.graphical -> WindowType.Desktop
            else -> WindowType.Terminal
        }
        val window = shell.windows.open(type, DRIVE_ID, app.name, initialUi = mapOf(LINUX_APP_ID to app.id))
        startLinuxApp(window, app)
    }

    internal fun restartLinuxApp(window: ShellWindow): Boolean {
        val entry = linuxApps.value.firstOrNull { it.id == window.ui[LINUX_APP_ID] }
        if (entry == null) {
            notice("This Linux launcher is no longer installed.")
            return false
        }
        if (hasLiveJob(window.id)) { shell.windows.focus(window.id); return false }
        return startLinuxApp(window, entry)
    }

    private fun startLinuxApp(window: ShellWindow, entry: LinuxDesktopApp): Boolean {
        val target = target(window) ?: return false
        val kind = if (entry.opensWeb) JobKind.Server else JobKind.Terminal
        if (entry.opensWeb) shell.windows.saveUi(window.id, mapOf(LINUX_APP_ERROR to ""))
        tracked(window.id, kind, entry.name, mapOf(LINUX_APP_ID to entry.id), "Linux application") { log ->
            linux.prepare {}
            if (entry.graphical) return@tracked runGraphicalApp(target, entry, log)
            coroutineScope {
                val address = CompletableDeferred<String>()
                val reader = if (entry.opensWeb) LinuxAppUrlReader { address.complete(it) } else null
                val command = if (entry.opensWeb) entry.command + "--print-url" else entry.command
                var preview: Job? = null
                val code = try {
                    terminalJob({
                        if (reader == null) linux.terminal(target.root, command, log::append)
                        else linux.webApp(target.root, command) { bytes -> log.append(bytes); reader.accept(bytes) }
                    }) { session ->
                        if (entry.opensWeb) preview = launch {
                            val url = withTimeoutOrNull(18_000) { address.await() }
                            if (url == null) session.close() else shell.windows.saveUi(window.id, mapOf("url" to url))
                        } else update(target) { it.copy(terminal = session) }
                    }
                } finally {
                    if (!address.isCompleted) preview?.cancel()
                }
                if (entry.opensWeb && !address.isCompleted) {
                    val message = "${entry.name} did not return a preview address. Check its output in Activity."
                    shell.windows.saveUi(window.id, mapOf(LINUX_APP_ERROR to message))
                    error(message)
                }
                code
            }
        }
        return shell.state.value.windows.any { it.id == window.id && it.jobIds != window.jobIds }
    }

    private suspend fun runGraphicalApp(target: Target, entry: LinuxDesktopApp, log: JobTranscripts.Writer): Int {
        val socket = "/tmp/og-${UUID.randomUUID().toString().take(8)}"
        val geometry = if (app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) "1024x576" else "800x832"
        return try {
            terminalJob({ linux.graphicalApp(target.root, socket, geometry, entry.command, log::append) }) {
                update(target) { it.copy(graphicalSocket = linux.guestFile(socket)) }
            }
        } finally {
            update(target) { it.copy(graphicalSocket = null) }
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

    internal suspend fun savedChat(windowId: String): List<ChatItem> =
        withContext(Dispatchers.IO) { agentTranscripts.read(windowId) }

    internal fun exportChat(uri: Uri, content: String) = runAction {
        withContext(Dispatchers.IO) {
            val output = app.contentResolver.openOutputStream(uri, "wt") ?: error("Could not open the destination.")
            output.bufferedWriter(Charsets.UTF_8).use { it.write(content) }
        }
        notice("Conversation exported")
    }

    internal suspend fun agentContextEntries(project: Project, directory: String): List<WorkspaceEntry> =
        withContext(Dispatchers.IO) {
            val folder = projects.resolve(project, directory)
            folder.listFiles().orEmpty().mapNotNull { file ->
                if (file.name.startsWith(".") || file.name.any(Char::isISOControl)) return@mapNotNull null
                val path = if (directory.isEmpty()) file.name else "$directory/${file.name}"
                val resolved = runCatching { projects.resolve(project, path) }.getOrNull() ?: return@mapNotNull null
                WorkspaceEntry(file.name, resolved.isDirectory, path)
            }.sortedWith(compareBy<WorkspaceEntry> { !it.isDirectory }.thenBy(String.CASE_INSENSITIVE_ORDER) { it.name })
        }

    internal fun importAgentContextFile(project: Project, uri: Uri, attached: (String) -> Unit) = runAction {
        val path = withContext(Dispatchers.IO) {
            val folder = "orion-attachments"
            val target = projects.resolve(project, folder)
            check(target.isDirectory || target.mkdir()) { "Could not create $folder." }
            "$folder/${projects.importFile(project, folder, uri)}"
        }
        attached(path)
    }

    /**
     * Starts the provider's chat client for this window. Each turn is a job, so a
     * running reply, a permission request and a finished answer appear on Home, in Activity and as
     * notifications like any other work.
     */
    internal fun startChat(window: ShellWindow, agent: Agent) {
        if (!agentCanLaunch(window, agent, "chat")) return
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
            if (agent == Agent.Grok && isSignedIn(agent) == false) {
                val account = linux.run(project.root, listOf("/usr/bin/timeout", "--kill-after=2s", "8s",
                    executable(window, agent), "whoami"))
                val signedOut = account.output.lineSequence().map(String::trim).any { line ->
                    line.equals("Not logged in", ignoreCase = true) || line.startsWith("Error: Not signed in.", ignoreCase = true)
                }
                check(!signedOut) {
                    "Sign in to continue with Grok Build."
                }
            }
            val argv = if (window.ui["agentBuild"] == "source" && command.firstOrNull() == agent.binary)
                listOf(executable(window, agent)) + agent.sessionOptions(app.packageName, sourceBuild = true) + command.drop(1) else command
            linux.process(project.root, argv)
        }
        val workspace = linux.workspacePath(project.root)
        val chat = when (agent) {
            Agent.Codex -> {
                val tools = if (project.id == DRIVE_ID) null else OrionWorkspaceTools(project.root) { argv ->
                    runApprovedWorkspaceCommand(project.root, argv)
                }
                CodexAppChat(scope, workspace, launch, events, tools)
            }
            Agent.Claude -> ClaudeCliChat(scope, launch, events, agent.sessionOptions(app.packageName))
            Agent.Antigravity, Agent.Gemini, Agent.Grok -> AcpChat(agent, scope, workspace, launch, events)
        }
        chats[window.id] = chat
        scope.launch {
            chat.state.transformWhile { state ->
                if (!state.working) emit(state.items.filter { it.messageText() != null })
                !state.ended
            }.filter { it.isNotEmpty() }.distinctUntilChanged().collect { messages ->
                withContext(Dispatchers.IO) {
                    runCatching { agentTranscripts.save(window.id, messages) }
                        .onFailure { android.util.Log.w("Orion", "Could not save the conversation.", it) }
                }
            }
        }
        chat.start()
    }

    private suspend fun runApprovedWorkspaceCommand(project: File, argv: List<String>): ShellResult {
        val output = ByteArrayOutputStream()
        val limit = 24_000
        var truncated = false
        val code = terminalJob({ linux.terminal(project, argv) { bytes ->
            val count = minOf(bytes.size, limit - output.size())
            output.write(bytes, 0, count)
            if (count < bytes.size) truncated = true
        } }) {}
        val text = output.toString(Charsets.UTF_8.name())
        return ShellResult(code, if (truncated) "$text\n[Output truncated]" else text)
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
        if (!agentCanLaunch(window, agent, "terminal")) return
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

    private fun agentCanLaunch(window: ShellWindow, agent: Agent, view: String): Boolean {
        val installed = _state.value.startup.agent(agent).phase == SetupPhase.Ready
        if (!installed || window.ui["agentSetupPending"] == "1") {
            shell.windows.saveUi(window.id, mapOf("provider" to agent.name, "view" to view,
                "agentSetupPending" to if (installed) "" else "1"))
        }
        return installed
    }

    fun customAgent(command: String, origin: ShellWindow? = null) = current(origin) { project ->
        if (command.isBlank()) notice("Enter the command for your cloud agent.")
        else openAgent(window(project, WindowType.Agent), "Custom agent", listOf("/bin/bash", "-c", command), emptyMap())
    }

    fun installAgent(agent: Agent, origin: ShellWindow? = null) {
        if (_state.value.startup.agent(agent).phase != SetupPhase.Ready) {
            prepare()
            notice("See Workspace setup in Settings for installation progress.")
            return
        }
        current(origin) { project ->
            openAgent(window(project, WindowType.Agent), "${agent.label} setup", AgentInstaller.command(agent, update = true),
                mapOf("provider" to agent.name, "setup" to "true"))
        }
    }

    private fun openAgent(window: ShellWindow, name: String, commands: List<String>, details: Map<String,String>,
                          recordOutput: Boolean = true) {
        val origin = launchWindow(window)
        val target = target(origin) ?: return
        val jobDetails = if (details["setup"] == "true") details else details + (AGENT_TERMINAL to "true")
        tracked(origin.id, JobKind.Agent, name, jobDetails, "Agent terminal in ${target.name}") { log ->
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

    fun pull(origin: ShellWindow? = null, forceAccountPicker: Boolean = false) = current(origin) { project ->
        gitAction(project) {
            val (acc, proceed) = pickGitAccountForAction(
                project.project,
                title = "Pull changes",
                actionSummary = "git pull --ff-only · ${project.name}",
                networkCommand = true,
                forcePrompt = forceAccountPicker,
            )
            if (!proceed) return@gitAction
            runPreparedGit(project.project, acc, networkCommand = true, "pull", "--ff-only").requireSuccess()
            notice(acc?.let { "Pulled as ${it.displayTitle}" } ?: "Pulled")
        }
    }

    fun push(origin: ShellWindow? = null, forceAccountPicker: Boolean = false) = current(origin) { project ->
        gitAction(project) {
            val (acc, proceed) = pickGitAccountForAction(
                project.project,
                title = "Push commits",
                actionSummary = "git push · ${project.name}",
                networkCommand = true,
                forcePrompt = forceAccountPicker,
            )
            if (!proceed) return@gitAction
            runPreparedGit(project.project, acc, networkCommand = true, "push").requireSuccess()
            notice(acc?.let { "Pushed as ${it.displayTitle}" } ?: "Pushed")
        }
    }

    fun fetch(origin: ShellWindow? = null, forceAccountPicker: Boolean = false) = current(origin) { project ->
        gitAction(project) {
            val (acc, proceed) = pickGitAccountForAction(
                project.project,
                title = "Fetch remotes",
                actionSummary = "git fetch --all --prune · ${project.name}",
                networkCommand = true,
                forcePrompt = forceAccountPicker,
            )
            if (!proceed) return@gitAction
            runPreparedGit(project.project, acc, networkCommand = true, "fetch", "--all", "--prune").requireSuccess()
            notice(acc?.let { "Fetched as ${it.displayTitle}" } ?: "Fetched")
        }
    }

    fun commit(message: String, origin: ShellWindow? = null, forceAccountPicker: Boolean = false) = current(origin) { project ->
        if (message.isBlank()) {
            notice("Enter a commit message.")
            return@current
        }
        gitAction(project) {
            val (acc, proceed) = pickGitAccountForAction(
                project.project,
                title = "Commit changes",
                actionSummary = "git commit · ${project.name}",
                networkCommand = false,
                forcePrompt = forceAccountPicker,
            )
            if (!proceed) return@gitAction
            runPreparedGit(project.project, acc, networkCommand = false, "commit", "-m", message).requireSuccess()
        }
    }

    fun initGit(origin: ShellWindow? = null) = current(origin) { project ->
        val acc = gitAccountStore.resolveForProject(project.id).account ?: gitAccountStore.defaultAccount()
        gitAction(project) {
            runPreparedGit(project.project, acc, networkCommand = false, "init", "--initial-branch=main").requireSuccess()
            notice("Initialized Git repository")
        }
    }

    fun checkoutBranch(name: String, create: Boolean = false, origin: ShellWindow? = null) = current(origin) { project ->
        val clean = name.trim()
        if (clean.isEmpty()) return@current
        gitAction(project) {
            if (create) git(project.project, "checkout", "-b", clean).requireSuccess()
            else git(project.project, "checkout", clean).requireSuccess()
            notice("Switched to $clean")
        }
    }

    fun revertFile(path: String, origin: ShellWindow? = null) = current(origin) { project ->
        gitAction(project) {
            git(project.project, "restore", "--staged", "--worktree", "--", path).let { res ->
                if (res.exitCode != 0) git(project.project, "checkout", "--", path).requireSuccess()
            }
            notice("Reverted $path")
        }
    }

    /** Sends a code/error/diff note to the active project AI agent window and opens a split beside it. */
    fun handoffToAgent(text: String, origin: ShellWindow? = null) {
        val projectId = origin?.projectId ?: _state.value.selected?.id
        val snapshot = shell.state.value
        val agentWin = snapshot.windows.firstOrNull { it.open && it.type == WindowType.Agent && it.projectId == projectId && chats.containsKey(it.id) }
            ?: snapshot.windows.firstOrNull { it.open && it.type == WindowType.Agent && chats.containsKey(it.id) }
        if (agentWin != null) {
            chats[agentWin.id]?.let { chat ->
                chat.send(text)
                if (origin != null && origin.id != agentWin.id) {
                    val group = "g" + origin.id.take(8)
                    shell.windows.saveUi(origin.id, mapOf("mode" to "left", "group" to group, "splitShare" to ".5"))
                    shell.windows.saveUi(agentWin.id, mapOf("mode" to "right", "group" to group, "splitShare" to ".5"))
                    shell.windows.focus(agentWin.id)
                    shell.windows.focus(origin.id)
                } else {
                    shell.windows.focus(agentWin.id)
                }
                notice("Sent to ${agentWin.title}")
                return
            }
        }
        val opened = shell.windows.open(WindowType.Agent, projectId, Agent.Claude.label,
            initialUi = mapOf("provider" to Agent.Claude.name))
        if (projectId != null) startAgent(opened, Agent.Claude)
        notice("Opened agent — paste or retry once connected.")
    }

    fun addExtraShellTab(window: ShellWindow, android: Boolean) {
        val target = target(window) ?: return
        val tabId = UUID.randomUUID().toString().take(6)
        val label = if (android) "android" else "bash"
        update(target) { it.copy(extraTerminals = it.extraTerminals + TerminalTabState(tabId, label, android, null)) }
        scope.launch {
            if (!android) linux.prepare {}
            val session = withContext(Dispatchers.IO) {
                if (android) linux.androidTerminal(target.root) {} else linux.terminal(target.root) {}
            }
            update(target) { cur ->
                cur.copy(extraTerminals = cur.extraTerminals.map { if (it.id == tabId) it.copy(session = session) else it })
            }
        }
    }

    fun closeExtraShellTab(window: ShellWindow, tabId: String) {
        val target = target(window) ?: return
        val tab = session(target).extraTerminals.firstOrNull { it.id == tabId }
        tab?.session?.close()
        update(target) { cur -> cur.copy(extraTerminals = cur.extraTerminals.filterNot { it.id == tabId }) }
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


    private suspend fun git(project: Project, vararg args: String): ShellResult =
        runPreparedGit(project, gitAccountStore.resolveForProject(project.id).account, networkCommand = false, *args)

    private suspend fun runPreparedGit(
        project: Project,
        account: GitAccount?,
        networkCommand: Boolean,
        vararg args: String,
    ): ShellResult {
        linux.prepare {}
        val guestDir = linux.guestFile("/")
        return prepareGitCommand(guestDir, account, args.toList(), networkCommand).use { invocation ->
            linux.run(project.root, invocation.argv)
        }
    }

    private suspend fun cloneRepository(
        project: Project,
        remote: String,
        log: JobTranscripts.Writer,
        account: GitAccount? = null,
    ) {
        linux.prepare {}
        val guestDir = linux.guestFile("/")
        val code = prepareGitCommand(guestDir, account, listOf("clone", "--", remote, "."), networkCommand = true).use { invocation ->
            terminalJob({ linux.terminal(project.root, invocation.argv, log::append) }) {}
        }
        check(code == 0) { "Git clone exited with status $code. See its job output for details." }
    }

    // -- Multi-Account Git & Sign-in --------------------------------------------------------------

    private fun buildGitBindings(projectsList: List<Project>): Map<String, String?> =
        projectsList.associate { it.id to gitAccountStore.projectSelection(it.id) }

    private fun refreshGitAccountState() {
        _state.update { s ->
            s.copy(
                gitAccounts = gitAccountStore.list(),
                projectGitBindings = buildGitBindings(s.projects),
            )
        }
    }

    internal fun saveGitAccount(account: GitAccount) {
        gitAccountStore.upsert(account)
        refreshGitAccountState()
        notice("Saved Git account ${account.displayTitle}")
    }

    internal fun setDefaultGitAccount(id: String) {
        gitAccountStore.setDefault(id)
        refreshGitAccountState()
    }

    internal fun removeGitAccount(id: String) {
        gitAccountStore.remove(id)
        refreshGitAccountState()
        notice("Removed Git account")
    }

    internal fun setProjectGitAccount(projectId: String, selection: String?) {
        gitAccountStore.setProjectSelection(projectId, selection)
        refreshGitAccountState()
        val chosen = gitAccountStore.get(selection) ?: return
        val proj = _state.value.projects.firstOrNull { it.id == projectId } ?: return
        if (File(proj.root, ".git").exists() && (chosen.gitName.isNotBlank() || chosen.gitEmail.isNotBlank())) {
            scope.launch(Dispatchers.IO) {
                runCatching {
                    linux.prepare {}
                    if (chosen.gitName.isNotBlank()) linux.run(proj.root, listOf("/usr/bin/git", "config", "user.name", chosen.gitName))
                    if (chosen.gitEmail.isNotBlank()) linux.run(proj.root, listOf("/usr/bin/git", "config", "user.email", chosen.gitEmail))
                }
            }
        }
    }

    internal suspend fun verifyGitAccountToken(
        provider: GitProvider,
        host: String,
        usernameHint: String,
        token: String,
    ): Result<VerifiedGitProfile> = withContext(Dispatchers.IO) {
        verifyGitTokenOverApi(provider, host, usernameHint, token)
    }

    internal suspend fun testGitAccountConnection(account: GitAccount): Result<String> = withContext(Dispatchers.IO) {
        when (account.authKind) {
            GitAuthKind.HttpsToken -> {
                if (account.secret.isBlank()) Result.failure(IllegalStateException("No token stored for ${account.displayTitle}."))
                else verifyGitTokenOverApi(account.provider, account.host, account.username, account.secret).map { profile ->
                    "Verified @${profile.username} on ${account.host}"
                }
            }
            GitAuthKind.SshKey -> {
                if (account.sshKeyPath.isBlank()) Result.failure(IllegalStateException("No SSH key configured."))
                else runCatching {
                    linux.prepare {}
                    val quoted = com.legion.orion.rebuild.runtime.shellSingleQuote(account.sshKeyPath)
                    val res = linux.run(
                        linux.drive,
                        listOf(
                            "/usr/bin/ssh", "-i", account.sshKeyPath,
                            "-o", "BatchMode=yes", "-o", "IdentitiesOnly=yes", "-o", "StrictHostKeyChecking=accept-new",
                            "-T", "git@${account.host.ifBlank { "github.com" }}",
                        ),
                    )
                    val out = res.output.trim()
                    if (res.exitCode == 0 || out.contains("successfully authenticated", ignoreCase = true) ||
                        out.contains("Welcome to GitLab", ignoreCase = true) ||
                        out.contains("logged in as", ignoreCase = true)
                    ) {
                        out.lines().firstOrNull { it.isNotBlank() } ?: "SSH authenticated on ${account.host}"
                    } else {
                        error(out.ifBlank { "SSH test exited with status ${res.exitCode}" })
                    }
                }
            }
            GitAuthKind.AuthorOnly -> Result.success("Local identity ready: ${account.commitAuthor}")
        }
    }

    internal suspend fun generateGitSshKey(label: String, email: String): Result<Pair<String, String>> = withContext(Dispatchers.IO) {
        runCatching {
            linux.prepare {}
            val sshDir = File(linux.drive, ".ssh").apply { mkdirs() }
            val keyName = "orion_git_" + UUID.randomUUID().toString().take(8)
            val hostKeyFile = File(sshDir, keyName)
            val guestPath = "/root/.ssh/$keyName"
            val comment = email.trim().ifBlank { "${label.trim().ifBlank { "orion" }}@orion" }
            val res = linux.run(
                linux.drive,
                listOf("/usr/bin/ssh-keygen", "-t", "ed25519", "-N", "", "-C", comment, "-f", guestPath),
            )
            check(res.exitCode == 0 && hostKeyFile.isFile) {
                res.output.trim().ifBlank { "Could not generate SSH key (exit ${res.exitCode})." }
            }
            val pubText = File(sshDir, "$keyName.pub").readText(Charsets.UTF_8).trim()
            guestPath to pubText
        }
    }

    internal suspend fun detectLocalGitAccounts(): List<GitAccount> = withContext(Dispatchers.IO) {
        val detected = mutableListOf<GitAccount>()
        // 1. GitHub CLI hosts.yml (~/.config/gh/hosts.yml)
        val ghHosts = linux.guestFile("/root/.config/gh/hosts.yml")
        if (ghHosts.isFile) {
            runCatching {
                var currentHost = ""
                var currentUser = ""
                var currentToken = ""
                fun flush() {
                    if (currentHost.isNotBlank() && (currentUser.isNotBlank() || currentToken.isNotBlank())) {
                        detected += GitAccount(
                            label = if (currentUser.isNotBlank()) "gh · @$currentUser" else "GitHub CLI ($currentHost)",
                            provider = if (currentHost.contains("github", true)) GitProvider.GitHub else GitProvider.Custom,
                            host = currentHost,
                            authKind = if (currentToken.isNotBlank()) GitAuthKind.HttpsToken else GitAuthKind.AuthorOnly,
                            username = currentUser,
                            secret = currentToken,
                            gitName = currentUser,
                        )
                    }
                    currentUser = ""; currentToken = ""
                }
                ghHosts.readLines().forEach { line ->
                    if (line.isNotBlank() && !line.startsWith(" ") && line.trimEnd().endsWith(":")) {
                        flush()
                        currentHost = line.trim().removeSuffix(":")
                    } else {
                        val t = line.trim()
                        if (t.startsWith("user:")) currentUser = t.removePrefix("user:").trim().trim('"', '\'')
                        else if (t.startsWith("oauth_token:")) currentToken = t.removePrefix("oauth_token:").trim().trim('"', '\'')
                    }
                }
                flush()
            }
        }
        // 2. ~/.git-credentials
        val credFile = linux.guestFile("/root/.git-credentials")
        if (credFile.isFile) {
            runCatching {
                credFile.readLines().map(String::trim).filter { it.startsWith("https://") }.forEach { line ->
                    val uri = runCatching { URI(line) }.getOrNull() ?: return@forEach
                    val host = uri.host ?: return@forEach
                    val info = uri.userInfo ?: return@forEach
                    val user = java.net.URLDecoder.decode(info.substringBefore(':'), "UTF-8")
                    val token = java.net.URLDecoder.decode(info.substringAfter(':', ""), "UTF-8")
                    val provider = when {
                        "github" in host -> GitProvider.GitHub
                        "gitlab" in host -> GitProvider.GitLab
                        "bitbucket" in host -> GitProvider.Bitbucket
                        else -> GitProvider.Custom
                    }
                    if (detected.none { it.host.equals(host, true) && it.username.equals(user, true) }) {
                        detected += GitAccount(
                            label = "$user · $host",
                            provider = provider,
                            host = host,
                            authKind = GitAuthKind.HttpsToken,
                            username = user,
                            secret = token,
                            gitName = user,
                        )
                    }
                }
            }
        }
        // 3. ~/.gitconfig fallback identity if nothing else detected
        val gitconfig = linux.guestFile("/root/.gitconfig")
        if (detected.isEmpty() && gitconfig.isFile) {
            runCatching {
                var inUser = false
                var name = ""
                var email = ""
                gitconfig.readLines().forEach { line ->
                    val t = line.trim()
                    if (t.startsWith("[")) inUser = t.equals("[user]", ignoreCase = true)
                    else if (inUser) {
                        if (t.startsWith("name")) name = t.substringAfter('=').trim().trim('"', '\'')
                        if (t.startsWith("email")) email = t.substringAfter('=').trim().trim('"', '\'')
                    }
                }
                if (name.isNotBlank() || email.isNotBlank()) {
                    detected += GitAccount(
                        label = name.ifBlank { email },
                        provider = GitProvider.Custom,
                        host = "",
                        authKind = GitAuthKind.AuthorOnly,
                        username = name,
                        gitName = name,
                        gitEmail = email,
                    )
                }
            }
        }
        detected
    }

    internal fun resolveGitAccountPrompt(promptId: String, accountId: String?, rememberForProject: Boolean) {
        val current = _state.value.gitAccountPrompt
        if (rememberForProject && current != null && accountId != null) {
            setProjectGitAccount(current.projectId, accountId)
        }
        _state.update { if (it.gitAccountPrompt?.id == promptId) it.copy(gitAccountPrompt = null) else it }
        gitPromptCallbacks.remove(promptId)?.complete(GitAccountPromptChoice(accountId, useLocalFallback = false))
    }

    internal fun resolveGitAccountPromptFallback(promptId: String) {
        _state.update { if (it.gitAccountPrompt?.id == promptId) it.copy(gitAccountPrompt = null) else it }
        gitPromptCallbacks.remove(promptId)?.complete(GitAccountPromptChoice(null, useLocalFallback = true))
    }

    internal fun cancelGitAccountPrompt(promptId: String) {
        _state.update { if (it.gitAccountPrompt?.id == promptId) it.copy(gitAccountPrompt = null) else it }
        gitPromptCallbacks.remove(promptId)?.complete(null)
    }

    private suspend fun pickGitAccountForAction(
        project: Project,
        title: String,
        actionSummary: String,
        networkCommand: Boolean,
        explicitQuery: String? = null,
        forcePrompt: Boolean = false,
        fromAgent: Boolean = false,
    ): Pair<GitAccount?, Boolean> {
        if (!explicitQuery.isNullOrBlank()) {
            val found = gitAccountStore.findByIdOrLabel(explicitQuery)
                ?: error("Git account \"$explicitQuery\" not found. Add or pick an account in Git Accounts.")
            return found to true
        }
        val accounts = gitAccountStore.list()
        val resolved = gitAccountStore.resolveForProject(project.id)
        if (!forcePrompt) {
            if (resolved.account != null && !resolved.needsPrompt) return resolved.account to true
            if (accounts.isEmpty() && !networkCommand) return null to true
        }
        val deferred = CompletableDeferred<GitAccountPromptChoice?>()
        val prompt = GitAccountPromptState(
            title = title,
            actionSummary = actionSummary,
            projectId = project.id,
            projectName = project.name,
            preselectedAccountId = resolved.account?.id ?: gitAccountStore.defaultAccount()?.id,
            allowLocalFallback = true,
            fromAgent = fromAgent,
        )
        withContext(Dispatchers.Main.immediate) {
            gitPromptCallbacks.values.forEach { it.complete(null) }
            gitPromptCallbacks.clear()
            gitPromptCallbacks[prompt.id] = deferred
            _state.update { it.copy(gitAccountPrompt = prompt) }
        }
        return try {
            val picked = deferred.await() ?: return null to false
            if (picked.useLocalFallback) null to true
            else gitAccountStore.get(picked.accountId)?.let { it to true } ?: (null to false)
        } catch (error: CancellationException) {
            withContext(NonCancellable) {
                cancelGitAccountPrompt(prompt.id)
            }
            throw error
        }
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
                val shellCommand = listOf("/bin/bash", "-c", command)
                suspend fun execute(argv: List<String>): Int {
                    linux.prepare {}
                    return terminalJob({ linux.terminal(target.root, argv, log::append) }) { next ->
                        update(target) { it.copy(projectTask = ProjectTask(action, next)) }
                    }
                }
                code = if (action == ProjectAction.Build) buildLock.withLock {
                    val workers = buildResources().workers
                    log.append("Orion build budget: $workers CPU worker(s)\n".toByteArray())
                    execute(listOf("/usr/bin/env", "MAKEFLAGS=-j$workers", "CMAKE_BUILD_PARALLEL_LEVEL=$workers",
                        "CARGO_BUILD_JOBS=$workers", "GOMAXPROCS=$workers") + shellCommand)
                } else {
                    execute(shellCommand)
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

    private suspend fun buildResources(): BuildResources = withContext(Dispatchers.IO) {
        val memory = ActivityManager.MemoryInfo().also { app.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val power = app.getSystemService(PowerManager::class.java)
        val constrained = power.isPowerSaveMode || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q &&
            power.currentThermalStatus >= PowerManager.THERMAL_STATUS_MODERATE)
        val snapshot = shell.state.value
        val previewOpen = snapshot.windows.any { window ->
            window.open && window.ui["min"] != "1" && (window.type == WindowType.Preview || window.type == WindowType.Browser)
        }
        BuildResources.plan(
            cpuCount = Runtime.getRuntime().availableProcessors(),
            totalMemoryMib = memory.totalMem / (1024 * 1024),
            availableMemoryMib = memory.availMem / (1024 * 1024),
            reservedMemoryMib = maxOf(memory.threshold / (1024 * 1024), 512),
            sharingDevice = previewOpen || snapshot.jobs.count { it.active } > 1,
            powerConstrained = constrained,
        )
    }

    private fun build(project: Target, agentRequest: Boolean = false): String? {
        if (!canStartTask(project) || shell.state.value.jobs.any {
                it.projectId == project.id && it.active && it.kind == JobKind.Build && it.details["action"] == "apk"
            }) return null
        val origin = if (agentRequest) agentBuildWindow(project.id) else window(project, WindowType.Build)
        val details = mapOf("action" to "apk") + if (agentRequest) mapOf("bridge" to "android.build") else emptyMap()
        return tracked(origin.id, JobKind.Build, "Build APK", details, "Debug build of ${project.name}") { transcript ->
            val wrapper = File(project.root, "gradle/wrapper/gradle-wrapper.jar")
            val buildTarget = Target(project.project, origin.id)
            update(project) { it.copy(building = true, buildLog = "Waiting for build tools\n", apk = null, projectTask = null) }
            if (agentRequest) update(buildTarget) { it.copy(building = true, buildLog = "Waiting for build tools\n", apk = null) }
            val log: (String) -> Unit = { line ->
                transcript.append((line + "\n").toByteArray())
                update(project) { it.copy(buildLog = (it.buildLog + line + "\n").takeLast(100_000)) }
                if (agentRequest) update(buildTarget) { it.copy(buildLog = (it.buildLog + line + "\n").takeLast(100_000)) }
            }
            try {
                if (agentRequest && wrapper.isFile) {
                    val approval = CompletableDeferred<Boolean>()
                    shell.jobs.awaitInput(transcript.id, JobInput.Approval,
                        "Run the Gradle build for ${project.name} on Android?") { value ->
                        approval.complete(value == "allow")
                    }
                    check(approval.await()) { "The Android Gradle build was declined." }
                }
                buildLock.withLock {
                    check(hasAndroidBuild(project)) { "No Android project found. Set a Linux build command in Commands." }
                    val resources = buildResources()
                    check(resources.jvmHeapMib >= 512) { "Available memory is too low to build an APK. Close other work and retry." }
                    val start = android.os.SystemClock.elapsedRealtime()
                    val status = ToolchainInstaller(tools, app.assets).install(ToolchainInstaller.assetComponents(), log)
                    check(status.provisioned) { status.describe() }
                    val apk = if (wrapper.isFile) {
                        val result = GradleBuildRunner(tools, resources).assembleDebugApk(project.root, onLog = log)
                        check(result.success) { "Gradle exited with status ${result.exitCode}." }
                        requireNotNull(result.apk)
                    } else OfflineAndroidBuilder(tools, resources).build(project.root, File(app.filesDir, "outputs/${project.id}"), log)
                    log("Build finished in ${(android.os.SystemClock.elapsedRealtime() - start) / 1000.0}s")
                    log(apk.name)
                    update(project) { it.copy(apk = apk) }
                    if (agentRequest) {
                        val artifact = withContext(Dispatchers.IO) {
                            val destination = File(agentArtifactRoot, "${transcript.id}.apk")
                            try { apk.copyTo(destination) }
                            catch (error: Exception) { destination.delete(); throw error }
                        }
                        agentArtifacts.put(project.id, transcript.id to artifact)?.second?.delete()
                        update(buildTarget) { it.copy(apk = apk) }
                    }
                }
                0
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                log(error.message ?: "Build failed.")
                throw error
            } finally {
                update(project) { it.copy(building = false) }
                if (agentRequest) update(buildTarget) { it.copy(building = false) }
            }
        }
    }

    private fun agentBuildWindow(projectId: String): ShellWindow =
        shell.state.value.windows.firstOrNull { it.open && it.type == WindowType.Build && it.projectId == projectId }
            ?: shell.windows.open(WindowType.Build, projectId, background = true)

    private suspend fun handleWorkspaceRequest(root: File, request: JSONObject): JSONObject {
        val operation = request.optString("operation")
        val reference = request.optString("reference")
        val project = _state.value.projects.firstOrNull { it.root.canonicalFile == root }
            ?: error("Open this folder as an Orion workspace first.")
        val target = Target(project, project.id)
        return when (operation) {
            "capabilities" -> JSONObject().put("version", 1).put("workspace", linux.workspacePath(root))
                .put("androidProject", hasAndroidBuild(target))
                .put("gitAccounts", gitAccountStore.agentSummaryJson(project.id))
                .put("storage", "The Orion drive is writable Ubuntu storage. Copy phone files or folders into it from Files.")
                .put("operations", JSONArray(listOf(
                    "capabilities", "git.accounts", "git.use ACCOUNT_ID_OR_LABEL",
                    "git [--account ACCOUNT] <git args...>",
                    "android.build", "android.install BUILD_JOB_OR_APK_PATH", "android.launch INSTALL_JOB",
                    "jobs.status JOB", "jobs.cancel JOB",
                )))
            "git.accounts" -> gitAccountStore.agentSummaryJson(project.id)
            "git.use" -> {
                val query = reference.trim()
                if (query.equals("ask", ignoreCase = true) || query.isEmpty()) {
                    setProjectGitAccount(project.id, GIT_ACCOUNT_ASK_EVERY_TIME)
                    notice("Agent set Git account for ${project.name} to Ask every time")
                    gitAccountStore.agentSummaryJson(project.id)
                } else {
                    val found = gitAccountStore.findByIdOrLabel(query)
                        ?: error("Git account \"$query\" not found. Add it in Orion Git Accounts first.")
                    setProjectGitAccount(project.id, found.id)
                    notice("Agent selected Git account ${found.displayTitle} for ${project.name}")
                    gitAccountStore.agentSummaryJson(project.id)
                }
            }
            "git.exec" -> {
                val rawArgs = request.optJSONArray("args") ?: error("Pass git arguments.")
                require(rawArgs.length() in 1..48) { "Git command accepts 1 to 48 arguments." }
                val gitArgs = List(rawArgs.length()) { idx -> rawArgs.getString(idx) }
                require(gitArgs.none { '\u0000' in it }) { "Invalid Git arguments." }
                val explicitAccount = request.optString("account").takeIf { it.isNotBlank() }
                val subcommand = gitArgs.firstOrNull { !it.startsWith("-") } ?: "git"
                val networkOps = setOf("push", "pull", "fetch", "clone", "ls-remote", "submodule")
                val authOps = networkOps + setOf("commit", "tag", "merge", "rebase", "cherry-pick")
                val isNetwork = subcommand in networkOps
                val originWin = shell.state.value.windows.firstOrNull { it.open && it.type == WindowType.Git && it.projectId == project.id }
                    ?: shell.windows.open(WindowType.Git, project.id, background = true)
                val jobId = tracked(
                    originWin.id,
                    JobKind.Task,
                    "Agent Git $subcommand",
                    mapOf("bridge" to "git.exec"),
                    "git ${gitArgs.take(3).joinToString(" ")}",
                ) { writer ->
                    val (account, proceed) = if (subcommand in authOps || explicitAccount != null) {
                        pickGitAccountForAction(
                            project,
                            title = "Agent request: git $subcommand",
                            actionSummary = "git ${gitArgs.joinToString(" ")}",
                            networkCommand = isNetwork,
                            explicitQuery = explicitAccount,
                            fromAgent = true,
                        )
                    } else {
                        gitAccountStore.resolveForProject(project.id).account to true
                    }
                    check(proceed) { "The user cancelled the Git account prompt." }
                    account?.let { writer.append("[Git account: ${it.displayTitle} (${it.commitAuthor})]\n".toByteArray()) }
                    val res = runPreparedGit(project, account, networkCommand = isNetwork, *gitArgs.toTypedArray())
                    if (res.output.isNotEmpty()) writer.append(res.output.toByteArray())
                    scope.launch(Dispatchers.Main.immediate) { refreshGit(Target(project, originWin.id)) }
                    res.exitCode
                } ?: error("Could not start the Git job.")
                JSONObject().put("job", jobId)
            }
            "android.build" -> {
                check(project.id != DRIVE_ID && hasAndroidBuild(target)) { "Open the Android project folder before building." }
                check(shell.state.value.jobs.none {
                    it.projectId == project.id && it.active && it.details["bridge"] == "android.install"
                }) { "Wait for the current installation to finish." }
                val id = build(target, agentRequest = true) ?: error("Save the files and wait for any current build to finish.")
                JSONObject().put("job", id)
            }
            "android.install" -> {
                check(project.id != DRIVE_ID) { "Open the project folder before installing an APK." }
                val fromPath = reference.endsWith(".apk", ignoreCase = true)
                val source = if (fromPath) {
                    require(!File(reference).isAbsolute) { "Use the APK path relative to the workspace." }
                    projects.resolve(project, reference).also { check(it.isFile) { "The workspace APK does not exist." } }
                } else {
                    agentArtifacts[project.id]?.takeIf { it.first == reference }?.second
                        ?.takeIf { it.isFile } ?: error("Supply a current build job ID or a workspace-relative APK path.")
                }
                check(app.packageManager.canRequestPackageInstalls()) {
                    "Android requires permission for Orion to install APKs. Enable Allow from this source in Android settings."
                }
                check(shell.state.value.jobs.none {
                    val action = it.details["bridge"]
                    it.projectId == project.id && it.active && (action == "android.build" || action == operation)
                }) { "Wait for the current Android build or installation to finish." }
                val origin = agentBuildWindow(project.id)
                val id = tracked(origin.id, JobKind.Task, "Install APK", mapOf("bridge" to operation), "Checking the APK") { log ->
                    val artifact = if (fromPath) File(agentArtifactRoot, "${log.id}.apk") else source
                    try {
                        val packageName = withContext(Dispatchers.IO) {
                            if (fromPath) source.copyTo(artifact)
                            checkNotNull(app.packageManager.getPackageArchiveInfo(artifact.path, 0)?.packageName) {
                                "The APK is invalid. Choose a signed, installable APK."
                            }
                        }
                        check(packageName != app.packageName) { "Updating Orion requires the normal Android installer." }
                        shell.jobs.updateSummary(log.id, "Installing $packageName")
                        ApkInstaller(app).installAndWait(artifact) {
                            shell.jobs.updateSummary(log.id, "Confirm the installation in Android.")
                        }
                        agentInstalls[project.id] = log.id to packageName
                        0
                    } finally {
                        if (fromPath) artifact.delete()
                    }
                } ?: error("Could not start APK installation.")
                JSONObject().put("job", id)
            }
            "android.launch" -> {
                val packageName = agentInstalls[project.id]?.takeIf { it.first == reference }?.second
                    ?: error("Install the workspace APK first and pass its install job ID.")
                launchAndroidPackage(packageName)
                JSONObject().put("package", packageName)
            }
            "jobs.status", "jobs.cancel" -> {
                val job = shell.state.value.jobs.firstOrNull {
                    it.id == reference && it.projectId == project.id && it.details.containsKey("bridge")
                } ?: error("Job not found in this workspace.")
                if (operation == "jobs.cancel") JSONObject().put("cancelRequested", shell.jobs.stop(job.id))
                else JSONObject().put("job", job.id).put("state", job.state.name).put("active", job.active)
                    .put("summary", job.summary)
                    .put("success", if (job.active) null else job.state == OrionJobState.Finished && job.summary != "Stopped")
                    .put("artifact", agentArtifacts[project.id]?.takeIf { it.first == job.id }?.first)
                    .put("package", agentInstalls[project.id]?.takeIf { it.first == job.id }?.second)
                    .put("log", withContext(Dispatchers.IO) { transcripts.read(job.id).takeLast(6000) })
            }
            else -> error("Unknown operation. Run orionctl capabilities.")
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
        runAction {
            val packageName = app.packageManager.getPackageArchiveInfo(apk.path, 0)?.packageName
            checkNotNull(packageName) { "The APK is invalid." }
            launchAndroidPackage(packageName)
        }
    }

    private fun launchAndroidPackage(packageName: String) {
        val manager = app.packageManager
        val intent = manager.getLaunchIntentForPackage(packageName)
        if (intent != null) {
            app.startActivity(intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            return
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            try {
                manager.getLaunchIntentSenderForPackage(packageName).sendIntent(app, 0, null, null, null)
                return
            } catch (error: IntentSender.SendIntentException) {
                throw IllegalStateException("Install the APK and check that it has a launcher activity.", error)
            }
        }
        error("Install the APK and check that it has a launcher activity.")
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
        if (_state.value.startup.agent(agent).phase != SetupPhase.Ready) {
            prepare()
            notice("${agent.label} still needs to finish setup.")
            return
        }
        val project = if (origin == null) _state.value.selected
            ?: _state.value.projects.firstOrNull { it.id == DRIVE_ID } else target(origin)?.project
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
            val linkReady = CompletableDeferred<Unit>()
            val reader = SignInReader(agent) { url, code ->
                _signIn.update { s -> if (s?.attempt != attempt) s else s.copy(url = url, code = code,
                    phase = if (url != null && s.phase == SignInPhase.Starting) SignInPhase.Waiting else s.phase) }
                if (url != null) linkReady.complete(Unit)
            }
            try {
                val code = coroutineScope {
                    val login = async {
                        linux.prepare {}
                        terminalJob({ linux.terminal(project.root, command, reader::append) }) { child ->
                            signInTerminal = child
                            child.resize(40, 100)
                        }
                    }
                    val started = withTimeoutOrNull(45_000) {
                        select<Unit> {
                            linkReady.onAwait { }
                            login.onAwait { }
                        }
                    }
                    if (started == null) {
                        login.cancel()
                        null
                    } else login.await()
                }
                _signIn.update { s ->
                    if (s?.attempt != attempt) s else s.copy(
                        phase = if (code == 0) SignInPhase.SignedIn else SignInPhase.Failed,
                        url = null, code = null,
                        message = when (code) {
                        null -> "${agent.label} didn't return a sign-in link. Try again to request a new one."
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

    internal fun openSignInPage(attempt: Long): Boolean {
        val url = _signIn.value?.takeIf { it.attempt == attempt && it.phase == SignInPhase.Waiting }?.url ?: return false
        return try {
            app.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)).addCategory(Intent.CATEGORY_BROWSABLE)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            true
        } catch (_: ActivityNotFoundException) {
            false
        } catch (_: SecurityException) {
            false
        }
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
        if (saved.details.containsKey(LINUX_APP_ID)) {
            if (!restartLinuxApp(origin)) return false
        } else when (saved.kind) {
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
    ): String? {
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
            return null
        }
        operation.invokeOnCompletion { error ->
            if (error is CancellationException) shell.jobs.finish(id, 130, "Stopped")
        }
        operation.start()
        return id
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
