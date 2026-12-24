package com.legion.orion.rebuild.ui.shell

import androidx.compose.ui.layout.onGloballyPositioned
import com.legion.orion.rebuild.ui.theme.OrionContextMenu
import com.legion.orion.rebuild.ui.theme.OrionMenuAction
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.ReviewFailure
import com.legion.orion.rebuild.shell.JobStopBatch
import com.legion.orion.rebuild.shell.reviewJobStops
import com.legion.orion.rebuild.shell.agentJobStops
import com.legion.orion.rebuild.shell.reviewPending
import com.legion.orion.rebuild.ui.MAX_AGENT_DRAFT_UNITS
import com.legion.orion.rebuild.ui.ChatNotice
import com.legion.orion.rebuild.ui.rememberVoiceInputController
import com.legion.orion.rebuild.ui.DemoRequest
import com.legion.orion.rebuild.ui.demoRequest
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.runtime.LinuxDesktopApp
import com.legion.orion.rebuild.shell.ASK_ORION
import com.legion.orion.rebuild.shell.CloseReceipt
import com.legion.orion.rebuild.shell.WindowCloseReview
import com.legion.orion.rebuild.shell.reviewClose
import com.legion.orion.rebuild.shell.WindowAction
import com.legion.orion.rebuild.shell.archivedAt
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.WorkspaceUiState
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.theme.ListCard
import com.legion.orion.rebuild.ui.theme.OrionColors
import com.legion.orion.rebuild.ui.theme.OrionField
import com.legion.orion.rebuild.ui.theme.OrionIcons
import com.legion.orion.rebuild.ui.theme.OrionRow
import com.legion.orion.rebuild.ui.theme.OrionSheet
import com.legion.orion.rebuild.ui.theme.OrionShapes
import com.legion.orion.rebuild.ui.theme.OrionType
import com.legion.orion.rebuild.ui.theme.PillButton
import com.legion.orion.rebuild.ui.theme.PillStyle
import com.legion.orion.rebuild.ui.theme.SectionHeader
import com.legion.orion.rebuild.ui.theme.SegmentedControl
import com.legion.orion.rebuild.workspace.DRIVE_ID
import java.util.Locale
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

@Composable
internal fun providerLabels(model: WorkspaceViewModel, prefs: DesktopPrefs): Map<String, String> {
    val readiness by model.providerReadiness.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(model) { model.refreshProviderReadiness() }
    val configured = prefs.customAgent.configured
    return remember(readiness, prefs.keyState, configured) {
        val custom = when {
            prefs.keyState == "locked" -> "Connection locked"
            prefs.keyState != "ready" -> "Checking connection"
            configured -> "Configured"
            else -> "Setup needed"
        }
        readiness.entries.associate { it.key.name to it.value.label } + ("Orion" to custom)
    }
}

internal const val ASSISTANT_ORIGIN = ASK_ORION

internal fun ShellState.assistantHistory(provider: String): List<ShellWindow> = windows.filter {
    (it.open || it.jobIds.isNotEmpty() || it.archivedAt != null) && it.type == WindowType.Agent &&
        it.ui[ASSISTANT_ORIGIN] == "1" && it.ui["provider"] == provider
}

// Missing preference means legacy auto-selection. A deliberate new chat must stay
// empty across relaunches, without creating a window until the first Send.
internal const val NEW_ORION_CHAT = ""

internal fun List<ShellWindow>.assistantConversation(selected: String? = null): ShellWindow? =
    when (selected) {
        null -> firstOrNull { it.open }
        NEW_ORION_CHAT -> null
        else -> singleOrNull { it.id == selected }
    }

internal fun ShellState.assistantTarget(provider: String, target: ShellWindow): ShellWindow? =
    assistantHistory(provider).singleOrNull {
        it.id == target.id && it.projectId == target.projectId && it.chatRoute == target.chatRoute &&
            it.ui["agentBuild"] == target.ui["agentBuild"] &&
            it.ui["customProject"] == target.ui["customProject"]
    }

internal data class AssistantOutcome(
    val title: String,
    val detail: String,
    val undo: (() -> Unit)? = null,
    val problem: Boolean = false,
    val run: () -> Unit,
)

private fun assistantProblem(title: String, detail: String) =
    AssistantOutcome(title, detail, problem = true) {}

internal sealed interface AssistantCommandPlan {
    object CloseFocused : AssistantCommandPlan
    object ReviewStopAll : AssistantCommandPlan
    object UndoClose : AssistantCommandPlan
    data class LocalAction(val outcome: AssistantOutcome) : AssistantCommandPlan
    data class DelegateAgent(val prompt: String) : AssistantCommandPlan
}

/**
 * Deterministic natural-language command parser for Orion OS actions. Any complex or coding request
 * cleanly routes to the selected AI agent inside a workspace folder.
 */
internal fun planAssistantCommand(
    raw: String,
    openAppById: (String) -> Unit,
    openFolderByQuery: (String) -> Boolean,
    showDesktop: () -> Unit,
    openSwitcher: () -> Unit,
    openActivity: () -> Unit,
    openControl: () -> Unit,
    newProject: (String?) -> Unit,
    toggleDeskLayout: () -> Unit,
    unpinDesk: () -> Unit,
): AssistantCommandPlan {
    val clean = raw.trim()
    val lower = clean.lowercase(Locale.ROOT)
    val closePhrase = lower.removePrefix("orion, ").removePrefix("please ").trimEnd('.', '!')
    return when {
        lower in listOf("show desktop", "desktop", "minimize all", "minimise all", "home") ->
            AssistantCommandPlan.LocalAction(
                AssistantOutcome("Show Desktop", "Minimises open windows while keeping background jobs alive.", run = showDesktop)
            )
        lower in listOf("windows", "switcher", "all windows", "find window", "overview") ->
            AssistantCommandPlan.LocalAction(
                AssistantOutcome("Open Window Switcher", "Shows all open windows, tabs, and background jobs.", run = openSwitcher)
            )
        lower in listOf("activity", "notifications", "approvals", "jobs") ->
            AssistantCommandPlan.LocalAction(
                AssistantOutcome("Open Activity", "Displays running jobs, pending approvals, and recent errors.", run = openActivity)
            )
        lower in listOf("control center", "toggles", "wifi", "bluetooth", "flashlight") ->
            AssistantCommandPlan.LocalAction(
                AssistantOutcome("Open Control Center", "Opens quick device toggles for Wi-Fi, Bluetooth, torch, and Display.", run = openControl)
            )
        lower.matches(Regex("(toggle )?(desk mode|desk layout|monitor layout)")) ->
            AssistantCommandPlan.LocalAction(
                AssistantOutcome("Toggle Desk Layout", "Switches between automatic display adaptation and explicit floating Desktop mode.",
                    undo = unpinDesk, run = toggleDeskLayout)
            )
        closePhrase in setOf("close window", "close", "close this window", "close active window",
            "close the active window", "close the current window") -> AssistantCommandPlan.CloseFocused
        closePhrase in setOf("undo close", "undo window close") -> AssistantCommandPlan.UndoClose
        lower.matches(Regex("(stop|kill) all( background)?( jobs| processes)?")) ->
            AssistantCommandPlan.ReviewStopAll
        lower.matches(Regex("(new|create)( a)? project( [a-z0-9_.-]+)?")) -> {
            val name = clean.drop(lower.indexOf("project") + 7).trim().ifEmpty { null }
            AssistantCommandPlan.LocalAction(
                AssistantOutcome(
                    title = if (name != null) "Create project “$name”" else "Open New Project sheet",
                    detail = if (name != null) "Review the project name and starter before creating." else "Choose folder name, starter template, or HTTPS clone.",
                    run = { newProject(name) },
                )
            )
        }
        lower.startsWith("open ") -> {
            val target = clean.drop(5).trim()
            val tLower = target.lowercase(Locale.ROOT)
            val appMatch = mapOf(
                "files" to "files", "explorer" to "files", "drive" to "files",
                "terminal" to "terminal", "shell" to "terminal", "bash" to "terminal",
                "editor" to "editor", "code" to "editor",
                "claude" to "Claude", "claude code" to "Claude",
                "codex" to "Codex", "antigravity" to "Antigravity",
                "grok" to "Grok", "grok build" to "Grok",
                "orion agent" to "Orion", "browser" to "browser", "git" to "git",
                "build" to "build", "build & run" to "build",
                "linux" to "linux", "linux apps" to "linux",
                "store" to "store", "app store" to "store",
                "activity" to "activity", "settings" to "settings", "task manager" to "taskmanager",
                "workbench" to "workbench_folder",
            )[tLower]
            when {
                appMatch != null -> AssistantCommandPlan.LocalAction(
                    AssistantOutcome("Open $target", "Launches or focuses the $target window on Orion Desktop.") { openAppById(appMatch) }
                )
                tLower.startsWith("~/") || tLower.startsWith("projects/") -> {
                    val rel = target.removePrefix("~/")
                    AssistantCommandPlan.LocalAction(
                        AssistantOutcome("Open folder ~/$rel", "Opens Files directly inside ~/$rel.") { openFolderByQuery(rel) }
                    )
                }
                else -> AssistantCommandPlan.DelegateAgent(clean)
            }
        }
        else -> AssistantCommandPlan.DelegateAgent(clean)
    }
}

@Composable
internal fun AssistantProviderList(model: WorkspaceViewModel, prefs: DesktopPrefs, onSelected: () -> Unit) {
    val statuses = providerLabels(model, prefs)
    val options = Agent.entries.map { it.name } + "Orion"
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    ListCard(color = OrionColors.surface2) {
        options.forEachIndexed { idx, id ->
            val label = Agent.entries.firstOrNull { it.name == id }?.label
                ?: "Custom API · ${prefs.customAgent.model.ifBlank { "Set up a model" }}"
            OrionRow(label, subtitle = statuses[id], value = "Selected".takeIf { id == prefs.assistantProvider },
                leading = { osApps.firstOrNull { it.id == id }?.let { AppGlyph(it, 30.dp) } },
                divider = idx < options.lastIndex, onClick = {
                    scope.launch {
                        if (prefs.updateAssistantProvider(id)) onSelected()
                        else model.notice("Could not switch providers. Check your selection.")
                    }
                })
        }
    }
}

