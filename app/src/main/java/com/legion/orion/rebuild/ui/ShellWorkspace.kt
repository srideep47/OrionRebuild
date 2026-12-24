package com.legion.orion.rebuild.ui

import kotlin.math.roundToInt
import android.content.Intent
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.runtime.LINUX_APP_ID
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.LocalProjectFrame
import com.legion.orion.rebuild.ui.shell.OrionDesktop
import com.legion.orion.rebuild.ui.shell.OrionScreenCapturer
import com.legion.orion.rebuild.ui.shell.AppGlyph
import com.legion.orion.rebuild.ui.shell.osApps
import com.legion.orion.rebuild.ui.shell.displayTitle
import com.legion.orion.rebuild.ui.shell.nameOf
import com.legion.orion.rebuild.ui.shell.TaskManagerWindow
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

internal val LocalActionWindow = compositionLocalOf<ShellWindow?> { null }
internal val LocalWindowActive = compositionLocalOf { true }
internal val LocalWindowRenderVisible = compositionLocalOf { true }

private val singleWindowTools = setOf(WindowType.Git, WindowType.Build, WindowType.Packages,
    WindowType.Settings, WindowType.Projects, WindowType.Vm, WindowType.Desktop, WindowType.TaskManager)

@Composable
fun Workspace(state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    var setupDismissed by rememberSaveable { mutableStateOf(false) }
    if (state.startup.showOnLaunch && !setupDismissed && (!state.ready || !state.startup.toolsReady)) {
        WorkspaceSetup(state, model::prepare) { setupDismissed = true }
        return
    }
    var suggestedName by rememberSaveable { mutableStateOf("") }
    var creating by rememberSaveable { mutableStateOf(false) }
    val snackbar = remember { SnackbarHostState() }
    val shell by store.state.collectAsStateWithLifecycle()
    val linuxApps by model.linuxApps.collectAsStateWithLifecycle()
    val pages = remember { PreviewPages() }
    var browser by remember { mutableStateOf<AgentBrowser?>(null) }
    val openPages = shell.windows.filter { it.open && it.type in listOf(WindowType.Preview, WindowType.Browser) }.map { it.id }.toSet()
    LaunchedEffect(openPages) { pages.retain(openPages) }
    val deskHost = androidx.compose.ui.platform.LocalContext.current as? com.legion.orion.rebuild.MainActivity
    DisposableEffect(pages, deskHost) {
        deskHost?.deskPage = pages::captureView
        val agentBrowser = deskHost?.let { AgentBrowser(it, store, pages) }
        browser = agentBrowser
        model.agentBrowser = agentBrowser
        val control = deskHost?.let { com.legion.orion.rebuild.ui.shell.AppControl(it, model, store) }
        model.appControl = control
        val releaseCapture = OrionScreenCapturer.registerWebViewLookup(pages::captureView)
        onDispose {
            deskHost?.deskPage = null
            agentBrowser?.close()
            if (model.agentBrowser === agentBrowser) model.agentBrowser = null
            if (model.appControl === control) model.appControl = null
            releaseCapture()
            pages.close()
        }
    }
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
    Box(Modifier.fillMaxSize()) {
        OrionDesktop(
            state = state,
            model = model,
            store = store,
            launch = launch,
            folders = model::driveFolders,
            openFolder = { rel -> model.openFolder(rel).id },
            linuxApps = linuxApps,
            openLinuxApp = model::openLinuxApp,
            onCreateProject = { suggestedName = it.orEmpty(); creating = true },
        ) { window, requestClose, openAssistant ->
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
                        window.type == WindowType.Projects -> ProjectLibrary(state, model, store, { suggestedName = ""; creating = true })
                        window.type == WindowType.Settings -> ShellSettings(state, model, store)
                        window.type == WindowType.TaskManager -> TaskManagerWindow(
                            shell = shell,
                            projects = state.projects,
                            onFocusWindow = { w -> store.windows.focus(w.id) },
                            onCloseWindow = requestClose,
                            onStopJob = { job -> store.jobs.stop(job.id) },
                        )
                        window.type == WindowType.Preview && DEMO_DIGEST in window.ui ->
                            key(window.ui[DEMO_SOURCE]) {
                                val project = state.projects.firstOrNull { it.id == window.projectId }
                                DemoPreview(project, window.ui.getValue(DEMO_DIGEST),
                                    dirty = project != null && hasDemoEdits(project.id, shell.windows, state.sessions),
                                    busy = state.demo != null) {
                                    if (project != null) model.demoWorkflow.review(DemoRequest.Resume, project.id)
                                    openAssistant()
                                }
                            }
                        window.type == WindowType.Browser || window.type == WindowType.Preview -> PreviewWindow(window, store, pages)
                        window.type == WindowType.Desktop && window.ui.containsKey(LINUX_APP_ID) -> {
                            val socket = state.sessions[window.id]?.graphicalSocket
                            if (socket != null) DesktopViewer(socket, Modifier.fillMaxSize(), window.title, resizeToView = true)
                            else Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                                if (shell.jobs.any { it.windowId == window.id && it.active }) Text("Opening ${window.title}…")
                                else PillButton("Open ${window.title}", { model.restartLinuxApp(window) })
                            }
                        }
                        window.projectId == null && window.type !in listOf(WindowType.Vm, WindowType.Desktop) ->
                            WithPendingDraft(window, model) { FolderPicker(window, state, model, store) }
                        state.projects.none { it.id == window.projectId } && window.type !in listOf(WindowType.Vm, WindowType.Desktop) ->
                            Setup(state, model::prepare)
                        else -> ToolWindow(window, state, model, store)
                    }
                }
            }
        }
        SnackbarHost(snackbar, Modifier.align(Alignment.BottomCenter).imePadding().padding(bottom = 84.dp)) { data ->
            OrionToast(data.visuals.message) { data.dismiss() }
        }
    }
    if (creating) NewProjectDialog({ creating = false }, suggestedName, state.gitAccounts, addAccount = { close ->
        AddEditGitAccountSheet(initial = null, model = model, onDismiss = close, onSaved = {
            model.saveGitAccount(it)
            close()
        })
    }) { name, starter, review, initializeGit ->
        creating = false
        model.create(name, starter, review, initializeGit)
    }
    browser?.let { BrowserAskSheet(it) }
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
    val showing = LocalWindowRenderVisible.current
    LaunchedEffect(state.ready, showing) {
        if (state.ready && showing) folders = withContext(Dispatchers.IO) { model.driveFolders() }
    }
    var name by rememberSaveable { mutableStateOf("") }
    val recent = state.projects.filter { it.id.startsWith("dir:") }.take(5)
    val otherFolders = folders.filterNot { path -> recent.any { it.id == "dir:$path" } }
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
                Text("Choose a workspace", style = OrionType.sheetTitle.copy(fontSize = 20.sp))
                Text("$label can read and edit files in this folder.", style = OrionType.secondary.copy(fontSize = 14.sp))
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
            ListCard {
                recent.forEachIndexed { idx, p ->
                    OrionRow(
                        p.name,
                        value = "~/" + p.id.removePrefix("dir:").substringBeforeLast('/', ""),
                        divider = idx < recent.lastIndex,
                        disclosure = true,
                        leading = { FolderMark() },
                        onClick = { pick(p) },
                    )
                }
            }
        }
        SectionHeader("Folders")
        ListCard {
            OrionRow("Orion", value = "Whole drive", divider = otherFolders.isNotEmpty(), disclosure = true, leading = { FolderMark() }, onClick = { pick(model.openFolder("")) })
            otherFolders.forEachIndexed { idx, rel ->
                OrionRow(
                    rel.substringAfterLast('/'),
                    value = rel.substringBeforeLast('/', "").takeIf { it.isNotEmpty() }?.let { "~/$it" },
                    divider = idx < otherFolders.lastIndex,
                    disclosure = true,
                    leading = { FolderMark() },
                    onClick = { pick(model.openFolder(rel)) },
                )
            }
        }
        if (older.isNotEmpty()) {
            SectionHeader("Earlier projects")
            ListCard {
                older.forEachIndexed { idx, p ->
                    OrionRow(p.name, divider = idx < older.lastIndex, disclosure = true, leading = { FolderMark() }, onClick = { pick(p) })
                }
            }
        }
    }
}

