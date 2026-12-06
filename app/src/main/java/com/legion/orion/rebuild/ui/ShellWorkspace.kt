package com.legion.orion.rebuild.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.LocalProjectFrame
import com.legion.orion.rebuild.ui.shell.OrionDesktop
import com.legion.orion.rebuild.ui.shell.AppGlyph
import com.legion.orion.rebuild.ui.shell.osApps
import com.legion.orion.rebuild.ui.shell.displayTitle
import com.legion.orion.rebuild.ui.shell.nameOf
import com.legion.orion.rebuild.ui.shell.TaskManagerWindow
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalActionWindow = staticCompositionLocalOf<ShellWindow?> { null }
internal val LocalWindowActive = compositionLocalOf { true }

private val singleWindowTools = setOf(WindowType.Git, WindowType.Build, WindowType.Packages,
    WindowType.Settings, WindowType.Projects, WindowType.Vm, WindowType.Desktop, WindowType.TaskManager)

@Composable
fun Workspace(state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    var setupDismissed by rememberSaveable { mutableStateOf(false) }
    if (state.startup.showOnLaunch && !setupDismissed && (!state.ready || !state.startup.toolsReady)) {
        WorkspaceSetup(state, model::prepare) { setupDismissed = true }
        return
    }
    var creating by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val shell by store.state.collectAsStateWithLifecycle()
    val linuxApps by model.linuxApps.collectAsStateWithLifecycle()
    val pages = remember { PreviewPages() }
    val openPages = shell.windows.filter { it.open && it.type in listOf(WindowType.Preview, WindowType.Browser) }.map { it.id }.toSet()
    LaunchedEffect(openPages) { pages.retain(openPages) }
    DisposableEffect(pages) { onDispose { pages.retain(emptySet()) } }
    LaunchedEffect(state.notice) {
        state.notice?.let { snackbar.showSnackbar(it, duration = SnackbarDuration.Short); model.notice(null) }
    }
    val launch: (WindowType, String?, String?, Boolean) -> Unit = launch@{ type, projectId, providerName, background ->
        val provider = Agent.entries.firstOrNull { it.name == providerName }
        // Tools that show one view of a project return to the project's open window instead of stacking copies.
        // Terminals, agents and browsers are sessions, so each launch opens a new window.
        val existing = if (providerName == null && type in singleWindowTools)
            store.state.value.windows.firstOrNull { it.open && it.type == type && it.projectId == projectId } else null
        if (existing != null) {
            if (!background) store.windows.focus(existing.id)
            return@launch
        }
        val title = provider?.label ?: if (providerName == "Orion") "Orion Agent" else type.label
        val window = store.windows.open(type, projectId, title, background)
        if (providerName != null) store.windows.saveUi(window.id, mapOf("provider" to providerName))
        // An AI app opened from the desktop has no folder yet: it asks for one first.
        if (provider != null && projectId != null) model.startAgent(window, provider)
        else if (background && type == WindowType.Terminal) model.startShell(window)
    }
    Box(Modifier.fillMaxSize().imePadding()) {
        OrionDesktop(
            state = state,
            model = model,
            store = store,
            launch = launch,
            onRecover = model::restartJob,
            folders = model::driveFolders,
            openFolder = { rel -> model.openFolder(rel).id },
            linuxApps = linuxApps,
            openLinuxApp = model::openLinuxApp,
            onCreateProject = { creating = true },
        ) { window ->
            key(window.id) {
                val position = remember(window.id) { WindowPosition(store, window.id) }
                val nav = WindowNav(
                    title = window.displayTitle,
                    overview = { store.windows.requestOverview() },
                    returnTitle = shell.returnPoint?.takeIf { it.windowId != window.id }
                        ?.let { pt -> shell.windows.firstOrNull { it.id == pt.windowId }?.displayTitle },
                    onReturn = { store.windows.returnToPoint() },
                )
                val focused = shell.activeId == window.id
                val live = shell.windows.any { it.id == window.id && it.open && it.ui["min"] != "1" }
                CompositionLocalProvider(LocalWindowPosition provides position, LocalWindowNav provides nav,
                    LocalActionWindow provides window, LocalWindowActive provides focused) {
                    LaunchedEffect(window.id, state.ready, focused, live) {
                        if (live) {
                            if (focused) model.focusWindow(window, startTerminal = state.ready)
                            else model.prepareWindow(window, startTerminal = state.ready)
                        }
                    }
                    val chosen = window.ui["jobId"]
                    val job = if (chosen != null) shell.jobs.find { it.id == chosen }
                        else shell.jobs.firstOrNull { it.windowId == window.id }?.takeIf { it.state == OrionJobState.Interrupted }
                    when {
                        job != null && !job.active -> JobOutput(job, model) {
                            store.windows.saveUi(window.id, mapOf("jobId" to ""))
                        }
                        window.type == WindowType.Projects -> ProjectLibrary(state, model, store, { creating = true })
                        window.type == WindowType.Settings -> ShellSettings(state, model, store)
                        window.type == WindowType.TaskManager -> TaskManagerWindow(
                            shell = shell,
                            projects = state.projects,
                            onFocusWindow = { w -> store.windows.focus(w.id) },
                            onCloseWindow = { w -> store.windows.close(w.id) },
                            onStopJob = { job -> store.jobs.stop(job.id) },
                        )
                        window.type == WindowType.Browser || window.type == WindowType.Preview -> PreviewWindow(window, store, pages)
                        window.type == WindowType.Desktop && window.ui.containsKey(LINUX_APP_ID) -> {
                            val socket = state.sessions[window.id]?.graphicalSocket
                            if (socket != null) DesktopViewer(socket, Modifier.fillMaxSize(), window.title,
                                showOrbit = true, resizeToView = true)
                            else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                if (shell.jobs.any { it.windowId == window.id && it.active }) Text("Opening ${window.title}…")
                                else PillButton("Open ${window.title}", { model.restartLinuxApp(window) })
                            }
                        }
                        window.projectId == null && window.type !in listOf(WindowType.Vm, WindowType.Desktop) ->
                            FolderPicker(window, state, model, store)
                        state.projects.none { it.id == window.projectId } && window.type !in listOf(WindowType.Vm, WindowType.Desktop) ->
                            Setup(state, model::prepare)
                        else -> ToolWindow(window, state, model, store)
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 84.dp)) { data ->
            OrionToast(data.visuals.message) { data.dismiss() }
        }
    }
    if (creating) NewProjectDialog({ creating = false }) { name, starter, remote, initializeGit ->
        creating = false
        model.create(name, starter, remote, initializeGit)
    }
    state.gitAccountPrompt?.let { prompt ->
        GitAccountPromptDialog(prompt = prompt, state = state, model = model)
    }
}

/** An AI app asks where to work: any folder on the Orion drive, or a new project folder. */
@Composable
private fun FolderPicker(window: ShellWindow, state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    val agent = Agent.entries.firstOrNull { it.name == window.ui["provider"] }
    val label = agent?.label?.removeSuffix(" CLI") ?: "This app"
    var folders by remember { mutableStateOf<List<String>>(emptyList()) }
    LaunchedEffect(state.ready) { if (state.ready) folders = withContext(Dispatchers.IO) { model.driveFolders() } }
    var name by rememberSaveable { mutableStateOf("") }
    val recent = state.projects.filter { it.id.startsWith("dir:") }.take(5)
    val older = state.projects.filter { it.id != "drive" && !it.id.startsWith("dir:") }
    fun pick(project: com.legion.orion.rebuild.workspace.Project) {
        if (agent == null) return
        store.windows.assignProject(window.id, project.id, "${agent.label.removeSuffix(" CLI")} · ${project.name}")
        model.startAgent(window.copy(projectId = project.id), agent)
    }
    Column(Modifier.fillMaxSize().verticalScroll(windowScrollState("picker." + window.id)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            osApps.firstOrNull { it.id == agent?.name }?.let { AppGlyph(it, 48.dp) }
            Column {
                Text("Where should $label work?", style = OrionType.sheetTitle.copy(fontSize = 21.sp))
                Text("$label can read and change files in the folder you choose.", style = OrionType.secondary.copy(fontSize = 14.sp))
            }
        }
        if (!state.ready) { Setup(state, model::prepare); return@Column }
        SectionHeader("New project")
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OrionField(name, { name = it }, "Project name", Modifier.weight(1f), fill = OrionColors.surface1)
            PillButton("Create", { model.createFolder("Projects/" + name.trim())?.let(::pick) }, style = PillStyle.Primary,
                enabled = name.isNotBlank())
        }
        if (recent.isNotEmpty()) {
            SectionHeader("Recent")
            ListCard { recent.forEach { p -> OrionRow(p.name, value = "~/" + p.id.removePrefix("dir:").substringBeforeLast('/', ""),
                leading = { FolderMark() }, onClick = { pick(p) }) } }
        }
        SectionHeader("On Orion")
        ListCard {
            OrionRow("Orion", value = "Whole drive", leading = { FolderMark() }, onClick = { pick(model.openFolder("")) })
            folders.forEach { rel -> OrionRow(rel.substringAfterLast('/'), value = rel.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { "~/$it" },
                leading = { FolderMark() }, onClick = { pick(model.openFolder(rel)) }) }
        }
        if (older.isNotEmpty()) {
            SectionHeader("Earlier projects")
            ListCard { older.forEach { p -> OrionRow(p.name, leading = { FolderMark() }, onClick = { pick(p) }) } }
        }
    }
}