private val assistantShortcuts = listOf(
    "Show desktop" to "Show desktop", "All windows" to "All windows", "Device status" to "Device status",
    "Files" to "Open Files", "Terminal" to "Open Terminal", "Editor" to "Open Editor", "Projects" to "List projects", "New project" to "New project",
    "Desk mode" to "Toggle Desk Layout", "Run web demo" to "Run web demo", "Resume demo" to "Resume web demo",
)

@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun SystemAssistantSheet(
    composer: androidx.compose.runtime.MutableState<String>,
    drafts: AssistantDrafts,
    currentDestination: () -> DraftDestination,
    selectConversation: suspend (ConversationSelection) -> Boolean,
    otherDraft: (() -> Unit)?,
    createProjectDraft: (ProjectDraft, StageReceipt) -> Boolean,
    shell: ShellState,
    state: WorkspaceUiState,
    model: WorkspaceViewModel,
    prefs: DesktopPrefs,
    openApp: (String) -> Unit,
    draftTask: (Agent?, String, StageReceipt) -> Unit,
    openUnconfirmed: (DraftDestination) -> Boolean,
    resumeTask: (ShellWindow, String, StageReceipt?) -> Boolean,
    handoffTask: (ShellWindow, String, String, com.legion.orion.rebuild.workspace.Project?, (String?) -> Unit) -> Boolean,
    openFolderRel: (String) -> Unit,
    showDesktop: () -> Unit,
    openSwitcher: () -> Unit,
    openActivity: (ActivityPage) -> Unit,
    openControl: () -> Unit,
    assistantWindows: AssistantWindows,
    openNewProject: (String?) -> Unit,
    stopBatch: (JobStopBatch) -> Int?,
    openReview: (com.legion.orion.rebuild.shell.ShellJob) -> ReviewFailure?,
    stopReviewedJob: (com.legion.orion.rebuild.shell.AgentJobStop) -> Boolean,
    dismiss: () -> Unit,
) {
    val query = composer.value
    val tooLarge = query.length > MAX_AGENT_DRAFT_UNITS
    var pickingModel by remember { mutableStateOf(false) }
    var lastResult by remember { mutableStateOf<AssistantOutcome?>(null) }
    var lastClose by remember { mutableStateOf<CloseReceipt?>(null) }
    // Recreating the field after review must leave room for the measured result and Undo.
    // Opening a populated draft for review should not lift shortcuts under a finger
    // as the software keyboard appears. Hardware typing and new prompts keep focus.
    var focusQuery by remember { mutableStateOf(false) }
    var splitReview by remember { mutableStateOf<SplitReview?>(null) }
    var closing by remember { mutableStateOf<WindowCloseReview?>(null) }
    var liveSettings by remember { mutableStateOf(false) }
    var stoppingJob by remember { mutableStateOf(false) }

    var showShortcuts by rememberSaveable { mutableStateOf(false) }
    val chosenName = prefs.assistantProvider
    val history = remember(shell.windows, chosenName) { shell.assistantHistory(chosenName) }
    val selectedId = prefs.assistantSelection(chosenName)
    val conversation = history.assistantConversation(selectedId)
    val destination = prefs.draftDestination(conversation)
    var pendingConfirm by remember(destination, query, composer) { mutableStateOf<JobStopBatch?>(null) }
    fun destinationCurrent() = drafts.current === composer && composer.value == query &&
        currentDestination() == destination &&
        prefs.providerReviewCurrent(chosenName, destination.connectionRevision) &&
        prefs.selectedReviewCurrent(chosenName, selectedId)
    var resumeError by remember(chosenName, conversation?.id) { mutableStateOf(false) }
    var reviewTarget by remember { mutableStateOf<DestinationReview?>(null) }
    fun stage(request: DestinationReview) {
        if (drafts.staging) return
        val target = request.destination
        if (!request.current(composer.value, currentDestination()) || drafts.current !== composer ||
            !prefs.providerReviewCurrent(target.provider, target.connectionRevision) ||
            !prefs.selectedReviewCurrent(target.provider, if (request.existing) target.window else selectedId)) {
            resumeError = true
            return
        }
        val accepted = drafts.tryStage(target) { receipt ->
            if (request.existing) {
                conversation != null && resumeTask(conversation, request.prompt, receipt.bind(target))
            } else {
                val agent = Agent.entries.firstOrNull { it.name == target.provider }
                if (agent == null && target.provider != "Orion") return@tryStage false
                draftTask(agent, request.prompt, receipt)
                true
            }
        }
        if (accepted) dismiss() else resumeError = true
    }
    fun resumeWithDraft() {
        val request = DestinationReview(query, query.trim(), drafts.origin, destination, existing = true)
        if (drafts.needsReview(destination)) reviewTarget = request else stage(request)
    }
    val handoff = drafts.handoff
    androidx.compose.runtime.LaunchedEffect(chosenName, handoff, handoff?.saved, handoff?.saving) {
        if (handoff == null || handoff.saving || drafts.handoff !== handoff) return@LaunchedEffect
        val saved = handoff.saved
        if (saved != null) {
            val source = handoff.source
            val custom = chosenName == "Orion" || saved.provider == "Orion"
            val current = source.ui["provider"] == chosenName &&
                prefs.providerReviewCurrent(chosenName, handoff.reviewed.revision.takeIf { custom }) &&
                prefs.selectedReviewCurrent(chosenName, source.id) &&
                handoff.current(saved.provider, prefs.draftEndpoint("Orion"))
            val restored = chosenName == saved.provider && prefs.assistantSelection(chosenName) == saved.window
            val selected = restored || (current && prefs.selectSavedHandoff(source, saved))
            if (drafts.handoff !== handoff) return@LaunchedEffect
            drafts.endHandoff(handoff)
            if (selected) {
                dismiss()
            } else {
                lastResult = assistantProblem("Draft saved", "Could not switch conversations. Open the saved draft from the destination provider.")
            }
        } else if (handoff.source.ui["provider"] != chosenName && !handoff.saveFailed) {
            drafts.endHandoff(handoff)
        }
    }
    var readingWindow by remember(destination, selectedId, conversation?.open) { mutableStateOf<ShellWindow?>(null) }
    val searchOwner = rememberSaveable { java.util.UUID.randomUUID().toString() }
    val retained = drafts.searchReview
    val search = retained?.takeIf {
        it.owner == searchOwner && it.destination == destination && it.selectedId == selectedId &&
            it.window.id == conversation?.id && destinationCurrent()
    }
    if (retained != null && search == null) androidx.compose.runtime.SideEffect {
        if (drafts.searchReview === retained) drafts.searchReview = null
    }
    val activity = androidx.compose.ui.platform.LocalContext.current as? android.app.Activity
    androidx.compose.runtime.DisposableEffect(drafts, searchOwner) {
        onDispose {
            if (activity?.isChangingConfigurations != true && drafts.searchReview?.owner == searchOwner)
                drafts.searchReview = null
        }
    }
    var taskBrowser by rememberSaveable { mutableStateOf<TaskRoute?>(null) }
    // Only typed lookups use Android saved state. Voice returns to its original editor on recreation.
    var taskSearch by remember { mutableStateOf<TaskLookup?>(null) }
    fun closeTasks() {
        taskBrowser = null
        taskSearch = null
    }
    var linkedTask by rememberSaveable(chosenName) { mutableStateOf<String?>(null) }
    var choosingChat by rememberSaveable(chosenName) { mutableStateOf(false) }
    val chosenLabel = Agent.entries.firstOrNull { it.name == chosenName }?.label
        ?: if (prefs.customAgent.configured) "Orion (${prefs.customAgent.model})" else "Orion Agent"

    val context = androidx.compose.ui.platform.LocalContext.current
    val actionScope = androidx.compose.runtime.rememberCoroutineScope()
    val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
    var connecting by remember { mutableStateOf<kotlinx.coroutines.Job?>(null) }
    val readiness by model.providerReadiness.collectAsStateWithLifecycle()
    val engine = Agent.entries.firstOrNull { it.name == chosenName }
    androidx.compose.runtime.LaunchedEffect(chosenName) { model.refreshProviderReadiness() }
    // Until the owner picks one, Orion answers with an agent that is signed in.
    androidx.compose.runtime.LaunchedEffect(readiness, chosenName) {
        if (prefs.assistantProviderChosen || query.isNotBlank() || engine == null || readiness[engine]?.saved != false) return@LaunchedEffect
        Agent.entries.firstOrNull { readiness[it]?.saved == true && it != Agent.Claude }?.let { prefs.updateAssistantProvider(it.name) }
    }
    val signInNeeded = engine != null && readiness[engine] == com.legion.orion.rebuild.ui.ProviderReadiness.Missing
    val direct = conversation?.directChat(chosenName) == true
    var threadOptions by remember(conversation?.id) { mutableStateOf(false) }
    var checkingDevice by remember { mutableStateOf(false) }
    val speech = rememberResultSpeech()
    var dictate by remember { mutableStateOf<((String) -> Unit)?>(null) }
    val voice = rememberVoiceInputController(null, model, { words ->
        dictate?.invoke(words)
    }, {})
    fun chooseProject(choice: ProjectDestination) {
        if (assistantWindows.switchProject(choice, model.state.value.projects)) dismiss()
        else lastResult = assistantProblem("Project changed or busy", "List projects again to check the current windows.")
    }
    var navigationChoice by remember { mutableStateOf<NavigationRequest?>(null) }
    var adjustmentChoice by remember { mutableStateOf<AdjustmentChoice?>(null) }
    fun navigate(request: NavigationRequest, target: ShellWindow) {
        navigationChoice = null
        if ((request.action == WindowAction.Maximize || request.action == WindowAction.Float) &&
            !target.ui["group"].isNullOrBlank()) {
            lastResult = assistantProblem("Window is split", "Run Unsplit first to review which window stays in front.")
            return
        }
        try {
            assistantWindows.navigateReviewed(target, request.action)
            dismiss()
        } catch (error: IllegalArgumentException) {
            lastResult = assistantProblem("Window unavailable", "Choose an open window and try again.")
        } catch (error: IllegalStateException) {
            lastResult = assistantProblem("Window busy", "Wait for the current adjustment to finish.")
        }
    }
    fun undoClose() {
        val receipt = lastClose
        lastClose = null
        if (receipt != null && assistantWindows.undoClose(receipt)) dismiss()
        else lastResult = assistantProblem("No window to reopen", "Check Recent tasks or Activity.")
    }
    fun submit(input: String, shortcut: Boolean = false, reviewed: Boolean = false) {
        fun consume() {
            val remaining = remainingQuery(query, input, shortcut)
            if (remaining != query) drafts.edit(composer, remaining, destination)
        }
        if (connecting != null || (!shortcut && input.length > MAX_AGENT_DRAFT_UNITS)) return
        val trimmed = input.trim()
        if (trimmed.isEmpty() || pendingConfirm != null || checkingDevice || voice.isListening) return
        val lookup = taskLookup(trimmed)
        if (!shortcut) {
            if (!destinationCurrent() || input != query) {
                lastResult = assistantProblem("Draft changed", "Check the current text and destination before running again.")
                return
            }
            // Check before interpreting local commands, including stop and window controls.
            if (!reviewed && (drafts.needsReview(destination) || (lookup != null && drafts.temporary))) {
                reviewTarget = DestinationReview(query, trimmed, drafts.origin, destination, existing = false, command = true)
                return
            }
        }
        if (isAgentStopCommand(trimmed)) {
            consume()
            stoppingJob = true
            return
        }
        speech.stop()
        assistantWindows.clearPreviousResult()
        if (clippedTaskCommand(trimmed)) {
            lastResult = assistantProblem("Check the task command",
                "The first word looks incomplete. Edit it below. Nothing was run or sent.")
            return
        }
        if (lookup != null) {
            if (!lookup.valid) {
                lastResult = assistantProblem("Check the search", "Enter one line with 1 to 128 characters after the command.")
                return
            }
            // Keep the original editor and its destination intact when returning from search.
            lastResult = null
            taskSearch = lookup
            if (!drafts.temporary) taskBrowser = lookup.route
            return
        }
        taskRoute(trimmed)?.let {
            consume()
            lastResult = null
            taskBrowser = it
            return
        }
        if (incompleteWindowReference(trimmed)) {
            lastResult = assistantProblem("Check the window command",
                "The action or window ID looks incomplete. Edit it below. Nothing was run or sent.")
            return
        }
        demoRequest(trimmed)?.let {
            consume()
            lastResult = null
            model.demoWorkflow.review(it)
            return
        }
        val device = deviceAction(trimmed)
        if (device != null) {
            if (device == DeviceAction.Status) {
                checkingDevice = true
                consume()
                actionScope.launch {
                    try {
                        val detail = withContext(Dispatchers.IO) {
                            runCatching { readDeviceStatus(context.applicationContext, shell) }
                                .getOrDefault("Device readings are unavailable.")
                        }
                        lastResult = AssistantOutcome("Device status", detail) {}
                    } finally {
                        checkingDevice = false
                    }
                }
            } else {
                runCatching { device.openPanel(context) }
                    .onSuccess { consume(); dismiss() }
                    .onFailure { lastResult = assistantProblem("Could not open settings", "This device does not expose that panel. Try “Open Android settings”.") }
            }
            return
        }
        splitAction(trimmed)?.let { action ->
            lastResult = null
            consume()
            splitReview = assistantWindows.reviewSplit(shell, action)
            return
        }
        parseSplitCommand(trimmed)?.let { request ->
            lastResult = null
            assistantWindows.resizeSplit(shell.focusedPair(), request)
            consume()
            return
        }
        projectQuery(trimmed)?.let { filter ->
            consume()
            lastResult = null
            val choices = shell.projectDestinations(state.projects)
            val exact = if (filter.isBlank()) null else choices.singleOrNull { it.matches(filter) }
            if (exact != null) chooseProject(exact)
            else drafts.projectPicker = ProjectPicker(choices, filter)
            return
        }
        val navigation = shell.navigationRequest(trimmed)
        if (navigation != null) {
            consume()
            when {
                navigation.matches.isEmpty() -> lastResult = assistantProblem("No matching open window", "Check the title. For a command like Minimize this preview, focus the preview first.")
                !navigation.partial && navigation.matches.size == 1 -> navigate(navigation, navigation.matches.single())
                else -> navigationChoice = navigation
            }
            return
        }
        val adjustment = parseWindowCommand(trimmed)?.takeIf {
            shell.windowMatches(it.target, visibleOnly = true) != null
        }
        if (adjustment != null || trimmed.equals("undo window change", ignoreCase = true)) {
            lastResult = null
            if (adjustment != null) adjustmentChoice = assistantWindows.adjustOrChoose(adjustment)
            else assistantWindows.undo()
            consume()
            return
        }
        val plan = planAssistantCommand(
            raw = trimmed,
            openAppById = openApp,
            openFolderByQuery = { rel ->
                openFolderRel(rel)
                true
            },
            showDesktop = showDesktop,
            openSwitcher = openSwitcher,
            openActivity = { openActivity(ActivityPage.Attention) },
            openControl = openControl,
            newProject = openNewProject,
            toggleDeskLayout = {
                prefs.updateLayoutMode(if (prefs.layoutMode == DeskLayoutMode.Desk) DeskLayoutMode.Auto else DeskLayoutMode.Desk)
            },
            unpinDesk = { prefs.updateLayoutMode(DeskLayoutMode.Auto) },
        )
        when (plan) {
            AssistantCommandPlan.UndoClose -> {
                consume()
                undoClose()
            }
            AssistantCommandPlan.CloseFocused -> {
                consume()
                closing = shell.reviewClose()
                lastResult = if (closing == null) assistantProblem("No focused window", "Choose an open window first.") else null
            }
            AssistantCommandPlan.ReviewStopAll -> {
                val review = shell.reviewJobStops()
                if (review.targets.isEmpty()) {
                    lastResult = AssistantOutcome("No jobs to stop", "No active jobs are awaiting a stop request.") {}
                } else pendingConfirm = review
            }
            is AssistantCommandPlan.LocalAction -> {
                plan.outcome.run()
                lastResult = plan.outcome
                consume()
            }
            is AssistantCommandPlan.DelegateAgent -> {
                if (shortcut) return
                // Preserve explicit draft-only handoffs and all existing destination reviews.
                if (reviewed || drafts.temporary || (conversation != null && !direct)) {
                    stage(DestinationReview(query, plan.prompt, drafts.origin, destination, existing = false))
                    return
                }
                if (signInNeeded || (engine == null && !prefs.customAgent.configured)) {
                    lastResult = assistantProblem("Connect $chosenLabel", "Your message is still here. Connect this provider or choose another one.")
                    return
                }
                if (!selectedId.isNullOrEmpty() && conversation == null) {
                    lastResult = assistantProblem("Conversation unavailable", "Choose a conversation to continue.")
                    return
                }
                lastResult = null
                val job = actionScope.launch(start = kotlinx.coroutines.CoroutineStart.LAZY) {
                    try {
                        val error = sendOrionTurn(com.legion.orion.rebuild.shell.ShellStore.get(context),
                            model, prefs, destination, conversation, plan.prompt) {
                            drafts.current === composer && composer.value == query &&
                                lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)
                        }
                        if (error == null) consume() else lastResult = assistantProblem("Message kept", error)
                    } catch (cancelled: kotlinx.coroutines.CancellationException) {
                        throw cancelled
                    } catch (_: Exception) {
                        lastResult = assistantProblem("Could not confirm delivery", "Check the conversation before retrying.")
                    } finally {
                        connecting = null
                    }
                }
                connecting = job
                job.start()
            }
        }
    }

    var messageBox by remember { mutableStateOf<androidx.compose.ui.layout.LayoutCoordinates?>(null) }
    // One tap carries on: the words go through the same send path as anything typed here.
    var carryingOn by remember { mutableStateOf(false) }
    androidx.compose.runtime.LaunchedEffect(carryingOn, query) {
        if (carryingOn && query == CARRY_ON) { carryingOn = false; submit(query) }
    }
    val openPlan by model.plans.plan.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(Unit) {
        if (!model.plans.wanted) return@LaunchedEffect
        model.plans.wanted = false
        kotlinx.coroutines.delay(350)
        if (composer.value.isBlank()) { drafts.edit(composer, CARRY_ON, currentDestination()); carryingOn = true }
    }

    val startLive = LocalStartLive.current
    val startDesk = LocalStartDesk.current
    val liveKey = remember(context) { GeminiLiveKey.get(context.applicationContext) }
    val voiceKey by liveKey.revisions.collectAsStateWithLifecycle()
    androidx.compose.runtime.LaunchedEffect(liveKey) {
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) { liveKey.load() }
    }
    val inLiveCall = LocalLiveControls.current?.current != null
    if (liveSettings) GeminiLiveSettings(start = { revision ->
        liveSettings = false
        dismiss()
        startLive(revision)
    }) { liveSettings = false }
    OrionSheet("Ask Orion", {
        handoff?.let(drafts::endHandoff)
        dismiss()
    }, showTitle = false, focusHeader = search != null,
        onNavigateBack = if (search != null) ({ drafts.searchReview = null }) else null,
        fullScreen = true, backdrop = {
            LiveAura(Modifier.align(Alignment.BottomCenter).fillMaxWidth().fillMaxHeight(.36f).graphicsLayer { alpha = .55f }, null, null, moving = false)
        }) {
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        val focus = androidx.compose.ui.platform.LocalFocusManager.current
        fun restoreDesktop() {
            keyboard?.hide()
            focus.clearFocus()
        }
        pendingConfirm?.let { review ->
            val count = review.targets.size
            val current = review.currentIn(shell)
            androidx.activity.compose.BackHandler { pendingConfirm = null }
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("Stop all background jobs?", style = OrionType.sheetTitle)
                Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Unsaved work may be lost across windows.", style = OrionType.secondary)
                    review.targets.forEach { target ->
                        Text("${target.kind}  ·  ${target.id.take(8)}  ·  ${target.state.label}", style = OrionType.body)
                    }
                }
                if (!current) Text("Jobs changed. Cancel and run again to review the current list.", style = OrionType.secondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Cancel", { pendingConfirm = null })
                    PillButton(if (count == 1) "Stop 1 job" else "Stop $count jobs", {
                        if (pendingConfirm !== review) return@PillButton
                        pendingConfirm = null
                        val requested = if (destinationCurrent()) stopBatch(review) else null
                        lastResult = when (requested) {
                            null -> assistantProblem("Review again", "Jobs or the draft changed. No stop was requested.")
                            count -> AssistantOutcome("Stop requested", "Check Activity for final status ($count of $count).") {}
                            else -> assistantProblem("Some requests failed", "Requested $requested of $count. Check Activity.")
                        }
                        if (requested != null) drafts.edit(composer, "", destination)
                    }, enabled = current, style = PillStyle.Destructive)
                }
            }
            return@OrionSheet
        }
        reviewTarget?.let { request ->
            ReviewDestination(request, request.current(query, destination), shell, state.projects,
                cancel = { reviewTarget = null }) {
                if (reviewTarget !== request) return@ReviewDestination
                reviewTarget = null
                if (!request.current(composer.value, currentDestination())) return@ReviewDestination
                if (request.command) submit(request.text, reviewed = true) else stage(request)
            }
            return@OrionSheet
        }
        val demo = state.demo
        if (demo != null) {
            val missing = demo.request == DemoRequest.Resume && demo.project == null
            // Only launch from the sheet where the user requested the split. Dismissing
            // it during a run leaves the result for later without stealing focus.
            var openAfterChecks by remember { mutableStateOf(false) }
            androidx.compose.runtime.LaunchedEffect(openAfterChecks, demo.digest) {
                if (openAfterChecks && demo.digest != null) {
                    model.openDemo(demo, dismiss)
                    openAfterChecks = false
                }
            }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(demo.project?.name ?: "Offline web demo", style = OrionType.sheetTitle)
                if (!missing) {
                    Text(if (demo.project == null) "Create a new Orbit counter project with index.html and tests.js."
                        else "Use the saved index.html and original tests.js in this project.", style = OrionType.rowTitle)
                    Text("Run four JavaScript checks in a separate WebView with network access blocked. Then open the tested page beside its source.",
                        style = OrionType.secondary)
                }
                if (demo.message.isNotEmpty()) Text(demo.message, style = OrionType.rowTitle)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    if (demo.digest != null) PillButton("Open split view", { openAfterChecks = true },
                        style = PillStyle.Primary, enabled = !openAfterChecks)
                    else if (!demo.running && !missing) PillButton(if (demo.project == null) "Create, test and open" else "Test and open",
                        {
                            openAfterChecks = true
                            model.demoWorkflow.start(demo)
                        }, style = PillStyle.Primary, enabled = !state.creating)
                    PillButton(if (demo.running) "Stop" else if (demo.message.isEmpty()) "Cancel" else "Back", model.demoWorkflow::cancel)
                }
            }
            return@OrionSheet
        }
        val selectedReply = search?.window ?: readingWindow
        if (selectedReply != null) {
            val current = shell.assistantTarget(chosenName, selectedReply)
            val available = current != null && current.id == conversation?.id && destinationCurrent()
            val custom = prefs.customAgent.takeIf { chosenName == "Orion" }
            var snapshotItems by remember(selectedReply.id, available, custom) {
                mutableStateOf(search?.messages?.takeIf { available })
            }
            var hint by remember(selectedReply.id, available, custom) { mutableStateOf("Loading reply") }
            androidx.compose.runtime.LaunchedEffect(selectedReply.id, available, custom) {
                if (!available) {
                    hint = "Conversation changed. Open the reply again."
                    return@LaunchedEffect
                }
                if (snapshotItems != null) return@LaunchedEffect
                if (custom != null) {
                    val projectId = selectedReply.ui["customProject"]?.takeIf { it.isNotEmpty() }
                    val project = state.projects.firstOrNull { it.id == projectId && it.id != DRIVE_ID }
                    if (!custom.configured || (projectId != null && project == null)) {
                        hint = "Open the original model and workspace to read this reply."
                        return@LaunchedEffect
                    }
                    val session = model.customSession(selectedReply.id, custom.endpoint, custom.model, project)
                    session.restore()
                    val snapshot = session.state.value
                    if (!snapshot.loaded) hint = snapshot.error ?: "Could not load the conversation."
                    else if (search == null && snapshot.busy) hint = "The model is still working. Check again when it finishes."
                    else {
                        if (destinationCurrent()) snapshotItems = snapshot.items
                        else { hint = "Conversation changed."; return@LaunchedEffect }
                        hint = "No saved reply for the last message."
                    }
                    return@LaunchedEffect
                }
                val live = model.chat(selectedReply.id)?.state?.value
                if (search == null && live?.working == true) {
                    hint = "The agent is still working. Check again after it finishes."
                    return@LaunchedEffect
                }
                val items = live?.items?.takeIf { it.isNotEmpty() } ?: model.savedChat(selectedReply.id)
                if (destinationCurrent()) snapshotItems = items
                else { hint = "Conversation changed."; return@LaunchedEffect }
                hint = (items.singleOrNull() as? ChatNotice)
                    ?.takeIf { it.key == "transcript-unavailable" }?.text
                    ?: "No saved reply for the last message."
            }
            val snapshot = snapshotItems
            if (search != null && snapshot != null) {
                androidx.compose.runtime.SideEffect { search.messages = snapshot }
                AssistantThreadReader(search, selectedReply.title, snapshot, hint, { destinationCurrent() }) {
                    drafts.searchReview = null
                }
            } else {
                val answer = remember(snapshot) { snapshot?.let(::latestReply) }
                ReplyReader(selectedReply.title, answer, hint) {
                    drafts.searchReview = null
                    readingWindow = null
                }
            }
            return@OrionSheet
        }
        if (stoppingJob) {
            AgentStopSheet(shell, state.projects, cancel = { stoppingJob = false }) { job ->
                stoppingJob = false
                lastResult = if (stopReviewedJob(job))
                    AssistantOutcome("Stop requested", "Check Activity for the final state of " + job.id.take(8)) {}
                else assistantProblem("Stop unavailable", "The job changed, finished or could not be stopped. Check Activity.")
            }
            return@OrionSheet
        }
        drafts.projectReview?.let { draft ->
            val lifecycle = androidx.lifecycle.compose.LocalLifecycleOwner.current.lifecycle
            val current = draft.isCurrent(state.projects, chosenName, chosenLabel, query, prefs.draftEndpoint(chosenName))
            ReviewProjectDraft(draft, current, drafts.temporary, cancel = { drafts.takeProjectReview(draft) }) {
                if (!lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED) ||
                    !drafts.takeProjectReview(draft)) return@ReviewProjectDraft
                if (draft.isCurrent(model.state.value.projects, prefs.assistantProvider, chosenLabel, query,
                        prefs.draftEndpoint(draft.provider)) &&
                    drafts.tryStage(destination) { receipt -> createProjectDraft(draft, receipt) }) {
                    dismiss()
                } else {
                    lastResult = assistantProblem("Draft kept", "Choose the project and provider again.")
                }
            }
            return@OrionSheet
        }
        drafts.projectPicker?.let { request ->
            ProjectSwitcher(request, shell.activeId, cancel = {
                if (drafts.projectPicker === request) drafts.projectPicker = null
            }, select = { choice ->
                request.select(choice, drafts.projectPicker) { selected ->
                    drafts.projectPicker = null
                    if (request.prompt != null) drafts.projectReview = request.prompt.draft(selected.project)
                    else chooseProject(selected)
                }
            })
            return@OrionSheet
        }
        val panes = splitReview
        if (panes != null) {
            val swap = panes.action == SplitAction.Swap
            val firstSide = if (panes.layout.stacked) "Top" else "Left"
            val secondSide = if (panes.layout.stacked) "Bottom" else "Right"
            val current = assistantWindows.stillCurrent(shell, panes)
            androidx.activity.compose.BackHandler { splitReview = null }
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(if (swap) "Swap split panes?" else "Leave split screen?", style = OrionType.sheetTitle)
                if (swap) {
                    Text("$firstSide after swap · " + panes.secondTitle, style = OrionType.body)
                    Text("$secondSide after swap · " + panes.firstTitle, style = OrionType.body)
                } else {
                    Text(panes.activeTitle + " will fill the desktop. " + panes.otherTitle +
                        " will stay open behind it.", style = OrionType.body)
                }
                Text(if (current) "Both windows and their jobs stay open." else "The split changed. Cancel and review it again.",
                    style = OrionType.secondary)
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    PillButton("Cancel", { splitReview = null })
                    PillButton(if (swap) "Swap panes" else "Unsplit", {
                        splitReview = null
                        focusQuery = false
                        assistantWindows.applySplit(panes)
                    }, enabled = current, style = PillStyle.Primary)
                }
            }
            return@OrionSheet
        }
        val review = closing
        if (review != null) {
            val window = review.target
            val project = state.projects.firstOrNull { it.id == window.projectId }
            val dirty = state.sessions[window.id].hasUnsavedDocuments()
            val current = shell.reviewClose() == review
            Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("Close ${window.title}?", style = OrionType.sheetTitle)
                Text(listOfNotNull(project?.name, window.id.take(8)).joinToString(" · "), style = OrionType.secondary)
                val warning = when {
                    !current -> "The window changed. Cancel and review it again."
                    dirty -> "Save your edited files before closing. You can minimize this window instead."
                    review.retained -> "You can reopen this window. Unsaved changes and live sessions may be lost."
                    else -> "Unsaved work may be lost. This close cannot be undone."
                }
                Text(warning, style = OrionType.body)
                if (review.activeJobs.isNotEmpty()) Text(
                    "Active jobs in this window · ${review.activeJobs.size}. Minimize to keep the session open.",
                    style = OrionType.secondary)
                if (review.partners.isNotEmpty()) Text("The other pane will expand.", style = OrionType.secondary)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    PillButton("Cancel", { closing = null })
                    if (current) PillButton("Minimize instead", {
                        closing = null
                        navigate(NavigationRequest(WindowAction.Minimize, listOf(window)), window)
                    })
                    if (current && !dirty) PillButton("Close window", {
                        if (closing == review) {
                            closing = null
                            val receipt = if (model.state.value.sessions[window.id].hasUnsavedDocuments()) null
                                else assistantWindows.close(review)
                            lastClose = receipt?.takeIf { it.retained != null }
                            lastResult = when {
                                receipt == null -> assistantProblem("Window kept open", "Review the current window again.")
                                receipt.retained == null -> AssistantOutcome("Closed ${window.title}", "Window removed.") {}
                                else -> AssistantOutcome("Closed ${window.title}", "Reopen this same window without retrying work.",
                                    undo = ::undoClose) {}
                            }
                        }
                    }, style = PillStyle.Destructive, enabled = assistantWindows.pending == null)
                }
            }
            return@OrionSheet
        }
        val choice = navigationChoice
        val adjust = adjustmentChoice
        val matches = choice?.matches ?: adjust?.matches
        if (matches != null) {
            fun cancelChoice() {
                navigationChoice = null
                adjustmentChoice = null
            }
            WindowTargetPicker(
                verb = choice?.action?.name ?: "Adjust",
                matches = matches, activeId = shell.activeId, projects = state.projects,
                adjustment = adjust, cancel = ::cancelChoice,
                focus = { candidate ->
                    cancelChoice()
                    navigate(NavigationRequest(WindowAction.Focus, listOf(candidate)), candidate)
                },
            ) { candidate ->
                if (choice != null) navigate(choice, candidate)
                else if (adjust != null) {
                    cancelChoice()
                    assistantWindows.choose(adjust, candidate.id)
                }
            }
            return@OrionSheet
        }
        (taskBrowser ?: taskSearch?.route)?.let { route ->
            if (route.jobs != null) {
                androidx.compose.runtime.LaunchedEffect(Unit) { restoreDesktop() }
                WorkspaceJobs(route.jobs, shell, state.projects, ::closeTasks, openActivity,
                    initialQuery = taskSearch?.query.orEmpty(), temporary = taskBrowser == null)
                return@OrionSheet
            }
            AssistantTimeline(shell, state.projects, route = route,
                initialQuery = taskSearch?.query.orEmpty(), temporary = taskBrowser == null,
                back = ::closeTasks,
                review = { job -> openReview(job).also { if (it == null) dismiss() } },
                select = { item ->
                    actionScope.launch {
                        if (selectConversation(ConversationSelection(item))) closeTasks()
                        else model.notice("Could not switch conversations. Check your selection.")
                    }
                })
            return@OrionSheet
        }
        val request = handoff
        if (request != null && request.source.ui["provider"] == chosenName) {
            val source = request.source
            HandoffReview(request, chosenLabel, state.projects.firstOrNull { it.id == source.assistantProjectId }, prefs,
                model, if (prefs.customAgent.configured) "Orion (${prefs.customAgent.model})" else "Orion Agent",
                cancel = { drafts.endHandoff(request) },
                renew = {
                    drafts.renewHandoff(request, requireNotNull(prefs.draftEndpoint("Orion")))
                },
                stage = { destination, prompt, project ->
                    val custom = source.ui["provider"] == "Orion" || destination == "Orion"
                    drafts.handoff === request && request.current(destination, prefs.draftEndpoint("Orion")) &&
                        prefs.providerReviewCurrent(chosenName, request.reviewed.revision.takeIf { custom }) &&
                        prefs.selectedReviewCurrent(chosenName, source.id) &&
                        request.stage(destination, prefs.reserveHandoffSelection()) { receipt ->
                            handoffTask(source, destination, prompt, project, receipt)
                        }
                })
            return@OrionSheet
        }
        if (choosingChat || linkedTask != null) {
            ConversationPicker(
                title = if (linkedTask == null) "$chosenLabel conversations" else "Linked chats",
                choices = linkedTask?.let { shell.linkedChats(it) } ?: history,
                projects = state.projects, shell = shell, selected = conversation?.id,
                linked = linkedTask != null,
                back = { choosingChat = false; linkedTask = null },
                select = { item ->
                    actionScope.launch {
                        if (selectConversation(ConversationSelection(item))) {
                            linkedTask = null
                            choosingChat = false
                        } else model.notice("Could not switch conversations. Check your selection.")
                    }
                },
            )
            return@OrionSheet
        }
        val placementResult = assistantWindows.status.value.takeIf { lastResult == null && it.isNotBlank() }
        val sheetScroll = rememberScrollState()
        val composerAnchor = remember { BringIntoViewRequester() }
        var typing by remember { mutableStateOf(false) }
        var awaitingFocus by remember { mutableStateOf(true) }
        if (awaitingFocus && lastResult == null) {
            val root = androidx.compose.ui.platform.LocalView.current.rootView
            // Android can route keys to this dialog before its editor receives focus.
            // Only rescue unhandled printable keys during the initial focus handoff.
            androidx.compose.runtime.DisposableEffect(root, composer) {
                val fallback = android.view.View.OnUnhandledKeyEventListener { _, event ->
                    val inserted = awaitingFocus && event.action == android.view.KeyEvent.ACTION_DOWN &&
                        !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed &&
                        drafts.typeDuringOpen(composer, event.unicodeChar, currentDestination)
                    if (inserted) focusQuery = true
                    inserted
                }
                root.addOnUnhandledKeyEventListener(fallback)
                onDispose { root.removeOnUnhandledKeyEventListener(fallback) }
            }
        }
        // The IME can finish resizing after the field's initial cursor request.
        // The conversation actions also collapse when a draft starts. Watch layout
        // extents so typing and scrolling alone do not trigger relocation.
        if (typing) androidx.compose.runtime.LaunchedEffect(sheetScroll) {
            androidx.compose.runtime.snapshotFlow { sheetScroll.viewportSize to sheetScroll.maxValue }.collectLatest {
                androidx.compose.runtime.withFrameNanos { }
                composerAnchor.bringIntoView()
            }
        }
        fun openLive() {
            speech.stop()
            restoreDesktop()
            val ready = voiceKey
            if (ready?.canStart == true && lifecycle.currentState.isAtLeast(androidx.lifecycle.Lifecycle.State.RESUMED)) {
                LiveOrigin.from(messageBox)
                dismiss()
                startLive(ready)
            } else liveSettings = true
        }
        fun openDesk() {
            val ready = voiceKey
            if (ready?.canStart != true) { liveSettings = true; return }
            speech.stop()
            restoreDesktop()
            dismiss()
            startDesk(ready, query)
        }
        val welcome = !typing && query.isBlank() && !pickingModel && !inLiveCall &&
            !showShortcuts && lastResult == null && placementResult == null && !checkingDevice &&
            !voice.isListening && conversation == null
        val viewport = androidx.compose.ui.platform.LocalConfiguration.current
        val shortDisplay = viewport.screenHeightDp < 480
        val inlineSwitch = shortDisplay && viewport.screenWidthDp >= 560 && !inLiveCall
        val switchDraft: @Composable () -> Unit = {
            if (!pickingModel && otherDraft != null) {
                PillButton("Switch drafts", {
                    speech.stop()
                    restoreDesktop()
                    otherDraft()
                }, enabled = !checkingDevice && !voice.isListening && connecting == null)
            }
        }
        // Measure the composer first. History gets the remaining space and may scroll
        // independently when the IME or a landscape viewport limits available height.
        var options by remember { mutableStateOf(false) }
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
                // The heading is the choice of who answers.
                Box(Modifier.weight(1f)) {
                Row(Modifier.heightIn(min = 48.dp).clip(OrionShapes.control)
                    .clickable(enabled = connecting == null, role = Role.Button, onClickLabel = "Choose who answers") {
                        restoreDesktop()
                        pickingModel = !pickingModel
                    }.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(androidx.compose.ui.text.buildAnnotatedString {
                        append(if (pickingModel) "Who answers?" else "Orion")
                        // Orion is who you talk to. The agent named here does the thinking.
                        if (!pickingModel && engine != null) {
                            pushStyle(androidx.compose.ui.text.SpanStyle(color = OrionColors.secondaryLabel, fontSize = 15.sp,
                                fontWeight = androidx.compose.ui.text.font.FontWeight.Normal))
                            append("  with $chosenLabel")
                            pop()
                        }
                    }, Modifier.weight(1f, fill = false), style = OrionType.sheetTitle.copy(fontSize = 19.sp),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Icon(OrionIcons.ChevronDown, null, Modifier.size(13.dp), tint = OrionColors.secondaryLabel)
                }
                }
                if (inlineSwitch) switchDraft()
                if (query.isBlank() && !pickingModel && (conversation != null || !selectedId.isNullOrEmpty())) {
                    Box(Modifier.size(44.dp).clip(CircleShape)
                        .clickable(enabled = connecting == null && !drafts.staging &&
                            !voice.isListening && !checkingDevice, role = Role.Button, onClickLabel = "New chat") {
                            if (!destinationCurrent()) return@clickable
                            speech.stop()
                            restoreDesktop()
                            val start = prefs.draftSelection(chosenName, NEW_ORION_CHAT) {
                                prefs.assistantSelection(chosenName) == selectedId && composer.value.isBlank() &&
                                    drafts.current === composer && currentDestination() == destination
                            }
                            actionScope.launch {
                                if (start()) {
                                    lastResult = null
                                    showShortcuts = false
                                    assistantWindows.clearPreviousResult()
                                } else lastResult = assistantProblem("Conversation changed", "Check your selected chat and try again.")
                            }
                        }, contentAlignment = Alignment.Center) {
                        Icon(OrionIcons.Add, "New chat", Modifier.size(20.dp),
                            tint = OrionColors.accentText)
                    }
                }
                if (pickingModel) PillButton("Done", { pickingModel = false }, style = PillStyle.Tinted)
                else Box {
                    StageIcon(OrionIcons.More, "Orion options") { restoreDesktop(); options = true }
                    val free = !checkingDevice && !voice.isListening && connecting == null && !drafts.staging
                    if (options) OrionContextMenu(buildList {
                        if (!inLiveCall && free && query.length <= 4096 && !drafts.temporary)
                            add(OrionMenuAction("Control Orion by typing", ::openDesk, OrionIcons.Keyboard))
                        if (free && query.isBlank()) {
                            add(OrionMenuAction("Go to a project", { submit("List projects", shortcut = true) }, OrionIcons.Folder))
                            add(OrionMenuAction(if (showShortcuts) "Hide quick actions" else "Quick actions", { showShortcuts = !showShortcuts }, OrionIcons.Overview))
                            if (history.size > (if (conversation == null) 0 else 1)) add(OrionMenuAction("Conversations", { speech.stop(); choosingChat = true }, OrionIcons.Chat))
                            if (shell.windows.any { it.ui[ASSISTANT_ORIGIN] == "1" } || shell.jobs.any { it.reviewPending })
                                add(OrionMenuAction("Recent tasks", { speech.stop(); taskBrowser = TaskRoute.Recent }, OrionIcons.Activity))
                        }
                        if (free && query.isNotBlank() && !tooLarge && voice.statusText == null) add(OrionMenuAction("Send to a project", {
                            speech.stop()
                            drafts.projectPicker = ProjectPicker(
                                shell.projectDestinations(state.projects.filter { it.supportsProvider(chosenName) }),
                                prompt = ProjectPrompt(chosenName, chosenLabel, query, prefs.draftEndpoint(chosenName)),
                            )
                        }, OrionIcons.Forward))
                        add(OrionMenuAction("Live settings", { liveSettings = true }, OrionIcons.Settings))
                    }, { options = false })
                }
                StageIcon(OrionIcons.Xmark, "Close Ask Orion", size = 14) { handoff?.let(drafts::endHandoff); dismiss() }
        }
        Column(Modifier.fillMaxWidth().weight(1f).verticalScroll(rememberScrollState()),
            verticalArrangement = if (welcome) Arrangement.Center else Arrangement.Top) {
            if (pickingModel) {
                Text("Each one keeps its own conversations.", style = OrionType.secondary, modifier = Modifier.padding(horizontal = 8.dp))
                Spacer(Modifier.height(8.dp))
                AssistantProviderList(model, prefs) { pickingModel = false }
                PillButton("Gemini Live settings", { liveSettings = true }, style = PillStyle.Plain)
                PillButton("Custom model connection", { openApp("custom-api") }, style = PillStyle.Plain)
                Spacer(Modifier.height(10.dp))
            }
            if (welcome) {
                Text("What are we working on?", Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                    style = OrionType.sheetTitle.copy(fontSize = 28.sp, lineHeight = 36.sp), textAlign = androidx.compose.ui.text.style.TextAlign.Center)
            }
            // Another agent's question is answered by the owner, one tap from here.
            val asking = remember(shell.jobs) { shell.jobs.filter { it.input != null && it.windowId != conversation?.id } }
            if (!pickingModel) asking.take(2).forEach { job ->
                val who = shell.windows.firstOrNull { it.id == job.windowId }
                Row(Modifier.fillMaxWidth().padding(bottom = 8.dp).clip(OrionShapes.card).background(OrionColors.needsYou.copy(alpha = .14f)).padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text((agentShort(who?.ui?.get("provider")) ?: job.title) + " is waiting for you", style = OrionType.rowTitle.copy(fontSize = 15.sp), color = OrionColors.label)
                        Text(who?.displayTitle ?: job.summary, style = OrionType.secondary, maxLines = 1, overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
                    }
                    PillButton("Answer", { dismiss(); com.legion.orion.rebuild.shell.ShellStore.get(context).windows.focus(job.windowId, jump = true) }, style = PillStyle.Primary)
                }
            }
            openPlan?.takeIf { !pickingModel && (!it.finished || System.currentTimeMillis() - it.updatedAt < 60_000) }?.let { plan ->
                PlanCard(plan, working = connecting != null || shell.jobs.any { it.active && it.windowId == conversation?.id && !it.isOpenEndedSession },
                    carryOn = if (query.isBlank()) ({ drafts.edit(composer, CARRY_ON, destination); carryingOn = true }) else null,
                    forget = { model.plans.save(null) }, Modifier.padding(top = if (welcome) 18.dp else 0.dp, bottom = 10.dp))
            }
            if (!inlineSwitch && !pickingModel && otherDraft != null) {
                switchDraft()
                Spacer(Modifier.height(6.dp))
            }
            if (!pickingModel && !voice.isListening && !checkingDevice && !drafts.staging) {
                val focused = remember(shell.activeId, shell.navigationVersion, shell.windows, conversation?.id) {
                    shell.focusedConversation(conversation?.id)
                }
                if (focused != null) {
                    val window = focused.window
                    val provider = Agent.entries.firstOrNull { it.name == focused.provider }?.label ?: "Orion Agent"
                    val project = state.projects.firstOrNull { it.id == window.assistantProjectId }
                    val description = listOfNotNull(provider, window.title.takeUnless { it == provider },
                        project?.name, window.id.take(8)).joinToString(" · ")
                    ListCard(color = OrionColors.surface2) {
                        OrionRow("Use focused chat", subtitle = description, onClick = {
                            speech.stop()
                            restoreDesktop()
                            actionScope.launch {
                                if (!selectConversation(focused)) {
                                    lastResult = assistantProblem("Selection unavailable",
                                        "Check the focused window and try again. Your draft is still here.")
                                }
                            }
                        })
                    }
                    Spacer(Modifier.height(6.dp))
                }
            }
            if (!pickingModel && !selectedId.isNullOrEmpty() && conversation == null) {
                Text(if (history.isEmpty()) "The selected chat is unavailable. You can start a new chat."
                    else "The selected chat is unavailable. Choose another conversation to resume.",
                    style = OrionType.secondary, modifier = Modifier.padding(bottom = 6.dp))
            }
            if (direct && !pickingModel) {
                val activeTurn = remember(shell.jobs, conversation) {
                    shell.agentJobStops().singleOrNull { it.windowId == conversation.id && !it.terminal }
                }
                OrionThread(conversation, model, prefs, activeTurn, stop = { turn ->
                    if (!stopReviewedJob(turn)) lastResult = assistantProblem("Turn changed", "Check the current reply.")
                },
                    open = { if (resumeTask(conversation, "", null)) dismiss() else resumeError = true },
                    more = { threadOptions = !threadOptions }, options = threadOptions)
                Spacer(Modifier.height(8.dp))
            }
            if ((!direct || threadOptions) && !pickingModel && (shell.windows.any { it.ui[ASSISTANT_ORIGIN] == "1" } ||
                shell.jobs.any { it.reviewPending })) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (shell.jobs.any { it.active && it.kind == com.legion.orion.rebuild.shell.JobKind.Agent } &&
                        shell.agentJobStops().isNotEmpty()) {
                        PillButton("Stop job", { restoreDesktop(); stoppingJob = true },
                            enabled = !voice.isListening && !checkingDevice)
                    }
                }
                Spacer(Modifier.height(6.dp))
            }
            if ((!direct || threadOptions) && !pickingModel) conversation?.let { window ->
                val project = state.projects.firstOrNull { it.id == window.assistantProjectId }
                val draft = remember(window.id, project, prefs.customAgent.endpoint, prefs.customAgent.model) {
                    model.assistantDraft(window, prefs.customAgent, project)
                }
                val adding = query.isNotBlank()
                val canContinue = !adding || (!drafts.staging && !tooLarge && draft.canStage)
                ListCard(color = OrionColors.surface2) {
                    Row(Modifier.fillMaxWidth().padding(10.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(window.title, style = OrionType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            val hint = when {
                                resumeError -> "Conversation changed. Reopen Ask Orion."
                                drafts.staging -> "Saving draft…"
                                adding && tooLarge -> "Shorten this draft to continue."
                                adding && draft.readFailed -> "Open the chat to retry draft recovery."
                                adding && draft.recovered != null -> "Compare drafts in the chat first."
                                adding && !draft.loaded -> "Loading saved draft…"
                                adding && !canContinue -> "Saved draft kept. Clear the input to resume."
                                adding -> "Adds a draft for review"
                                !window.open -> "Reopen conversation"
                                else -> "Resume conversation"
                            }
                            Text(listOfNotNull(project?.name, shell.jobFor(window)?.state?.label, hint).joinToString(" · "),
                                style = OrionType.secondary, maxLines = 3, overflow = TextOverflow.Ellipsis)
                        }
                        PillButton(if (adding) "Add draft" else "Resume", {
                            if (adding) {
                                restoreDesktop()
                                resumeWithDraft()
                            } else if (resumeTask(window, "", null)) dismiss()
                            else resumeError = true
                        }, enabled = canContinue && !voice.isListening)
                    }
                    val findInChat = {
                        if (destinationCurrent()) {
                            speech.stop()
                            restoreDesktop()
                            drafts.searchReview = AssistantSearchReview(searchOwner, destination, selectedId, window)
                        }
                    }
                    if (adding) {
                        PillButton("Find in chat", findInChat, enabled = !checkingDevice && !voice.isListening && !drafts.staging)
                    } else {
                        // One clear action. The rest of what a past conversation offers waits behind it.
                        var chatMenu by remember(window.id) { mutableStateOf(false) }
                        PillButton(if (chatMenu) "Less" else "More", { chatMenu = !chatMenu }, style = PillStyle.Plain)
                        if (chatMenu) FlowRow(Modifier.fillMaxWidth().padding(horizontal = 10.dp, vertical = 4.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            val linked = shell.linkedChats(window.assistantTaskId).size
                            if (linked > 1) {
                                PillButton("$linked linked chats", {
                                    speech.stop()
                                    restoreDesktop()
                                    linkedTask = window.assistantTaskId
                                }, enabled = !checkingDevice && !voice.isListening)
                            }
                            PillButton("Find in chat", findInChat, enabled = !checkingDevice && !voice.isListening)
                            PillButton("Last reply", {
                                speech.stop()
                                restoreDesktop()
                                readingWindow = window
                            }, enabled = !checkingDevice && !voice.isListening)
                            PillButton("Hand off", {
                                speech.stop()
                                restoreDesktop()
                                drafts.beginHandoff(window, requireNotNull(prefs.draftEndpoint("Orion")))
                            }, enabled = !checkingDevice && !voice.isListening)
                        }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            if (placementResult != null || assistantWindows.canUndo) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    if (placementResult != null) Text(placementResult, Modifier.weight(1f), style = OrionType.secondary)
                    if (assistantWindows.canUndo) PillButton(assistantWindows.undoLabel, {
                        speech.stop()
                        restoreDesktop()
                        lastResult = null
                        assistantWindows.undo()
                    })
                }
                Spacer(Modifier.height(8.dp))
            }
            lastResult?.let { done ->
                ListCard(color = OrionColors.surface2) {
                    Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Column(Modifier.weight(1f)) {
                            Text(done.title, style = OrionType.rowTitle.copy(color = if (done.problem) OrionColors.failedText else OrionColors.finished, fontSize = 14.sp))
                            Text(done.detail, style = OrionType.secondary.copy(fontSize = 12.5.sp))
                        }
                        done.undo?.let { undo -> PillButton("Undo", { speech.stop(); lastResult = null; undo() }, style = PillStyle.Tinted) }
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
            val resultText = lastResult?.let { "${it.title}. ${it.detail}" }
                ?: placementResult?.takeIf { assistantWindows.pending == null }
            androidx.compose.runtime.DisposableEffect(resultText) {
                onDispose { speech.stop() }
            }
            if (resultText != null && !checkingDevice) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    // Separate button lifetimes so a stop press cannot become a replay on release.
                    if (speech.active) {
                        PillButton("Stop reading", { speech.stop() })
                    } else {
                        PillButton("Read aloud", {
                            restoreDesktop()
                            speech.read(resultText)
                        }, enabled = !voice.isListening)
                    }
                    val hint = speech.error ?: when {
                        speech.speaking -> "Reading result…"
                        speech.active -> "Preparing voice…"
                        else -> "Offline English voice"
                    }
                    Text(hint, Modifier.weight(1f), style = OrionType.secondary)
                }
            }
            when {
                tooLarge -> Text("Draft too long · ${query.length} / $MAX_AGENT_DRAFT_UNITS. Shorten it to continue. The full text is in memory only.",
                    style = OrionType.secondary, color = OrionColors.failedText)
                !drafts.temporary && drafts.oversizedTypedDraft -> Text(
                    "Large draft · memory only. Shorten it to fit the restore limit (${query.length} / $MAX_RESTORE_UNITS) or save a copy.",
                    style = OrionType.secondary)
                !drafts.voiceDraft && drafts.omittedOnRestore -> Text(
                    "The previous draft was too large to restore. No partial text was loaded.", style = OrionType.secondary)
            }
            if (query.isNotBlank()) {
                drafts.failedDestination?.takeUnless { drafts.staging }?.let { failed ->
                    Text(if (drafts.savedBeforeChange) "Draft saved, but the conversation changed. Your text is still here. Check Conversations before trying again."
                        else "Save unconfirmed. Your text is still here. Check the destination chat before trying again.",
                        style = OrionType.secondary, color = OrionColors.failedText)
                    val target = failed.recoveryWindow(shell)
                    if (target != null && prefs.draftDestination(target) == failed) {
                        PillButton("Check destination chat", {
                            if (drafts.failedDestination === failed && !drafts.staging && openUnconfirmed(failed)) dismiss()
                            else lastResult = assistantProblem("Chat unavailable", "Check Conversations. Your text is still here.")
                        }, enabled = !voice.isListening && !checkingDevice)
                    } else if (failed.window != null) {
                        Text("Original destination: " + failed.label(shell, state.projects, true), style = OrionType.secondary)
                    }
                }
                val source = if (drafts.temporary) "Voice draft · memory only" else "Draft"
                val started = remember(drafts.origin, shell.windows, state.projects) {
                    drafts.origin?.label(shell, state.projects, true) ?: "restored or mixed input"
                }
                if (drafts.temporary || drafts.needsReview(destination) || (conversation != null && !direct)) {
                    Text("$source from $started", style = OrionType.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                } else if (!direct && engine != null) {
                    Unit
                }
                if (drafts.needsReview(destination)) {
                    val selected = remember(destination, shell.windows, state.projects) {
                        destination.label(shell, state.projects, true)
                    }
                    Text("Selected $selected", style = OrionType.secondary, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            if (!pickingModel && !voice.isListening && (query.isNotBlank() || lastResult?.problem == true)) {
                if (signInNeeded) {
                    PillButton("Sign in to $chosenLabel", {
                        restoreDesktop()
                        dismiss()
                        val owner = com.legion.orion.rebuild.shell.ShellStore.get(context).windows
                            .open(WindowType.Agent, DRIVE_ID, "Agents")
                        model.startSignIn(engine, owner)
                    }, style = PillStyle.Tinted)
                } else if (engine == null && !prefs.customAgent.configured) {
                    PillButton("Connect model", { openApp("custom-api") }, style = PillStyle.Tinted)
                }
            }
            if (connecting != null) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text("Connecting to $chosenLabel…", Modifier.weight(1f), style = OrionType.secondary)
                    PillButton("Cancel", { connecting?.cancel() })
                }
            }
        }
        Column(Modifier.fillMaxWidth().verticalScroll(sheetScroll)) {
            com.legion.orion.rebuild.ui.ComposerBox(Modifier.bringIntoViewRequester(composerAnchor).padding(vertical = 4.dp)
                .onGloballyPositioned { messageBox = it }) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                val canRun = connecting == null && !drafts.staging && !tooLarge && query.isNotBlank() && !voice.isListening && !checkingDevice
                fun runQuery() {
                    if (!canRun) return
                    // Return desktop space to the window, but keep the field ready for
                    // the next hardware-keyboard adjustment without another tap.
                    if (parseWindowCommand(query) != null || parseSplitCommand(query) != null ||
                        query.trim().equals("undo window change", true))
                        keyboard?.hide()
                    else restoreDesktop()
                    submit(query)
                }
                val renderedRevision = drafts.openingRevision
                val input = Modifier.weight(1f).onPreviewKeyEvent {
                    val event = it.nativeKeyEvent
                    renderedRevision != drafts.openingRevision &&
                        event.action == android.view.KeyEvent.ACTION_DOWN &&
                        !event.isCtrlPressed && !event.isAltPressed && !event.isMetaPressed &&
                        drafts.typeDuringOpen(composer, event.unicodeChar, currentDestination)
                }.onFocusChanged {
                    typing = it.isFocused
                    if (it.isFocused) awaitingFocus = false
                }
                // Deck opens this sheet from the right edge. A second tap there must reach the text
                // field, never a microphone.
                if (query.isBlank() && !drafts.staging && !inLiveCall && !voice.isListening) {
                    StageIcon(OrionIcons.Dictate, "Dictate", enabled = !checkingDevice && connecting == null) {
                        speech.stop()
                        dictate = drafts.beginDictation(composer, destination)
                        voice.toggle()
                    }
                    Box(Modifier.size(44.dp).clip(CircleShape).background(OrionColors.accentFill)
                        .clickable(enabled = !checkingDevice && connecting == null, role = Role.Button, onClick = ::openLive)
                        .semantics { contentDescription = "Gemini Live" }, contentAlignment = Alignment.Center) { VoiceWave(size = 24) }
                }
                OrionField(query, {
                    if (it != query) connecting?.cancel()
                    drafts.edit(composer, it, destination)
                }, "Ask Orion…", input,
                    // Preserve literal command text and edits to dictated requests.
                    keyboard = com.legion.orion.rebuild.ui.CodeKeyboard,
                    focus = focusQuery && lastResult == null, fill = androidx.compose.ui.graphics.Color.Transparent, cursor = drafts.cursor, maxVisibleLines = if (shortDisplay) 2 else 4, onDone = ::runQuery)
                if (query.isNotBlank() || drafts.staging) {
                    val action = when {
                        drafts.staging -> "Saving…"
                        drafts.needsReview(destination) -> "Review"
                        drafts.temporary || (conversation != null && !direct) -> "Open draft"
                        else -> "Send"
                    }
                    if (action == "Send") com.legion.orion.rebuild.ui.SendButton(com.legion.orion.rebuild.ui.SendMode.Send, canRun, "Send",
                        OrionIcons.Dictate, ::runQuery)
                    else PillButton(action, ::runQuery, style = PillStyle.Primary, enabled = canRun)
                }
            }
            }
            if (voice.isListening) Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                PillButton(if (voice.finishing) "Cancel" else "Done", { speech.stop(); voice.toggle() }, style = PillStyle.Primary)
                if (!voice.finishing) PillButton("Cancel", voice.cancel)
            }
            voice.statusText?.let { Text(it, style = OrionType.secondary, maxLines = 2) }
            if (showShortcuts && query.isBlank() && !voice.isListening && !pickingModel) {
                Spacer(Modifier.height(6.dp))
                FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    assistantShortcuts.forEach { (label, command) ->
                        PillButton(label, { restoreDesktop(); submit(command, shortcut = true) })
                    }
                }
            }
        }
    }
}