@Composable
private fun FolderMark() = Icon(OrionIcons.Folder, null, Modifier.size(26.dp), tint = OrionColors.accentText)

@Composable
private fun ToolWindow(window: ShellWindow, state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    ToolBody(window, state, model, store)
}

// Ask Orion opens vendor chats before a folder and explicit view mode have been chosen.
internal fun ShellWindow.showPendingDraft() = type == WindowType.Agent &&
    (ui["view"] == "chat" || (projectId == null && ui[ASK_ORION] == "1" && ui["view"] == null))

@Composable
private fun WithPendingDraft(window: ShellWindow, model: WorkspaceViewModel, content: @Composable () -> Unit) {
    if (!window.showPendingDraft()) {
        content()
        return
    }
    val draftState = remember(window.id) { model.agentDraft(window.id) }
    val draft: String by draftState
    var reading by rememberSaveable(window.id) { mutableStateOf(false) }
    Column(Modifier.fillMaxSize().navigationBarsPadding()) {
        Box(Modifier.weight(1f).fillMaxWidth()) {
            if (reading) SavedAgentWindow(window, model, draft) else content()
        }
        DraftSaveNotice(draftState)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
            verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                if (!reading && draft.isNotBlank()) UnsentDraft(draft, compact = true)
                else Text(if (reading) "Read only" else "Available offline", style = OrionType.secondary)
            }
            PillButton(when {
                !reading -> "Saved chat"
                window.projectId == null -> "Back to folders"
                else -> "Back to setup"
            }, { reading = !reading })
        }
    }
}