@Composable
private fun FolderMark() = Icon(OrionIcons.Folder, null, Modifier.size(26.dp), tint = androidx.compose.ui.graphics.Color(0xFF36A3FF))

@Composable
private fun ToolWindow(window: ShellWindow, state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    ToolBody(window, state, model, store)
}

@Composable
private fun ToolBody(window: ShellWindow, state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    if (!state.ready && window.type in listOf(WindowType.Git, WindowType.Packages, WindowType.Agent)) {
        Setup(state, model::prepare)
        return
    }
    val current = state.sessions[window.id] ?: ProjectState()
    val close = { store.windows.close(window.id); Unit }
    val provider = if (window.type == WindowType.Agent) Agent.entries.firstOrNull { it.name == window.ui["provider"] } else null
    if (provider != null && (window.ui["view"] == "chat" || window.ui["agentSetupPending"] == "1")) {
        val step = state.startup.agent(provider)
        if (step.phase != SetupPhase.Ready) {
            AgentSetupProgress(provider, step, if (state.startup.running) null else model::prepare)
            return
        }
    }
    when (window.type) {
        WindowType.Terminal -> TerminalWindow(
            session = current.terminal,
            restart = { model.startShell(window) },
            androidShell = { model.startShell(window, true) },
            extraTabs = current.extraTerminals,
            onAddTab = { android -> model.addExtraShellTab(window, android) },
            onCloseTab = { tabId -> model.closeExtraShellTab(window, tabId) },
        )
        WindowType.Agent -> if (window.ui["provider"] == "Orion" && current.agent == null) {
            OrionAgentConfigView(model, window, current, store)
        } else if (window.ui["view"] == "chat" && Agent.entries.any { it.name == window.ui["provider"] }) {
            AgentChatWindow(window, Agent.valueOf(window.ui.getValue("provider")), model, state.projects)
        } else AgentsWindow(current, model, store, window)
        WindowType.Files -> FilesWindow(current, model, state.projects, window.projectId, window)
        WindowType.Editor -> EditorWindow(current, model, state.projects.nameOf(window.projectId), window)
        WindowType.Git -> GitWindow(current, model)
        WindowType.Build -> BuildWindow(current, model, store, window, state.projects)
        WindowType.Packages -> PackagesPanel(current.tools, { command, packages -> model.packageCommand(command, packages, window) }, close)
        WindowType.Vm, WindowType.Desktop -> VmPanel(state.copy(selected = state.projects.find { it.id == window.projectId }), model, window.type == WindowType.Desktop, close)
        else -> Unit
    }
}

