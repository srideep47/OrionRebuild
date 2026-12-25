package com.legion.orion.rebuild.ui

import android.app.Activity
import android.app.Application
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.IntentSender
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import androidx.compose.runtime.mutableStateMapOf
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.OrionScreenCapturer
import com.legion.orion.rebuild.ui.shell.hasUnsavedDocuments
import com.legion.orion.rebuild.ui.shell.DesktopPrefs
import com.legion.orion.rebuild.ui.shell.StageReceipt
import com.legion.orion.rebuild.ui.shell.StageResult
import com.legion.orion.rebuild.ui.shell.assistantTarget
import com.legion.orion.rebuild.ui.shell.HandoffRequest
import com.legion.orion.rebuild.ui.shell.readHandoffHistory
import com.legion.orion.rebuild.ui.shell.draftEndpoint
import com.legion.orion.rebuild.ui.theme.OrionJobState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.SupervisorJob
import com.legion.orion.rebuild.runtime.AgentInstaller
import com.legion.orion.rebuild.runtime.AndroidBlender
import com.legion.orion.rebuild.runtime.GIT_ACCOUNT_ASK_EVERY_TIME
import com.legion.orion.rebuild.runtime.GitAccount
import com.legion.orion.rebuild.runtime.GitDestinations
import com.legion.orion.rebuild.runtime.boundedGitText
import com.legion.orion.rebuild.runtime.gitDisplay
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
import com.legion.orion.rebuild.ui.shell.WorkspaceCommands
import com.legion.orion.rebuild.runtime.VmGuest
import com.legion.orion.rebuild.runtime.normalizeHost
import com.legion.orion.rebuild.runtime.prepareGitCommand
import com.legion.orion.rebuild.runtime.openGitCredential
import com.legion.orion.rebuild.runtime.verifyGitTokenOverApi
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import com.legion.orion.rebuild.workspace.Project
import com.legion.orion.rebuild.workspace.ProjectBackup
import com.legion.orion.rebuild.workspace.ProjectDoctor
import com.legion.orion.rebuild.workspace.ProjectCommands
import com.legion.orion.rebuild.workspace.Projects
import com.legion.orion.rebuild.workspace.Starter
import com.legion.orion.runtime.buildtools.ApkInstaller
import com.legion.orion.rebuild.runtime.WorkstationBudget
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.merge
import com.legion.orion.rebuild.runtime.LinuxCatalog
import com.legion.orion.rebuild.runtime.LinuxCatalogApp
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.transformWhile
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.io.ByteArrayOutputStream
import java.lang.ref.WeakReference
import java.net.URI
import java.util.UUID
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicReference
import org.json.JSONArray
import org.json.JSONObject

/** Owns front ends and child processes for the lifetime of the Orion application process. */
class WorkspaceViewModel private constructor(private val app: Application) {
    companion object {
        @Volatile private var instance: WorkspaceViewModel? = null

        // Open preferences and inspect project folders off Main. Only a completed model can
        // start observers. Activity recreation may join this load but never starts it twice.
        internal suspend fun load(app: Application): WorkspaceViewModel {
            val model = instance ?: withContext(Dispatchers.IO) {
                synchronized(this@Companion) {
                    instance ?: WorkspaceViewModel(app).also { instance = it }
                }
            }
            withContext(Dispatchers.Main.immediate) { model.startOnce() }
            return model
        }
    }

    private data class SessionRetention(
        val open: Set<String>,
        val retained: Set<String>,
        val detachedTabs: Map<String, Pair<String, String>>,
        val archived: Set<String>,
    )

    private data class Target(val project: Project, val key: String) {
        val id get() = project.id
        val root get() = project.root
        val name get() = project.name
    }

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private var foregroundActivity: WeakReference<Activity>? = null
    private val shell = ShellStore.get(app)
    internal var windowControls: com.legion.orion.rebuild.ui.shell.AssistantWindows? = null
    private val transcripts = JobTranscripts(app.filesDir)
    private val agentTranscripts = AgentTranscriptStore(app.filesDir)
    private val blenderJobs = app.getSharedPreferences("blender-jobs", android.content.Context.MODE_PRIVATE)
    private val agentPluginPrefs = app.getSharedPreferences("agent-plugins", android.content.Context.MODE_PRIVATE)
    private val enabledBlenderProjects = MutableStateFlow(agentPluginPrefs.getStringSet("blender", null).orEmpty().toSet())
    internal val blenderPluginProjects = enabledBlenderProjects.asStateFlow()
    /** Set while Orion's workspace is on the phone, on screen or behind other apps. */
    internal var agentBrowser: AgentBrowser? = null
    internal val plans = AssistantPlans(app)
    /** Orion's hands in other apps. Stop there also ends what the assistant is doing. */
    internal val phone by lazy {
        com.legion.orion.rebuild.device.PhoneControl(app) {
            shell.state.value.windows.filter { it.isAssistantWindow }.forEach { stopChat(it.id) }
        }
    }
    internal var appControl: com.legion.orion.rebuild.ui.shell.AppControl? = null
    internal var desktopPrefs: com.legion.orion.rebuild.ui.shell.DesktopPrefs? = null

    /** Orion's own assistant works in one folder. Only commands from there may control the whole app. */
    private fun isOwner(root: File) = com.legion.orion.rebuild.ui.shell.OwnerAccess.enabled(app) &&
        root == File(linux.drive, com.legion.orion.rebuild.ui.shell.ASSISTANT_FOLDER).canonicalFile

    /** What the assistant is and what it can use, in the file its agent reads first. */
    internal suspend fun writeAssistantGuide(project: Project) = withContext(Dispatchers.IO) {
        runCatching { com.legion.orion.rebuild.runtime.AssistantGuide.write(project.root) }
    }
    private val browserOff = MutableStateFlow(agentPluginPrefs.getStringSet("browser-off", null).orEmpty().toSet())
    /** Projects where the user does not want agents to use the browser. */
    internal val browserOffProjects = browserOff.asStateFlow()

    internal fun setAgentBrowser(projectId: String, enabled: Boolean) {
        val next = if (enabled) browserOff.value - projectId else browserOff.value + projectId
        agentPluginPrefs.edit().putStringSet("browser-off", next).apply()
        browserOff.value = next
        if (!enabled) agentBrowser?.forget(projectId)
    }

    fun jobLog(job: ShellJob): String = transcripts.read(job.id)

    internal fun attachForegroundActivity(activity: Activity) {
        foregroundActivity = WeakReference(activity)
        refreshProviderReadiness()
    }

    internal fun detachForegroundActivity(activity: Activity) {
        if (foregroundActivity?.get() === activity) foregroundActivity = null
    }

    internal fun openAndroidBlender(): String? {
        val activity = foregroundActivity?.get()?.takeUnless { it.isFinishing || it.isDestroyed }
            ?: error("Bring Orion to the foreground to open Blender.")
        return AndroidBlender.open(activity)
    }

    internal fun isBlenderPluginEnabled(projectId: String?): Boolean =
        projectId != null && projectId != DRIVE_ID && projectId in enabledBlenderProjects.value

    internal fun setBlenderPluginEnabled(projectId: String?, enabled: Boolean) {
        if (projectId == null || projectId == DRIVE_ID || _state.value.projects.none { it.id == projectId }) {
            notice("Choose a project folder before enabling the Blender plugin.")
            return
        }
        val current = enabledBlenderProjects.value
        val updated = if (enabled) current + projectId else current - projectId
        if (updated == current) return
        agentPluginPrefs.edit().putStringSet("blender", updated).apply()
        enabledBlenderProjects.value = updated
    }

    private val projects = Projects(app)
    private val gitAccountStore = GitAccountStore(app.filesDir)
    private val workspaceBridge = WorkspaceBridge(scope, ::handleWorkspaceRequest)
    private val linux = LinuxRuntime(app, workspaceBridge::environment)
    private val vm = LinuxVm(app)
    private val tools = BuildToolchain(app)
    // Only transfer a draft to the specific window opened by Ask Orion. Never submit implicitly.
    private val checkpoints = EditorCheckpoints(scope, EditorCheckpointFiles(app.filesDir), ::notice)
    internal fun flushEditorCheckpoints() = checkpoints.flush()

    private val agentDrafts = AgentDrafts(scope, DraftFiles(app.filesDir), ::notice)
    internal fun agentDraft(id: String, sessionKey: String? = null) = agentDrafts.forWindow(id, sessionKey)
    internal fun assistantDraft(window: ShellWindow, config: com.legion.orion.rebuild.ui.shell.CustomAgentConfig,
                                project: Project?): AgentDrafts.Draft {
        if (window.ui["provider"] != "Orion" || !config.configured) return agentDraft(window.id)
        val selected = window.ui["customProject"]?.ifBlank { null }
        if (project?.id == DRIVE_ID || selected != project?.id) return agentDraft(window.id)
        return agentDraft(window.id, customSessionKey(window.id, config.endpoint, config.model, selected))
    }
    internal fun stageAssistantDraft(
        window: ShellWindow,
        config: com.legion.orion.rebuild.ui.shell.CustomAgentConfig,
        project: Project?,
        text: String,
        receipt: StageReceipt,
        existing: Boolean = false,
        selection: com.legion.orion.rebuild.ui.shell.DesktopPrefs? = null,
    ): Boolean {
        val editor = assistantDraft(window, config, project)
        // Reject occupied or recovering conversations before changing focus or selection.
        if (existing && !editor.stageIfEmpty(text)) return false
        // An archived destination is intentionally reopened by the caller after staging.
        val expected = window.copy(open = true)
        val provider = window.ui.getValue("provider")
        val agent = Agent.entries.firstOrNull { it.name == provider }
        val revision = agent?.let { conversationBindings.revision(window, it) }
        val connection = selection?.connectionRevision.takeIf { provider == "Orion" }
        fun current() = shell.state.value.assistantTarget(provider, expected) != null &&
            (agent == null || conversationBindings.revision(window, agent) == revision) &&
            selection?.reviewCurrent(connection) != false
        val select = selection?.draftSelection(provider, window.id, ::current)
        scope.launch(start = kotlinx.coroutines.CoroutineStart.UNDISPATCHED) {
            var result = StageResult.Unconfirmed
            try {
                val saved = if (existing) editor.confirmStage(text) { shell.checkpointWindow(window.id) }
                    else editor.stageNew(text) { shell.checkpointWindow(window.id) }
                if (saved) {
                    // A newer selection can win without invalidating a durable, unchanged chat.
                    val selected = select == null || (current() && select())
                    result = if (current()) StageResult.Saved else StageResult.Changed
                    if (result == StageResult.Changed) notice("Draft saved, but the conversation changed. Check Conversations.")
                    else if (!selected) notice("Draft saved. Open it from Conversations.")
                }
            } finally {
                receipt.finish(result)
            }
            if (result == StageResult.Unconfirmed) notice("Could not confirm the saved draft. Check Ask Orion before closing this chat.")
        }
        return true
    }

    private val customSessions = mutableMapOf<String, CustomModelSession>()

    internal fun customSession(id: String, endpoint: String, model: String, project: Project?): CustomModelSession {
        val key = customSessionKey(id, endpoint, model, project?.id)
        return customSessions.getOrPut("$id/$key") {
            val tools = project?.takeUnless { it.id == DRIVE_ID }?.let { selected ->
                OrionWorkspaceTools(selected.root) { argv -> runApprovedWorkspaceCommand(selected.root, argv) }
            }
            fun ownsWorkspace(windows: com.legion.orion.rebuild.shell.ShellState, workspace: WorkspaceUiState): Boolean {
                val live = windows.windows.singleOrNull { it.id == id && it.open }
                return live != null && live.type == WindowType.Agent && live.ui["provider"] == "Orion" &&
                    project != null && CustomToolAccess.canUse(project.id, workspace.ready) && live.ui["customProject"] == project.id &&
                    workspace.projects.singleOrNull { it.id == project.id }?.root == project.root
            }
            CustomModelSession(key, agentTranscripts, tools, combine(shell.state, _state, ::ownsWorkspace)) {
                ownsWorkspace(shell.state.value, _state.value)
            }
        }
    }

    internal fun customModelBusy() = customSessions.values.any { it.state.value.busy }

    internal fun interruptedPrompts(id: String, session: CustomModelSession) =
        shell.state.value.interruptedCustomTurns(id).map { agentDrafts.interrupted(id, session.key, it) }

    internal fun askCustomModel(id: String, session: CustomModelSession,
                                prefs: com.legion.orion.rebuild.ui.shell.DesktopPrefs, revision: Long,
                                config: com.legion.orion.rebuild.ui.shell.CustomAgentConfig,
                                text: String, tools: Boolean, inlinePrompt: Boolean = false): Boolean {
        val current = shell.state.value.windows.singleOrNull { it.id == id && it.open } ?: return false
        val projectId = current.ui["customProject"]?.ifBlank { null }
        if (current.ui["provider"] != "Orion" ||
            session.key != customSessionKey(id, config.endpoint, config.model, projectId)) return false
        if (hasLiveJob(id) || session.state.value.let { !it.loaded || it.busy || it.savePending } || text.isBlank()) return false
        val turn = UUID.randomUUID().toString()
        val details = mapOf("provider" to "Orion", CUSTOM_TURN to turn)
        return tracked(id, JobKind.Agent, "Orion Agent", details, "Asking " + config.model) {
            val admitted = prefs.withCurrentConnection(revision, config) {
                // A settings commit can suspend admission while the user changes projects.
                val owner = shell.state.value.windows.singleOrNull { it.id == id && it.open }
                if (owner == null || owner.ui["provider"] != "Orion" ||
                    owner.ui["customProject"]?.ifBlank { null } != projectId ||
                    (tools && !CustomToolAccess.canUse(projectId, _state.value.ready))) {
                    val message = "Workspace changed. Review your draft before sending."
                    notice(message)
                    error(message)
                }
                val editor = agentDraft(id, session.key)
                try {
                    session.turn(config, text, tools, turn, beforeRequest = {
                        if (inlinePrompt) editor.checkpointInline(turn, text) else editor.checkpoint(turn, text)
                    }) {
                        val job = ModelStop(turn, null).jobId(id, shell.state.value.jobs)
                            ?: error("This request is no longer active.")
                        shell.jobs.beginWorkspaceReview(job, requireNotNull(projectId))
                    }
                } finally {
                    withContext(kotlinx.coroutines.NonCancellable) { editor.retire(turn) }
                }
            }
            if (!admitted) {
                val message = "Model connection changed. Nothing was sent. Review your draft before sending."
                notice(message)
                error(message)
            }
            0
        } != null
    }

