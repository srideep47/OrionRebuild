package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.input.key.*
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** The desktop's bar can also hand the words to Orion itself. */
internal const val ASK_ORION_ITSELF = "Orion"
internal const val OWN_MODEL = "custom-api"

/** What the next session will be: the words, who does it and where. Remembered between visits. */
@Stable
internal class SessionStart(private val prefs: android.content.SharedPreferences, val app: String?) {
    var text by mutableStateOf("")
    var agent by mutableStateOf(app ?: prefs.getString("who", null) ?: ASK_ORION_ITSELF)
        private set
    var project by mutableStateOf(prefs.getString("project", null) ?: DRIVE_ID)
        private set
    val focus = FocusRequester()
    /** Set when another screen sends the user here to begin something. */
    var focusWanted by mutableStateOf(false)
    fun use(agent: String) { if (app == null) { this.agent = agent; prefs.edit().putString("who", agent).apply() } }
    fun workIn(project: String) { this.project = project; prefs.edit().putString("project", project).apply() }
}

/** [app] is the agent whose app this is. Null on the desktop, where the user picks who does it. */
@Composable
internal fun rememberSessionStart(app: String? = null): SessionStart {
    val context = LocalContext.current.applicationContext
    val start = remember(app) { SessionStart(context.getSharedPreferences("session-start", android.content.Context.MODE_PRIVATE), app) }
    var kept by rememberSaveable(app) { mutableStateOf("") }
    LaunchedEffect(start) { if (start.text.isEmpty()) start.text = kept; snapshotFlow { start.text }.collect { kept = it } }
    return start
}

private fun whoApp(id: String) = osApps.firstOrNull { it.id == id } ?: osApps.first { it.id == "Orion" }
private fun whoName(id: String) = if (id == OWN_MODEL) "your own model" else agentShort(id) ?: "Orion"

/** Set on an agent's app when Orion opens it with a project already chosen. */
internal const val START_PROJECT = "startProject"
internal const val START_AT = "startAt"

@Stable
internal class HomeActions(
    val sessions: SessionActions,
    /** What one agent's app offers behind its menu. */
    val menu: (String) -> List<OrionMenuAction>,
    val search: () -> Unit,
    val ask: () -> Unit,
    val start: (SessionStart, Rect?) -> Unit,
    val home: () -> Unit = {},
    val newProject: () -> Unit,
    val folders: () -> List<String>,
    val openFolder: (String) -> String?,
    val review: (ShellJob) -> Unit,
    val activity: () -> Unit,
    val restart: (List<ShellJob>) -> Unit,
    val dismissInterrupted: () -> Unit,
    /** Set when setup failed and can be tried again. */
    val retrySetup: () -> (() -> Unit)? = { null },
) {
    /** The same actions inside one agent's app, where "home" is that app's front page. */
    fun within(home: () -> Unit) = HomeActions(sessions, menu, search, ask, start, home, newProject, folders, openFolder, review, activity, restart, dismissInterrupted, retrySetup)
}

internal enum class HomeShape { Phone, Low, Sidebar }