@Composable
private fun JobOutput(job: ShellJob, model: WorkspaceViewModel, back: () -> Unit) {
    var log by remember(job.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(job.id, job.updatedAt) {
        log = withContext(Dispatchers.IO) { model.jobLog(job) }
    }
    if (LocalProjectFrame.current) {
        // v3: say what happened in words; the raw transcript is one tap away, not the whole screen.
        var showLog by rememberSaveable(job.id) { mutableStateOf(false) }
        Column(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            ListCard {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        StatusGlyph(job.state, size = 20.dp)
                        Text(when (job.state) {
                            OrionJobState.Failed -> "${job.title} stopped with an error"
                            OrionJobState.Interrupted -> "${job.title} stopped when Orion closed"
                            else -> "${job.title} finished"
                        }, style = OrionType.rowTitle.copy(fontSize = 17.sp), color = OrionColors.label)
                    }
                    if (job.summary.isNotBlank()) Text(job.summary, style = OrionType.secondary.copy(fontSize = 14.sp))
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("Continue", back, style = PillStyle.Primary)
                        PillButton(if (showLog) "Hide output" else "Show output", { showLog = !showLog })
                    }
                }
            }
            if (showLog) androidx.compose.foundation.text.selection.SelectionContainer {
                Text(log?.let(::plainLog) ?: "Reading output…", Modifier.fillMaxWidth().weight(1f, fill = false)
                    .verticalScroll(windowScrollState("job." + job.id)), style = OrionType.terminal)
            }
        }
        return
    }
    Column(Modifier.fillMaxSize().padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(job.title, style = OrionType.sheetTitle)
        Text(job.summary.ifBlank { job.state.label }, style = OrionType.secondary)
        PillButton("Open tool", back)
        androidx.compose.foundation.text.selection.SelectionContainer {
            Text(log ?: "Reading output…", Modifier.verticalScroll(windowScrollState("job." + job.id)), style = OrionType.terminal)
        }
    }
}