@Composable
internal fun ColumnScope.UnsentDraft(draft: String, compact: Boolean) {
    Column(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 820.dp).fillMaxWidth()
        .padding(horizontal = 14.dp, vertical = 6.dp)) {
        Text("Unsent draft", style = OrionType.secondary)
        Text(draft, style = OrionType.body, maxLines = if (compact) 1 else 3, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ToolBody(window: ShellWindow, state: WorkspaceUiState, model: WorkspaceViewModel, store: ShellStore) {
    // The HTTP client and saved conversations are Android-native. Gate Linux tools independently.
    val nativeChat = window.type == WindowType.Agent && window.ui["provider"] == "Orion" &&
        state.sessions[window.id]?.agent == null
    if (!state.ready && !nativeChat && window.type in listOf(WindowType.Git, WindowType.Packages, WindowType.Agent)) {
        WithPendingDraft(window, model) { Setup(state, model::prepare) }
        return
    }
    val current = state.sessions[window.id] ?: ProjectState()
    val close = { store.windows.close(window.id); Unit }
    val provider = if (window.type == WindowType.Agent) Agent.entries.firstOrNull { it.name == window.ui["provider"] } else null
    if (provider != null && (window.ui["view"] == "chat" || window.ui["agentSetupPending"] == "1")) {
        val step = state.startup.agent(provider)
        if (step.phase != SetupPhase.Ready) {
            androidx.compose.foundation.layout.Column {
                ToolHeader(provider.label.removeSuffix(" CLI"), state.projects.nameOf(window.projectId))
                WithPendingDraft(window, model) {
                    AgentSetupProgress(provider, step, if (state.startup.running) null else model::prepare)
                }
            }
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
        WindowType.Agent -> if (window.isRetiredAgent) {
            SavedAgentWindow(window, model)
        } else if (window.ui["provider"] == "Orion" && current.agent == null) {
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
private fun SavedAgentWindow(window: ShellWindow, model: WorkspaceViewModel, draft: String = "") {
    val provider = window.ui["provider"]
    val label = Agent.entries.firstOrNull { it.name == provider }?.label ?: provider ?: "Assistant"
    var transcript by remember(window.id, provider) { mutableStateOf<List<ChatItem>?>(null) }
    LaunchedEffect(window.id, provider) { transcript = model.savedChat(window.id) }
    key(window.id, provider) { SavedChatReader(label, window.isRetiredAgent, draft, transcript) }
}

internal fun List<ChatItem>.savedMessages(term: String): List<ChatItem> = filter {
    val text = it.messageText() ?: return@filter false
    term.isEmpty() || text.contains(term, ignoreCase = true)
}

@Composable
internal fun SavedChatReader(label: String, archived: Boolean, draft: String, transcript: List<ChatItem>?) {
    val all = remember(transcript) { transcript?.savedMessages("").orEmpty() }
    var query by remember { mutableStateOf("") }
    var searching by remember { mutableStateOf(false) }
    var expanded by remember { mutableStateOf(false) }
    val term = query.trim()
    val list = androidx.compose.foundation.lazy.rememberLazyListState()
    val scope = rememberCoroutineScope()
    var matches by remember(all, term) { mutableStateOf(if (term.isEmpty()) all else null) }
    LaunchedEffect(all, term) {
        if (term.isNotEmpty()) {
            kotlinx.coroutines.delay(140)
            matches = withContext(Dispatchers.Default) { all.savedMessages(term) }
        }
        list.scrollToItem(0)
    }
    val messages = matches.orEmpty()
    val showDraft = term.isEmpty() && draft.isNotBlank()
    val unavailable = transcript?.firstOrNull { it is ChatNotice && it.key == "transcript-unavailable" } as? ChatNotice
    Column(Modifier.fillMaxSize().padding(horizontal = 12.dp)) {
        if (searching) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                OrionField(query, { query = it.take(160) }, "Search saved messages", Modifier.weight(1f))
                PillButton("Done", { query = ""; searching = false })
            }
        } else if (all.isNotEmpty()) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(label, Modifier.weight(1f), style = OrionType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                PillButton("Find", { searching = true })
                val atStart by remember { derivedStateOf { !list.canScrollBackward } }
                PillButton(if (atStart) "Latest" else "Top", {
                    val index = if (atStart) all.size + (if (showDraft) 1 else 0) else 0
                    scope.launch { list.scrollToItem(index) }
                })
            }
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            item {
                Text(when {
                    matches == null -> "Searching…"
                    term.isNotEmpty() -> if (messages.isEmpty()) "No matching messages" else "Matches · ${messages.size}"
                    archived -> "Archived conversation"
                    else -> "Saved chat · $label"
                }, style = OrionType.rowTitle)
            }
            if (showDraft) item {
                Column {
                    val long = remember(draft) { draft.length > 300 || draft.count { it == '\n' } >= 4 }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Unsent draft", Modifier.weight(1f), style = OrionType.secondary)
                        if (long) PillButton(if (expanded) "Collapse draft" else "Show full draft", { expanded = !expanded })
                    }
                    SelectionContainer {
                        Text(draft, style = OrionType.body, maxLines = if (long && !expanded) 4 else Int.MAX_VALUE,
                            overflow = TextOverflow.Ellipsis)
                    }
                }
            }
            when {
                unavailable != null -> item { Text(unavailable.text, style = OrionType.secondary) }
                transcript == null -> item { Text("Loading saved messages…", style = OrionType.secondary) }
                all.isEmpty() -> item { Text("No saved messages", style = OrionType.secondary) }
            }
            items(messages, key = { it.key }) { item ->
                ListCard {
                    Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
                        Text(if (item is UserMessage) "You" else label, style = OrionType.rowTitle)
                        SelectionContainer { Text(item.messageText().orEmpty(), style = OrionType.body) }
                    }
                }
            }
        }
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
                        val failedSetup = Agent.entries.firstOrNull { it.name == job.details["provider"] }
                            ?.takeIf { job.details["setup"] == "true" && job.state in setOf(OrionJobState.Failed, OrionJobState.Interrupted) }
                        if (failedSetup != null) PillButton("Try again", { model.installAgent(failedSetup) }, style = PillStyle.Primary)
                        else PillButton("Continue", back, style = PillStyle.Primary)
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
        item { ProjectBackupActions(state, model) }
        if (state.creating) item { OrionLinearProgress(modifier = Modifier.fillMaxWidth()) }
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
        state.selected?.takeUnless { it.id == DRIVE_ID }?.let { p -> item { PillButton("Export source · " + p.name, { exportId = p.id; export.launch(p.name.replace('/', '-') + ".zip") }) } }
        item { DesignGalleryEntry {} }
    }
}

@Composable
private fun OrionAgentConfigView(model: WorkspaceViewModel, window: ShellWindow, state: ProjectState, store: ShellStore) {
    val prefs = com.legion.orion.rebuild.ui.shell.LocalDesktopPrefs.current
        ?: com.legion.orion.rebuild.ui.shell.rememberDesktopPrefs()
    val saved = prefs.customAgent
    val revision = prefs.connectionRevision
    var editingRevision by rememberSaveable(window.id) { mutableStateOf(revision) }
    val changed = editingRevision != revision
    var endpoint by rememberSaveable(window.id) { mutableStateOf(saved.endpoint) }
    var modelId by rememberSaveable(window.id) { mutableStateOf(saved.model) }
    val scope = rememberCoroutineScope()
    var saving by remember { mutableStateOf(false) }
    var apiKey by remember(window.id, prefs.keyState, editingRevision) {
        mutableStateOf(if (!changed && endpoint.trim() == saved.endpoint) saved.apiKey else "")
    }
    var temperature by rememberSaveable(window.id) { mutableStateOf(saved.temperature) }
    var showTools by rememberSaveable(window.id) { mutableStateOf(false) }
    var showPlugins by rememberSaveable(window.id) { mutableStateOf(false) }

    if (LocalWindowActive.current && showPlugins) {
        val workspace by model.state.collectAsStateWithLifecycle()
        AgentPluginsSheet(window.projectId, workspace.projects.nameOf(window.projectId), model) { showPlugins = false }
    }

    var configure by rememberSaveable(window.id) { mutableStateOf(!saved.configured) }
    if (showTools) {
        Column(Modifier.fillMaxSize()) {
            TextButton({ showTools = false }) { Text("‹  Back to Orion Agent") }
            val workspace by model.state.collectAsStateWithLifecycle()
            Box(Modifier.weight(1f)) {
                if (workspace.ready) AgentsWindow(state, model, store, window)
                else Setup(workspace, model::prepare)
            }
        }
        return
    }
    val selectedProject = window.ui["customProject"]?.takeIf { it.isNotEmpty() }
    if (saved.configured && !configure) {
        CustomModelPanel(window.id, prefs, model,
            selected = selectedProject, select = { store.windows.saveUi(window.id, mapOf("customProject" to it.orEmpty())) },
            settings = { configure = true }, accounts = { showTools = true })
        return
    }
    Column(
        Modifier.fillMaxSize().verticalScroll(windowScrollState("orion_agent:" + window.id)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            com.legion.orion.rebuild.ui.shell.AssistantOrb(42)
            Column(Modifier.weight(1f)) {
                Text(if (saved.configured) "Model settings" else "Connect a model", style = OrionType.sheetTitle)
                Text("Use an OpenAI-compatible service or a server on this phone.", style = OrionType.secondary)
            }
        }
        if (!saved.configured) {
            val stagedDraft = remember(window.id) { model.agentDraft(window.id) }
            val staged: String by stagedDraft
            DraftSaveNotice(stagedDraft)
            if (staged.isNotBlank()) {
                var showing by remember(window.id) { mutableStateOf(false) }
                ListCard {
                    Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text("Unsent draft", style = OrionType.rowTitle)
                        Text("After setup, review the saved draft and choose Move draft when the chat composer is empty.",
                            style = OrionType.secondary)
                        if (showing) SelectionContainer {
                            Text(staged, Modifier.heightIn(max = 180.dp).verticalScroll(rememberScrollState()), style = OrionType.body)
                        }
                        PillButton(if (showing) "Hide draft" else "Preview draft", { showing = !showing })
                    }
                }
            }
        }
        if (saved.configured) {
            PillButton("Back to chat", {
                editingRevision = revision
                endpoint = saved.endpoint
                modelId = saved.model
                apiKey = saved.apiKey
                temperature = saved.temperature
                configure = false
            }, enabled = !saving)
        } else {
            SegmentedControl(listOf("Custom API", "CLI & Accounts"), 0, { if (it == 1) showTools = true },
                trackColor = OrionColors.surface2, segmentHeight = 38.dp)
        }
        SectionHeader("Connection presets")
        val presets = listOf(
                Triple("OpenAI", "https://api.openai.com/v1", "gpt-4.1"),
                Triple("Ollama", "http://127.0.0.1:11434/v1", "qwen2.5-coder:7b"),
                Triple("OpenRouter", "https://openrouter.ai/api/v1", "anthropic/claude-sonnet-4"),
                Triple("LM Studio", "http://127.0.0.1:1234/v1", "local-model"),
                Triple("Groq", "https://api.groq.com/openai/v1", "llama-3.3-70b-versatile"),
                Triple("Custom", "", ""),
            )
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            presets.chunked(2).forEach { pair ->
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    pair.forEach { (label, url, starterModel) ->
                        val chosen = if (url.isEmpty()) endpoint.isNotEmpty() && presets.none { it.second == endpoint }
                            else endpoint == url
                        Surface(
                            onClick = {
                                if (endpoint != url) apiKey = ""
                                endpoint = url
                                modelId = starterModel
                            },
                            modifier = Modifier.weight(1f),
                            shape = androidx.compose.foundation.shape.RoundedCornerShape(14.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp,
                                if (chosen) OrionColors.accentText else OrionColors.surface3),
                            color = if (chosen) OrionColors.accentTint else OrionColors.surface1,
                        ) {
                            Row(Modifier.heightIn(min = 46.dp).padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Icon(when {
                                    chosen -> OrionIcons.Check
                                    url.startsWith("http://127.") -> OrionIcons.Terminal
                                    url.isBlank() -> OrionIcons.Add
                                    else -> OrionIcons.Browser
                                }, null, Modifier.size(17.dp),
                                    tint = if (chosen) OrionColors.accentText else OrionColors.secondaryLabel)
                                Text(label, style = OrionType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            }
                        }
                    }
                }
            }
        }
        if (changed) {
            Text("The saved connection changed. Reload it before saving. Reload replaces your edits.",
                style = OrionType.secondary)
            PillButton("Reload connection", {
                endpoint = saved.endpoint
                modelId = saved.model
                temperature = saved.temperature
                editingRevision = revision
                apiKey = saved.apiKey
            }, enabled = !saving)
        }
        SectionHeader("Connection details")
        ListCard {
            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("API base URL", style = OrionType.secondary)
                OrionField(endpoint, { if (endpoint != it) apiKey = ""; endpoint = it }, "https://example.com/v1", mono = true, keyboard = CodeKeyboard)
                Text("Model ID", style = OrionType.secondary)
                OrionField(modelId, { modelId = it }, "Enter a model name", mono = true, keyboard = CodeKeyboard)
                if (prefs.keyState == "ready") {
                    Text("API key", style = OrionType.secondary)
                    OrionField(apiKey, { apiKey = it }, "Optional · encrypted on device", password = true)
                } else Text(if (prefs.keyState == "locked") "Unable to unlock credentials. Reopen Orion to retry." else "Unlocking credentials…")
                Text("Temperature · 0 to 2", style = OrionType.secondary)
                OrionField(temperature, { temperature = it }, "Temperature (0.2)", mono = true, keyboard = CodeKeyboard)
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton(
                        if (saving) "Saving…" else "Save and open chat",
                        {
                            if (model.customModelBusy()) {
                                model.notice("Wait for the current model response or stop it before changing settings.")
                                return@PillButton
                            }
                            if (runCatching { CustomModelClient.endpoint(endpoint) }.isFailure) {
                                model.notice("Enter an HTTPS or localhost API base URL without query parameters.")
                                return@PillButton
                            }
                            if (changed || saving) {
                                return@PillButton
                            }
                            val next = com.legion.orion.rebuild.ui.shell.CustomAgentConfig(
                                endpoint.trim(), modelId.trim(), apiKey, temperature.trim())
                            saving = true
                            scope.launch {
                                try {
                                    if (prefs.saveCustomAgent(next, revision)) {
                                        editingRevision = revision + 1
                                        configure = false
                                    } else model.notice("Connection changed. Review the current settings.")
                                } catch (error: Exception) {
                                    if (error is kotlinx.coroutines.CancellationException) throw error
                                    model.notice(if (error is com.legion.orion.rebuild.ui.shell.ConnectionInUse) error.message else "Could not save the encrypted configuration.")
                                } finally {
                                    saving = false
                                }
                            }
                        },
                        style = PillStyle.Primary,
                        modifier = Modifier.fillMaxWidth(),
                        enabled = !saving && !changed && prefs.keyState == "ready" && endpoint.isNotBlank() && modelId.isNotBlank() &&
                            (temperature.isBlank() || (temperature.toDoubleOrNull() ?: -1.0) in 0.0..2.0),
                    )
                    if (saved.configured) {
                        PillButton("Use for Ask Orion", {
                            scope.launch {
                                if (prefs.updateAssistantProvider("Orion")) model.notice("Ask Orion will use ${saved.model}")
                                else model.notice("Could not switch providers. Check your selection.")
                            }
                        }, style = PillStyle.Tinted)
                    }
                }
            }
        }
        if (saved.configured) {
            ForgetConnectionAction(revision, saved.model, !saving && !changed && prefs.keyState == "ready") { reviewed ->
                if (model.customModelBusy()) {
                    model.notice("Stop the active model request first.")
                } else if (!saving) {
                    saving = true
                    scope.launch {
                        try {
                            val empty = com.legion.orion.rebuild.ui.shell.CustomAgentConfig()
                            if (prefs.saveCustomAgent(empty, reviewed)) {
                                editingRevision = reviewed + 1
                                endpoint = ""
                                modelId = ""
                                apiKey = ""
                                temperature = "0.2"
                            } else model.notice("Connection changed. Nothing was removed.")
                        } catch (error: Exception) {
                            if (error is kotlinx.coroutines.CancellationException) throw error
                            model.notice(if (error is com.legion.orion.rebuild.ui.shell.ConnectionInUse) error.message else "Could not remove model settings.")
                        } finally { saving = false }
                    }
                }
            }
        }
        SectionHeader("Capabilities & Environment")
        ListCard {
            OrionRow("Project tools", value = "Choose in chat", divider = true)
            OrionRow("Tool permissions", value = "Review each action", divider = true)
            OrionRow("Plugins", divider = true, disclosure = true, onClick = { showPlugins = true })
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
    var choosingProvider by rememberSaveable { mutableStateOf(false) }
    val showing = LocalWindowRenderVisible.current
    if (!showing) LaunchedEffect(Unit) { choosingProvider = false }
    if (showing && choosingProvider) OrionSheet("Ask Orion provider", { choosingProvider = false }) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) {
            com.legion.orion.rebuild.ui.shell.AssistantProviderList(model, prefs) { choosingProvider = false }
        }
    }
    var setupDetails by rememberSaveable { mutableStateOf(false) }
    var showGitAccounts by rememberSaveable { mutableStateOf(false) }
    if (!showing) LaunchedEffect(Unit) { showGitAccounts = false; setupDetails = false }
    if (showing && showGitAccounts) {
        GitAccountsManagerSheet(
            state = state,
            model = model,
            projectId = state.selected?.id,
            onDismiss = { showGitAccounts = false },
        )
    }
    if (showing && setupDetails) OrionSheet("Workspace setup", { setupDetails = false }) {
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            WorkspaceSetupSteps(state)
            if (!state.startup.running && (!state.ready || !state.startup.toolsReady)) {
                PillButton("Retry setup", model::prepare, style = PillStyle.Primary)
            }
        }
    }

    val scroll = windowScrollState("settings")
    val anchors = remember { mutableStateListOf(0, Int.MAX_VALUE, Int.MAX_VALUE) }
    fun anchor(index: Int) = Modifier.onPlaced {
        val y = it.positionInParent().y.toInt().coerceAtLeast(0)
        if (anchors[index] != y) anchors[index] = y
    }
    Column(Modifier.fillMaxSize()) {
        SettingsNavigation(scroll, anchors)
        Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(scroll).padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            SectionHeader("Display")
            com.legion.orion.rebuild.ui.shell.MonitorRows(Modifier, OrionColors.surface1) {}
            ListCard {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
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
                }
                Box {
                    var choosing by remember { mutableStateOf(false) }
                    fun label(scale: Float) = "${(scale * 100).roundToInt()}%"
                    OrionRow("Size of everything", value = label(prefs.deskScale), divider = true, disclosure = true,
                        onClick = { choosing = true })
                    if (choosing) Box(Modifier.align(Alignment.CenterEnd)) {
                        OrionContextMenu(listOf(.85f, 1f, 1.15f, 1.25f, 1.5f, 1.75f).map { scale ->
                            OrionMenuAction(label(scale), { prefs.updateDeskScale(scale) },
                                checked = kotlin.math.abs(prefs.deskScale - scale) < .04f)
                        }, { choosing = false })
                    }
                }
                var shortcuts by remember { mutableStateOf(false) }
                OrionRow("Keyboard shortcuts", divider = true, disclosure = true, onClick = { shortcuts = true })
                if (shortcuts) com.legion.orion.rebuild.ui.shell.ShortcutsSheet { shortcuts = false }
                OrionRow("Pin desktop dock", divider = true,
                    onClick = { prefs.updateDockPinned(!prefs.dockPinned) },
                    trailing = { OrionSwitch(prefs.dockPinned, null) })
                OrionRow("Show desktop widgets",
                    onClick = { prefs.updateShowWidgets(!prefs.showWidgets) },
                    trailing = { OrionSwitch(prefs.showWidgets, null) })
            }

            SectionHeader("Orion Agent", anchor(1))
            ListCard {
                var control by remember { mutableStateOf(com.legion.orion.rebuild.ui.shell.OwnerAccess.enabled(context)) }
                var aware by remember { mutableStateOf(com.legion.orion.rebuild.ui.shell.OwnerAccess.aware(context)) }
                OrionRow("Full control of Orion", subtitle = "Opens apps, runs commands and gives work to agents by itself",
                    divider = control, onClick = {
                        control = !control
                        com.legion.orion.rebuild.ui.shell.OwnerAccess.set(context, control)
                        aware = com.legion.orion.rebuild.ui.shell.OwnerAccess.aware(context)
                    }, trailing = { OrionSwitch(control, null) })
                val phoneOn = com.legion.orion.rebuild.device.rememberPhoneControlOn()
                var phoneSheet by remember { mutableStateOf(false) }
                if (control) OrionRow("Use other apps", subtitle = "Opens, reads and taps in apps you allow", value = if (phoneOn) "On" else "Off",
                    divider = true, disclosure = true, onClick = { phoneSheet = true })
                if (phoneSheet) com.legion.orion.rebuild.device.PhoneControlSheet(model.phone, phoneOn) { phoneSheet = false }
                if (control) OrionRow("Speak up about work", subtitle = "Tells you in a call when a job ends or needs you",
                    onClick = {
                        aware = !aware
                        com.legion.orion.rebuild.ui.shell.OwnerAccess.setAware(context, aware)
                    }, trailing = { OrionSwitch(aware, null) })
            }

            SectionHeader("AI and accounts")
            ListCard {
                val provider = Agent.entries.firstOrNull { it.name == prefs.assistantProvider }?.label ?: "Orion Agent"
                OrionRow("Ask Orion provider", value = provider, divider = true, disclosure = true,
                    onClick = { choosingProvider = true })
                OrionRow("Custom model connection", divider = true, disclosure = true, onClick = {
                    launch?.invoke(WindowType.Agent, DRIVE_ID, "Orion", false)
                })
                OrionRow("Agent accounts and tools", divider = true, disclosure = true, onClick = {
                    launch?.invoke(WindowType.Agent, DRIVE_ID, null, false)
                })
                val defaultGit = state.gitAccounts.firstOrNull { it.isDefault } ?: state.gitAccounts.firstOrNull()
                OrionRow(
                    title = "Git accounts", disclosure = true,
                    value = if (state.gitAccounts.isEmpty()) "Add account" else "${state.gitAccounts.size} configured",
                    divider = defaultGit != null,
                    onClick = { showGitAccounts = true },
                )
                if (defaultGit != null) {
                    OrionRow("Default identity", value = defaultGit.commitAuthor)
                }
            }

            SectionHeader("Storage and memory", anchor(2))
            ListCard {
                OrionRow("Orion drive", value = "/root", disclosure = true, divider = true, onClick = {
                    launch?.invoke(WindowType.Files, com.legion.orion.rebuild.workspace.DRIVE_ID, null, false)
                })
                SettingsReadings()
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
}

