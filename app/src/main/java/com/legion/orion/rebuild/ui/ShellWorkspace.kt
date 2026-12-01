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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.OrionShell
import com.legion.orion.rebuild.ui.shell.displayTitle
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

private val singleWindowTools = setOf(WindowType.Files, WindowType.Git, WindowType.Build, WindowType.Packages,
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
        if (provider != null) model.startAgent(window, provider)
        else if (background && type == WindowType.Terminal) model.startShell(window)
    }
    Box(Modifier.fillMaxSize().imePadding()) {
        OrionShell(state, store, launch, { creating = true }, model::restartJob, model::jobLog) { window ->
            key(window.id) {
                val position = remember(window.id) { WindowPosition(store, window.id) }
                val nav = WindowNav(window.displayTitle) { store.windows.requestOverview() }
                CompositionLocalProvider(LocalWindowPosition provides position, LocalWindowNav provides nav) {
                    LaunchedEffect(window.id, state.ready, state.focusedWindowId == null) {
                        model.focusWindow(window, startTerminal = state.ready)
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
                        window.projectId == null && window.type !in listOf(WindowType.Vm, WindowType.Desktop) -> {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                                Text("Choose a project", style = OrionType.sheetTitle)
                                PillButton("Projects", { store.windows.open(WindowType.Projects, null) })
                                PillButton("New project", { creating = true })
                            }
                        }
                        state.focusedWindowId == window.id -> ToolWindow(window, state, model, store)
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
        WindowType.Agent -> if (window.ui["view"] == "chat" && Agent.entries.any { it.name == window.ui["provider"] && it.acpCommand != null }) {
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
        WindowType.Packages -> PackagesPanel(current.tools, model::packageCommand, close)
        WindowType.Vm, WindowType.Desktop -> VmPanel(state, model, window.type == WindowType.Desktop, close)
        else -> Unit
    }
}

@Composable
private fun JobOutput(job: ShellJob, model: WorkspaceViewModel, back: () -> Unit) {
    var log by remember(job.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(job.id, job.updatedAt) {
        log = withContext(Dispatchers.IO) { model.jobLog(job) }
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
        SectionHeader("Linux workspace")
        Text(state.setup, style = OrionType.body)
        if (state.setupFailed) PillButton("Retry setup", model::prepare)
        DesignGalleryEntry {}
    }
}