@Composable
private fun ProjectLibrary(state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore, create: () -> Unit) {
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { if (it != null) model.importProject(it) }
    var exportId by rememberSaveable { mutableStateOf<String?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        if (it != null) model.exportProject(it, exportId)
    }
    LazyColumn(Modifier.fillMaxSize(), state = windowListState("projects"), contentPadding = PaddingValues(12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        item { Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Projects", Modifier.weight(1f), style = OrionType.largeTitle)
            PillButton("New project", create, style = PillStyle.Primary, enabled = !state.creating)
        } }
        if (state.creating) item { LinearProgressIndicator(Modifier.fillMaxWidth()) }
        if (state.projects.isEmpty()) item { Text("Your projects will appear here.", style = OrionType.secondary) }
        items(state.projects, key = { it.id }) { project ->
            ListCard {
                OrionRow(project.name, leading = {
                    val index = state.projects.indexOf(project) % OrionColors.projectColors.size
                    ProjectTile(project.name.take(1).uppercase(), OrionColors.projectColors[index], size = TileSize.Project)
                }, onClick = {
                    model.select(project)
                    store.windows.open(WindowType.Files, project.id)
                })
            }
        }
        item { PillButton("Import project ZIP", { import.launch(arrayOf("application/zip", "application/x-zip-compressed")) }, enabled = !state.creating) }
        state.selected?.let { p -> item { PillButton("Export " + p.name, { exportId = p.id; export.launch(p.name.replace('/', '-') + ".zip") }) } }
        item { DesignGalleryEntry {} }
    }
}