@Composable
internal fun WorkbenchFolderSheet(
    workbenchApps: List<LinuxDesktopApp>,
    prefs: DesktopPrefs,
    onOpen: (LinuxDesktopApp) -> Unit,
    dismiss: () -> Unit,
) {
    OrionSheet("Workbench", dismiss, subtitle = "${workbenchApps.size} web tools") {
        Column(Modifier.heightIn(max = 420.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            ListCard(color = OrionColors.surface2) {
                workbenchApps.forEachIndexed { idx, app ->
                    val pinned = app.id in prefs.pinnedWorkbenchIds
                    OrionRow(
                        title = app.name,
                        divider = idx < workbenchApps.lastIndex,
                        onClick = { dismiss(); onOpen(app) },
                        leading = {
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(OrionColors.surface2),
                                contentAlignment = Alignment.Center) {
                                Icon(OrionIcons.BrowserWindow, null, Modifier.size(18.dp), tint = Color.White)
                            }
                        },
                        trailing = {
                            PillButton(if (pinned) "Pinned" else "Pin to Desk", { prefs.togglePinnedWorkbench(app.id) },
                                style = if (pinned) PillStyle.Tinted else PillStyle.Neutral)
                        },
                    )
                }
            }
        }
    }
}

@Composable
internal fun OrionAppStoreSheet(
    startTab: Int = 0,
    shell: ShellState,
    model: WorkspaceViewModel,
    linuxApps: List<LinuxDesktopApp>,
    onOpenLinuxApp: (LinuxDesktopApp) -> Unit,
    onOpenTool: (WindowType, String?, String?) -> Unit,
    onOpenOrionAgent: () -> Unit,
    onOpenAndroidBlender: () -> Unit,
    dismiss: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(startTab) }
    val activeSessions = shell.jobs.count { it.active }

    OrionSheet("App Store", dismiss) {
        SegmentedControl(listOf("Discover", "AI Agents", "Linux", "Updates"), tab, { tab = it },
            trackColor = OrionColors.surface2, segmentHeight = 32.dp)
        Spacer(Modifier.height(10.dp))
        val tabScroll = androidx.compose.runtime.key(tab) { rememberScrollState() }
        Column(Modifier.weight(1f, fill = false).verticalScroll(tabScroll), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (tab) {
                0 -> {
                    SectionHeader("Built for Orion Desktop")
                    ListCard(color = OrionColors.surface2) {
                        OrionRow("Code Editor", leading = { AppGlyph(systemApp("editor"), 34.dp) }, subtitle = "Edit files in tabs and ask an agent", divider = true,
                            onClick = { dismiss(); onOpenTool(WindowType.Editor, DRIVE_ID, null) })
                        OrionRow("Orion Agent", leading = { AppGlyph(systemApp("Orion"), 34.dp) }, subtitle = "Voice, chat and desktop actions", divider = true,
                            onClick = { dismiss(); onOpenOrionAgent() })
                        OrionRow("Files & Orion Drive", leading = { AppGlyph(systemApp("files"), 34.dp) }, subtitle = "Browse, import and share files", divider = true,
                            onClick = { dismiss(); onOpenTool(WindowType.Files, DRIVE_ID, null) })
                        OrionRow("Blender", leading = { AppGlyph(systemApp(ANDROID_BLENDER_APP), 34.dp) }, subtitle = "Open the Android companion", divider = true,
                            onClick = onOpenAndroidBlender)
                        OrionRow("Ubuntu Packages (APT)", leading = { AppGlyph(systemApp("linux"), 34.dp) }, subtitle = "Find and manage Linux packages",
                            onClick = { dismiss(); onOpenTool(WindowType.Packages, DRIVE_ID, null) })
                    }
                    if (linuxApps.isNotEmpty()) {
                        SectionHeader("Installed Linux Launchers")
                        ListCard(color = OrionColors.surface2) {
                            linuxApps.take(8).forEachIndexed { idx, app ->
                                OrionRow(app.name, value = if (app.graphical) "Window" else if (app.opensWeb) "Workbench" else "Terminal",
                                    divider = idx < minOf(linuxApps.lastIndex, 7),
                                    onClick = { dismiss(); onOpenLinuxApp(app) })
                            }
                        }
                    }
                }
                1 -> {
                    val readiness by model.providerReadiness.collectAsStateWithLifecycle()
                    androidx.compose.runtime.LaunchedEffect(model) { model.refreshProviderReadiness() }
                    if (activeSessions > 0) {
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
                            .background(OrionColors.needsYou.copy(alpha = .16f))
                            .border(1.dp, OrionColors.needsYou.copy(alpha = .55f), RoundedCornerShape(14.dp))
                            .padding(12.dp)) {
                            Text("Auto-update waits while $activeSessions active session(s) are running.",
                                style = OrionType.secondary.copy(color = OrionColors.needsYouText, fontWeight = FontWeight.Medium))
                        }
                    }
                    ListCard(color = OrionColors.surface2) {
                        Agent.entries.forEachIndexed { idx, agent ->
                            OrionRow(
                                title = agent.label,
                                subtitle = readiness.getValue(agent).label,
                                divider = true,
                                disclosure = true,
                                onClick = { dismiss(); onOpenTool(WindowType.Agent, DRIVE_ID, agent.name) },
                                leading = { com.legion.orion.rebuild.ui.ChatAgentBadge(agent, 30.dp) },
                            )
                        }
                        OrionRow("Orion Agent", subtitle = "Voice, chat and desktop actions",
                            disclosure = true,
                            onClick = { dismiss(); onOpenOrionAgent() },
                            leading = { AppGlyph(systemApp("Orion"), 30.dp) })
                    }
                }
                2 -> {
                    SectionHeader("Desktop apps")
                    ListCard(color = OrionColors.surface2) {
                        com.legion.orion.rebuild.runtime.LinuxCatalog.apps.forEachIndexed { index, item ->
                            val have = linuxApps.firstOrNull { it.id == "linux:" + item.launcher } ?: linuxApps.firstOrNull { it.graphical && it.name.startsWith(item.name, true) }
                            val busy = shell.jobs.any { it.active && it.title == "Get ${item.name}" }
                            OrionRow(item.name, subtitle = item.about, divider = index < com.legion.orion.rebuild.runtime.LinuxCatalog.apps.lastIndex, trailing = {
                                if (busy) com.legion.orion.rebuild.ui.theme.OrionActivitySpinner(size = 18.dp)
                                else PillButton(if (have != null) "Open" else "Get", { dismiss(); if (have != null) onOpenLinuxApp(have) else model.getLinuxApp(item) },
                                    style = if (have != null) PillStyle.Neutral else PillStyle.Tinted)
                            })
                        }
                    }
                    Text("From Ubuntu. Anything else you or an agent install with apt appears on Home too.", style = OrionType.secondary)
                    SectionHeader("Developer Toolchains")
                    ListCard(color = OrionColors.surface2) {
                        listOf(
                            Triple("Python + Git + ripgrep", "python3 python3-pip python3-venv git ripgrep", "Essential Python & search"),
                            Triple("Node.js + npm", "nodejs npm", "Expo / React Native / Web servers"),
                            Triple("C / C++ & CMake", "build-essential cmake gdb", "Native ARM64 compiling"),
                            Triple("Open Install Tool (APT)", "", "Search or upgrade any Ubuntu package"),
                        ).forEachIndexed { idx, (label, pkgs, desc) ->
                            OrionRow(label, subtitle = desc, divider = idx < 3, onClick = {
                                dismiss()
                                if (pkgs.isEmpty()) onOpenTool(WindowType.Packages, DRIVE_ID, null)
                                else model.packageCommand("Install", pkgs)
                            })
                        }
                    }
                }
                else -> {
                    SectionHeader("Available Maintenance")
                    ListCard(color = OrionColors.surface2) {
                        OrionRow("Refresh APT package index", value = "apt update", divider = true, onClick = {
                            dismiss(); model.packageCommand("Refresh")
                        })
                        OrionRow("Upgrade Ubuntu packages",
                            value = if (activeSessions > 0) "Paused ($activeSessions active)" else "apt upgrade",
                            divider = true,
                            onClick = {
                                dismiss()
                                if (activeSessions > 0) model.notice("Wait for $activeSessions active job(s) before upgrading packages.")
                                else model.packageCommand("Upgrade")
                            })
                        OrionRow("Agent setup & CLI updates", subtitle = "Providers update independently", onClick = {
                            dismiss(); onOpenTool(WindowType.Agent, DRIVE_ID, null)
                        })
                    }
                }
            }
        }
    }
}