    internal fun stopCustomModel(id: String, session: CustomModelSession, target: ModelStop?) {
        if (target == null || !session.acceptsStop(target)) return
        target.jobId(id, shell.state.value.jobs)?.let { shell.jobs.stop(it) }
    }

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
    private data class RunningChat(
        val client: NativeAgentChat,
        val process: AtomicReference<Process?>,
        val providerId: AtomicReference<String?>,
        val queueObserver: QueueObserver,
        val binding: AgentBindings.Writer,
        var startup: Job? = null,
        var persistence: Job? = null,
    )
    private val chats = mutableStateMapOf<String, RunningChat>()
    private val agentTransitions = mutableSetOf<String>()
    private val agentRecovery = AgentRecovery(scope)
    private val terminalHandoffs = TerminalHandoffs(shell.state)
    private val conversationBindings = AgentBindings(app.getSharedPreferences("agent-conversations", android.content.Context.MODE_PRIVATE))
    private val fileRequests = mutableMapOf<String, Long>()
    private val setupPreferences = app.getSharedPreferences("startup-setup", android.content.Context.MODE_PRIVATE)
    private val toolVerification = app.getSharedPreferences("tool-verification", android.content.Context.MODE_PRIVATE)
    private val buildUpdatedAt by lazy { app.packageManager.getPackageInfo(app.packageName, 0).lastUpdateTime }
    private var setupJob: Job? = null
    private val _state = MutableStateFlow(WorkspaceUiState(ubuntuDesktopInstalled = vm.ubuntuInstalled,
        startup = StartupSetup(showOnLaunch = !setupPreferences.getBoolean("completed", false))))
    val state = _state.asStateFlow()
    private val gitPrompts = GitPromptQueue { prompt ->
        _state.update { it.copy(gitAccountPrompt = prompt) }
    }
    private val installedLinuxApps = MutableStateFlow<List<LinuxDesktopApp>>(emptyList())
    internal val linuxApps = installedLinuxApps.asStateFlow()

    init {
        val records = allProjects()
        _state.update { it.copy(projects = records) }
        val selected = projects.selected
        (records.firstOrNull { it.id == selected } ?: records.firstOrNull())?.let(::select)
    }

    private suspend fun refreshLinuxApps() {
        installedLinuxApps.value = withContext(Dispatchers.IO) {
            LinuxDesktopApps.installed(linux.guestFile("/"), File(linux.drive, ".local/share/applications"))
        }
    }

    /** Linux programs with windows need a display, which a new Orion does not carry. */
    private fun linuxDisplayMissing() = !linux.guestFile(LinuxCatalog.DISPLAY_SERVER).exists()

    /** One tap: the program, the display it needs and a place on Home. Progress stays visible in its own window. */
    internal fun getLinuxApp(item: LinuxCatalogApp) {
        val window = shell.windows.open(WindowType.Packages, DRIVE_ID, "Getting ${item.name}")
        val target = target(window) ?: return
        tracked(window.id, JobKind.Package, "Get ${item.name}", emptyMap(), "Ubuntu package manager") { log ->
            linux.prepare {}
            val packages = (if (linuxDisplayMissing()) LinuxCatalog.display else emptyList()) + item.packages
            val code = terminalJob({ linux.terminal(target.root, listOf("/bin/bash", "-c", LinuxCatalog.installScript, "get") + packages, log::append) }) { next ->
                update(target) { it.copy(tools = next) }
            }
            if (code == 0) {
                if (item.launcher == LinuxCatalog.DESKTOP_LAUNCHER) withContext(Dispatchers.IO) {
                    File(linux.drive, ".local/share/applications/${item.launcher}.desktop").writeText(LinuxCatalog.desktopLauncher)
                }
                refreshLinuxApps()
                notice("${item.name} is on Home.")
            }
            code
        }
    }

    private var started = false

