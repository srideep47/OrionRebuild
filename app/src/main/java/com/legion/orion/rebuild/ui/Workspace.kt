package com.legion.orion.rebuild.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.legion.orion.rebuild.R
import com.legion.orion.rebuild.runtime.VmGuest
import com.legion.orion.rebuild.workspace.ProjectCommands
import com.legion.orion.rebuild.workspace.Starter
import com.legion.orion.terminal.TerminalSession
import com.legion.orion.terminal.TerminalView

@Composable
fun Workspace(state: WorkspaceUiState, model: WorkspaceViewModel) {
    var library by remember { mutableStateOf(false) }
    var newProject by remember { mutableStateOf(false) }
    var packages by remember { mutableStateOf(false) }
    var vm by remember { mutableStateOf(false) }
    var terminalPinned by rememberSaveable { mutableStateOf(false) }
    val importProject = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) {
        if (it != null) model.importProject(it)
    }
    val exportProject = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/zip")) {
        if (it != null) model.exportProject(it)
    }
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(state.notice) {
        state.notice?.let {
            snackbar.showSnackbar(it, withDismissAction = true)
            model.notice(null)
        }
    }
    val keyboardOpen = WindowInsets.ime.getBottom(LocalDensity.current) > 0
    val project = state.selected
    val width = LocalConfiguration.current.screenWidthDp
    val expanded = width >= 640
    val showDock = state.ready && project != null
    val canPinTerminal = width >= 680 && showDock && state.current.panel != Panel.Terminal
    val showPinnedTerminal = canPinTerminal && terminalPinned
    LaunchedEffect(project?.id, showPinnedTerminal) {
        if (showPinnedTerminal) model.ensureShell()
    }

    Scaffold(
        snackbarHost = { SnackbarHost(snackbar) },
        topBar = {
            WorkspaceBar(
                state, onLibrary = { library = true }, onPackages = { packages = true }, onVm = { vm = true },
                showTerminalToggle = canPinTerminal, terminalPinned = terminalPinned,
                toggleTerminal = { terminalPinned = !terminalPinned },
            )
        },
        bottomBar = {
            if (showDock && !expanded && !keyboardOpen) {
                WorkspaceDock(state.current.panel, vertical = false, select = model::panel)
            }
        },
    ) { padding ->
        Box(Modifier.fillMaxSize().padding(padding).consumeWindowInsets(padding)) {
            when {
                !state.ready -> Setup(state, model::prepare)
                project == null -> EmptyWorkspace(state.creating) { newProject = true }
                else -> Row(Modifier.fillMaxSize()) {
                    if (expanded) WorkspaceDock(state.current.panel, vertical = true, select = model::panel)
                    Row(
                        Modifier.weight(1f).fillMaxHeight().padding(if (expanded) 8.dp else 0.dp),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        WorkspaceWindow(Modifier.weight(1f).fillMaxHeight(), framed = expanded) {
                            key(project.id, state.current.panel) {
                                when (state.current.panel) {
                                    Panel.Agents -> AgentsPanel(state.current, model)
                                    Panel.Files -> FilesPanel(state.current, model)
                                    Panel.Terminal -> TerminalPanel(state.current.terminal, model::openShell)
                                    Panel.Git -> GitPanel(state.current, model)
                                    Panel.Build -> BuildPanel(state.current, model)
                                }
                            }
                        }
                        if (showPinnedTerminal) {
                            WorkspaceWindow(Modifier.weight(1f).fillMaxHeight(), framed = true) {
                                key(project.id) { TerminalPanel(state.current.terminal, model::openShell) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (library) AlertDialog(
        onDismissRequest = { library = false },
        title = { Text("Projects") },
        text = {
            LazyColumn(Modifier.heightIn(max = 360.dp)) {
                items(state.projects, key = { it.id }) { project ->
                    ListItem(
                        headlineContent = { Text(project.name) },
                        leadingContent = { WorkspaceIcon(
                            if (project.id == state.selected?.id) R.drawable.ic_check_circle else R.drawable.ic_folder,
                            contentDescription = null,
                        ) },
                        modifier = Modifier.clickable {
                            model.select(project)
                            library = false
                        },
                    )
                }
                if (state.projects.isEmpty()) item { Text("Your projects will appear here.") }
                item { DesignGalleryEntry { library = false } }
                item {
                    TextButton(
                        enabled = state.ready && !state.creating,
                        onClick = { library = false; importProject.launch(arrayOf("application/zip", "application/x-zip-compressed")) },
                    ) { Text("Import project ZIP") }
                }
                state.selected?.let { project ->
                    item {
                        TextButton(onClick = {
                            library = false
                            exportProject.launch(project.name.replace('/', '-') + ".zip")
                        }) { Text("Export ${project.name}") }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = state.ready && !state.creating,
                onClick = { library = false; newProject = true },
            ) { Text("New project") }
        },
        dismissButton = { TextButton(onClick = { library = false }) { Text("Close") } },
    )

    if (newProject) NewProjectDialog(
        onDismiss = { newProject = false },
        onCreate = { name, starter, url ->
            newProject = false
            model.create(name, starter, url)
        },
    )
    if (packages) key(state.selected?.id) {
        PackagesDialog(state.current.tools, model::packageCommand) { packages = false }
    }
    if (vm) VmDialog(state, model) { vm = false }
}

@Composable
private fun WorkspaceBar(
    state: WorkspaceUiState,
    onLibrary: () -> Unit,
    onPackages: () -> Unit,
    onVm: () -> Unit,
    showTerminalToggle: Boolean,
    terminalPinned: Boolean,
    toggleTerminal: () -> Unit,
) {
    Surface(color = MaterialTheme.colorScheme.surface) {
        Row(
            Modifier.fillMaxWidth().statusBarsPadding().padding(start = 14.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Surface(
                modifier = Modifier.size(34.dp), shape = RoundedCornerShape(9.dp),
                color = MaterialTheme.colorScheme.primaryContainer,
            ) {
                Box(contentAlignment = Alignment.Center) {
                    WorkspaceIcon(R.drawable.ic_terminal, null, tint = MaterialTheme.colorScheme.onPrimaryContainer)
                }
            }
            Column(Modifier.weight(1f).clickable(onClick = onLibrary).padding(horizontal = 12.dp, vertical = 11.dp)) {
                Text(
                    state.selected?.name ?: "Orion",
                    overflow = TextOverflow.Ellipsis,
                    maxLines = 1,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Text(
                    if (state.ready) state.setup else "ARM64 workspace",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            IconButton(onClick = onLibrary) {
                WorkspaceIcon(R.drawable.ic_folder_open, contentDescription = "Projects")
            }
            IconButton(onClick = onPackages, enabled = state.ready && state.selected != null) {
                WorkspaceIcon(R.drawable.ic_inventory, contentDescription = "Linux packages")
            }
            IconButton(onClick = onVm, enabled = state.ready) {
                WorkspaceIcon(R.drawable.ic_computer, contentDescription = "Linux VM")
            }
            if (showTerminalToggle) {
                IconToggleButton(checked = terminalPinned, onCheckedChange = { toggleTerminal() }) {
                    WorkspaceIcon(
                        R.drawable.ic_terminal,
                        contentDescription = if (terminalPinned) "Hide side terminal" else "Show side terminal",
                        tint = if (terminalPinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun WorkspaceWindow(modifier: Modifier, framed: Boolean, content: @Composable () -> Unit) {
    if (framed) {
        Surface(
            modifier, shape = RoundedCornerShape(12.dp), color = MaterialTheme.colorScheme.surface,
            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        ) { content() }
    } else Box(modifier) { content() }
}

@Composable
private fun Setup(state: WorkspaceUiState, retry: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(28.dp),
        horizontalAlignment = Alignment.Start,
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Orion", style = MaterialTheme.typography.displaySmall)
        Spacer(Modifier.height(12.dp))
        Text(state.setup, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Spacer(Modifier.height(20.dp))
        if (state.setupFailed) Button(onClick = retry) { Text("Retry") }
        else LinearProgressIndicator(Modifier.fillMaxWidth())
    }
}

@Composable
private fun EmptyWorkspace(creating: Boolean, create: () -> Unit) {
    Column(
        Modifier.fillMaxSize().padding(24.dp),
        verticalArrangement = Arrangement.Center,
    ) {
        Text("Your workspace", style = MaterialTheme.typography.headlineLarge)
        Spacer(Modifier.height(8.dp))
        Text("Create or clone a project to use agents, edit files, run Linux tools, and build on this device.")
        Spacer(Modifier.height(20.dp))
        if (creating) LinearProgressIndicator(Modifier.fillMaxWidth())
        else Button(onClick = create) {
            WorkspaceIcon(R.drawable.ic_add, contentDescription = null)
            Spacer(Modifier.width(6.dp))
            Text("New project")
        }
    }
}

@Composable
private fun NewProjectDialog(onDismiss: () -> Unit, onCreate: (String, Starter, String) -> Unit) {
    var name by remember { mutableStateOf("") }
    var remote by remember { mutableStateOf("") }
    var starter by remember { mutableStateOf(Starter.Empty) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("New project") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(name, { name = it }, label = { Text("Project name") }, singleLine = true)
                OutlinedTextField(remote, { remote = it }, label = { Text("Git URL (optional)") }, singleLine = true)
                if (remote.isBlank()) {
                    for (option in Starter.entries) {
                        Row(Modifier.fillMaxWidth().clickable { starter = option }, verticalAlignment = Alignment.CenterVertically) {
                            RadioButton(selected = starter == option, onClick = { starter = option })
                            Text(option.label)
                        }
                    }
                }
            }
        },
        confirmButton = {
            Button(
                enabled = name.isNotBlank(),
                onClick = { onCreate(name, if (remote.isBlank()) starter else Starter.Empty, remote) },
            ) { Text(if (remote.isBlank()) "Create" else "Clone") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun AgentsPanel(state: ProjectState, model: WorkspaceViewModel) {
    var custom by remember { mutableStateOf(false) }
    var setup by remember { mutableStateOf<Agent?>(null) }
    val agent = state.agent
    if (agent != null) {
        Column(Modifier.fillMaxSize()) {
            ToolHeading(state.agentName.orEmpty()) {
                TextButton(onClick = model::closeAgent) { Text("Close session") }
            }
            TerminalContent(agent, Modifier.weight(1f))
        }
    } else {
        LazyColumn(
            Modifier.fillMaxSize(),
            contentPadding = PaddingValues(14.dp),
            verticalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            item {
                Text("Coding agents", style = MaterialTheme.typography.headlineSmall)
                Text(
                    "Sessions open inside this project. Install and sign in using each provider’s CLI.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(top = 5.dp, bottom = 9.dp),
                )
            }
            items(Agent.entries, key = { it.name }) { provider ->
                Surface(shape = MaterialTheme.shapes.medium, color = MaterialTheme.colorScheme.surfaceContainer) {
                    ListItem(
                        colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surfaceContainer),
                        leadingContent = { WorkspaceIcon(R.drawable.ic_smart_toy, contentDescription = null) },
                        headlineContent = { Text(provider.label) },
                        trailingContent = {
                            TextButton(onClick = { setup = provider }) { Text("Setup") }
                        },
                        modifier = Modifier.clickable { model.agent(provider) },
                    )
                }
            }
            item {
                OutlinedButton(onClick = { custom = true }, modifier = Modifier.fillMaxWidth()) {
                    Text("Run a custom cloud agent")
                }
            }
        }
    }
    if (custom) TextPrompt("Custom cloud agent", "Command", "Run", { custom = false }) {
        custom = false
        model.customAgent(it)
    }
    setup?.let { provider ->
        AlertDialog(
            onDismissRequest = { setup = null },
            title = { Text(provider.label) },
            text = { Text("Install or update the provider’s Linux CLI, then open it to sign in.") },
            confirmButton = {
                Button(onClick = { setup = null; model.installAgent(provider) }) { Text("Install or update") }
            },
            dismissButton = { TextButton(onClick = { model.openDocs(provider.documentation) }) { Text("Provider docs") } },
        )
    }
}

@Composable
private fun FilesPanel(state: ProjectState, model: WorkspaceViewModel) {
    var create by remember { mutableStateOf<String?>(null) }
    var discard by remember { mutableStateOf(false) }
    var rename by remember { mutableStateOf<WorkspaceEntry?>(null) }
    var delete by remember { mutableStateOf<WorkspaceEntry?>(null) }
    val importFiles = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments(), model::importFiles)
    val document = state.document
    Column(Modifier.fillMaxSize()) {
        if (document != null) {
            val close: () -> Unit = { if (document.isDirty) discard = true else model.closeDocument() }
            BackHandler(onBack = close)
            ToolHeading(document.relativePath.substringAfterLast('/') + if (document.isDirty) " *" else "") {
                TextButton(onClick = model::save, enabled = document.isDirty) { Text("Save") }
                IconButton(onClick = close) { WorkspaceIcon(R.drawable.ic_close, "Close file") }
            }
            BasicTextField(
                value = document.text,
                onValueChange = model::edit,
                textStyle = TextStyle(
                    color = MaterialTheme.colorScheme.onSurface,
                    fontFamily = FontFamily.Monospace,
                    fontSize = 14.sp,
                    lineHeight = 21.sp,
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(14.dp),
            )
        } else {
            ToolHeading(if (state.directory.isBlank()) "/workspace" else state.directory) {
                IconButton(onClick = model::up, enabled = state.directory.isNotBlank()) {
                    WorkspaceIcon(R.drawable.ic_arrow_upward, "Parent directory")
                }
                IconButton(onClick = model::refreshFiles) { WorkspaceIcon(R.drawable.ic_refresh, "Refresh files") }
                Box {
                    var menu by remember { mutableStateOf(false) }
                    IconButton(onClick = { menu = true }) { WorkspaceIcon(R.drawable.ic_add, "Add file or folder") }
                    DropdownMenu(expanded = menu, onDismissRequest = { menu = false }) {
                        DropdownMenuItem(text = { Text("New file") }, onClick = { menu = false; create = "New file" })
                        DropdownMenuItem(text = { Text("New folder") }, onClick = { menu = false; create = "New folder" })
                        DropdownMenuItem(text = { Text("Import files") }, onClick = {
                            menu = false
                            importFiles.launch(arrayOf("*/*"))
                        })
                    }
                }
            }
            LazyColumn(Modifier.weight(1f)) {
                items(state.entries, key = { it.relativePath }) { entry ->
                    ListItem(
                        headlineContent = { Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                        leadingContent = {
                            WorkspaceIcon(if (entry.isDirectory) R.drawable.ic_folder else R.drawable.ic_description, null)
                        },
                        trailingContent = {
                            var actions by remember { mutableStateOf(false) }
                            Box {
                                IconButton(onClick = { actions = true }) { WorkspaceIcon(R.drawable.ic_more_vert, "File actions") }
                                DropdownMenu(expanded = actions, onDismissRequest = { actions = false }) {
                                    DropdownMenuItem(text = { Text("Rename") }, onClick = { actions = false; rename = entry })
                                    DropdownMenuItem(text = { Text("Delete") }, onClick = { actions = false; delete = entry })
                                }
                            }
                        },
                        modifier = Modifier.clickable { model.openEntry(entry) },
                    )
                }
                if (state.entries.isEmpty()) item {
                    Text("This folder is empty.", Modifier.padding(16.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
    create?.let { title ->
        TextPrompt(title, "Name", "Create", { create = null }) {
            create = null
            model.newEntry(it, title == "New folder")
        }
    }
    rename?.let { entry ->
        TextPrompt("Rename ${entry.name}", "New name", "Rename", { rename = null }) {
            rename = null
            model.rename(entry, it)
        }
    }
    delete?.let { entry ->
        AlertDialog(
            onDismissRequest = { delete = null },
            title = { Text("Delete ${entry.name}?") },
            text = { if (entry.isDirectory) Text("This will delete the folder and its contents.") },
            confirmButton = {
                TextButton(onClick = { delete = null; model.delete(entry) }) { Text("Delete") }
            },
            dismissButton = { TextButton(onClick = { delete = null }) { Text("Cancel") } },
        )
    }
    if (discard) AlertDialog(
        onDismissRequest = { discard = false },
        title = { Text("Discard unsaved edits?") },
        confirmButton = { TextButton(onClick = { discard = false; model.closeDocument() }) { Text("Discard") } },
        dismissButton = { TextButton(onClick = { discard = false }) { Text("Keep editing") } },
    )
}

@Composable
private fun TerminalPanel(session: TerminalSession?, restart: () -> Unit) {
    Column(Modifier.fillMaxSize()) {
        ToolHeading("Linux terminal") {
            TextButton(onClick = restart) { Text(if (session == null) "Start shell" else "New shell") }
        }
        if (session == null) LinearProgressIndicator(Modifier.fillMaxWidth())
        else TerminalContent(session, Modifier.weight(1f))
    }
}

@Composable
private fun TerminalContent(session: TerminalSession, modifier: Modifier = Modifier) {
    var view by remember { mutableStateOf<TerminalView?>(null) }
    Column(modifier.fillMaxWidth()) {
            AndroidView(
                factory = { TerminalView(it, session).also { terminal -> view = terminal } },
                update = { it.bind(session) },
                onRelease = { it.release() },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            Surface(color = MaterialTheme.colorScheme.surfaceContainer) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())) {
                    TextButton(
                        onClick = { view?.pasteClipboard() },
                        contentPadding = PaddingValues(horizontal = 8.dp),
                    ) { Text("Paste") }
                    for ((label, value) in listOf(
                        "Esc" to "\u001b", "Tab" to "\t", "Ctrl+C" to "\u0003",
                        "↑" to "\u001b[A", "↓" to "\u001b[B", "←" to "\u001b[D", "→" to "\u001b[C",
                        "Ctrl+D" to "\u0004", "Ctrl+L" to "\u000c",
                    )) {
                        TextButton(onClick = { session.send(value) }, contentPadding = PaddingValues(horizontal = 6.dp)) {
                            Text(label, fontFamily = FontFamily.Monospace, maxLines = 1)
                        }
                    }
                }
            }
    }
}

@Composable
private fun GitPanel(state: ProjectState, model: WorkspaceViewModel) {
    var commit by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxSize()) {
        ToolHeading("Source control") {
            IconButton(onClick = model::refreshGit, enabled = !state.gitBusy) { WorkspaceIcon(R.drawable.ic_refresh, "Refresh Git") }
        }
        if (state.gitBusy) LinearProgressIndicator(Modifier.fillMaxWidth())
        Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
            TextButton(onClick = { model.stage(false) }, enabled = !state.gitBusy && state.selectedPath != null) { Text("Stage file") }
            TextButton(onClick = { model.stage(true) }, enabled = !state.gitBusy) { Text("Stage all") }
            TextButton(onClick = { commit = true }, enabled = !state.gitBusy) { Text("Commit") }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()).padding(14.dp)) {
            Text("Status", style = MaterialTheme.typography.titleSmall)
            LogText(state.gitStatus.ifBlank { if (state.gitBusy) "Reading Git status…" else "Refresh to read Git status." })
            Spacer(Modifier.height(16.dp))
            Text("Diff", style = MaterialTheme.typography.titleSmall)
            LogText(state.gitDiff.ifBlank { "No changes to tracked files." })
        }
    }
    if (commit) TextPrompt("Commit staged changes", "Commit message", "Commit", { commit = false }) {
        commit = false
        model.commit(it)
    }
}

@Composable
private fun BuildPanel(state: ProjectState, model: WorkspaceViewModel) {
    var editingCommands by rememberSaveable { mutableStateOf(false) }
    val export = rememberLauncherForActivityResult(
        ActivityResultContracts.CreateDocument("application/vnd.android.package-archive"),
    ) { if (it != null) model.exportApk(it) }
    val task = state.projectTask
    val idle = !state.building && task?.active != true
    Column(Modifier.fillMaxSize()) {
        ToolHeading("Build and run") {
            TextButton(onClick = { editingCommands = true }) { Text("Commands") }
        }
        Row(Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Button(onClick = { model.runProjectCommand(ProjectAction.Build) }, enabled = idle && state.commands.build.isNotBlank()) {
                Text("Build")
            }
            Button(onClick = { model.runProjectCommand(ProjectAction.Run) }, enabled = idle && state.commands.run.isNotBlank()) {
                Text("Run")
            }
            if (task?.active == true && task.terminal != null) {
                TextButton(onClick = model::stopProjectCommand, enabled = !task.stopping) { Text("Stop") }
            }
        }
        if (state.canBuildApk || state.apk != null || state.building) {
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                TextButton(onClick = model::build, enabled = idle) { Text("Build APK") }
                if (state.apk != null) {
                    TextButton(onClick = model::install) { Text("Install APK") }
                    TextButton(onClick = model::launchApk) { Text("Launch app") }
                    TextButton(onClick = { export.launch(state.apk.name) }) { Text("Save APK") }
                }
            }
        }
        if (task != null) {
            val status = when {
                task.exitCode != null && task.stopping -> "Stopped (exit ${task.exitCode})"
                task.exitCode != null -> "Exit ${task.exitCode}"
                task.stopping -> "Stopping"
                task.terminal == null -> "Starting"
                else -> "Running"
            }
            Text("${task.action.label} · $status", Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
            if (task.terminal != null) TerminalContent(task.terminal, Modifier.weight(1f))
            else LinearProgressIndicator(Modifier.fillMaxWidth())
        } else {
            if (state.building) LinearProgressIndicator(Modifier.fillMaxWidth())
            val scroll = rememberScrollState()
            LaunchedEffect(state.buildLog.length) { scroll.scrollTo(scroll.maxValue) }
            Box(Modifier.fillMaxWidth().weight(1f).verticalScroll(scroll).padding(14.dp)) {
                if (state.buildLog.isNotBlank()) LogText(state.buildLog)
                else if (state.commands.build.isBlank() && state.commands.run.isBlank()) {
                    Text("Use Commands to set how this project builds and runs.")
                }
            }
        }
    }
    if (editingCommands) ProjectCommandsDialog(state.commands, { editingCommands = false }) {
        model.saveCommands(it)
        editingCommands = false
    }
}

@Composable
private fun ProjectCommandsDialog(commands: ProjectCommands, close: () -> Unit, save: (ProjectCommands) -> Unit) {
    var build by rememberSaveable(commands.build) { mutableStateOf(commands.build) }
    var run by rememberSaveable(commands.run) { mutableStateOf(commands.run) }
    val keyboard = KeyboardOptions(autoCorrectEnabled = false)
    AlertDialog(
        onDismissRequest = close,
        title = { Text("Project commands") },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Commands run with Bash from the project root.")
                OutlinedTextField(
                    build, { build = it }, label = { Text("Build command") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = keyboard, maxLines = 4,
                )
                OutlinedTextField(
                    run, { run = it }, label = { Text("Run command") }, modifier = Modifier.fillMaxWidth(),
                    keyboardOptions = keyboard, maxLines = 4,
                )
            }
        },
        confirmButton = { Button(onClick = { save(ProjectCommands(build, run)) }) { Text("Save") } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
private fun PackagesDialog(session: TerminalSession?, run: (String, String) -> Unit, close: () -> Unit) {
    var names by remember { mutableStateOf("") }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(10.dp), shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxSize()) {
                ToolHeading("Linux packages") {
                    IconButton(onClick = close) { WorkspaceIcon(R.drawable.ic_close, "Close packages") }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                    TextButton(onClick = { run("Installed", "") }) { Text("Installed") }
                    TextButton(onClick = { run("Refresh", "") }) { Text("Refresh") }
                    TextButton(onClick = { run("Upgrade", "") }) { Text("Upgrade") }
                }
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 7.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    OutlinedTextField(
                        names, { names = it }, label = { Text("APT packages") },
                        placeholder = { Text("git make gcc") },
                        singleLine = true, modifier = Modifier.weight(1f),
                    )
                    Button(onClick = { run("Install", names) }, enabled = names.isNotBlank()) { Text("Install") }
                }
                if (session != null) TerminalContent(session, Modifier.weight(1f))
                else Text("Manage Ubuntu packages for all projects.", Modifier.padding(16.dp))
            }
        }
    }
}

@Composable
private fun VmDialog(state: WorkspaceUiState, model: WorkspaceViewModel, close: () -> Unit) {
    val selectDebian = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { image ->
        if (image != null) model.bootVm(VmGuest.Debian, image)
    }
    val selectUbuntu = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { image ->
        if (image != null) model.bootVm(VmGuest.Ubuntu, image)
    }
    var showDesktop by rememberSaveable(state.vmGuest) { mutableStateOf(state.vmGuest == VmGuest.Ubuntu) }
    Dialog(onDismissRequest = close, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Surface(Modifier.fillMaxSize().padding(10.dp), shape = MaterialTheme.shapes.large) {
            Column(Modifier.fillMaxSize()) {
                ToolHeading(if (state.vmPreparing || state.vmRunning) state.vmGuest.label else "Linux VM") {
                    IconButton(onClick = close) { WorkspaceIcon(R.drawable.ic_close, "Close Linux VM") }
                }
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 8.dp)) {
                    if (state.vmRunning) {
                        TextButton(onClick = model::stopVm) { Text("Shut down") }
                        if (!showDesktop || state.vmDisplay == null) {
                            TextButton(onClick = model::openVmProject, enabled = state.selected != null) { Text("Open project") }
                        }
                        if (state.vmDisplay != null) {
                            TextButton(onClick = { showDesktop = !showDesktop }) {
                                Text(if (showDesktop) "Console" else "Desktop")
                            }
                        }
                    } else {
                        TextButton(onClick = { model.bootVm(VmGuest.Debian) }, enabled = !state.vmPreparing) { Text("Boot Debian") }
                        TextButton(onClick = { selectDebian.launch(arrayOf("*/*")) }, enabled = !state.vmPreparing) {
                            Text("Use Debian disk file")
                        }
                    }
                }
                if (!state.vmRunning) {
                    TextButton(
                        enabled = !state.vmPreparing,
                        onClick = {
                            if (state.ubuntuDesktopInstalled) model.bootVm(VmGuest.Ubuntu)
                            else selectUbuntu.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                        },
                        modifier = Modifier.padding(horizontal = 8.dp),
                    ) { Text(if (state.ubuntuDesktopInstalled) "Boot Ubuntu desktop" else "Import Ubuntu desktop ZIP") }
                }
                if (state.vmPreparing) LinearProgressIndicator(Modifier.fillMaxWidth())
                if (state.vmMessage.isNotEmpty()) {
                    Text(state.vmMessage, Modifier.padding(12.dp), color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
                when {
                    showDesktop && state.vmDisplay != null -> DesktopViewer(state.vmDisplay, Modifier.weight(1f))
                    state.vmSession != null -> TerminalContent(state.vmSession, Modifier.weight(1f))
                    !state.vmPreparing -> Text(
                        "Debian opens a console for systemd and containers. Ubuntu desktop opens a graphical ARM64 Linux session.",
                        Modifier.padding(14.dp),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
    }
}

@Composable
private fun ToolHeading(title: String, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .heightIn(min = 48.dp).padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        content()
    }
}

@Composable
private fun LogText(text: String) {
    SelectionContainer {
        Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

@Composable
private fun TextPrompt(title: String, label: String, action: String, close: () -> Unit, confirm: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    AlertDialog(
        onDismissRequest = close,
        title = { Text(title) },
        text = { OutlinedTextField(value, { value = it }, label = { Text(label) }, singleLine = true) },
        confirmButton = { Button(onClick = { confirm(value) }, enabled = value.isNotBlank()) { Text(action) } },
        dismissButton = { TextButton(onClick = close) { Text("Cancel") } },
    )
}

@Composable
private fun WorkspaceIcon(
    resource: Int,
    contentDescription: String?,
    tint: Color = LocalContentColor.current,
) {
    Icon(painterResource(resource), contentDescription, tint = tint)
}

internal val Panel.icon: Int
    get() = when (this) {
        Panel.Agents -> R.drawable.ic_smart_toy
        Panel.Files -> R.drawable.ic_folder
        Panel.Terminal -> R.drawable.ic_terminal
        Panel.Git -> R.drawable.ic_account_tree
        Panel.Build -> R.drawable.ic_build
    }