@Composable
private fun OrionAgentConfigView(model: WorkspaceViewModel, window: ShellWindow, state: ProjectState, store: ShellStore) {
    val prefs = com.legion.orion.rebuild.ui.shell.LocalDesktopPrefs.current
        ?: com.legion.orion.rebuild.ui.shell.rememberDesktopPrefs()
    val saved = prefs.customAgent
    var endpoint by rememberSaveable(window.id) { mutableStateOf(saved.endpoint) }
    var modelId by rememberSaveable(window.id) { mutableStateOf(saved.model) }
    var apiKey by rememberSaveable(window.id) { mutableStateOf(saved.apiKey) }
    var temperature by rememberSaveable(window.id) { mutableStateOf(saved.temperature) }
    var showTools by rememberSaveable(window.id) { mutableStateOf(false) }

    if (showTools) {
        AgentsWindow(state, model, store, window)
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(windowScrollState("orion_agent:" + window.id)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            com.legion.orion.rebuild.ui.shell.AssistantOrb(42)
            Column(Modifier.weight(1f)) {
                Text("Orion Agent · Custom API", style = OrionType.sheetTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(
                    if (saved.configured) "Configured · ${saved.model}" else "Connect OpenAI-compatible API, Ollama, or local endpoint",
                    style = OrionType.secondary,
                )
            }
        }
        SegmentedControl(listOf("Custom API", "CLI & Accounts"), 0, { if (it == 1) showTools = true },
            trackColor = OrionColors.surface2, segmentHeight = 34.dp)
        SectionHeader("Quick Presets")
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf(
                Triple("OpenAI", "https://api.openai.com/v1", "gpt-4.1"),
                Triple("Ollama", "http://127.0.0.1:11434/v1", "qwen2.5-coder:7b"),
                Triple("OpenRouter", "https://openrouter.ai/api/v1", "anthropic/claude-sonnet-4"),
                Triple("LM Studio", "http://127.0.0.1:1234/v1", "local-model"),
                Triple("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
            ).forEach { (label, url, starterModel) ->
                PillButton(label, { endpoint = url; if (modelId.isBlank()) modelId = starterModel })
            }
        }
        SectionHeader("Model Endpoint")
        ListCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OrionField(endpoint, { endpoint = it }, "Base URL (e.g. https://api.openai.com/v1)", mono = true, keyboard = CodeKeyboard)
                OrionField(modelId, { modelId = it }, "Model ID (e.g. gpt-4.1, qwen2.5-coder)", mono = true, keyboard = CodeKeyboard)
                OrionField(apiKey, { apiKey = it }, "API Key (stored locally in app preferences)", mono = true, keyboard = CodeKeyboard)
                OrionField(temperature, { temperature = it }, "Temperature (0.2)", mono = true, keyboard = CodeKeyboard)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        "Save model config",
                        {
                            prefs.saveCustomAgent(
                                com.legion.orion.rebuild.ui.shell.CustomAgentConfig(endpoint, modelId, apiKey, temperature)
                            )
                            model.notice("Saved Orion Agent model ${modelId.trim()}")
                        },
                        style = PillStyle.Primary,
                        enabled = endpoint.isNotBlank() && modelId.isNotBlank(),
                    )
                    if (saved.configured) {
                        PillButton("Use for Ask Orion", {
                            prefs.updateAssistantProvider("Orion")
                            model.notice("Ask Orion will use ${saved.model}")
                        }, style = PillStyle.Tinted)
                    }
                }
            }
        }
        SectionHeader("Capabilities & Environment")
        ListCard {
            OrionRow("Project workspace scope", value = "~/Projects", divider = true)
            OrionRow("Tool permissions", value = "Allow once / Deny review", divider = true)
            OrionRow("Open Agent Accounts & CLIs", onClick = { showTools = true })
        }
    }
}