@Composable
private fun SettingsReadings() {
    val resources = com.legion.orion.rebuild.ui.shell.LocalDesktopReadings.current.resources
    val telemetry = if (LocalWindowRenderVisible.current) resources.collectAsStateWithLifecycle().value else remember(resources) { resources.replayCache.singleOrNull() }
    OrionRow("Free storage", value = telemetry?.freeStorageGb ?: "…", divider = true)
    OrionRow("Memory", value = "${telemetry?.usedRamGb ?: "…"} / ${telemetry?.totalRamGb ?: "…"}")
}

@Composable
private fun SettingsNavigation(scroll: androidx.compose.foundation.ScrollState, anchors: List<Int>) {
    val scope = rememberCoroutineScope()
    val selected by remember(scroll, anchors) {
        derivedStateOf {
            anchors.indexOfLast { scroll.value >= it.coerceAtMost(scroll.maxValue) }.coerceAtLeast(0)
        }
    }
    BoxWithConstraints(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 4.dp)) {
        val labels = if (maxWidth < 270.dp) listOf("View", "AI", "System")
            else listOf("Display", "Orion & AI", "System")
        SegmentedControl(labels, selected, { index ->
            scope.launch { scroll.animateScrollTo(anchors[index].coerceAtMost(scroll.maxValue)) }
        }, segmentHeight = 34.dp)
    }
}