    private fun startOnce() {
        if (started) return
        started = true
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
            // Programs that apt installs, whoever ran it, appear on Home by themselves.
            val shared = linux.guestFile("/usr/share/applications")
            withContext(Dispatchers.IO) { shared.mkdirs() }
            merge(LinuxDesktopApps.watch(applications), LinuxDesktopApps.watch(shared)).collectLatest {
                delay(300)
                refreshLinuxApps()
            }
        }
        runAction { withContext(Dispatchers.IO) { refreshGitAccountState() } }
        scope.launch {
            shell.state.map { snapshot ->
                val open = mutableSetOf<String>()
                val archived = mutableSetOf<String>()
                for (window in snapshot.windows) {
                    if (window.open) open.add(window.id)
                    else if (window.archivedAt != null) archived.add(window.id)
                }
                val active = snapshot.jobs.filter { it.active }
                val retained = open + active.map { it.windowId }
                val detachedTabs = active.filter { it.windowId !in open && TERMINAL_TAB_ID in it.details }
                    .associate { it.id to (it.windowId to it.details.getValue(TERMINAL_TAB_ID)) }
                SessionRetention(open, retained, detachedTabs, archived)
            }.distinctUntilChanged().collect { (open, retained, detachedTabs, archived) ->
                for ((jobId, owner) in detachedTabs) {
                    val (windowId, tabId) = owner
                    val tab = _state.value.sessions[windowId]?.extraTerminals?.firstOrNull { it.id == tabId }
                    // An already attached PTY remains available in Activity. A starting tab has no user work yet.
                    if (tab?.session == null) shell.jobs.stop(jobId)
                }
                for ((windowId, chat) in chats.toMap()) {
                    if (windowId !in open) releaseClosedChat(windowId, chat)
                }
                _state.update { state ->
                    val keys = retained + state.projects.map { it.id }
                    state.copy(sessions = state.sessions.filterKeys { it in keys })
                }
                fileRequests.keys.retainAll(retained)
                agentDrafts.retain(open, archived)
                customSessions.keys.removeAll { it.substringBefore('/') !in retained }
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
                        val stamp = toolStamp("/usr/bin/git")
                        if (verifiedVersion("git", stamp) == null) {
                            val probe = linux.run(linux.drive, listOf("/usr/bin/timeout", "12s", "/usr/bin/git", "--version"))
                            check(probe.exitCode == 0) { probe.output.trim().take(260).ifEmpty { "Orion could not start Ubuntu." } }
                            if (stamp == toolStamp("/usr/bin/git")) rememberVerification("git", stamp, probe.output.trim().take(180))
                        }
                    }
                    // First installation creates the drive. Existing installations already
                    // loaded it, and the user may have opened more projects during preparation.
                    val before = _state.value.projects
                    val records = if (before.any { it.id == DRIVE_ID }) before
                        else withContext(Dispatchers.IO) { allProjects() }
                    _state.update { it.copy(ready = true, setup = "Ubuntu 24.04 · ARM64",
                        projects = if (it.projects === before) records else it.projects) }
                    if (_state.value.selected == null) _state.value.projects.firstOrNull()?.let(::select)
                }
                coroutineScope {
                    if (_state.value.startup.android.phase != SetupPhase.Ready) launch { prepareBuildTools() }
                    for (agent in Agent.entries) {
                        if (_state.value.startup.agent(agent).phase != SetupPhase.Ready) prepareAgent(agent)
                    }
                }
            } catch (error: Exception) {
                if (error is CancellationException) throw error
                val detail = error.message ?: "Linux setup failed."
                val translatedArm = android.os.Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("x86") == true
                val explanation = if (translatedArm && "CANNOT LINK EXECUTABLE" in detail && "/proot" in detail) {
                    "This x86 emulator could not run Orion’s ARM64 Linux runtime. Use an ARM64 device for Ubuntu."
                } else detail
                _state.update { it.copy(setup = explanation, setupFailed = true) }
            } finally {
                _state.update { it.copy(startup = it.startup.copy(running = false)) }
                if (_state.value.startup.toolsReady) setupPreferences.edit().putBoolean("completed", true).apply()
            }
        }
    }

    private fun toolStamp(binary: String): String? = linux.executableStamp(binary)?.let { "$buildUpdatedAt|$it" }

    private fun verifiedVersion(key: String, stamp: String?): String? =
        if (stamp != null && toolVerification.getString("stamp:$key", null) == stamp) {
            toolVerification.getString("version:$key", null)
        } else null

    private fun rememberVerification(key: String, stamp: String?, version: String) {
        if (stamp != null) toolVerification.edit().putString("stamp:$key", stamp)
            .putString("version:$key", version.take(180).ifBlank { "Executable verified" }).apply()
    }

    private suspend fun prepareBuildTools() {
        fun progress(step: SetupStep) = _state.update { it.copy(startup = it.startup.copy(android = step)) }
        val installer = ToolchainInstaller(tools, app.assets)
        try {
            if (withContext(Dispatchers.IO) { installer.hasInstalledKit() }) {
                progress(SetupStep(SetupPhase.Ready, "Android SDK 34, build tools and OpenJDK 17"))
                return
            }
            if (withContext(Dispatchers.IO) { installer.compactBuild && !installer.hasBundledOrStaged() }) {
                val debuggable = app.applicationInfo.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0
                val message = if (debuggable) "Stage the Android build pack to build APKs in this edition."
                    else "Android APK builds require the developer edition with the Android build kit."
                progress(SetupStep(SetupPhase.Optional, message))
                return
            }
            progress(SetupStep(SetupPhase.Running, "Opening the Android build kit"))
            buildLock.withLock {
                val components = ToolchainInstaller.assetComponents()
                val status = installer.install(components) { line ->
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
            val stamp = withContext(Dispatchers.IO) { toolStamp(agent.binary) }
            val cached = verifiedVersion(agent.name, stamp)
            val probe = if (cached == null) withContext(Dispatchers.IO) { linux.run(linux.drive, AgentInstaller.probe(agent)) } else null
            val version = if (cached != null) cached
            else if (probe?.exitCode == 0) {
                probe.output.lineSequence().lastOrNull { it.isNotBlank() }?.trim().orEmpty().also { version ->
                    if (stamp == withContext(Dispatchers.IO) { toolStamp(agent.binary) }) {
                        rememberVerification(agent.name, stamp, version)
                    }
                }
            }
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
                lines.lastOrNull().orEmpty().also { version ->
                    rememberVerification(agent.name, withContext(Dispatchers.IO) { toolStamp(agent.binary) }, version)
                }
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
        if (projects.selected != project.id) projects.selected = project.id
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
        if (window?.type == WindowType.Editor) restoreEditor(target, saved)
    }

    private fun restoreEditor(target: Target, saved: Map<String, String>) {
        val selected = saved["document"]?.takeIf { it.isNotEmpty() }
        val recent = runCatching {
            val array = JSONArray(saved["editorTabs"] ?: "[]")
            List(minOf(24, array.length())) { array.getString(it) }
        }.getOrDefault(emptyList())
        if (selected == null && recent.isEmpty()) return
        runAction {
            val paths = listOfNotNull(selected) + checkpoints.withDrafts(target.project, recent.filterNot { it == selected })
            for (path in paths) {
                try {
                    if (owner(target.id, path) != null) continue
                    val doc = loadEditorDocument(target.project, path)
                    if (owner(target.id, path) != null) continue
                    update(target) { cur ->
                        if (cur.openDocuments.any { it.relativePath == path }) return@update cur
                        val active = cur.document ?: doc
                        cur.copy(openDocuments = cur.openDocuments + doc, activeDocumentPath = active.relativePath, document = active)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notice("Could not reopen ${path.substringAfterLast('/')}. Check the file in Files.")
                }
            }
            if (selected != null && owner(target.id, selected)?.let { it.id != target.key } == true) {
                val active = session(target).document?.relativePath.orEmpty()
                shell.windows.saveUi(target.key, mapOf("document" to active, "path" to active))
            }
        }
    }

    private fun rememberEditorTabs(target: Target, selected: String) {
        val paths = session(target).openDocuments.asReversed().filterNot { it.isBinary }
            .sortedByDescending { it.isDirty || it.recovery != null }.take(24).map { it.relativePath }
        shell.windows.saveUi(target.key, mapOf("document" to selected, "path" to selected,
            "editorTabs" to JSONArray(paths).toString()))
    }

    private suspend fun loadEditorDocument(project: Project, path: String): WorkspaceDocument {
        val doc = withContext(Dispatchers.IO) {
            val file = projects.resolve(project, path)
            require(file.isFile) { "This file is no longer available." }
            val format = classifyFileFormat(path)
            val text = if (format == PreviewFormat.Text) projects.isLikelyText(project, path)
                else isTextBackedFormat(format)
            WorkspaceDocument(path, if (text) projects.read(project, path) else "", file = file,
                isBinary = !text, format = format)
        }
        if (doc.isBinary) return doc
        return doc.copy(recovery = checkpoints.read(EditorKey(project, path), doc.text))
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

    private val demoPrefs by lazy { app.getSharedPreferences("web-demo", android.content.Context.MODE_PRIVATE) }
    internal val demoWorkflow by lazy {
        DemoWorkflow(scope, _state, { demoPrefs.getString("last", null) }, ::createDemo, ::checkDemo)
    }

    private suspend fun createDemo(): Project {
        val project = withContext(Dispatchers.IO) {
            val name = "Orbit " + java.util.UUID.randomUUID().toString().take(6)
            projects.create(name, Starter.Empty) { fresh ->
                for (file in listOf("index.html", "tests.js")) {
                    app.assets.open("starters/web-demo/$file").use { input ->
                        File(fresh.root, file).outputStream().use { input.copyTo(it) }
                    }
                }
            }.also { demoPrefs.edit().putString("last", it.id).apply() }
        }
        val records = allProjects()
        _state.update { it.copy(projects = records, projectGitBindings = buildGitBindings(records)) }
        return project
    }

    private suspend fun checkDemo(target: Project): String {
        requireDemoSaved(target)
        val (html, tests) = withContext(Dispatchers.IO) {
            val tests = demoSource(target, "tests.js")
            val bundled = app.assets.open("starters/web-demo/tests.js").bufferedReader().use { it.readText() }
            require(tests == bundled) { "The test file changed. Restore the original tests.js before running this check." }
            demoSource(target) to tests
        }
        runDemoTests(app, html, tests)
        return demoDigest(html)
    }

    private fun requireDemoSaved(project: Project) {
        check(!hasDemoEdits(project.id, shell.state.value.windows, _state.value.sessions)) { "Save or resolve the demo edits before testing." }
    }

    internal suspend fun openDemo(review: DemoProgress, dismiss: () -> Unit) {
        val target = review.project ?: return
        val digest = review.digest ?: return
        if (_state.value.demo !== review) return
        val document = try {
            val doc = loadEditorDocument(target, "index.html")
            requireDemoSaved(target)
            check(doc.recovery == null && demoDigest(doc.text) == digest) {
                "The source changed or has a draft. Resolve any edits and run the checks again."
            }
            doc
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            if (_state.value.demo === review) _state.update {
                it.copy(demo = review.copy(digest = null, message = e.message ?: "Could not open the tested source."))
            }
            return
        }
        if (_state.value.demo !== review) return
        val windows = shell.state.value.windows
        val pairedPreview = windows.firstOrNull {
            it.open && it.projectId == target.id && it.type == WindowType.Preview && DEMO_DIGEST in it.ui
        }
        val editor = demoEditor(windows, _state.value.sessions, target.id, pairedPreview)
            ?: shell.windows.open(WindowType.Editor, target.id, "Editor", background = true)
        val editorTarget = Target(target, editor.id)
        initialize(editorTarget, editor)
        shell.windows.saveUi(editor.id, mapOf(DEMO_SOURCE to document.bufferId.toString()))
        update(editorTarget) { cur ->
            cur.copy(openDocuments = cur.openDocuments.filterNot { it.relativePath == "index.html" } + document,
                activeDocumentPath = document.relativePath, document = document, selectedPath = document.relativePath)
        }
        rememberEditorTabs(editorTarget, document.relativePath)
        val title = "Preview · " + target.name
        val preview = pairedPreview ?: shell.windows.open(WindowType.Preview, target.id, title,
            background = true, initialUi = mapOf(DEMO_DIGEST to digest))
        if (preview.title == "Orbit preview") shell.windows.rename(preview.id, title)
        shell.windows.saveUi(preview.id, mapOf(DEMO_DIGEST to digest, DEMO_SOURCE to document.bufferId.toString()))
        pairBeside(editor, preview)
        _state.update { it.copy(demo = null) }
        dismiss()
    }

    internal fun create(name: String, starter: Starter, review: CloneReview? = null, initializeGit: Boolean = true) {
        if (_state.value.creating) return
        projectNameIssue(name)?.let { notice(it); return }
        if (review != null && (name != review.destination || starter != Starter.Empty ||
                !review.current(_state.value.gitAccounts))) {
            notice("The clone selection changed. Review the repository and account again.")
            return
        }
        val sourceWindow = shell.state.value.activeId
        libraryOperation(if (review != null) "Clone project" else null, name) { log ->
            _state.update { it.copy(creating = true) }
            try {
                val project = withContext(Dispatchers.IO) {
                    if (review != null && review.account != null) {
                        check(review.current(gitAccountStore.list())) { "Git account changed. Review the clone again." }
                    }
                    projects.create(name, starter) {
                        if (review != null) {
                            cloneRepository(it, review, requireNotNull(log))
                        } else if (initializeGit) {
                            val acc = gitAccountStore.defaultAccount()
                            runPreparedGit(it, acc, networkCommand = false, "init", "--initial-branch=main").requireSuccess()
                        }
                    }
                }
                if (review?.rememberAccount == true && review.account != null) {
                    val linked = withContext(Dispatchers.IO) {
                        runCatching { gitAccountStore.bindIfCurrent(project.id, review.account) }.getOrDefault(false)
                    }
                    if (!linked) notice("Project cloned. Review the Git account before linking it.")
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
            val skipped = withContext(Dispatchers.IO) { projects.exportArchive(project, uri) }
            notice("Exported source · $skipped files or folders excluded. Review the ZIP before sharing.")
        }
    }

    internal fun transferBackup(uri: Uri, sourceId: String?, name: String, password: CharArray) {
        if (_state.value.creating) {
            password.fill(0.toChar())
            return
        }
        val restoring = sourceId == null
        val title = if (restoring) "Restore encrypted project" else "Encrypt project"
        libraryOperation(title, "Keep Orion open until the transfer completes") {
            _state.update { it.copy(creating = true) }
            try {
                val result = withContext(Dispatchers.IO) {
                    if (restoring) {
                        val project = projects.restore(name, uri, password)
                        "Restored " + project.name + " as a new project. Review commands before running."
                    } else {
                        val project = _state.value.projects.single { it.id == sourceId && it.id != DRIVE_ID }
                        requireNotNull(app.contentResolver.openOutputStream(uri, "wt")).use { output ->
                            ProjectBackup.save(project, projects.commands(project), password, output)
                        }
                        "Encrypted backup completed for " + project.name
                    }
                }
                notice(result)
            } catch (e: Exception) {
                if (e is CancellationException) throw e
                val message = if (restoring) "Restore failed. Check the password, backup integrity and free space."
                    else "Backup failed. Discard the incomplete file. " + e.message.orEmpty()
                notice(message)
                error(message)
            } finally {
                password.fill(0.toChar())
                val records = allProjects()
                _state.update { it.copy(creating = false, projects = records, projectGitBindings = buildGitBindings(records)) }
            }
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
                    val isDir = file.isDirectory
                    WorkspaceEntry(
                        name = file.name,
                        isDirectory = isDir,
                        relativePath = relative,
                        sizeBytes = if (isDir) 0L else runCatching { file.length() }.getOrDefault(0L),
                        lastModifiedMs = runCatching { file.lastModified() }.getOrDefault(0L),
                        childCount = if (isDir) runCatching { file.list()?.size ?: 0 }.getOrDefault(0) else -1,
                    )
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

    private fun owner(projectId: String, path: String) =
        editorOwner(shell.state.value.windows, _state.value.sessions, projectId, path)

    fun openFileInEditor(
        relativePath: String,
        origin: ShellWindow? = null,
        beside: Boolean = false,
        projectOverride: Project? = null,
    ) = current(origin) { originTarget ->
        val project = projectOverride?.let { Target(it, originTarget.key) } ?: originTarget
        runAction {
            val existing = owner(project.id, relativePath)
            val held = existing?.let { _state.value.sessions[it.id]?.openDocuments }
                ?.firstOrNull { it.relativePath == relativePath && (it.isDirty || it.recovery != null) }
            val doc = held ?: loadEditorDocument(project.project, relativePath)
            // Another window can finish opening the file while disk I/O suspends.
            val windows = shell.state.value.windows
            val editorWindow = owner(project.id, relativePath)
                ?: savedEditorWindow(windows, _state.value.sessions, project.id, relativePath)
                ?: windows.firstOrNull { it.id == origin?.id && it.open && it.type == WindowType.Editor && it.projectId == project.id }
                ?: windows.firstOrNull { it.open && it.type == WindowType.Editor && it.projectId == project.id }
                ?: shell.windows.open(WindowType.Editor, project.id, relativePath.substringAfterLast('/'))
            val editorTarget = Target(project.project, editorWindow.id)
            initialize(editorTarget, editorWindow)
            update(editorTarget) { cur ->
                val tabs = if (cur.openDocuments.any { it.relativePath == relativePath }) {
                    cur.openDocuments.map { if (it.relativePath == relativePath && !it.isDirty && it.recovery == null) doc else it }
                } else cur.openDocuments + doc
                val active = tabs.first { it.relativePath == relativePath }
                cur.copy(openDocuments = tabs, activeDocumentPath = relativePath, document = active, selectedPath = relativePath)
            }
            update(originTarget) { it.copy(selectedPath = relativePath) }
            rememberEditorTabs(editorTarget, relativePath)
            if (beside && origin != null && origin.id != editorWindow.id) pairBeside(origin, editorWindow)
            else shell.windows.focus(editorWindow.id)
        }
    }

    fun selectEditorTab(relativePath: String, origin: ShellWindow? = null) = current(origin) { project ->
        update(project) { cur ->
            val doc = cur.openDocuments.firstOrNull { it.relativePath == relativePath } ?: return@update cur
            cur.copy(activeDocumentPath = relativePath, document = doc, selectedPath = relativePath)
        }
        rememberEditorTabs(project, relativePath)
    }

    fun closeEditorTab(relativePath: String, origin: ShellWindow? = null, confirmed: WorkspaceDocument? = null) = current(origin) { project ->
        val tab = session(project).openDocuments.firstOrNull { it.relativePath == relativePath } ?: return@current
        if (confirmed != null && confirmed !== tab) return@current
        if (!tab.isDirty) return@current removeEditorTab(project, relativePath)
        if (confirmed == null) return@current
        runAction {
            if (session(project).openDocuments.none { it === tab }) return@runAction
            if (checkpoints.discard(EditorKey(project.project, relativePath)) &&
                session(project).openDocuments.any { it === tab }) removeEditorTab(project, relativePath)
        }
    }

    private fun removeEditorTab(project: Target, relativePath: String) {
        var nextActivePath = ""
        update(project) { cur ->
            val remaining = cur.openDocuments.filterNot { it.relativePath == relativePath }
            val next = if (cur.activeDocumentPath == relativePath) remaining.lastOrNull() else cur.document
            nextActivePath = next?.relativePath.orEmpty()
            cur.copy(openDocuments = remaining, activeDocumentPath = next?.relativePath, document = next)
        }
        rememberEditorTabs(project, nextActivePath)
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

    fun edit(text: String, bufferId: java.util.UUID, origin: ShellWindow? = null) = current(origin) { project ->
        if (session(project).document?.bufferId != bufferId) return@current
        update(project) { cur ->
            val currentDoc = cur.document ?: return@update cur
            if (currentDoc.recovery != null) return@update cur
            val edited = currentDoc.copy(text = text)
            val tabs = cur.openDocuments.map { if (it.relativePath == currentDoc.relativePath) edited else it }
            cur.copy(openDocuments = tabs, document = edited)
        }
        session(project).document?.let { checkpoints.update(EditorKey(project.project, it.relativePath), it) }
    }

    internal fun retryRecovery(origin: ShellWindow?, expected: WorkspaceDocument) = current(origin) { target ->
        if (session(target).document !== expected || expected.recovery == null) return@current
        runAction {
            val key = EditorKey(target.project, expected.relativePath)
            if (session(target).document !== expected || !recoveryOperations.add(key)) return@runAction
            val refreshed = try {
                loadEditorDocument(target.project, expected.relativePath)
            } finally {
                recoveryOperations.remove(key)
            }
            if (session(target).document !== expected) return@runAction
            update(target) { cur ->
                cur.copy(document = refreshed, openDocuments = cur.openDocuments.map {
                    if (it === expected) refreshed else it
                })
            }
            if (refreshed.recovery?.let { it.text == null } == true)
                notice("The draft is still unavailable. The encrypted copy has been kept.")
        }
    }

    private val recoveryOperations = mutableSetOf<EditorKey>()

    internal fun resolveRecovery(origin: ShellWindow?, expected: WorkspaceDocument, restore: Boolean) = current(origin) { target ->
        val recovery = expected.recovery ?: return@current
        if (session(target).document !== expected || (restore && recovery.diskChanged)) return@current
        val key = EditorKey(target.project, expected.relativePath)
        if (key in recoveryOperations) return@current
        fun resolve() {
            val text = if (restore) requireNotNull(recovery.text) else expected.savedText
            val next = expected.copy(text = text, recovery = null)
            update(target) { cur ->
                cur.copy(document = if (cur.document === expected) next else cur.document,
                    openDocuments = cur.openDocuments.map { if (it === expected) next else it })
            }
        }
        if (restore) resolve() else runAction {
            if (session(target).document !== expected || !recoveryOperations.add(key)) return@runAction
            try {
                if (checkpoints.discard(key)) resolve()
            } finally {
                recoveryOperations.remove(key)
            }
        }
    }

    internal fun saveRecoveryCopy(origin: ShellWindow?, expected: WorkspaceDocument) = current(origin) { target ->
        val draft = expected.recovery?.text ?: return@current
        if (session(target).document !== expected) return@current
        runAction {
            val key = EditorKey(target.project, expected.relativePath)
            if (session(target).document !== expected || !recoveryOperations.add(key)) return@runAction
            val name = try {
                withContext(Dispatchers.IO) {
                    writeRecoveredCopy(projects.resolve(target.project, expected.relativePath), draft)
                }
            } finally {
                recoveryOperations.remove(key)
            }
            if (session(target).document === expected) resolveRecovery(origin, expected, restore = false)
            notice("Recovered into $name beside the original.")
        }
    }

    fun closeDocument(origin: ShellWindow? = null) = current(origin) { project ->
        val path = session(project).document?.relativePath
        if (path != null) closeEditorTab(path, origin)
    }

    fun save(origin: ShellWindow? = null) = current(origin) { project ->
        val document = session(project).document?.takeUnless { it.isBinary || it.recovery != null } ?: return@current
        runAction {
            withContext(Dispatchers.IO) {
                projects.save(project.project, document.relativePath, document.savedText, document.text)
            }
            update(project) { it.finishEditorSave(document) }
            val latest = session(project).openDocuments.firstOrNull { it.bufferId == document.bufferId }
            if (latest != null && owner(project.id, document.relativePath)?.id == project.key)
                checkpoints.update(EditorKey(project.project, document.relativePath), latest)
            notice("Saved ${document.relativePath}")
        }
    }

    private fun window(target: Target, type: WindowType): ShellWindow =
        shell.state.value.windows.find { it.id == target.key && it.type == type }
            ?: shell.windows.open(type, target.id)

    private fun hasLiveJob(windowId: String) = shell.state.value.jobs.any { it.windowId == windowId && it.active }

    private fun launchWindow(existing: ShellWindow): ShellWindow =
        if (shell.state.value.jobs.any { it.windowId == existing.id && it.active && TERMINAL_TAB_ID !in it.details }) {
            shell.windows.open(existing.type, existing.projectId,
                background = shell.state.value.activeId != existing.id)
        } else existing

    fun openShell() = current { startShell(window(it, WindowType.Terminal)) }
    fun ensureShell() = current { ensureShell(it) }
    private fun ensureShell(target: Target) {
        val window = window(target, WindowType.Terminal)
        if (window.jobIds.isEmpty()) startShell(window)
    }

    /** A reviewed command gets its own Ubuntu PTY and tracked job. Never inject
     * model text into an existing shell, an agent prompt or a password request. */
    internal fun runDeskCommand(project: Project, command: String, background: Boolean = false, agentJob: Boolean = false): String? {
        val title = if (agentJob) command.lineSequence().first().take(60) else "Orion command"
        val window = shell.windows.open(WindowType.Terminal, project.id, title,
            background = background,
            initialUi = if (background) mapOf("deskCommand" to "1", "min" to "1") else mapOf("deskCommand" to "1"))
        val target = target(window) ?: return null
        return trackedWithId(window.id, JobKind.Terminal, title, mapOf("shell" to "ubuntu", "ownerCommand" to "1") + if (agentJob) mapOf("bridge" to "1") else emptyMap(),
            "Command in ${project.name}") { log, _ ->
            linux.prepare {}
            val argv = buildResources().toolEnvironment() + listOf("/bin/bash", "-c", command)
            terminalJob({ linux.terminal(target.root, argv, log::append) }) { session ->
                update(target) { it.copy(terminal = session) }
            }
        }
    }

    fun startShell(window: ShellWindow, android: Boolean = false) {
        startShell(window, android, null)
    }

    private fun startShell(window: ShellWindow, android: Boolean, recovery: RestartReview?): Boolean {
        if (!android && window.ui.containsKey(LINUX_APP_ID)) {
            return restartLinuxApp(window, recovery)
        }
        val origin = if (recovery == null) launchWindow(window) else window
        val target = target(origin) ?: return false
        val title = if (android) "Android shell" else "Ubuntu terminal"
        return trackedSession(origin.id, JobKind.Terminal, title, mapOf("shell" to if (android) "android" else "ubuntu"),
            "Interactive session in ${target.name}", recovery) { log, ready ->
            if (!android) linux.prepare {}
            terminalJob({
                if (android) linux.androidTerminal(target.root, log::append)
                else linux.interactiveTerminal(target.root, WorkstationBudget.sample(app, shell.state.value).toolEnvironment(), log::append)
            }) { next ->
                update(target) { it.copy(terminal = next) }
                if (next.isRunning) ready()
            }
        } != null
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

    internal fun restartLinuxApp(window: ShellWindow, recovery: RestartReview? = null): Boolean {
        val entry = linuxApps.value.firstOrNull { it.id == window.ui[LINUX_APP_ID] }
        if (entry == null) {
            notice("This Linux launcher is no longer installed.")
            return false
        }
        if (hasLiveJob(window.id)) { shell.windows.focus(window.id); return false }
        return startLinuxApp(window, entry, recovery)
    }

    private fun startLinuxApp(window: ShellWindow, entry: LinuxDesktopApp, recovery: RestartReview? = null): Boolean {
        val target = target(window) ?: return false
        val kind = if (entry.opensWeb) JobKind.Server else JobKind.Terminal
        if (entry.opensWeb) shell.windows.saveUi(window.id, mapOf(LINUX_APP_ERROR to ""))
        return trackedSession(window.id, kind, entry.name, mapOf(LINUX_APP_ID to entry.id), "Linux application", recovery) { log, ready ->
            linux.prepare {}
            if (entry.graphical && linuxDisplayMissing()) {
                notice("Setting up Linux windows. This happens once.")
                val code = terminalJob({ linux.terminal(target.root, listOf("/bin/bash", "-c", LinuxCatalog.installScript, "get") + LinuxCatalog.display, log::append) }) {}
                if (code != 0) { notice("Linux windows could not be set up. Check the internet connection and try again."); return@trackedSession code }
            }
            if (entry.graphical) return@trackedSession runGraphicalApp(target, entry, log, ready.takeIf { recovery != null })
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
                            if (url == null) session.close() else if (session.isRunning) {
                                shell.windows.saveUi(window.id, mapOf("url" to url))
                                ready()
                            }
                        } else {
                            update(target) { it.copy(terminal = session) }
                            if (session.isRunning) ready()
                        }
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
        } != null
    }

    private suspend fun runGraphicalApp(target: Target, entry: LinuxDesktopApp, log: JobTranscripts.Writer,
                                        ready: (() -> Unit)?): Int = coroutineScope {
        val socket = "/tmp/og-${UUID.randomUUID().toString().take(8)}"
        val geometry = if (app.resources.configuration.orientation == Configuration.ORIENTATION_LANDSCAPE) "1024x576" else "800x832"
        // A phone packs its pixels too tightly for desktop programs. A monitor does not.
        val density = (foregroundActivity?.get() ?: app).resources.displayMetrics.density
        val scale = if (density >= 2f) 2 else 1
        val file = linux.guestFile(socket)
        var probe: Job? = null
        try {
            terminalJob({ linux.graphicalApp(target.root, socket, geometry, scale, entry.command, log::append) }) { session ->
                update(target) { it.copy(graphicalSocket = file) }
                if (ready != null) probe = launch {
                    if (awaitDisplaySocket({ session.isRunning }, {
                        withContext(Dispatchers.IO) {
                            try {
                                android.system.OsConstants.S_ISSOCK(android.system.Os.lstat(file.path).st_mode)
                            } catch (_: android.system.ErrnoException) { false }
                        }
                    })) ready()
                }
            }
        } finally {
            probe?.cancel()
            update(target) { it.copy(graphicalSocket = null) }
        }
    }

    fun agent(agent: Agent, origin: ShellWindow? = null) = current(origin) {
        val target = window(it, WindowType.Agent)
        val bound = target.ui["provider"]
        if (bound != null && bound != agent.name) {
            val next = shell.windows.open(WindowType.Agent, target.projectId, agent.label,
                initialUi = mapOf("provider" to agent.name, "view" to "chat"))
            startAgent(next, agent)
        } else startAgent(target, agent)
    }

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

    private fun agentCommand(window: ShellWindow, agent: Agent, command: List<String>): List<String> =
        if (window.ui["agentBuild"] == "source" && command.firstOrNull() == agent.binary)
            listOf(executable(window, agent)) + agent.sessionOptions(app.packageName, sourceBuild = true) + command.drop(1)
        else command

    private fun conversationId(window: ShellWindow, agent: Agent): String? =
        conversationBindings.read(window, agent)

    private fun saveConversationId(window: ShellWindow, agent: Agent, id: String) =
        conversationBindings.bind(shell.state.value, window, agent, id)

    internal fun queueBackup(window: ShellWindow, agent: Agent, root: File): QueueCheckpoint? {
        chats[window.id]?.let { running ->
            val backup = running.queueObserver.backup ?: return null
            val id = running.providerId.get() ?: return null
            return backup.takeIf { it.identity == queueIdentity(window, agent, root.absolutePath, id) }
        }
        val id = conversationId(window, agent) ?: return null
        return agentDrafts.queue(queueIdentity(window, agent, root.absolutePath, id))
    }

    private fun transcriptKey(windowId: String, providerId: String?): String =
        if (providerId == null) windowId else "$windowId-$providerId"

    private val claudeHistory get() = ClaudeConversationHistory(linux.guestFile("/root/.claude/projects"))

    internal suspend fun agentConversations(window: ShellWindow, agent: Agent): List<AgentConversation> = withContext(Dispatchers.IO) {
        val project = _state.value.projects.firstOrNull { it.id == window.projectId } ?: return@withContext emptyList()
        val workspace = linux.workspacePath(project.root)
        val launch: suspend (List<String>) -> Process = { command -> linux.process(project.root, agentCommand(window, agent, command)) }
        val found = when (agent) {
            Agent.Claude -> claudeHistory.list(workspace)
            Agent.Codex -> {
                linux.prepare {}
                listCodexSessions(launch, workspace)
            }
            Agent.Grok, Agent.Antigravity -> {
                linux.prepare {}
                listAcpSessions(agent, workspace, launch)
            }
        }
        found.filter { agent.conversationId(it.id) != null }.distinctBy { it.id }.sortedByDescending { it.updatedAt }
    }

    internal fun unlistedAgentConversations(
        current: ShellWindow,
        agent: Agent,
        found: List<AgentConversation>,
    ): List<AgentConversation> {
        val listed = shell.state.value.windows.asSequence().filter {
            it.type == WindowType.Agent && it.projectId == current.projectId && it.ui["provider"] == agent.name &&
                it.ui["agentBuild"] == current.ui["agentBuild"]
        }.mapNotNull { conversationId(it, agent) }.toSet()
        return found.filterNot { it.id in listed }
    }

    internal fun openProviderConversation(window: ShellWindow, agent: Agent, selected: AgentConversation, chat: Boolean) {
        val id = agent.conversationId(selected.id) ?: return
        if (shell.state.value.agentHandoffTarget(window, agent) == null) {
            notice("Workspace changed. Open Conversations again.")
            return
        }
        val existing = shell.state.value.windows.firstOrNull {
            it.type == WindowType.Agent && it.projectId == window.projectId && it.ui["provider"] == agent.name &&
                it.ui["agentBuild"] == window.ui["agentBuild"] && conversationId(it, agent) == id
        }
        val target = existing ?: shell.windows.open(WindowType.Agent, window.projectId, agent.label,
            initialUi = mapOf("provider" to agent.name, "view" to if (chat) "chat" else "terminal") +
                window.ui.filterKeys { it == "agentBuild" } +
                selected.title.lineSequence().firstOrNull(String::isNotBlank)?.take(160)
                    ?.let { mapOf("chatPreview" to it) }.orEmpty())
        if (!saveConversationId(target, agent, id)) return
        openAgentConversation(target, chat)
    }

    internal fun openAgentConversation(window: ShellWindow, chat: Boolean) {
        val agent = Agent.entries.firstOrNull { it.name == window.ui["provider"] } ?: return
        if (shell.state.value.agentPickerTarget(window, agent) == null) {
            notice("Conversation changed. Open Conversations again.")
            return
        }
        shell.windows.focus(window.id)
        switchAgentView(window, agent, chat)
    }

    internal fun awaitingAgentTerminalExit(windowId: String) = terminalHandoffs.pending(windowId)

    internal fun cancelAgentTerminalHandoff(windowId: String) = terminalHandoffs.cancel(windowId)

    private val agentChoicePrefs = app.getSharedPreferences("agent-choices", android.content.Context.MODE_PRIVATE)
    /** New chats start the way the owner last set this agent up, permission mode included. */
    internal fun rememberAgentChoice(agent: Agent, option: String, value: String) =
        agentChoicePrefs.edit().putString("${agent.name}.$option", value).apply()
    private fun agentChoices(agent: Agent): Map<String, String> = agentChoicePrefs.all.entries
        .filter { it.key.startsWith(agent.name + ".") }.associate { it.key.substringAfter('.') to it.value.toString() }

    private val leavingTerminals = mutableSetOf<String>()

    /** Leaves the agent's CLI the way a person would: Ctrl+C, once more, then end of input. The CLI saves its own chat. */
    internal fun leaveAgentTerminal(windowId: String) {
        val terminal = _state.value.sessions[windowId]?.agent?.takeIf { it.isRunning } ?: return
        if (!leavingTerminals.add(windowId)) return
        scope.launch {
            try {
                for (key in listOf("\u0003", "\u0003", "\u0003", "\u0004")) {
                    if (!terminal.isRunning) return@launch
                    terminal.send(key)
                    delay(700)
                }
                delay(2_000)
                if (terminal.isRunning) notice("The CLI is still open. Close it in the terminal, then it continues in Chat.")
            } finally { delay(1_500); leavingTerminals.remove(windowId) }
        }
    }

    /** The native chat running in a window, if any. */
    internal fun chat(windowId: String): NativeAgentChat? = chats[windowId]?.client

    private fun releaseClosedChat(windowId: String, running: RunningChat) {
        if (chats[windowId] !== running || shell.state.value.windows.any { it.id == windowId && it.open }) return
        val state = running.client.state.value
        if (!state.ended && (state.working || state.items.any {
                (it is UserMessage && it.queued) || (it is PermissionItem && it.chosen == null)
            })) return
        chats.remove(windowId)
        disposeChat(running)
    }

    private fun disposeChat(running: RunningChat) = scope.launch(Dispatchers.IO) {
        running.startup?.cancel()
        runCatching { running.client.close() }
        runCatching {
            running.process.getAndSet(null)?.let { process ->
                if (!process.waitFor(2, TimeUnit.SECONDS)) {
                    process.destroyForcibly()
                    process.waitFor(2, TimeUnit.SECONDS)
                }
            }
        }.onFailure { android.util.Log.w("Orion", "Unable to stop a released agent process.", it) }
        withTimeoutOrNull(2_000) { running.startup?.join() }
    }

    internal fun stopChat(windowId: String) {
        val job = shell.state.value.jobs.firstOrNull { it.windowId == windowId && it.kind == JobKind.Agent && it.active }
        if (job != null) shell.jobs.stop(job.id) else cancelChatTurn(windowId, null)
    }

    private fun cancelChatTurn(windowId: String, jobId: String?) = scope.launch {
        val running = chats[windowId] ?: return@launch
        val client = running.client
        fun activeMessage() = client.state.value.items.lastOrNull { it is UserMessage && !it.queued }?.key
        val message = if (jobId == null) activeMessage() else null
        fun current() = if (jobId == null) activeMessage() == message else
            shell.state.value.jobs.any { it.id == jobId && it.windowId == windowId && it.active }
        if (!client.state.value.working || !current()) return@launch
        val request = scope.launch(Dispatchers.IO) { client.cancelIfCurrent(::current) }
        val acknowledged = withTimeoutOrNull(5_000) {
            if (jobId != null) shell.state.first { state -> state.jobs.none { it.id == jobId && it.active } }
            else client.state.first { !it.working || !current() }
            true
        }
        request.cancel()
        if (acknowledged == null && chats[windowId] === running) {
            // Unblock a writer stuck behind an unresponsive provider before closing the chat.
            withContext(Dispatchers.IO) {
                val process = running.process.get()
                if (!current() || !client.state.value.working) return@withContext
                runCatching { process?.destroyForcibly() }
                if (current()) client.close()
            }
            jobId?.let { shell.jobs.finish(it, 130, "Stopped") }
        }
    }

    /** Read the committed conversation directly. Do not create an agent session or workspace tools. */
    internal suspend fun savedCustomExchange(
        request: HandoffRequest, prefs: DesktopPrefs, project: Project?,
    ): List<ChatItem>? {
        fun currentKey(): String? {
            if (!prefs.reviewCurrent(request.reviewed.revision)) return null
            return request.historyKey(shell.state.value, state.value.projects, project, prefs.draftEndpoint("Orion"))
        }
        fun busy(key: String) = customSessions[request.source.id + "/" + key]?.state?.value?.let {
            it.busy || it.savePending
        } == true
        return readHandoffHistory(::currentKey, ::busy) { key ->
            withContext(Dispatchers.IO) { agentTranscripts.read(key) }
        }
    }

    internal suspend fun savedChat(windowId: String): List<ChatItem> = withContext(Dispatchers.IO) {
        val window = shell.state.value.windows.firstOrNull { it.id == windowId }
        val agent = Agent.entries.firstOrNull { it.name == window?.ui?.get("provider") }
        val id = if (window != null && agent != null) conversationId(window, agent) else null
        try {
            agentTranscripts.read(transcriptKey(windowId, id))
        } catch (e: TranscriptUnavailable) {
            listOf(ChatNotice("transcript-unavailable", e.message.orEmpty(), true))
        }
    }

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
        switchAgentView(window, agent, chat = true)
    }

    private suspend fun connectChat(window: ShellWindow, agent: Agent) {
        val terminalId = shell.state.value.latestAgentTerminal(window.id)?.id
        if (!agentCanLaunch(window, agent, "chat")) return
        if (chats[window.id]?.client?.state?.value?.ended == false) return
        chats.remove(window.id)?.let { prior ->
            disposeChat(prior).join()
            prior.persistence?.join()
        }
        if (shell.state.value.agentHandoffTarget(window, agent) == null) return
        val project = _state.value.projects.find { it.id == window.projectId }
            ?: run { notice("Choose a project first."); return }
        val workspace = linux.workspacePath(project.root)
        val binding = conversationBindings.Writer(window, agent)
        val resume = conversationId(window, agent)
        val restoredHistory = withContext(Dispatchers.IO) {
            val local = agentTranscripts.read(transcriptKey(window.id, resume))
            if (agent == Agent.Claude && resume != null) claudeHistory.messages(workspace, resume).ifEmpty { local } else local
        }
        if (resume == null && restoredHistory.any { it is UserMessage }) {
            notice("Open Conversations to find the provider session for this saved chat.")
            return
        }
        val snapshot = shell.state.value
        if (snapshot.agentHandoffTarget(window, agent) == null || !binding.current() || conversationId(window, agent) != resume ||
            snapshot.latestAgentTerminal(window.id)?.id != terminalId) {
            notice("Conversation changed while loading. Open Conversations to choose it again.")
            return
        }
        shell.windows.saveUi(window.id, mapOf("provider" to agent.name, "view" to "chat", "agentChooseChatSession" to ""))
        var jobId: String? = null
        val events = object : ChatEvents {
            private var approval: String? = null
            override fun turnStarted(summary: String) {
                val current = jobId
                if (current != null && shell.state.value.jobs.any { it.id == current && it.active }) shell.jobs.updateSummary(current, summary)
                else jobId = runCatching {
                    val binding = window.ui.filterKeys { it == "agentBuild" } + ("provider" to agent.name)
                    shell.jobs.startWithId(window.id, JobKind.Agent, agent.label, summary, binding) { stoppedId ->
                        cancelChatTurn(window.id, stoppedId)
                    }
                }.getOrNull()
            }
            override fun turnEnded(summary: String, failed: Boolean) {
                jobId?.let { shell.jobs.finish(it, if (failed) 1 else 0, summary) }
                jobId = null
            }
            override fun needsPermission(title: String, allow: () -> Unit, deny: () -> Unit) {
                approval = jobId?.let { id ->
                    shell.jobs.awaitInput(id, JobInput.Approval, title) { value ->
                        if (value == "allow") allow() else deny()
                        true
                    }
                }
            }
            override fun needsChatReview(title: String) {
                approval = jobId?.let { id ->
                    shell.jobs.awaitInput(id, JobInput.AgentReview, "Review in chat · $title") { false }
                }
            }
            override fun permissionSettled() {
                val request = approval ?: return
                approval = null
                jobId?.let { shell.jobs.settleApproval(it, request) }
            }
        }
        val process = AtomicReference<Process?>()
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
            linux.process(project.root, buildResources().toolEnvironment() + agentCommand(window, agent, command)).also(process::set)
        }
        val sessionId = AtomicReference(resume)
        val identified: (String) -> Unit = { value ->
            agent.conversationId(value)?.let { id ->
                if (sessionId.getAndSet(id) != id) scope.launch {
                    val owner = chats[window.id]
                    if (owner != null && owner.providerId === sessionId) {
                        owner.queueObserver.observe(sessionId.get(), owner.client.state.value)
                    }
                }
            }
        }
        val chat = when (agent) {
            Agent.Codex -> {
                val tools = if (project.id == DRIVE_ID) null else OrionWorkspaceTools(project.root,
                    // Orion's own controls ask by themselves where it matters.
                    automatic = { argv -> argv.size >= 2 && argv[0] == "orionctl" &&
                        (argv[1] == "app" && isOwner(project.root.canonicalFile) || argv[1] in ORION_LOOKS && argv.size <= 3 ||
                            // The browser asks the owner about each site and before anything is sent or bought.
                            argv[1] == "browser") },
                    control = if (!isOwner(project.root.canonicalFile)) null else ({ line ->
                        check(isOwner(project.root.canonicalFile)) { "Control is off." }
                        checkNotNull(appControl) { "Ask the user to open Orion first." }
                            .run(com.legion.orion.rebuild.ui.shell.AppControl.words(line)) { isOwner(project.root.canonicalFile) }
                    })) { argv ->
                    runApprovedWorkspaceCommand(project.root, argv)
                }
                CodexAppChat(scope, workspace, launch, events, tools, initialItems = restoredHistory,
                    resumeThreadId = resume, onThreadIdentified = identified, defaults = agentChoices(agent))
            }
            Agent.Claude -> ClaudeCliChat(scope, launch, events, agent.sessionOptions(app.packageName), initialItems = restoredHistory,
                resumeSessionId = resume, onSessionId = identified)
            Agent.Antigravity, Agent.Grok -> AcpChat(agent, scope, workspace, launch, events, initialItems = restoredHistory,
                resumeSessionId = resume, onSessionId = identified, autoApprove = agentChoices(agent)[AcpChat.BYPASS_SETTING_ID] == "bypass")
        }
        val observer = QueueObserver(resume, current = { chats[window.id]?.providerId === sessionId },
            bind = { provider -> binding.bind(shell.state.value, provider) },
            open = { provider -> agentDrafts.queue(queueIdentity(window, agent, project.root.absolutePath, provider)) })
        val running = RunningChat(chat, process, sessionId, observer, binding)
        chats[window.id] = running
        // Transcript writes can suspend. Queue changes must still be observed while storage is busy.
        scope.launch {
            chat.state.first { frame ->
                running.queueObserver.observe(sessionId.get(), frame)
                frame.ended
            }
        }
        running.persistence = scope.launch {
            chat.state.transformWhile { state ->
                if (!state.working) {
                    val persistable = state.items.filterNot { item ->
                        (item is PermissionItem && item.chosen == null) || (item is UserMessage && item.queued)
                    }
                    emit(persistable)
                    releaseClosedChat(window.id, running)
                }
                !state.ended
            }.filter { it.isNotEmpty() }.distinctUntilChanged().collect { messages ->
                val id = running.providerId.get()?.takeIf { messages.any { it is UserMessage } }
                id?.let { binding.bind(shell.state.value, it) }
                try {
                    withContext(Dispatchers.IO) { agentTranscripts.save(transcriptKey(window.id, id), messages) }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    notice("Could not save the conversation. Export it before closing.")
                }
            }
        }
        running.startup = chat.start()
    }

    private suspend fun runApprovedWorkspaceCommand(project: File, argv: List<String>): ShellResult {
        // The app can answer this itself. Starting Linux and Python for it would take longer than the work.
        if (argv.size >= 2 && argv[0] == "orionctl" && argv[1] == "app" && isOwner(project.canonicalFile)) return try {
            val answer = checkNotNull(appControl) { "Ask the user to open Orion first." }.run(argv.drop(2)) { isOwner(project.canonicalFile) }
            ShellResult(if (answer.optBoolean("ok", true)) 0 else 1, answer.toString(1))
        } catch (error: IllegalStateException) { ShellResult(1, error.message ?: "That did not work.") }
        catch (error: IllegalArgumentException) { ShellResult(1, error.message ?: "That did not work.") }
        val output = ByteArrayOutputStream()
        val limit = 24_000
        var truncated = false
        val environment = buildResources().toolEnvironment()
        val code = terminalJob({ linux.terminal(project, environment + argv) { bytes ->
            val count = minOf(bytes.size, limit - output.size())
            output.write(bytes, 0, count)
            if (count < bytes.size) truncated = true
        } }) {}
        val text = output.toString(Charsets.UTF_8.name())
        return ShellResult(code, if (truncated) "$text\n[Output truncated]" else text)
    }

    /** Only one client may write a provider conversation at a time. */
    internal fun switchAgentView(window: ShellWindow, agent: Agent, chat: Boolean) {
        transitionAgent(window, agent, chat, null)
    }

    private fun transitionAgent(window: ShellWindow, agent: Agent, chat: Boolean, recovery: RestartReview?): Boolean {
        if (recovery != null && agentRecovery.pending(window.id)) return false
        if (!agentTransitions.add(window.id)) return false
        if (!chat) agentRecovery.cancel(window.id)
        runAction {
            try {
                val current = shell.state.value.agentHandoffTarget(window, agent) ?: return@runAction
                if (chat) {
                    val terminal = shell.state.value.jobs.firstOrNull {
                        it.windowId == window.id && it.active && it.details[AGENT_TERMINAL] == "true"
                    }
                    if (terminal != null) {
                        when (terminalHandoffs.await(current, agent, terminal)) {
                            HandoffResult.Ready -> Unit
                            // Ctrl+C ends some CLIs with an error code. Asked for, that is a normal way out.
                            HandoffResult.Failed -> if (window.id !in leavingTerminals) {
                                notice("Terminal ended unexpectedly. Choose Chat again to resume.")
                                return@runAction
                            }
                            else -> return@runAction
                        }
                    }
                    val latest = shell.state.value.agentHandoffTarget(current, agent) ?: return@runAction
                    if (shell.state.value.jobs.any { it.windowId == latest.id && it.active && it.details[AGENT_TERMINAL] == "true" }) return@runAction
                    if (latest.ui["view"] == "terminal" && latest.jobIds.isNotEmpty() && conversationId(current, agent) == null) {
                        shell.windows.saveUi(current.id, mapOf("agentChooseChatSession" to "1"))
                        return@runAction
                    }
                    connectChat(latest, agent)
                    if (recovery != null) {
                        val running = chats[window.id] ?: return@runAction
                        agentRecovery.observe(window.id, running.client.state, current = {
                            chats[window.id] === running && running.binding.current()
                        }) { shell.jobs.acknowledgeAgent(recovery, _state.value.projects) }
                    }
                } else {
                    val running = chats[window.id]
                    val state = running?.client?.state?.value
                    if (state != null && !state.ended && (state.working || state.configuring || state.items.any {
                            (it is UserMessage && it.queued) || (it is PermissionItem && it.chosen == null)
                        })) {
                        notice("Finish the current reply and approvals before switching to Terminal.")
                        return@runAction
                    }
                    if (running != null) {
                        if (state?.items?.any { it is UserMessage && !it.queued } == true) {
                            running.providerId.get()?.let {
                                if (!running.binding.bind(shell.state.value, it)) {
                                    notice("Conversation changed. Open Conversations again.")
                                    return@runAction
                                }
                            }
                        }
                        chats.remove(current.id)
                        disposeChat(running).join()
                        running.persistence?.join()
                    }
                    if (current.ui["view"] == "chat" && conversationId(current, agent) == null &&
                        withContext(Dispatchers.IO) { agentTranscripts.read(current.id).any { it is UserMessage } }) {
                        notice("Open Conversations to find the provider session for this saved chat.")
                        return@runAction
                    }
                    val latest = shell.state.value.agentHandoffTarget(current, agent) ?: return@runAction
                    beginAgentTerminal(latest, agent, recovery)
                }
            } finally {
                agentTransitions.remove(window.id)
            }
        }
        return true
    }

    /** Anthropic keeps Claude subscriptions for its own programs, so a signed-in owner works in Claude Code's own screen. */
    internal fun worksInOwnScreen(agent: Agent) = agent == Agent.Claude && isSignedIn(agent) == true

    /** Messages written before the agent's own screen was open. It gets them as it starts. */
    private val firstPrompts = java.util.concurrent.ConcurrentHashMap<String, String>()

    internal fun startInOwnScreen(window: ShellWindow, agent: Agent, prompt: String?) {
        if (!prompt.isNullOrBlank()) firstPrompts[window.id] = prompt
        switchAgentView(window, agent, chat = false)
    }

    internal fun openOwnScreen(origin: ShellWindow, agent: Agent, prompt: String?) {
        val window = shell.windows.open(WindowType.Agent, origin.projectId, agent.label,
            initialUi = mapOf("provider" to agent.name, "view" to "terminal") +
                (if (prompt.isNullOrBlank()) emptyMap() else mapOf("chatPreview" to prompt.take(120))))
        startInOwnScreen(window, agent, prompt)
    }

    fun startAgent(window: ShellWindow, agent: Agent) {
        if (window.ui["view"] != "terminal" && worksInOwnScreen(agent) && conversationId(window, agent) == null) {
            shell.windows.saveUi(window.id, mapOf("view" to "terminal"))
            switchAgentView(window, agent, chat = false)
            return
        }
        if (window.ui["view"] != "terminal") {
            startChat(window, agent)
            return
        }
        switchAgentView(window, agent, chat = false)
    }

    internal fun newAgentConversation(origin: ShellWindow, agent: Agent, chat: Boolean) {
        val window = shell.windows.open(WindowType.Agent, origin.projectId, agent.label,
            initialUi = mapOf("provider" to agent.name, "view" to if (chat) "chat" else "terminal") +
                origin.ui.filterKeys { it == "agentBuild" })
        startAgent(window, agent)
    }

    private fun beginAgentTerminal(window: ShellWindow, agent: Agent, recovery: RestartReview?) {
        if (!agentCanLaunch(window, agent, "terminal")) return
        if (hasLiveJob(window.id)) return
        shell.windows.saveUi(window.id, mapOf("provider" to agent.name, "view" to "terminal", "agentChooseChatSession" to ""))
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
        val binding = conversationBindings.Writer(window, agent)
        val resume = conversationId(window, agent)
        val fresh = agent.freshTerminalConversationId().takeIf { resume == null }
        val preset = if (agent == Agent.Codex && resume == null)
            listOf("--model", ORION_CODEX_MODEL, "-c", "model_reasoning_effort=\"$ORION_CODEX_EFFORT\"")
        else emptyList()
        val command = listOf("/bin/bash", "-c", script, "orion", binary) + options + agent.launchArgs + preset +
            agent.terminalConversationArgs(resume, fresh) +
            firstPrompts.remove(window.id)?.takeIf { resume == null }?.let { listOf("--", it) }.orEmpty()
        val hint = AgentTerminalResumeHint(agent)
        openAgent(window, agent.label, command, mapOf("provider" to agent.name) +
            window.ui.filterKeys { it == "agentBuild" }, onOutput = hint::accept, onReady = { id ->
            if (recovery != null && binding.current()) shell.jobs.acknowledgeAgent(recovery, _state.value.projects, id)
        }) { code ->
            val candidate = hint.conversationId().takeIf { code == 0 } ?: fresh
            if (candidate != null && candidate != resume) {
                val known = try {
                    agentConversations(window, agent).firstOrNull { it.id == candidate }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    null
                }
                if (known != null && shell.state.value.ownsAgentBinding(window, agent) &&
                    conversationId(window, agent) == resume && binding.bind(shell.state.value, candidate)) {
                    val preview = shell.state.value.windows.firstOrNull { it.id == window.id }?.ui?.get("chatPreview")
                    val title = known.title.lineSequence().firstOrNull(String::isNotBlank)?.take(160)
                    if (title != null && (preview.isNullOrBlank() || resume != null)) {
                        shell.windows.saveUi(window.id, mapOf("chatPreview" to title))
                    }
                }
            }
        }
    }

    private fun agentCanLaunch(window: ShellWindow, agent: Agent, view: String): Boolean {
        val installed = _state.value.startup.agent(agent).phase == SetupPhase.Ready
        if (!installed) {
            shell.windows.saveUi(window.id, mapOf("provider" to agent.name, "view" to view, "agentSetupPending" to "1"))
        } else if (window.ui["agentSetupPending"] == "1") {
            shell.windows.saveUi(window.id, mapOf("agentSetupPending" to ""))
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
            toolVerification.edit().remove("stamp:${agent.name}").remove("version:${agent.name}").apply()
            val details = mapOf("provider" to agent.name, "setup" to "true")
            val title = "${agent.label} setup"
            // A setup terminal must never replace the project conversation that opened it.
            val terminal = shell.windows.open(WindowType.Agent, project.id, title,
                initialUi = details + ("view" to "terminal"))
            openAgent(terminal, title, AgentInstaller.command(agent, update = true), details)
        }
    }

    private fun openAgent(
        window: ShellWindow,
        name: String,
        commands: List<String>,
        details: Map<String, String>,
        recordOutput: Boolean = true,
        onOutput: (ByteArray) -> Unit = {},
        onReady: (String) -> Unit = {},
        onExit: suspend (Int) -> Unit = {},
    ) {
        val origin = launchWindow(window)
        val target = target(origin) ?: return
        val jobDetails = if (details["setup"] == "true") details else details + (AGENT_TERMINAL to "true")
        trackedWithId(origin.id, JobKind.Agent, name, jobDetails, "Agent terminal in ${target.name}") { log, registered ->
            linux.prepare {}
            val environment = if (details["setup"] == "true") emptyList() else buildResources().toolEnvironment()
            terminalJob({ linux.terminal(target.root, environment + commands) { bytes ->
                if (recordOutput) log.append(bytes)
                onOutput(bytes)
            } }) { next ->
                update(target) { it.copy(agent = next, agentName = name) }
                if (next.isRunning) onReady(registered)
            }.also { code -> onExit(code) }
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
            // A new Ubuntu has no package lists, and then every name is "not found". Installing fetches them first.
            val run = if (command == "Install") listOf("/bin/bash", "-c", LinuxCatalog.installScript.replace("-y --no-install-recommends", ""), "get") + names
                else listOf("/usr/bin/apt") + args
            terminalJob({ linux.terminal(target.root, run, log::append) }) { next ->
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
            val destinations = GitDestinations(remoteListing(project.project), push = false)
            val (acc, proceed) = pickGitAccountForAction(
                project.project,
                title = "Pull changes",
                actionSummary = "git pull --ff-only · ${project.name}",
                networkCommand = true,
                destinations = destinations,
                forcePrompt = forceAccountPicker,
            )
            if (!proceed) return@gitAction
            runPreparedGit(project.project, acc, networkCommand = true, "pull", "--ff-only").requireSuccess()
            notice(acc?.let { "Pulled as ${it.displayTitle}" } ?: "Pulled")
        }
    }

    fun push(origin: ShellWindow? = null, forceAccountPicker: Boolean = false) = current(origin) { project ->
        gitAction(project) {
            val destinations = GitDestinations(remoteListing(project.project), push = true)
            val (acc, proceed) = pickGitAccountForAction(
                project.project,
                title = "Push commits",
                actionSummary = "git push · ${project.name}",
                networkCommand = true,
                destinations = destinations,
                forcePrompt = forceAccountPicker,
            )
            if (!proceed) return@gitAction
            runPreparedGit(project.project, acc, networkCommand = true, "push").requireSuccess()
            notice(acc?.let { "Pushed as ${it.displayTitle}" } ?: "Pushed")
        }
    }

    fun fetch(origin: ShellWindow? = null, forceAccountPicker: Boolean = false) = current(origin) { project ->
        gitAction(project) {
            val destinations = GitDestinations(remoteListing(project.project), push = false)
            val (acc, proceed) = pickGitAccountForAction(
                project.project,
                title = "Fetch remotes",
                actionSummary = "git fetch --all --prune · ${project.name}",
                networkCommand = true,
                destinations = destinations,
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
        if (agentWin != null) {
            chats[agentWin.id]?.client?.let { chat ->
                if (!chat.acceptDraft(text)) {
                    notice("The project chat is unavailable. Retry after it reconnects.")
                    return
                }
                if (origin != null && origin.id != agentWin.id) {
                    val group = "g" + origin.id.take(8)
                    shell.windows.saveUi(origin.id, mapOf("mode" to "left", "group" to group, "splitShare" to ".5"))
                    shell.windows.saveUi(agentWin.id, mapOf("mode" to "right", "group" to group, "splitShare" to ".5"))
                    shell.windows.focus(agentWin.id)
                    shell.windows.focus(origin.id)
                } else {
                    shell.windows.focus(agentWin.id)
                }
                notice("Accepted by ${agentWin.title}")
                return
            }
        }
        val opened = shell.windows.open(WindowType.Agent, projectId, Agent.Claude.label,
            initialUi = mapOf("provider" to Agent.Claude.name))
        if (projectId != null) startAgent(opened, Agent.Claude)
        notice("Opened agent — paste or retry once connected.")
    }

    fun addExtraShellTab(window: ShellWindow, android: Boolean) {
        addExtraShellTab(window, android, null)
    }

    private fun addExtraShellTab(window: ShellWindow, android: Boolean, recovery: RestartReview?): Boolean {
        val owner = shell.state.value.windows.firstOrNull { it.id == window.id && it.open } ?: return false
        val target = target(owner) ?: return false
        val tabId = UUID.randomUUID().toString().take(6)
        val label = if (android) "android" else "bash"
        update(target) { it.copy(extraTerminals = it.extraTerminals + TerminalTabState(tabId, label, android, null)) }
        val title = if (android) "Android shell tab" else "Ubuntu shell tab"
        val details = mapOf("shell" to if (android) "android" else "ubuntu", TERMINAL_TAB_ID to tabId)
        val job = trackedSession(owner.id, JobKind.Terminal, title, details, "Interactive tab in ${target.name}", recovery) { log, ready ->
            try {
                if (!android) linux.prepare {}
                terminalJob({
                    if (android) linux.androidTerminal(target.root, log::append)
                    else linux.interactiveTerminal(target.root, WorkstationBudget.sample(app, shell.state.value).toolEnvironment(), log::append)
                }) { child ->
                    val tabIsOpen = session(target).extraTerminals.any { it.id == tabId }
                    val windowIsOpen = shell.state.value.windows.any { it.id == owner.id && it.open }
                    if (!tabIsOpen || !windowIsOpen) throw CancellationException("The starting tab was closed")
                    update(target) { cur ->
                        cur.copy(extraTerminals = cur.extraTerminals.map { if (it.id == tabId) it.copy(session = child) else it })
                    }
                    if (child.isRunning) ready()
                }
            } finally {
                if (session(target).extraTerminals.any { it.id == tabId && it.session == null }) removeTerminalTab(target, tabId)
            }
        }
        if (job == null) removeTerminalTab(target, tabId)
        return job != null
    }

    fun closeExtraShellTab(window: ShellWindow, tabId: String) {
        val target = target(window) ?: return
        val job = shell.state.value.jobs.firstOrNull { it.windowId == window.id && it.details[TERMINAL_TAB_ID] == tabId && it.active }
        if (job != null) shell.jobs.stop(job.id)
        removeTerminalTab(target, tabId)
    }

    private fun removeTerminalTab(target: Target, tabId: String) {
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
                    val output = linux.runCancellable(project.project.root, listOf("/bin/bash", "-c", GIT_SNAPSHOT)).requireSuccess()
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

    private suspend fun remoteListing(project: Project): String {
        linux.prepare {}
        val result = linux.runCancellable(project.root, listOf("/usr/bin/git", "remote", "-v"))
        check(result.exitCode == 0 && result.output.length < 240_000) { "Cannot inspect Git destinations." }
        return result.output
    }

    private suspend fun runPreparedGit(
        project: Project,
        account: GitAccount?,
        networkCommand: Boolean,
        vararg args: String,
    ): ShellResult {
        linux.prepare {}
        if (networkCommand && account != null) {
            check(gitAccountStore.get(account.id) == account) { "Git account changed. Choose again." }
        }
        return prepareGitCommand({ openGitCredential(app.cacheDir, it) }, account, args.toList(), networkCommand).use { invocation ->
            currentCoroutineContext().ensureActive()
            val result = linux.runCancellable(project.root, invocation.argv)
            if (networkCommand) result.copy(output = gitDisplay(result.output, account)) else result
        }
    }

    private suspend fun cloneRepository(project: Project, review: CloneReview, log: JobTranscripts.Writer) {
        linux.prepare {}
        if (review.account != null) {
            check(review.current(gitAccountStore.list())) { "Git account changed. Review the clone again." }
        }
        prepareGitCommand({ openGitCredential(app.cacheDir, it) }, review.account, review.arguments(),
            networkCommand = true, isolateClone = review.account != null).use { invocation ->
            val code = terminalJob({ linux.terminal(project.root, invocation.argv, log::append) }) {}
            check(code == 0) { "Git clone exited with status $code. See its job output for details." }
        }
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

    private fun updateAccounts(action: () -> Unit, message: String? = null) = runAction {
        withContext(Dispatchers.IO) {
            action()
            refreshGitAccountState()
        }
        if (message != null) notice(message)
    }

    internal fun saveGitAccount(account: GitAccount) =
        updateAccounts({ gitAccountStore.upsert(account) }, "Saved Git account " + account.displayTitle)

    internal fun setDefaultGitAccount(id: String) = updateAccounts({ gitAccountStore.setDefault(id) })

    internal fun removeGitAccount(id: String) = updateAccounts({ gitAccountStore.remove(id) }, "Removed Git account")

    internal fun setProjectGitAccount(projectId: String, selection: String?) = runAction {
        withContext(Dispatchers.IO) {
            gitAccountStore.setProjectSelection(projectId, selection)
            refreshGitAccountState()
            val chosen = gitAccountStore.get(selection) ?: return@withContext
            val proj = _state.value.projects.firstOrNull { it.id == projectId } ?: return@withContext
            configureAuthor(proj, chosen)
        }
    }

    private suspend fun configureAuthor(proj: Project, chosen: GitAccount) {
        if (File(proj.root, ".git").exists() && (chosen.gitName.isNotBlank() || chosen.gitEmail.isNotBlank())) {
            linux.prepare {}
            if (chosen.gitName.isNotBlank()) linux.runCancellable(proj.root, listOf("/usr/bin/git", "config", "user.name", chosen.gitName)).requireSuccess()
            if (chosen.gitEmail.isNotBlank()) linux.runCancellable(proj.root, listOf("/usr/bin/git", "config", "user.email", chosen.gitEmail)).requireSuccess()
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

    internal fun resolveGitAccountPrompt(promptId: String, account: GitAccount, rememberForProject: Boolean) {
        if (_state.value.gitAccountPrompt?.id != promptId) return
        if (_state.value.gitAccounts.singleOrNull { it.id == account.id } != account) {
            notice("Account changed. Choose again.")
            return
        }
        gitPrompts.respond(promptId, GitAccountPromptChoice(account, rememberForProject))
    }

    internal fun resolveGitAccountPromptFallback(promptId: String) {
        gitPrompts.respond(promptId, GitAccountPromptChoice(null))
    }

    internal fun cancelGitAccountPrompt(promptId: String) {
        gitPrompts.respond(promptId, null)
    }

    private suspend fun pickGitAccountForAction(
        project: Project,
        title: String,
        actionSummary: String,
        networkCommand: Boolean,
        explicitQuery: String? = null,
        forcePrompt: Boolean = false,
        fromAgent: Boolean = false,
        destinations: GitDestinations? = null,
    ): Pair<GitAccount?, Boolean> {
        if (!explicitQuery.isNullOrBlank()) {
            val found = gitAccountStore.findByIdOrLabel(explicitQuery)
                ?: error("Git account unavailable. Add or pick an account in Git Accounts.")
            destinations?.checkAccount(found)
            return found to true
        }
        val accounts = gitAccountStore.list()
        val resolved = gitAccountStore.resolveForProject(project.id)
        if (!forcePrompt) {
            if (resolved.account != null && !resolved.needsPrompt) {
                destinations?.checkAccount(resolved.account)
                return resolved.account to true
            }
            if (accounts.isEmpty() && !networkCommand) return null to true
        }
        val prompt = GitAccountPromptState(
            title = title,
            actionSummary = gitDisplay(actionSummary).boundedGitText(8192),
            destinations = destinations?.review,
            projectId = project.id,
            projectName = project.name,
            preselectedAccountId = resolved.account?.id ?: gitAccountStore.defaultAccount()?.id,
            allowLocalFallback = true,
            fromAgent = fromAgent,
        )
        val picked = gitPrompts.await(prompt) ?: return null to false
        destinations?.recheck(remoteListing(project))
        currentCoroutineContext().ensureActive()
        if (picked.useLocalFallback) return null to true
        val chosen = picked.account
        check(chosen != null && gitAccountStore.get(chosen.id) == chosen) { "Git account changed. Choose again." }
        destinations?.checkAccount(chosen)
        if (picked.remember) {
            check(gitAccountStore.bindIfCurrent(project.id, chosen)) { "Git account changed. Choose again." }
            refreshGitAccountState()
            configureAuthor(project, chosen)
        }
        return chosen to true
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
                    val budget = buildResources()
                    log.append(("Orion build budget: " + budget.workers + " CPU worker(s)\n").toByteArray())
                    execute(budget.toolEnvironment() + shellCommand)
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
        if (sameProject.any { _state.value.sessions[it].hasUnsavedDocuments() }) {
            notice("Save the open file before building or running.")
            return false
        }
        return true
    }

    private fun hasAndroidBuild(project: Target) = hasAndroidBuild(project.root)
    private fun hasAndroidBuild(folder: File) =
        File(folder, "gradle/wrapper/gradle-wrapper.jar").isFile || File(folder, "app/src/main/AndroidManifest.xml").isFile

    /** The owner gave the agent working here full access, so its builds do not ask either. */
    private fun fullAccessIn(projectId: String) = shell.state.value.windows.any { w ->
        w.projectId == projectId && chats[w.id]?.client?.state?.value?.let { frame ->
            frame.working && frame.settings.any { it.id == "sandbox" && it.current == "dangerFullAccess" } } == true
    }

    private fun refreshApkAvailability(project: Target) {
        val canBuildApk = hasAndroidBuild(project)
        update(project) { it.copy(canBuildApk = canBuildApk) }
    }

    fun build(origin: ShellWindow? = null) = current(origin) { build(it) }

    private suspend fun buildResources(): BuildResources = withContext(Dispatchers.IO) {
        WorkstationBudget.sample(app, shell.state.value)
    }

    private fun build(project: Target, agentRequest: Boolean = false, folder: File = project.root): String? {
        if (!canStartTask(project) || shell.state.value.jobs.any {
                it.projectId == project.id && it.active && it.kind == JobKind.Build && it.details["action"] == "apk"
            }) return null
        val origin = if (agentRequest) agentBuildWindow(project.id) else window(project, WindowType.Build)
        val details = mapOf("action" to "apk") + if (agentRequest) mapOf("bridge" to "android.build") else emptyMap()
        return tracked(origin.id, JobKind.Build, "Build APK", details, "Debug build of ${project.name}") { transcript ->
            val wrapper = File(folder, "gradle/wrapper/gradle-wrapper.jar")
            val buildTarget = Target(project.project, origin.id)
            update(project) { it.copy(building = true, buildLog = "Waiting for build tools\n", apk = null, projectTask = null) }
            if (agentRequest) update(buildTarget) { it.copy(building = true, buildLog = "Waiting for build tools\n", apk = null) }
            val pendingLog = StringBuilder()
            var publishLog: Job? = null
            fun flushBuildLog() {
                val chunk = synchronized(pendingLog) {
                    publishLog = null
                    pendingLog.toString().also { pendingLog.clear() }
                }
                if (chunk.isEmpty()) return
                update(project) { it.copy(buildLog = (it.buildLog + chunk).takeLast(100_000)) }
                if (agentRequest) update(buildTarget) { it.copy(buildLog = (it.buildLog + chunk).takeLast(100_000)) }
            }
            val log: (String) -> Unit = { line ->
                val text = line + "\n"
                transcript.append(text.toByteArray())
                synchronized(pendingLog) {
                    pendingLog.append(text)
                    if (pendingLog.length > 100_000) pendingLog.delete(0, pendingLog.length - 100_000)
                    if (publishLog == null) publishLog = scope.launch {
                        delay(50)
                        flushBuildLog()
                    }
                }
            }
            try {
                if (agentRequest && wrapper.isFile && !fullAccessIn(project.id)) {
                    val approval = CompletableDeferred<Boolean>()
                    shell.jobs.awaitInput(
                        transcript.id,
                        JobInput.Approval,
                        "Run the Gradle build for ${project.name} on Android?",
                    ) { value -> approval.complete(value == "allow") }
                    check(approval.await()) { "The Android Gradle build was declined." }
                }
                buildLock.withLock {
                    check(hasAndroidBuild(folder)) { "No Android project found. Set a Linux build command in Commands." }
                    val resources = buildResources()
                    check(resources.canStartApk) { "Available memory is too low to build an APK. Close other work and retry." }
                    val start = android.os.SystemClock.elapsedRealtime()
                    val status = ToolchainInstaller(tools, app.assets).install(ToolchainInstaller.assetComponents(), log)
                    check(status.provisioned) { status.describe() }
                    _state.update { state ->
                        if (state.startup.android.phase == SetupPhase.Optional) {
                            state.copy(startup = state.startup.copy(android = SetupStep(SetupPhase.Ready, "Android SDK 34, build tools and OpenJDK 17")))
                        } else state
                    }
                    val apk = if (wrapper.isFile) {
                        val result = GradleBuildRunner(tools, resources).assembleDebugApk(folder, onLog = log)
                        check(result.success) { "Gradle exited with status ${result.exitCode}." }
                        requireNotNull(result.apk)
                    } else OfflineAndroidBuilder(tools, resources).build(folder, File(app.filesDir, "outputs/${project.id}"), log)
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
                synchronized(pendingLog) { publishLog?.cancel() }
                flushBuildLog()
                update(project) { it.copy(building = false) }
                if (agentRequest) update(buildTarget) { it.copy(building = false) }
            }
        }
    }

    private fun agentBuildWindow(projectId: String): ShellWindow =
        shell.state.value.windows.firstOrNull { it.open && it.type == WindowType.Build && it.projectId == projectId }
            ?: shell.windows.open(WindowType.Build, projectId, background = true)

    internal suspend fun inspectProject(project: Project, relative: String = "") = withContext(Dispatchers.IO) {
        val root = projects.resolve(project, relative)
        val inventory = ProjectDoctor.scan(root, nested = root != linux.drive.canonicalFile)
        check(_state.value.ready) { "Ubuntu is still starting. Retry when it is ready." }
        val tools = listOf("git", "node", "npm", "yarn", "pnpm", "bun", "python3", "pip", "cargo", "rustc",
            "go", "cc", "c++", "gcc", "g++", "clang", "clang++", "cmake", "make", "java", "mvn", "gdb", "lldb", "clangd",
            "rust-analyzer", "gopls", "ssh", "rsync")
        // Fixed program and static arguments only. Never execute a repository script for an inventory.
        val checkTools = "for name do command -v \"\$name\" >/dev/null && echo \"\$name\"; done; exit 0"
        val response = linux.run(linux.drive, listOf("/usr/bin/timeout", "8", "/bin/sh", "-c", checkTools, "doctor") + tools)
        check(response.exitCode == 0) { "Could not check the Ubuntu tool path. Retry after startup." }
        val ready = response.output.lineSequence().filter { it in tools }.toSet()
        val budget = buildResources()
        ProjectDoctor.Report(inventory, ready, budget.workers, _state.value.startup.android.phase == SetupPhase.Ready,
            WorkstationBudget.profile.label, budget.jvmHeapMib)
    }

    /** No socket credentials or model-provided root. Only exported project operations are callable. */
    internal suspend fun liveProjectQuery(project: Project, operation: String): JSONObject {
        require(project in _state.value.projects)
        val request = when (operation) {
            "blender.status" -> JSONObject().put("operation", "blender").put("reference", "status")
            "doctor", "android.build", "blender.inspect", "workspace.status", "jobs.list" ->
                JSONObject().put("operation", operation)
            else -> error("Unsupported project operation")
        }
        return handleWorkspaceRequest(project.root.canonicalFile, request)
    }

    private suspend fun handleWorkspaceRequest(root: File, request: JSONObject): JSONObject {
        val operation = request.optString("operation")
        val reference = request.optString("reference")
        val own = _state.value.projects.firstOrNull { it.root.canonicalFile == root }
            ?: error("Open this folder as an Orion workspace first.")
        val named = request.optString("project")
        if (operation == "app" || named.isNotBlank()) {
            check(isOwner(root)) { "Only Orion's own assistant can control the whole app. This workspace controls its own project." }
            checkNotNull(appControl) { "Ask the user to open Orion first." }
        }
        if (operation == "app") {
            val words = request.optJSONArray("args") ?: JSONArray()
            return appControl!!.run(List(words.length()) { words.getString(it) }) { isOwner(root) }
        }
        val project = if (named.isBlank()) own else appControl!!.project(named)
        val target = Target(project, project.id)
        val blenderEnabled = isBlenderPluginEnabled(project.id)
        val blenderEnableHint = "Open a project agent, then turn on Blender in Conversation actions → Plugins. In agent Terminal mode, use Plugins in its toolbar."
        return when (operation) {
            in WorkspaceCommands.queries -> {
                val snapshot = shell.state.value
                withContext(Dispatchers.IO) { WorkspaceCommands.query(app, snapshot, project, operation) }
            }
            "doctor" -> inspectProject(project, reference).json()
            "capabilities" -> JSONObject().put("version", 1).put("workspace", linux.workspacePath(root))
                .put("androidProject", hasAndroidBuild(target))
                .put("gitAccounts", gitAccountStore.agentSummaryJson(project.id))
                .put("storage", "The Orion drive is writable Ubuntu storage. Copy phone files or folders into it from Files.")
                .put("plugins", JSONObject().put("browser", project.id !in browserOff.value).put("blender", JSONObject()
                    .put("enabled", blenderEnabled).put("howToEnable", blenderEnableHint)))
                .put("operations", JSONArray(buildList {
                    addAll(WorkspaceCommands.queries)
                    addAll(listOf(
                        "capabilities", "doctor",
                        "window.focus WINDOW_ID", "window.minimize WINDOW_ID", "window.restore WINDOW_ID",
                        "window.list", "window.split FIRST_ID PERCENT --revision REVISION",
                        "window.swap ACTIVE_ID --revision REVISION", "window.unsplit ACTIVE_ID --revision REVISION",
                        "window.adjust WINDOW_ID <left|right|up|down|wider|narrower|taller|shorter> PIXELS [--revision REVISION]",
                        "window.open <preview|browser|files|editor|git|taskmanager|desktop> [url-or-path]",
                        "screenshot [--target app|preview|desktop] [--url URL] [--out PATH]",
                        "browser <open URL|tabs|read|click REF|type REF TEXT [--enter]|scroll|wait TEXT|back|forward|reload|screenshot|console|js CODE|show|close>",
                        "git.accounts", "git.use ACCOUNT_ID_OR_LABEL",
                        "git [--account ACCOUNT] <git args...>",
                        "android.build [FOLDER]", "android.install BUILD_JOB_OR_APK_PATH", "android.launch INSTALL_JOB",
                        "blender status", "blender open", "jobs.start COMMAND", "jobs.status JOB", "jobs.cancel JOB",
                    ))
                    if (blenderEnabled) addAll(listOf("blender status JOB", "blender inspect",
                        "blender run SCRIPT [--wait] [--out DIR]", "blender fetch JOB [--out DIR]"))
                }))
            "blender" -> when (reference) {
                "status" -> withContext(Dispatchers.IO) {
                    val result = AndroidBlender.status(app)
                    val bridgeAvailable = result.getBoolean("sceneControl")
                    result.put("pluginEnabled", blenderEnabled).put("bridgeAvailable", bridgeAvailable)
                        .put("sceneControl", blenderEnabled && bridgeAvailable)
                        .put("artifactFetch", blenderEnabled && bridgeAvailable)
                        .put("howToEnable", blenderEnableHint)
                }
                "open" -> {
                    val packageName = openAndroidBlender()
                        ?: error("Install Blender for Android from the Blender entry on Orion Home first.")
                    JSONObject().put("package", packageName).put("launchRequested", true)
                }
                else -> error("Use orionctl blender status or orionctl blender open.")
            }
            "blender.run", "blender.inspect", "blender.job", "blender.fetch" -> {
                check(blenderEnabled) { "The Blender plugin is off for this workspace. $blenderEnableHint" }
                withContext(Dispatchers.IO) { handleBlenderJob(project, operation, reference, request) }
            }
            "window.list", "window.split", "window.swap", "window.unsplit", "window.adjust", "window.focus", "window.minimize", "window.restore" -> withContext(Dispatchers.Main.immediate) {
                checkNotNull(windowControls) { "Bring the Orion desktop to the foreground." }
                    .handle(project.id, operation, request)
            }
            "window.open" -> {
                val kind = reference.trim().lowercase()
                val arg = request.optString("arg").trim()
                val win = when (kind) {
                    "preview", "browser" -> {
                        val url = arg.ifBlank { null }
                        require(url == null || PreviewPolicy.accepts(url)) { "Use HTTPS or a localhost URL." }
                        val winType = if (kind == "browser") WindowType.Browser else WindowType.Preview
                        val title = url?.substringAfter("://")?.substringBefore('/')?.ifBlank { winType.label } ?: winType.label
                        shell.windows.open(winType, project.id, title,
                            initialUi = if (url != null) mapOf("url" to url) else emptyMap()).also { opened ->
                            if (url != null) shell.windows.saveUi(opened.id, mapOf("url" to url))
                        }
                    }
                    "files" -> shell.windows.open(WindowType.Files, project.id, arg.ifBlank { "Files" })
                    "editor" -> {
                        if (arg.isNotBlank()) {
                            openChatTarget(arg, beside = false)
                            shell.state.value.activeWindow ?: shell.windows.open(WindowType.Editor, project.id, "Editor")
                        } else shell.windows.open(WindowType.Editor, project.id, "Editor")
                    }
                    "git" -> shell.windows.open(WindowType.Git, project.id, "Git")
                    "taskmanager" -> shell.windows.open(WindowType.TaskManager, null, "Task Manager")
                    "desktop" -> shell.windows.open(WindowType.Desktop, null, "Linux desktop")
                    else -> error("Supported window types: preview, browser, files, editor, git, taskmanager, desktop")
                }
                JSONObject().put("windowId", win.id).put("type", win.type.name)
            }
            "browser" -> {
                check(project.id !in browserOff.value) {
                    "The browser is off for agents in this project. The user can turn it on in the agent's settings, Workspace, Plugins." }
                val browser = checkNotNull(agentBrowser) { "Ask the user to open Orion first." }
                browser.handle(project, request) { path ->
                    require(!File(path).isAbsolute && ".." !in path.split('/') && path.endsWith(".png", true)) {
                        "Use a new workspace-relative PNG output path." }
                    projects.resolve(project, path).also { require(!it.exists()) { "That file exists. Choose another name." } }
                }
            }
            "screenshot" -> {
                val targetKind = request.optString("target", reference.ifBlank { "app" }).lowercase()
                val url = request.optString("url").takeIf { it.isNotBlank() }
                val rawOut = request.optString("out").takeIf { it.isNotBlank() }
                val relOut = rawOut ?: ".orion/screenshots/${targetKind}-${System.currentTimeMillis()}.png"
                require(targetKind in setOf("preview", "app", "desktop")) { "Unknown capture target." }
                require(!File(relOut).isAbsolute && ".." !in relOut.split('/') && relOut.endsWith(".png", true)) {
                    "Use a new workspace-relative PNG output path."
                }
                val outFile = projects.resolve(project, relOut)
                require(!outFile.exists()) { "Capture output already exists. Choose another filename." }
                val requested = url?.let {
                    require(PreviewPolicy.accepts(it)) { "Use HTTPS or a localhost URL." }
                    val title = it.substringAfter("://").substringBefore('/').ifBlank { "Preview" }
                    shell.windows.open(WindowType.Preview, project.id, title, initialUi = mapOf("url" to it))
                }
                val result = if (targetKind == "preview") {
                    val page = requested ?: shell.state.value.windows.firstOrNull {
                        it.open && it.projectId == project.id && it.type in setOf(WindowType.Preview, WindowType.Browser) &&
                            it.ui["officialApp"] == null
                    } ?: error("Open a preview for this project first.")
                    if (requested == null && shell.state.value.activeId != page.id) shell.windows.focus(page.id)
                    kotlinx.coroutines.delay(if (requested != null) 1400L else 450L)
                    OrionScreenCapturer.capturePreviewWebView(outFile, page.id)
                } else {
                    if (requested != null) kotlinx.coroutines.delay(1400L)
                    OrionScreenCapturer.captureAppWindow(outFile)
                }
                val (w, h) = result.getOrThrow()
                JSONObject()
                    .put("target", targetKind)
                    .put("relativePath", relOut)
                    .put("path", linux.workspacePath(outFile))
                    .put("width", w)
                    .put("height", h)
                    .put("bytes", outFile.length())
            }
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
                val subcommand = gitArgs.firstOrNull { !it.startsWith("-") }
                    ?.takeIf { it.matches(Regex("[a-z][a-z0-9-]{0,40}")) } ?: "git"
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
                    "git $subcommand",
                ) { writer ->
                    withContext(Dispatchers.IO) {
                        val destinations = if (subcommand in setOf("pull", "push", "fetch") && File(project.root, ".git").exists()) {
                            GitDestinations(remoteListing(project), push = subcommand == "push",
                                defaultRemote = gitArgs.first() == subcommand && gitArgs.drop(1).all { it.startsWith("-") })
                        } else null
                        val (account, proceed) = if (subcommand in authOps || explicitAccount != null) {
                            pickGitAccountForAction(
                                project,
                                title = "Agent request: git $subcommand",
                                actionSummary = gitDisplay("git ${gitArgs.joinToString(" ")}"),
                                networkCommand = isNetwork,
                                destinations = destinations,
                                explicitQuery = explicitAccount,
                                fromAgent = true,
                            )
                        } else {
                            gitAccountStore.resolveForProject(project.id).account to true
                        }
                        check(proceed) { "The user cancelled the Git account prompt." }
                        account?.let { writer.append("[Git account: ${it.displayTitle} (${it.commitAuthor})]\n".toByteArray()) }
                        val res = runPreparedGit(project, account, networkCommand = isNetwork, *gitArgs.toTypedArray())
                        if (res.output.isNotEmpty()) writer.append(gitDisplay(res.output, account).toByteArray())
                        scope.launch(Dispatchers.Main.immediate) { refreshGit(Target(project, originWin.id)) }
                        res.exitCode
                    }
                } ?: error("Could not start the Git job.")
                JSONObject().put("job", jobId)
            }
            "android.build" -> {
                val folder = withContext(Dispatchers.IO) { projects.resolve(project, reference) }
                check(project.id != DRIVE_ID && hasAndroidBuild(folder)) {
                    "No Android project there. Give its folder, for example orionctl android.build my-app. It needs app/src/main/AndroidManifest.xml or a Gradle wrapper." }
                check(shell.state.value.jobs.none {
                    it.projectId == project.id && it.active && it.details["bridge"] == "android.install"
                }) { "Wait for the current installation to finish." }
                val id = build(target, agentRequest = true, folder = folder) ?: error("Save the files and wait for any current build to finish.")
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
            // A process left behind with & dies with the command that started it. A job lives until someone stops it.
            "jobs.start" -> {
                require(reference.isNotBlank() && reference.length <= 4096) { "Give the command to run." }
                val id = runDeskCommand(project, reference, background = true, agentJob = true) ?: error("The command could not start.")
                delay(1_800)
                val job = shell.state.value.jobs.firstOrNull { it.id == id }
                JSONObject().put("job", id).put("running", job?.active == true)
                    .put("log", withContext(Dispatchers.IO) { transcripts.read(id).takeLast(3000) })
                    .put("next", "It keeps running in Orion. Check with jobs.status and end it with jobs.cancel.")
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

    private fun handleBlenderJob(project: Project, operation: String, reference: String, request: JSONObject): JSONObject {
        if (operation == "blender.run" || operation == "blender.inspect") {
            val script = if (operation == "blender.run") {
                require(reference.isNotBlank() && !File(reference).isAbsolute) { "Use a workspace-relative Python script path." }
                AndroidBlender.readScript(projects.resolve(project, reference))
            } else null
            val id = AndroidBlender.submit(app, script)
            check(blenderJobs.edit().putString(id, project.id).commit()) { "Could not save the Blender job to this workspace." }
            return JSONObject().put("job", id)
        }
        require(AndroidBlender.validJobId(reference) && blenderJobs.getString(reference, null) == project.id) {
            "Blender job not found in this workspace."
        }
        if (operation == "blender.job") return AndroidBlender.job(app, reference).json(reference)
        val relative = request.optString("out").ifBlank { ".orion/blender/$reference" }
        require(!File(relative).isAbsolute) { "Use a workspace-relative output directory." }
        val output = projects.resolve(project, relative)
        val filenames = AndroidBlender.fetch(app, reference, output)
        return JSONObject().put("job", reference).put("path", linux.workspacePath(output))
            .put("artifacts", JSONArray(filenames.map { linux.workspacePath(File(output, it)) }))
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

    fun launchApk(origin: ShellWindow? = null) {
        current(origin) { project ->
            val apk = session(project).apk ?: return@current
            runAction {
                val packageName = app.packageManager.getPackageArchiveInfo(apk.path, 0)?.packageName
                checkNotNull(packageName) { "The APK is invalid." }
                launchAndroidPackage(packageName)
            }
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
    private fun isSignedIn(agent: Agent): Boolean? = signedIn(agent, linux::guestFile)

    private val providerRefresh = MutableStateFlow(0L)
    internal fun refreshProviderReadiness() = providerRefresh.update { it + 1 }

    internal val providerReadiness = providerReadinessFlow(state, signIn, providerRefresh, ::isSignedIn)
        .stateIn(scope, SharingStarted.WhileSubscribed(replayExpirationMillis = 0),
            Agent.entries.associateWith { ProviderReadiness.Checking })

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
            val token = Any()
            val linkReady = CompletableDeferred<Unit>()
            val reader = SignInReader(agent) { url, code ->
                _signIn.update { s -> if (s?.attempt != attempt) s else s.copy(url = url, code = code,
                    phase = if (url != null && s.phase == SignInPhase.Starting) SignInPhase.Waiting else s.phase) }
                if (url != null) linkReady.complete(Unit)
            }
            try {
                shell.beginSignIn(token)
                val code = withTimeoutOrNull(15 * 60_000L) {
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
                            null -> "Sign-in timed out. Try again for a fresh link."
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
                shell.endSignIn(token)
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
    internal fun restartJob(review: RestartReview): Boolean {
        val saved = review.job
        val origin = review.resolve(shell.state.value, _state.value.projects)
        if (origin == null) {
            notice("Job or workspace changed. Check Activity before restarting.")
            return false
        }
        val extraTab = saved.kind == JobKind.Terminal && TERMINAL_TAB_ID in saved.details
        val project = target(origin)
        if (saved.details.containsKey(LINUX_APP_ID)) {
            if (!origin.open) shell.windows.focus(origin.id)
            return restartLinuxApp(origin, review)
        } else when (saved.kind) {
            JobKind.Terminal -> {
                val android = saved.details["shell"] == "android"
                if (extraTab || !origin.open) shell.windows.focus(origin.id)
                return if (extraTab) addExtraShellTab(origin, android, review) else startShell(origin, android, review)
            }
            JobKind.Agent -> {
                val provider = Agent.entries.find { it.name == saved.details["provider"] }
                if (provider == null || saved.details["setup"] == "true") {
                    notice("Open the agent window to choose the setup or enter the custom command again.")
                    return false
                }
                shell.windows.focus(origin.id)
                return transitionAgent(origin, provider, origin.ui["view"] != "terminal", review)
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
        val started = shell.state.value.windows.singleOrNull { it.id == origin.id }
            ?.jobIds?.any { it !in origin.jobIds } == true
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

    private fun trackedSession(
        windowId: String, kind: JobKind, title: String, details: Map<String, String>, summary: String,
        recovery: RestartReview?, work: suspend (JobTranscripts.Writer, () -> Unit) -> Int,
    ): String? {
        val metadata = if (recovery == null) details else details + (RESTART_OF to recovery.job.id)
        return trackedWithId(windowId, kind, title, metadata, summary) { writer, id ->
            work(writer) {
                if (recovery != null) shell.jobs.acknowledgeSession(recovery, _state.value.projects, id)
            }
        }
    }

    /** Register the stop handle before starting any work. Publish completion after cleanup finishes. */
    private fun tracked(
        windowId: String, kind: JobKind, title: String, details: Map<String, String>, summary: String,
        work: suspend (JobTranscripts.Writer) -> Int,
    ): String? = trackedWithId(windowId, kind, title, details, summary) { writer, _ -> work(writer) }

    private fun trackedWithId(
        windowId: String, kind: JobKind, title: String, details: Map<String, String>, summary: String,
        work: suspend (JobTranscripts.Writer, String) -> Int,
    ): String? {
        lateinit var id: String
        // Return control to the UI while the job record is committed. Setup, chat and library actions
        // still use their synchronous registration path because their callers rely on immediate state.
        val durable = when (kind) {
            JobKind.Build, JobKind.Terminal, JobKind.Package -> CompletableDeferred<Unit>()
            else -> null
        }
        val operation = scope.launch(start = CoroutineStart.LAZY) {
            val writer = transcripts.writer(id)
            try {
                durable?.await()
                val code = work(writer, id)
                currentCoroutineContext().ensureActive()
                shell.jobs.finish(id, code, if (code == 0) "Completed" else failureSummary(id, code))
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                val message = error.message ?: "The operation could not be completed."
                shell.jobs.fail(id, message)
                // The foreground custom conversation already renders this failure with its retry controls.
                if (details["provider"] == "Orion" && shell.state.value.activeId == windowId &&
                    foregroundActivity?.get()?.hasWindowFocus() == true) {
                    shell.jobs.markSeen(id)
                } else notice(message)
            } finally {
                writer.close()
            }
        }
        try {
            id = shell.jobs.start(windowId, kind, title, summary, details, durability = durable, onStop = { operation.cancel() })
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

private const val TERMINAL_TAB_ID = "terminalTab"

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

/** orionctl commands that only look, and only at the agent's own project. Nobody needs to approve them. */
private val ORION_LOOKS = setOf("--help", "help", "capabilities", "doctor", "system.status", "workspace.status", "window.list", "jobs.list", "jobs.status")
