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
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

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
        state.notice?.let { snackbar.showSnackbar(it, withDismissAction = true); model.notice(null) }
    }
    val launch: (WindowType, String?, String?, Boolean) -> Unit = { type, projectId, providerName, background ->
        val provider = Agent.entries.firstOrNull { it.name == providerName }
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
                CompositionLocalProvider(LocalWindowPosition provides position) {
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
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).padding(bottom = 74.dp))
    }
    if (creating) NewProjectDialog({ creating = false }) { name, starter, remote, initializeGit ->
        creating = false
        model.create(name, starter, remote, initializeGit)
    }
}

@Composable
private fun ToolWindow(window: ShellWindow, state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val canPin = maxWidth >= 680.dp && window.type in listOf(WindowType.Agent, WindowType.Files,
            WindowType.Editor, WindowType.Git, WindowType.Build) && window.projectId != null
        if (!canPin) {
            ToolBody(window, state, model, store)
        } else {
            val shell by store.state.collectAsStateWithLifecycle()
            val side = shell.windows.firstOrNull { it.id == window.ui["sideTerminal"] && it.open }
            val visible = side != null && window.ui["showSideTerminal"] == "true"
            Column(Modifier.fillMaxSize()) {
                TextButton(onClick = {
                    val target = side ?: store.windows.open(WindowType.Terminal, window.projectId, background = true)
                        .also { model.startShell(it) }
                    store.windows.saveUi(window.id, mapOf("sideTerminal" to target.id, "showSideTerminal" to (!visible).toString()))
                }) { Text(if (visible) "Hide side terminal" else "Show side terminal") }
                Row(Modifier.weight(1f)) {
                    Box(Modifier.weight(1f)) { ToolBody(window, state, model, store) }
                    if (visible) {
                        val terminal = state.sessions[side.id]?.terminal
                        if (terminal != null) {
                            CompositionLocalProvider(LocalWindowPosition provides remember(side.id) { WindowPosition(store, side.id) }) {
                                TerminalContent(terminal, Modifier.weight(1f))
                            }
                        }
                    }
                }
            }
        }
    }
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
        WindowType.Terminal -> TerminalPanel(current.terminal, { model.startShell(window) }, { model.startShell(window, true) })
        WindowType.Agent -> if (window.ui["provider"] == "Orion" && current.agent == null) {
            var entering by rememberSaveable { mutableStateOf(false) }
            if (entering) AgentsPanel(current, model) else Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Orion Agent", style = OrionType.largeTitle)
                Text("No model is connected.", style = OrionType.secondary)
                PillButton("Open agent tools", { entering = true })
            }
        } else AgentsPanel(current, model)
        WindowType.Files, WindowType.Editor -> FilesPanel(current, model)
        WindowType.Git -> GitPanel(current, model)
        WindowType.Build -> BuildPanel(current, model)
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
                trailing = { Switch(checked = shell.keepCpuAwake, onCheckedChange = null) })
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