private val escapes = Regex("\u001B(?:\\[[0-?]*[ -/]*[@-~]|\\][^\u0007\u001B]*(?:\u0007|\u001B\\\\)|[@-Z\\\\-_])")

/** Terminal transcripts without colour codes, cursor moves or carriage-return redraws. */
internal fun plainLog(raw: String): String = raw.replace(escapes, "").lineSequence()
    .map { line -> line.substringAfterLast('\r') }.joinToString("\n")

@Composable
internal fun ForgetConnectionAction(revision: Long, model: String, enabled: Boolean, forget: (Long) -> Unit) {
    val active = LocalWindowActive.current
    var pending by remember(revision, enabled, active) { mutableStateOf<Any?>(null) }
    DisposableEffect(revision, enabled, active) { onDispose { pending = null } }
    PillButton("Forget model settings", { pending = Any() }, enabled = enabled)
    if (active && enabled) pending?.let { request ->
        ForgetConnectionSheet(dismiss = { if (pending === request) pending = null }, confirm = {
            if (pending === request) {
                pending = null
                forget(revision)
            }
        }, model = model)
    }
}

@Composable
internal fun ForgetConnectionSheet(dismiss: () -> Unit, confirm: () -> Unit, model: String = "") {
    OrionSheet("Forget this connection?", dismiss) {
        val target = model.ifBlank { "the saved model" }
        Text("Remove $target, its endpoint and key? Local conversation history is kept.",
            Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
            TextButton(dismiss) { Text("Cancel") }
            TextButton(confirm) { Text("Forget", color = OrionColors.failedText) }
        }
    }
}