@Composable
internal fun AgentAppHome(
    agent: String,
    everything: ShellState,
    projects: List<Project>,
    ready: Boolean,
    setup: String,
    start: SessionStart,
    list: LazyListState,
    actions: HomeActions,
    typing: Boolean,
    onApps: (() -> Unit)?,
    /** Set when this agent has no saved sign-in yet. */
    signIn: (() -> Unit)? = null,
) = BoxWithConstraints(Modifier.fillMaxSize().background(OrionColors.bg)) {
    val shape = when {
        maxWidth >= 840.dp && maxHeight >= 420.dp -> HomeShape.Sidebar
        maxWidth >= 600.dp && maxHeight < 480.dp -> HomeShape.Low
        else -> HomeShape.Phone
    }
    val shell = remember(everything.windows, everything.jobs, agent) { everything.only(agent) }
    val modifier = Modifier
    val current: String? = null
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(60_000); value = System.currentTimeMillis() } }
    val sessions = remember(shell.windows, shell.jobs, projects) { sessionsOf(shell, projects) }
    val groups = remember(sessions, now) { groupSessions(sessions, now) }
    when (shape) {
        HomeShape.Sidebar -> Row(Modifier.fillMaxSize()) {
            AgentSidebar(agent, shell, projects, ready, setup, list, actions, null, onApps)
            Column(Modifier.weight(1f)) {
                if (signIn != null) SignInCard(agent, signIn, Modifier.padding(16.dp))
                StartPage(start, projects, actions, Modifier.weight(1f))
            }
        }
        // A phone on its side: the list keeps its height and writing happens beside it.
        HomeShape.Low -> Row(modifier.fillMaxSize().background(OrionColors.bg)) {
            if (!typing) Column(Modifier.weight(1f).fillMaxHeight()) {
                HomeBar(agent, actions, onApps)
                SessionColumn(shell, projects, sessions, groups, now, ready, setup, list, actions, current, Modifier.weight(1f))
            }
            Column(Modifier.weight(1f).fillMaxHeight().padding(horizontal = 12.dp), verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally) {
                if (!typing) StartTitle(Modifier.padding(bottom = 16.dp))
                if (!typing && signIn != null) SignInCard(agent, signIn, Modifier.padding(bottom = 10.dp))
                StartComposer(start, projects, actions, Modifier.widthIn(max = 640.dp), alwaysOpen = !typing)
            }
        }
        HomeShape.Phone -> Column(modifier.fillMaxSize().background(OrionColors.bg)) {
            HomeBar(agent, actions, onApps)
            if (sessions.isEmpty() && ready) Column(Modifier.weight(1f).fillMaxWidth().padding(horizontal = 28.dp),
                verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
                StartTitle()
                Text("Ask for a change, a fix or a whole new app. Orion opens the project, runs the tools and shows you the result.",
                    Modifier.padding(top = 10.dp).widthIn(max = 340.dp), style = OrionType.secondary.copy(fontSize = 15.sp, lineHeight = 22.sp),
                    textAlign = TextAlign.Center)
            } else SessionColumn(shell, projects, sessions, groups, now, ready, setup, list, actions, current, Modifier.weight(1f))
            if (signIn != null && !typing) SignInCard(agent, signIn, Modifier.padding(horizontal = 10.dp))
            StartComposer(start, projects, actions, Modifier.align(Alignment.CenterHorizontally).widthIn(max = 640.dp)
                .padding(horizontal = 10.dp, vertical = 8.dp))
        }
    }
}

/** Only the windows and jobs of one agent. */
private fun ShellState.only(agent: String): ShellState {
    val mine = windows.filter { it.type == WindowType.Agent && it.ui["provider"] == agent }
    val ids = mine.mapTo(HashSet()) { it.id }
    return copy(windows = mine, jobs = jobs.filter { it.windowId in ids })
}

/** The agent's sessions beside the open one, on screens with room for both. */
@Composable
internal fun AgentSidebar(agent: String, everything: ShellState, projects: List<Project>, ready: Boolean, setup: String,
                          list: LazyListState, actions: HomeActions, current: String?, onApps: (() -> Unit)?) {
    val shell = remember(everything.windows, everything.jobs, agent) { everything.only(agent) }
    val now by produceState(System.currentTimeMillis()) { while (true) { delay(60_000); value = System.currentTimeMillis() } }
    val sessions = remember(shell, projects) { sessionsOf(shell, projects) }
    val groups = remember(sessions, now) { groupSessions(sessions, now) }
    Column(Modifier.width(290.dp).fillMaxHeight().background(OrionColors.deskBg)) {
        HomeBar(agent, actions, onApps)
        Row(Modifier.fillMaxWidth().padding(horizontal = 8.dp).clip(OrionShapes.card)
            .clickable(role = Role.Button) { actions.home() }.height(48.dp).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(OrionIcons.NewSession, null, Modifier.size(19.dp), tint = OrionColors.accentText)
            Text("New session", style = OrionType.rowTitle, color = OrionColors.accentText)
        }
        SessionColumn(shell, projects, sessions, groups, now, ready, setup, list, actions, current, Modifier.weight(1f))
    }
}

