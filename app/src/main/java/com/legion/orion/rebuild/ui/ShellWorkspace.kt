package com.legion.orion.rebuild.ui

import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.LocalProjectFrame
import com.legion.orion.rebuild.ui.shell.OrionDesktop
import com.legion.orion.rebuild.ui.shell.AppGlyph
import com.legion.orion.rebuild.ui.shell.osApps
import com.legion.orion.rebuild.ui.shell.displayTitle
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

internal val LocalActionWindow = staticCompositionLocalOf<ShellWindow?> { null }
internal val LocalWindowActive = compositionLocalOf { true }

private val singleWindowTools = setOf(WindowType.Git, WindowType.Build, WindowType.Packages,
    WindowType.Settings, WindowType.Projects, WindowType.Vm, WindowType.Desktop)

@Composable
fun Workspace(state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    var creating by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val shell by store.state.collectAsStateWithLifecycle()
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
        OrionDesktop(state, store, launch, model::restartJob, model::driveFolders, { rel -> model.openFolder(rel).id }) { window ->
            key(window.id) {
                val position = remember(window.id) { WindowPosition(store, window.id) }
                val nav = WindowNav(window.displayTitle) { store.windows.requestOverview() }
                val focused = shell.activeId == window.id
                CompositionLocalProvider(LocalWindowPosition provides position, LocalWindowNav provides nav,
                    LocalActionWindow provides window, LocalWindowActive provides focused) {
                    LaunchedEffect(window.id, state.ready, focused) {
                        if (focused) model.focusWindow(window, startTerminal = state.ready)
                        else model.prepareWindow(window, startTerminal = state.ready)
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
                        window.type == WindowType.Browser || window.type == WindowType.Preview -> PreviewWindow(window, store, pages)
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
    when (window.type) {
        WindowType.Terminal -> TerminalWindow(current.terminal, { model.startShell(window) }, { model.startShell(window, true) })
        WindowType.Agent -> if (window.ui["view"] == "chat" && Agent.entries.any { it.name == window.ui["provider"] }) {
            AgentChatWindow(window, Agent.valueOf(window.ui.getValue("provider")), model, state.projects)
        } else if (window.ui["provider"] == "Orion" && current.agent == null) {
            var entering by rememberSaveable { mutableStateOf(false) }
            if (entering) AgentsWindow(current, model, store, window) else Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Orion Agent", style = OrionType.largeTitle)
                Text("No model is connected.", style = OrionType.secondary)
                PillButton("Open agent tools", { entering = true })
            }
        } else AgentsWindow(current, model, store, window)
        WindowType.Files, WindowType.Editor -> FilesWindow(current, model, state.projects, window.projectId)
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
private fun ShellSettings(state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    val shell by store.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    Column(Modifier.fillMaxSize().verticalScroll(windowScrollState("settings")).padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Settings", style = OrionType.largeTitle)
        SectionHeader("Battery and background")
        ListCard {
            OrionRow("Keep CPU awake during jobs", onClick = { store.setKeepCpuAwake(!shell.keepCpuAwake) },
                trailing = { OrionSwitch(shell.keepCpuAwake, null) })
            OrionRow("Notifications", onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            })
        }
        Text("Keeping the CPU awake lets jobs run while the screen is off and uses more battery. Android can still end Orion.", style = OrionType.secondary)
        BackgroundLimitsSettings()
        SectionHeader("Linux workspace")
        Text(state.setup, style = OrionType.body)
        if (state.setupFailed) PillButton("Retry setup", model::prepare)
        DesignGalleryEntry {}
    }
}

private val escapes = Regex("\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|[@-Z\\\\-_])")

/** Terminal transcripts without colour codes, cursor moves or carriage-return redraws. */
internal fun plainLog(raw: String): String = raw.replace(escapes, "").lineSequence()
    .map { line -> line.substringAfterLast('\r') }.joinToString("\n")