@Composable
private fun ShellSettings(state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    val shell by store.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val prefs = com.legion.orion.rebuild.ui.shell.LocalDesktopPrefs.current
        ?: com.legion.orion.rebuild.ui.shell.rememberDesktopPrefs()
    val launch = com.legion.orion.rebuild.ui.shell.LocalLaunch.current
    val telemetry = remember(shell.jobs.size) { com.legion.orion.rebuild.ui.shell.readSystemTelemetry(context) }
    var setupDetails by rememberSaveable { mutableStateOf(false) }
    var showGitAccounts by rememberSaveable { mutableStateOf(false) }
    if (showGitAccounts) {
        GitAccountsManagerSheet(
            state = state,
            model = model,
            projectId = state.selected?.id,
            onDismiss = { showGitAccounts = false },
        )
    }
    if (setupDetails) OrionSheet("Workspace setup", { setupDetails = false }) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WorkspaceSetupSteps(state)
            if (!state.startup.running && (!state.ready || !state.startup.toolsReady)) {
                PillButton("Retry setup", model::prepare, style = PillStyle.Primary)
            }
        }
    }

    Column(Modifier.fillMaxSize().verticalScroll(windowScrollState("settings")).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", style = OrionType.largeTitle)

        SectionHeader("Displays & Desk Mode")
        ListCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Layout mode (override when mirroring phone to a monitor)", style = OrionType.secondary)
                BoxWithConstraints(Modifier.fillMaxWidth()) {
                    val modes = com.legion.orion.rebuild.ui.shell.DeskLayoutMode.entries
                    SegmentedControl(
                        if (maxWidth < 250.dp) listOf("Auto", "Phone", "Desk") else modes.map { it.label },
                        prefs.layoutMode.ordinal,
                        { prefs.updateLayoutMode(modes[it]) },
                        trackColor = OrionColors.surface2,
                        segmentHeight = 32.dp,
                    )
                }
                Text(prefs.layoutMode.summary, style = OrionType.secondary)
                Text("Desk text & UI scale", style = OrionType.secondary)
                Row(Modifier.fillMaxWidth().horizontalScroll(androidx.compose.foundation.rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    listOf(1.0f to "100%", 1.15f to "115%", 1.25f to "125%", 1.5f to "150%", 1.75f to "175%").forEach { (scale, label) ->
                        val active = kotlin.math.abs(prefs.deskScale - scale) < 0.04f
                        PillButton(label, { prefs.updateDeskScale(scale) },
                            style = if (active) PillStyle.Primary else PillStyle.Neutral)
                    }
                }
            }
            OrionRow("Pin Dock in Desk layout", divider = true,
                onClick = { prefs.updateDockPinned(!prefs.dockPinned) },
                trailing = { OrionSwitch(prefs.dockPinned, null) })
            OrionRow("Show Desk Widgets rail",
                onClick = { prefs.updateShowWidgets(!prefs.showWidgets) },
                trailing = { OrionSwitch(prefs.showWidgets, null) })
        }

        SectionHeader("Assistant & Agents")
        ListCard {
            OrionRow("Ask Orion model", value = prefs.assistantProvider, divider = true, onClick = {
                launch?.invoke(WindowType.Agent, com.legion.orion.rebuild.workspace.DRIVE_ID, "Orion", false)
            })
            OrionRow("Manage Agent accounts & CLIs", onClick = {
                launch?.invoke(WindowType.Agent, com.legion.orion.rebuild.workspace.DRIVE_ID, null, false)
            })
        }

        SectionHeader("Git & Accounts")
        ListCard {
            val defaultGit = state.gitAccounts.firstOrNull { it.isDefault } ?: state.gitAccounts.firstOrNull()
            OrionRow(
                title = "Git accounts & sign-in",
                value = if (state.gitAccounts.isEmpty()) "Add account" else "${state.gitAccounts.size} configured",
                divider = defaultGit != null,
                onClick = { showGitAccounts = true },
            )
            if (defaultGit != null) {
                OrionRow("Default identity", value = defaultGit.commitAuthor)
            }
        }

        SectionHeader("Orion Drive & Storage")
        ListCard {
            OrionRow("Drive root path", value = "~/ (/root)", divider = true, onClick = {
                launch?.invoke(WindowType.Files, com.legion.orion.rebuild.workspace.DRIVE_ID, null, false)
            })
            OrionRow("Free storage", value = telemetry.freeStorageGb, divider = true)
            OrionRow("Memory", value = "${telemetry.usedRamGb} / ${telemetry.totalRamGb}")
        }

        SectionHeader("Battery and background")
        ListCard {
            OrionRow("Keep CPU awake during work", onClick = { store.setKeepCpuAwake(!shell.keepCpuAwake) },
                trailing = { OrionSwitch(shell.keepCpuAwake, null) })
            if (shell.keepCpuAwake) {
                OrionRow("Include terminal and VM sessions", onClick = { store.setKeepSessionsAwake(!shell.keepSessionsAwake) },
                    trailing = { OrionSwitch(shell.keepSessionsAwake, null) })
            }
            OrionRow("Notifications", onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            })
        }
        Text("Include sessions for long commands in Terminal or a CLI agent with the screen off. This can use battery even when the session is idle.",
            style = OrionType.secondary)
        ChildProcessSetupCard()
        BackgroundLimitsSettings()
        SectionHeader("Linux workspace")
        Text(state.setup, style = OrionType.body)
        if (state.setupFailed) PillButton("Retry setup", model::prepare, style = PillStyle.Primary)
        PillButton("Workspace setup status", { setupDetails = true })
        DesignGalleryEntry {}
    }
}

private val escapes = Regex("\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|[@-Z\\\\-_])")

/** Terminal transcripts without colour codes, cursor moves or carriage-return redraws. */
internal fun plainLog(raw: String): String = raw.replace(escapes, "").lineSequence()
    .map { line -> line.substringAfterLast('\r') }.joinToString("\n")