/** The page beside the sidebar when no session is open. */
@Composable
internal fun StartPage(start: SessionStart, projects: List<Project>, actions: HomeActions, modifier: Modifier) {
    Column(modifier.fillMaxSize().background(OrionColors.bg).padding(horizontal = 24.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        StartTitle(Modifier.padding(bottom = 22.dp))
        StartComposer(start, projects, actions, Modifier.widthIn(max = 680.dp), alwaysOpen = true)
    }
}

/** Said before the first message is written, not after it was sent. */
@Composable
private fun SignInCard(agent: String, signIn: () -> Unit, modifier: Modifier) {
    Row(modifier.fillMaxWidth().clip(OrionShapes.card).background(OrionColors.surface1).padding(start = 16.dp, end = 10.dp, top = 10.dp, bottom = 10.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Sign in to ${whoApp(agent).label} to start working with it.", Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 14.sp))
        PillButton("Sign in", signIn, style = PillStyle.Tinted)
    }
}

@Composable
private fun StartTitle(modifier: Modifier = Modifier) = Text("What should we build?", modifier.semantics { heading() },
    style = OrionType.largeTitle, textAlign = TextAlign.Center)

@Composable
private fun HomeBar(agent: String, actions: HomeActions, onApps: (() -> Unit)?) {
    var menu by remember { mutableStateOf(false) }
    Row(Modifier.fillMaxWidth().height(58.dp).padding(start = if (onApps == null) 16.dp else 4.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        if (onApps != null) ShellIcon(OrionIcons.Back, "Back to the desktop", onApps, fill = Color.Transparent, size = 20.dp)
        AppGlyph(whoApp(agent), 30.dp)
        Text(whoApp(agent).label, Modifier.weight(1f).padding(start = 12.dp).semantics { heading() }, style = OrionType.sheetTitle,
            maxLines = 1, overflow = TextOverflow.Ellipsis)
        ShellIcon(OrionIcons.Search, "Search", actions.search, fill = Color.Transparent, size = 20.dp)
        Box {
            ShellIcon(OrionIcons.More, "Agent options", { menu = true }, size = 20.dp,
                fill = if (menu) OrionColors.surface2 else Color.Transparent, corner = 22.dp)
            if (menu) OrionContextMenu(actions.menu(agent), { menu = false })
        }
    }
}

@Composable
private fun SessionColumn(shell: ShellState, projects: List<Project>, sessions: List<SessionItem>, groups: List<SessionGroup>, now: Long,
                          ready: Boolean, setup: String, list: LazyListState, actions: HomeActions, current: String?, modifier: Modifier) {
    val listed = remember(sessions) { sessions.mapTo(HashSet()) { it.window.id } }
    // A session that needs the user says so in its own row. Only other work needs a card of its own.
    val needs = remember(shell.jobs, listed) { shell.attention.filter { it.state != OrionJobState.Interrupted && it.windowId !in listed }.take(3) }
    val lost = remember(shell.jobs) { shell.jobs.filter { it.state == OrionJobState.Interrupted && !it.seen } }
    val running = remember(shell.jobs, listed) { runningLine(shell.jobs.filter { it.state == OrionJobState.Running && it.windowId !in listed }) }
    LazyColumn(modifier.fillMaxWidth(), state = list, contentPadding = PaddingValues(top = 2.dp, bottom = 16.dp)) {
        if (!ready) item("setup") { SetupNote(setup, actions.retrySetup(), Modifier.padding(horizontal = 12.dp, vertical = 4.dp)) }
        items(needs, key = { "need:" + it.id }) { job ->
            NeedsYouCard(job, projects, Modifier.animateItem().padding(horizontal = 12.dp, vertical = 4.dp)) { actions.review(job) }
        }
        if (lost.isNotEmpty()) item("lost") { InterruptedCard(lost, actions, Modifier.animateItem().padding(horizontal = 12.dp, vertical = 4.dp)) }
        if (running != null) item("running") {
            Row(Modifier.animateItem().fillMaxWidth().padding(horizontal = 8.dp).clip(OrionShapes.card)
                .clickable(role = Role.Button, onClickLabel = "Show activity", onClick = actions.activity).heightIn(min = 44.dp).padding(horizontal = 12.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                StatusGlyph(OrionJobState.Running, size = 14.dp)
                Text(running, Modifier.weight(1f), style = OrionType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(OrionIcons.ChevronRight, null, Modifier.size(12.dp), tint = OrionColors.secondaryLabel)
            }
        }
        sessionList(groups, now, current, actions.sessions)
    }
}

/** "1 build and 2 terminals running". Tools the user left open are one quiet line, not a list. */
internal fun runningLine(jobs: List<ShellJob>): String? {
    val names = jobs.groupingBy {
        when (it.kind) { JobKind.Build -> "build"; JobKind.Terminal -> "terminal"; JobKind.Agent -> "agent"; else -> "task" }
    }.eachCount().toSortedMap().map { (name, count) -> if (count == 1) "1 $name" else "$count ${name}s" }
    return when (names.size) { 0 -> null; 1 -> names[0]; else -> names.dropLast(1).joinToString(", ") + " and " + names.last() }?.plus(" running")
}

@Composable
internal fun StartComposer(start: SessionStart, projects: List<Project>, actions: HomeActions, modifier: Modifier = Modifier, alwaysOpen: Boolean = false) {
    var focused by remember { mutableStateOf(false) }
    var sheet by remember { mutableStateOf("") }
    val bounds = remember { arrayOfNulls<Rect>(1) }
    val project = projects.firstOrNull { it.id == start.project }?.id ?: DRIVE_ID
    val send = { if (start.text.isNotBlank()) { if (project != start.project) start.workIn(project); actions.start(start, bounds[0]) } }
    LaunchedEffect(start.focusWanted) {
        if (start.focusWanted) { runCatching { start.focus.requestFocus() }; start.focusWanted = false }
    }
    val hint = if (start.app != null) "Start a session" else "Ask " + whoName(start.agent)
    ComposerBox(modifier) {
        MorphComposer(
            expanded = alwaysOpen || focused || start.text.isNotEmpty() || sheet.isNotEmpty(),
            field = {
                val style = OrionType.body.copy(fontSize = 16.sp, lineHeight = 23.sp, color = OrionColors.label)
                BasicTextField(start.text, { start.text = it }, Modifier.fillMaxWidth().heightIn(min = 44.dp)
                    .onGloballyPositioned { bounds[0] = it.boundsInRoot() }
                    .focusRequester(start.focus).onFocusChanged { focused = it.isFocused }
                    .onPreviewKeyEvent { event ->
                        if (!event.isCtrlPressed || event.key != Key.Enter) false
                        else { if (event.type == KeyEventType.KeyUp) send(); true }
                    }.semantics { contentDescription = hint },
                    maxLines = 7, textStyle = style, cursorBrush = SolidColor(OrionColors.accent), keyboardOptions = CodeKeyboard,
                    decorationBox = { input ->
                        Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                            if (start.text.isEmpty()) Text(hint, style = style.copy(color = OrionColors.secondaryLabel), maxLines = 1)
                            input()
                        }
                    })
            },
            lead = {
                Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = start.app == null, role = Role.Button) { sheet = "agent" }
                    .semantics { contentDescription = "Who does it: " + whoName(start.agent) }, contentAlignment = Alignment.Center) {
                    AppGlyph(whoApp(start.agent), 30.dp)
                }
            },
            chips = {
                Row(Modifier.padding(start = 6.dp, end = 8.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    ComposerChip(if (project == DRIVE_ID) "Orion drive" else projects.nameOf(project), "Project: " + projects.nameOf(project),
                        { sheet = "project" }, leading = { Icon(OrionIcons.Folder, null, Modifier.size(15.dp), tint = OrionColors.secondaryLabel) })
                }
            },
            trail = {
                val empty = start.text.isBlank()
                // Inside an agent's app this button only ever sends. Orion is one tap away in that app's menu.
                if (start.app != null) SendButton(SendMode.Send, !empty, "Send", OrionIcons.Send) { send() }
                else SendButton(if (empty) SendMode.Voice else SendMode.Send, true, "Ask Orion", OrionIcons.AgentOrion) {
                    if (empty) actions.ask() else send()
                }
            },
        )
    }
    when (sheet) {
        "agent" -> WhoSheet(start.agent, start::use) { sheet = "" }
        "project" -> OrionSheet("Where?", { sheet = "" }) {
            LazyColumn(Modifier.weight(1f, fill = false)) {
                item("drive") {
                    ChoiceRow("Orion drive", "Your home folder", project == DRIVE_ID, { ProjectIcon(null) }) { start.workIn(DRIVE_ID); sheet = "" }
                }
                items(projects.filter { it.id != DRIVE_ID }, key = { it.id }) { entry ->
                    ChoiceRow(entry.name, null, project == entry.id, { ProjectIcon(projects.tileColor(entry.id)) }) { start.workIn(entry.id); sheet = "" }
                }
            }
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("New project", { sheet = ""; actions.newProject() }, Modifier.weight(1f), style = PillStyle.Primary)
                PillButton("Open a folder", { sheet = "folder" }, Modifier.weight(1f))
            }
        }
        "folder" -> OrionSheet("Open a folder", { sheet = "" }, onNavigateBack = { sheet = "project" }) {
            val folders by produceState<List<String>?>(null) { value = withContext(Dispatchers.IO) { actions.folders() } }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(folders.orEmpty(), key = { it }) { path ->
                    ChoiceRow(path.substringAfterLast('/'), "~/" + path.substringBeforeLast('/', ""), false, { ProjectIcon(null) }) {
                        actions.openFolder(path)?.let(start::workIn); sheet = ""
                    }
                }
            }
            if (folders?.isEmpty() == true) Text("No folders on the Orion drive yet.", style = OrionType.secondary)
        }
    }
}

/** The desktop's bar. Orion answers by itself; any agent can be put in charge from the same place. */
@Composable
internal fun WhoBar(start: SessionStart, projects: List<Project>, actions: HomeActions, modifier: Modifier = Modifier) {
    if (start.agent != ASK_ORION_ITSELF) { StartComposer(start, projects, actions, modifier); return }
    var choosing by remember { mutableStateOf(false) }
    AskBar(actions.ask, modifier) { choosing = true }
    if (choosing) WhoSheet(start.agent, start::use) { choosing = false }
}

/** The bar on a low screen has no room for a composer, so choosing an agent opens its app. */
@Composable
internal fun AskOrOpen(ask: () -> Unit, open: (String) -> Unit, modifier: Modifier = Modifier) {
    var choosing by remember { mutableStateOf(false) }
    AskBar(ask, modifier) { choosing = true }
    if (choosing) WhoSheet(ASK_ORION_ITSELF, { if (it == ASK_ORION_ITSELF) ask() else open(it) }) { choosing = false }
}

@Composable
private fun WhoSheet(chosen: String, use: (String) -> Unit, dismiss: () -> Unit) = OrionSheet("Who should do it?", dismiss) {
    val choices = listOf(Triple(ASK_ORION_ITSELF, "Orion", "Runs the whole app for you")) +
        Agent.entries.map { Triple(it.name, whoApp(it.name).label, null) } + Triple(OWN_MODEL, "Your own model", "Uses your own key")
    Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState())) { choices.forEach { (id, label, detail) ->
        ChoiceRow(label, detail, id == chosen, { if (id == ASK_ORION_ITSELF) AssistantOrb(32) else AppGlyph(whoApp(id), 32.dp) }) {
            use(id)
            dismiss()
        }
    } }
}

@Composable
private fun ProjectIcon(color: Color?) = Box(Modifier.size(32.dp).background(color?.copy(alpha = .18f) ?: OrionColors.surface3, OrionShapes.control),
    contentAlignment = Alignment.Center) { Icon(OrionIcons.Folder, null, Modifier.size(17.dp), tint = color ?: OrionColors.label) }

@Composable
private fun ChoiceRow(label: String, detail: String?, chosen: Boolean, leading: @Composable () -> Unit, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clip(OrionShapes.card).clickable(role = Role.RadioButton, onClick = onClick).heightIn(min = 54.dp)
        .padding(horizontal = 8.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        leading()
        Column(Modifier.weight(1f)) {
            Text(label, style = OrionType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (detail != null) Text(detail, style = OrionType.secondary)
        }
        if (chosen) Icon(OrionIcons.Check, "Selected", Modifier.size(16.dp), tint = OrionColors.accentText)
    }
}

@Composable
private fun SetupNote(text: String, retry: (() -> Unit)?, modifier: Modifier) {
    Row(modifier.fillMaxWidth().clip(OrionShapes.card).background(OrionColors.surface1).padding(14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        if (retry == null) OrionActivitySpinner()
        Column(Modifier.weight(1f)) {
            Text(if (retry == null) "Getting Linux ready" else "Setup did not finish", style = OrionType.rowTitle)
            Text(text, style = OrionType.secondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
        }
        if (retry != null) com.legion.orion.rebuild.ui.theme.PillButton("Retry", retry)
    }
}

@Composable
private fun NeedsYouCard(job: ShellJob, projects: List<Project>, modifier: Modifier, review: () -> Unit) {
    val failed = job.state == OrionJobState.Failed
    val fill = if (failed) OrionColors.failed.copy(alpha = .12f) else OrionColors.needsYou.copy(alpha = .13f)
    Row(modifier.fillMaxWidth().clip(OrionShapes.card).background(fill).clickable(role = Role.Button, onClick = review)
        .heightIn(min = 60.dp).padding(horizontal = 14.dp, vertical = 9.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        StatusGlyph(job.state, size = 20.dp)
        Column(Modifier.weight(1f)) {
            Text(job.title + if (failed) " failed" else " needs you", style = OrionType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(listOfNotNull(job.projectId?.takeIf { it != DRIVE_ID }?.let { projects.nameOf(it) }, job.summary.takeIf { it.isNotBlank() })
                .joinToString(" · ").ifEmpty { job.age() }, style = OrionType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        Icon(OrionIcons.ChevronRight, null, Modifier.size(13.dp), tint = OrionColors.secondaryLabel)
    }
}

@Composable
private fun InterruptedCard(lost: List<ShellJob>, actions: HomeActions, modifier: Modifier) {
    val restartable = remember(lost) { lost.filter { it.restartable }.primaryBeforeTabs() }
    Column(modifier.fillMaxWidth().clip(OrionShapes.card).background(OrionColors.surface1)
        .clickable(role = Role.Button, onClickLabel = "Review", onClick = actions.activity).padding(start = 14.dp, end = 10.dp, top = 11.dp, bottom = 6.dp)) {
        Text(if (lost.size == 1) "${lost.first().title} stopped when Orion closed" else "${lost.size} jobs stopped when Orion closed",
            style = OrionType.rowTitle, maxLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (restartable.isNotEmpty()) PillButton(if (restartable.size == 1) "Restart" else "Restart ${restartable.size}",
                { actions.restart(restartable) }, style = PillStyle.Tinted)
            PillButton("Dismiss", actions.dismissInterrupted)
        }
    }
}
