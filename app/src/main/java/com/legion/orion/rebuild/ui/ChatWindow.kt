package com.legion.orion.rebuild.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.animation.togetherWith
import androidx.compose.animation.core.animateFloat
import com.legion.orion.rebuild.ui.shell.sessionTitle
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.input.key.type
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.shell.AppGlyph
import com.legion.orion.rebuild.ui.shell.ReplyReader
import com.legion.orion.rebuild.ui.shell.LocalLaunch
import com.legion.orion.rebuild.ui.shell.LocalProjectActions
import com.legion.orion.rebuild.ui.shell.ShellIcon
import com.legion.orion.rebuild.ui.shell.nameOf
import com.legion.orion.rebuild.ui.shell.osApps
import com.legion.orion.rebuild.ui.shell.rememberKeyboardVisible
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val CONTEXT_HEADER = "Project files to consider (paths relative to the current workspace):"

/** Pro desktop AI workspace window unified across Claude Code, Codex, Antigravity and Grok. */
@Composable
internal fun AgentChatWindow(window: ShellWindow, agent: Agent, model: WorkspaceViewModel, projects: List<Project>) {
    val chat = model.chat(window.id)
    var saved by remember(window.id) { mutableStateOf<List<ChatItem>>(emptyList()) }
    LaunchedEffect(window.id, chat) {
        saved = if (chat == null) model.savedChat(window.id) else emptyList()
    }
    val state = if (chat == null) AgentChatState(agent, items = saved, ended = true) else {
        val frames = remember(chat) { chat.state.presentationFrames() }
        val initialFrame = remember(chat) { chat.state.replayCache.single() }
        frames.collectAsStateWithLifecycle(initialValue = initialFrame).value
    }
    AgentChatContent(window, agent, model, projects, chat, state)
}

@Composable
internal fun AgentChatContent(
    window: ShellWindow, agent: Agent, model: WorkspaceViewModel, projects: List<Project>,
    chat: NativeAgentChat?, state: AgentChatState,
) {
    val context = LocalContext.current
    val store = remember(context) { ShellStore.get(context) }
    val launch = LocalLaunch.current
    val actions = LocalProjectActions.current
    val keyboard = rememberKeyboardVisible()
    val scope = rememberCoroutineScope()
    val project = projects.firstOrNull { it.id == window.projectId }
    val projectLabel = project?.name ?: projects.nameOf(window.projectId)
    val signIn by model.signIn.collectAsStateWithLifecycle()
    val backup = project?.let { model.queueBackup(window, agent, it.root) }
    val recovered = backup?.recovered.orEmpty()
    val hasOfficial = OfficialAgentApp.entries.any { it.agent == agent }
    val readiness by model.providerReadiness.collectAsStateWithLifecycle()
    val savedSignIn = readiness.getValue(agent).saved
    val missingSignIn = agent != Agent.Claude && savedSignIn == false
    val openTerminal = { model.switchAgentView(window, agent, chat = false) }
    val newChat = {
        launch?.invoke(WindowType.Agent, window.projectId, agent.name, false)
        Unit
    }
    val openGit = {
        if (actions != null) actions.openBeside(WindowType.Git)
        else launch?.invoke(WindowType.Git, window.projectId, null, false)
        Unit
    }
    val openToolBeside: (WindowType) -> Unit = { type ->
        if (actions != null) actions.openBeside(type)
        else launch?.invoke(type, window.projectId, null, false)
    }

    var panel by rememberSaveable(window.id) { mutableStateOf("") }
    var focusCategory by rememberSaveable(window.id) { mutableStateOf<String?>(null) }
    LaunchedEffect(panel, state.connected) {
        if (panel == "account" || state.connected) model.refreshProviderReadiness()
    }
    val draftState = remember(window.id) { model.agentDraft(window.id) }
    var draft: String by draftState
    var editingMessage by rememberSaveable(window.id, stateSaver = MessageEdit.saver) {
        mutableStateOf<MessageEdit?>(null)
    }
    var references by remember(draftState, agent, window.projectId, project?.root, window.ui["agentBuild"]) {
        draftState.attachments.forChat(window, agent, project?.root)
    }
    var selection by remember(window.id) { mutableStateOf<TranscriptMatch?>(null) }
    var highlight by remember(window.id) { mutableStateOf<TranscriptMatch?>(null) }
    var composerFocused by remember { mutableStateOf(false) }
    var lightboxFile by remember { mutableStateOf<java.io.File?>(null) }

    val follow = window.ui["chatFollow"] != "off"
    val showActivity = window.ui["chatActivity"] != "off"
    val showThinking = window.ui["chatThinking"] != "off"
    val showArtifacts = window.ui["chatArtifacts"] != "off"
    val showInlineDiffs = window.ui["chatInlineDiffs"] != "off"
    var pinned by rememberSaveable(window.id) { mutableStateOf(FirstMessages.waiting[window.id] != null) }
    val list = rememberLazyListState()
    val turnStart = if (state.working) state.items.indexOfLast { it is UserMessage && !it.queued }.coerceAtLeast(0)
        else state.items.size
    val earlierItems = state.items.subList(0, turnStart)
    val currentItems = state.items.subList(turnStart, state.items.size)
    val earlier = remember(earlierItems, showActivity, showThinking) { ChatTranscriptSlice(earlierItems, showActivity, showThinking) }
    val current = remember(currentItems, showActivity, showThinking) { ChatTranscriptSlice(currentItems, showActivity, showThinking) }
    val messages = remember(earlier, current) { chatSlices(earlier.messages, current.messages) }
    val pendingApprovals = remember(earlier, current) { chatSlices(earlier.approvals, current.approvals) }
    val earlierBlocks = remember(earlier, state.working) {
        buildChatDisplayBlocks(earlier.messages, state.working, activateTrailing = false)
    }
    val currentBlocks = remember(current, state.working) { buildChatDisplayBlocks(current.messages, state.working) }
    val timelineBlocks = remember(earlierBlocks, currentBlocks) { chatSlices(earlierBlocks, currentBlocks) }
    val totalAdded = earlier.added + current.added
    val totalRemoved = earlier.removed + current.removed
    val latestError = current.latestError ?: earlier.latestError
    val authenticationError = remember(latestError) {
        latestError?.text?.let { text ->
            listOf("not logged in", "not authenticated", "auth_required", "authentication required", "login required",
                "sign in to continue", "works with an anthropic api key")
                .any { text.contains(it, ignoreCase = true) }
        } == true
    }
    val hasReply = earlier.hasReply || current.hasReply
    val needsSignIn = authenticationError || missingSignIn && (state.connected || state.ended) && !hasReply

    // Cache project root entries for inline @ file mention autocomplete.
    var quickFiles by remember(project?.id) { mutableStateOf<List<WorkspaceEntry>>(emptyList()) }
    LaunchedEffect(project?.id) {
        if (project != null) {
            quickFiles = runCatching { model.agentContextEntries(project, "") }.getOrDefault(emptyList())
        }
    }

    val preview = earlier.firstPrompt ?: current.firstPrompt
    LaunchedEffect(window.id, preview) {
        if (!preview.isNullOrBlank() && preview != window.ui["chatPreview"]) {
            store.windows.saveUi(window.id, mapOf("chatPreview" to preview))
        }
    }
    val hasTimeline = timelineBlocks.isNotEmpty() || recovered.isNotEmpty() || state.unsent.isNotEmpty() || state.working
    val timeline = rememberTimelineFollow(list, hasTimeline, follow)
    LaunchedEffect(selection) {
        selection?.let { match ->
            val targetKey = match.key
            val blockIdx = timelineBlocks.indexOfFirst { block ->
                when (block) {
                    is SingleDisplayBlock -> block.item.key == targetKey
                    is ActivityGroupBlock -> block.items.any { it.key == targetKey }
                }
            }
            if (blockIdx >= 0) {
                timeline.reveal(if (pinned) minOf(blockIdx, turnIndex(timelineBlocks).takeIf { it >= 0 } ?: blockIdx) else blockIdx)
                highlight = match
                delay(6000)
                highlight = null
            } else model.notice("This message is no longer in the conversation.")
        }
        selection = null
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) model.exportChat(uri, conversationMarkdown(window.title, agent, chat?.state?.value?.items ?: state.items))
    }

    val voiceController = rememberVoiceInputController(
        project = project,
        model = model,
        onTranscriptDelta = { spoken ->
            draft = if (draft.isBlank()) spoken else "$draft $spoken"
        },
        onAudioFileRecorded = { audioRel ->
            if (audioRel !in references && references.size < 8) references = references + audioRel
        },
    )

    var readingReply by remember(window.id, chat, state.working, LocalWindowActive.current) { mutableStateOf<String?>(null) }
    if (LocalWindowActive.current) readingReply?.let { reply ->
        OrionSheet("Reply", { readingReply = null }) {
            ReplyReader(window.title, reply, "") { readingReply = null }
        }
    }
    val flight = LocalSendFlight.current
    val keyboardControl = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
    val fieldBounds = remember { arrayOfNulls<androidx.compose.ui.geometry.Rect>(1) }
    val canSend = draftState.loaded && !voiceController.isListening && !voiceController.isAudioClipRecording && state.connected && !state.ended && !state.configuring && (draft.isNotBlank() || references.isNotEmpty())
    // A conversation from earlier is just a conversation. Its next message wakes the agent, then goes out.
    val asleep = state.ended && !needsSignIn && messages.isNotEmpty()
    val canWake = asleep && draftState.loaded && !voiceController.isListening && !voiceController.isAudioClipRecording && (draft.isNotBlank() || references.isNotEmpty())
    val send = send@{
        if (canWake) {
            FirstMessages.waiting[window.id] = draft.trim()
            pinned = true
            keyboardControl?.hide()
            timeline.sent()
            flight.launch(window.id, draft, fieldBounds[0])
            model.startChat(window, agent)
            return@send
        }
        if (canSend && chat != null) {
            if (model.chat(window.id) !== chat || store.state.value.agentHandoffTarget(window, agent) == null) {
                model.notice("Chat changed. Check the draft before sending.")
                return@send
            }
            val mediaFiles = attachmentFiles(references) { path ->
                project?.let { model.resolveProjectFile(it, path) }
            }
            if (mediaFiles == null) {
                model.notice("An attachment is unavailable. Remove or reattach it. Nothing was sent.")
                return@send
            }
            val prompt = buildString {
                append(draft.trim())
                if (references.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    appendLine(CONTEXT_HEADER)
                    references.forEach { appendLine("- $it") }
                }
            }
            if (!chat.acceptDraft(prompt, mediaFiles)) {
                model.notice("Chat unavailable. Your message and attachments are still here.")
                return@send
            }
            val sent = draft
            draft = ""
            references = emptyList()
            pinned = true
            keyboardControl?.hide()
            timeline.sent()
            if (FirstMessages.waiting.remove(window.id) == null && !state.working) flight.launch(window.id, sent, fieldBounds[0])
        }
    }
    // The first message was already sent from Home. It goes out as soon as the agent can take it.
    val first = FirstMessages.waiting[window.id]
    LaunchedEffect(first, canSend, needsSignIn, state.ended, chat) {
        when {
            first == null -> Unit
            needsSignIn -> FirstMessages.waiting.remove(window.id)
            // Starting takes a moment. If the agent does not come up, the message goes back in the box.
            chat == null || state.ended -> { delay(if (chat == null) 45_000 else 8_000); FirstMessages.waiting.remove(window.id) }
            draftState.loaded && draft.trim() != first -> FirstMessages.waiting.remove(window.id)
            canSend -> send()
        }
    }
    val addContext = { if (project != null) panel = "attach" else model.notice("Open a project folder to attach files or media.") }
    val closePanel = { panel = "" }
    val agentTitle = agent.label.removeSuffix(" CLI")
    val modelOption = state.settings.firstOrNull { it.category == "model" }
    val effortOption = state.settings.firstOrNull { it.category == "thought_level" }
    val modeOption = state.settings.firstOrNull { it.category == "mode" }
    // Everything that decides how the agent works, in one line and behind one tap.
    val setup = listOfNotNull(modelOption?.currentLabel ?: state.model, effortOption?.currentLabel, modeOption?.currentLabel)
        .filter { it.isNotBlank() }.joinToString("  ·  ").ifEmpty { "Model and access" }
    val workspaceState by model.state.collectAsStateWithLifecycle()
    val blenderPluginProjects by model.blenderPluginProjects.collectAsStateWithLifecycle()
    val (_, gitAccountSummary) = remember(workspaceState.gitAccounts, workspaceState.projectGitBindings, project?.id) {
        resolveProjectGitSummary(workspaceState.gitAccounts, project?.id?.let { workspaceState.projectGitBindings[it] })
    }

    when (panel) {
        "doctor" -> ProjectDoctorSheet(project, "", model, closePanel)
        "plugins" -> AgentPluginsSheet(window.projectId, projectLabel, model, closePanel)
        "settings" -> AgentSettingsSheet(
            state = state,
            initialFocusCategory = focusCategory,
            projectName = projectLabel,
            gitAccountLabel = gitAccountSummary,
            signedIn = savedSignIn,
            follow = follow,
            showActivity = showActivity,
            showThinking = showThinking,
            showArtifacts = showArtifacts,
            showInlineDiffs = showInlineDiffs,
            onFollow = { store.windows.saveUi(window.id, mapOf("chatFollow" to if (it) "on" else "off")) },
            onActivity = { store.windows.saveUi(window.id, mapOf("chatActivity" to if (it) "on" else "off")) },
            onThinking = { store.windows.saveUi(window.id, mapOf("chatThinking" to if (it) "on" else "off")) },
            onArtifacts = { store.windows.saveUi(window.id, mapOf("chatArtifacts" to if (it) "on" else "off")) },
            onInlineDiffs = { store.windows.saveUi(window.id, mapOf("chatInlineDiffs" to if (it) "on" else "off")) },
            onChoose = { id, value -> chat?.let { it.setOption(id, value); model.rememberAgentChoice(it.state.value.agent, id, value) } },
            openTerminal = { closePanel(); openTerminal() },
            openAccount = { panel = "account" },
            openPlugins = { panel = "plugins" },
            pluginsLabel = if (window.projectId?.let { it in blenderPluginProjects } == true) "Blender on" else "",
            openDoctor = if (project != null) ({ panel = "doctor" }) else null,
            openOfficial = if (hasOfficial) ({ panel = "official" }) else null,
            openGitAccount = {
                panel = if (workspaceState.gitAccounts.isEmpty() || project == null) "gitAccountsManager" else "gitAccount"
            },
            openInstructions = { path -> closePanel(); model.openChatTarget(path, origin = window, beside = true) },
            onInsertCommand = { cmd -> draft = if (draft.isBlank()) "$cmd " else "$draft $cmd "; closePanel() },
            dismiss = closePanel,
        )
        "gitAccount" -> project?.let { p ->
            ProjectGitAccountSheet(
                projectId = p.id,
                projectName = projectLabel,
                state = workspaceState,
                model = model,
                onManageAccounts = { panel = "gitAccountsManager" },
                onDismiss = closePanel,
            )
        }
        "gitAccountsManager" -> GitAccountsManagerSheet(
            state = workspaceState,
            model = model,
            projectId = project?.id,
            onDismiss = closePanel,
        )
        "account" -> AgentSetupSheet(agent, model, readiness.getValue(agent), dismiss = closePanel)
        "sessions" -> AgentConversationPicker(
            current = window,
            agent = agent,
            model = model,
            store = store,
            chat = true,
            dismiss = closePanel,
        )
        "official" -> OfficialAgentApps(
            projectId = window.projectId,
            provider = agent,
            openSourceTerminal = if (model.hasSourceBuild(agent)) ({ model.openSourceTerminal(window, agent) }) else null,
            dismiss = closePanel,
        )
        "attach" -> MultimodalAttachSheet(
            project = project,
            model = model,
            onAttached = { rel -> if (rel !in references && references.size < 8) references = references + rel },
            onOpenWorkspaceFiles = { panel = "files" },
            onDismiss = closePanel,
        )
        "files" -> if (project != null) AgentContextSheet(
            project = project,
            model = model,
            selected = references,
            onToggle = { path ->
                if (path in references) references = references - path
                else if (references.size < 8) references = references + path
                else model.notice("Add up to eight files per message.")
            },
            onImported = { path -> if (path !in references && references.size < 8) references = references + path },
            dismiss = closePanel,
        )
        "search" -> AgentTranscriptSearch(
            earlier = earlier,
            current = current,
            onJump = { match ->
                highlight = null
                selection = match
                closePanel()
            },
            dismiss = closePanel,
        )
        "commands" -> AgentCommandsSheet(
            commands = state.commands,
            insert = { command ->
                draft = if (draft.isBlank()) "$command " else "$draft $command "
                closePanel()
            },
            dismiss = closePanel,
        )
        "rename" -> TextPrompt("Rename conversation", "Conversation name", "Rename", closePanel, initial = window.sessionTitle) { title ->
            store.windows.rename(window.id, title.trim().take(80))
            closePanel()
        }
    }
    if (LocalWindowActive.current) lightboxFile?.let { file ->
        MediaImageLightbox(
            file = file,
            onOpenExternal = { model.openExternal(file) },
            onAttachToReply = if (project != null) {
                {
                    val rel = file.relativeToOrNull(project.root)?.invariantSeparatorsPath
                    if (rel == null || !attachmentPath(rel)) model.notice("Choose a file inside this workspace.")
                    else if (rel !in references && references.size < 8) references = references + rel
                }
            } else null,
            onDismiss = { lightboxFile = null },
        )
    }
    if (LocalWindowActive.current) signIn?.let { AgentSignInSheet(it, model) }
    if (LocalWindowActive.current) editingMessage?.let { edit ->
        fun valid() = editingMessage === edit && store.state.value.agentHandoffTarget(window, agent) != null
        MessageEditSheet(edit, chat, state,
            apply = { valid() && edit.applyTo(model.chat(window.id)) },
            stage = { valid() && references.isEmpty() && draftState.stageIfEmpty(it) },
            close = { if (editingMessage === edit) editingMessage = null })
    }

    val room = remember { mutableStateOf(androidx.compose.ui.unit.IntSize(0, 0)) }
    val density = androidx.compose.ui.platform.LocalDensity.current
    fun below(limit: Dp, size: Int) = size > 0 && size < with(density) { limit.toPx() }
    Box(Modifier.fillMaxSize().background(OrionColors.bg).onSizeChanged { room.value = it }) {
        val narrowWidth by remember { derivedStateOf { below(340.dp, room.value.width) } }
        val tightHeight by remember { derivedStateOf { below(460.dp, room.value.height) } }
        val slimHeight by remember { derivedStateOf { below(190.dp, room.value.height) } }
        val crampedHeight by remember { derivedStateOf { below(380.dp, room.value.height) } }
        val compactApproval by remember { derivedStateOf { below(360.dp, room.value.height) } }
        Column(Modifier.fillMaxSize()) {
        // A sideways phone has room for the keyboard and the message box, and nothing else.
        if (!(keyboard && slimHeight)) ToolHeader(
            title = window.sessionTitle.ifBlank { agentTitle },
            subtitle = when {
                needsSignIn -> "Sign in to start"
                state.ended && FirstMessages.waiting[window.id] == null -> projectLabel
                pendingApprovals.isNotEmpty() -> "Waiting for you"
                state.configuring -> "Applying settings"
                state.working -> "Working in $projectLabel"
                !state.connected -> "Starting in $projectLabel"
                else -> projectLabel
            },
            onTitle = { panel = "sessions" },
            menuLabel = "Conversation actions",
            leading = { Box {
                ChatAgentBadge(agent, 30.dp)
                val dot = when {
                    needsSignIn || pendingApprovals.isNotEmpty() -> OrionColors.needsYou
                    state.working -> OrionColors.accentText
                    state.ended || !state.connected -> OrionColors.secondaryLabel
                    else -> OrionColors.finished
                }
                Box(Modifier.align(Alignment.BottomEnd).offset(2.dp, 2.dp).size(11.dp).background(OrionColors.bg, CircleShape).padding(2.dp)
                    .background(dot, CircleShape))
            } },
            menu = {
                val transcript = hasReply || preview != null
                buildList {
                    add(OrionMenuAction("New conversation", newChat, OrionIcons.NewSession))
                    add(OrionMenuAction("Conversations", { panel = "sessions" }, OrionIcons.Chat))
                    if (actions != null) add(OrionMenuAction("Use another agent", { actions.pickAgent.invoke() }, OrionIcons.Swap))
                    add(OrionMenuAction("Continue in terminal", openTerminal, OrionIcons.Terminal, dividerAfter = true))
                    if (transcript) add(OrionMenuAction("Find", { panel = "search" }, OrionIcons.Find))
                    add(OrionMenuAction("Rename", { panel = "rename" }, OrionIcons.Rename))
                    if (transcript) {
                        add(OrionMenuAction("Copy conversation", { copyChatText(context, "Conversation",
                            conversationMarkdown(window.title, agent, chat?.state?.value?.items ?: state.items)) }, OrionIcons.Copy))
                        add(OrionMenuAction("Export as Markdown", { export.launch("orion-conversation.md") }, OrionIcons.Download, dividerAfter = true))
                    }
                    add(OrionMenuAction("$agentTitle settings", { focusCategory = null; panel = "settings" }, OrionIcons.Settings))
                }
            },
        ) {
            if (project != null && (earlier.editCount + current.editCount > 0 || totalAdded > 0 || totalRemoved > 0)) Row(
                Modifier.height(44.dp).clip(OrionShapes.control).clickable(role = Role.Button, onClick = openGit)
                    .semantics { contentDescription = "Review project changes" }.padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                val counts = OrionType.code.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                if (totalAdded == 0 && totalRemoved == 0) Text("Changes", style = OrionType.rowTitle.copy(fontSize = 13.sp), color = OrionColors.accentText)
                if (totalAdded > 0) Text("+$totalAdded", style = counts, color = OrionColors.finished)
                if (totalRemoved > 0) Text("−$totalRemoved", style = counts, color = OrionColors.failedText)
            }
        }

        val emptyTimeline = timelineBlocks.isEmpty() && pendingApprovals.isEmpty() && first == null
        val signInButton: @Composable () -> Unit = {
            // Anthropic keeps subscriptions for its own programs, so a signed-in owner goes on in Claude Code itself.
            if (agent == Agent.Claude && savedSignIn == true) PillButton("Continue in Claude Code", {
                model.openOwnScreen(window, agent, messages.filterIsInstance<UserMessage>().lastOrNull()?.text)
            }, style = PillStyle.Primary)
            else if (agent == Agent.Claude) PillButton("Claude Code account options", { panel = "account" }, style = PillStyle.Primary)
            else PillButton("Sign in to $agentTitle", { model.startSignIn(agent, window) }, style = PillStyle.Primary)
        }
        val turnAt = remember(timelineBlocks) { turnIndex(timelineBlocks) }
        // Only the end of an answer offers actions, not every sentence the agent says on the way.
        val answers = remember(messages, state.working) {
            messages.filterIndexed { at, item -> item is AgentText && !item.thought &&
                messages.getOrNull(at + 1).let { it is UserMessage || it == null && !state.working } }.mapTo(HashSet()) { it.key }
        }
        val blockRow: @Composable (ChatDisplayBlock) -> Unit = { block ->
                    when (block) {
                        is ActivityGroupBlock -> ActivityGroupCard(
                            group = block,
                            activeTurnStartedAtMs = state.activeTurnStartedAtMs,
                            stoppedReason = if (!state.working && block == timelineBlocks.lastOrNull()) state.lastStopReason else null,
                            canOpenFiles = project != null,
                            showInlineDiffs = showInlineDiffs,
                            resolveFile = { target -> project?.let { model.findProjectFile(it, target) }?.second?.takeIf { it.isFile } },
                            onOpenFile = { path -> model.openChatTarget(path, origin = window, beside = true) },
                            onOpenImage = { f -> lightboxFile = f },
                            onOpenGit = openGit,
                            onCopy = { copyChatText(context, "Tool detail", it) },
                            renderToolRow = { tool ->
                                ToolStepRow(
                                    item = tool,
                                    canOpenFiles = project != null,
                                    showInlineDiffs = showInlineDiffs,
                                    onOpenFile = { path -> model.openChatTarget(path, origin = window, beside = true) },
                                    onOpenGit = openGit,
                                    onCopy = { copyChatText(context, "Tool detail", it) },
                                )
                            },
                            renderThoughtRow = { thought, active -> ThoughtAccordion(thought, active) },
                            renderPlanRow = { plan -> PlanProgressCard(plan) },
                            renderApprovalRow = { approval -> AnsweredApprovalCard(approval) },
                        )
                        is SingleDisplayBlock -> CompositionLocalProvider(
                            LocalTranscriptMatch provides highlight?.takeIf { it.key == block.key },
                        ) {
    when (val item = block.item) {
                                is UserMessage -> Box(Modifier.padding(top = 6.dp, bottom = 2.dp)) {
                                    UserBubble(
                                        item,
                                        modifier = Modifier.landing(window.id, block === timelineBlocks.getOrNull(turnAt)),
                                        resolveFile = { target -> project?.let { model.findProjectFile(it, target) }?.second?.takeIf { it.isFile } },
                                        onOpenImage = { f -> lightboxFile = f },
                                        onEdit = { editingMessage = MessageEdit(item, chat) },
                                        next = state.nextMessageKey == item.key,
                                        onSendNow = if (item.queued && chat != null && state.connected && !state.ended &&
                                            state.nextMessageKey == null) ({
                                            if (model.chat(window.id) !== chat ||
                                                store.state.value.agentHandoffTarget(window, agent) == null ||
                                                !chat.sendNow(QueuePromotion(item, state))) {
                                                model.notice("The queue changed. Check the current turn before trying again.")
                                            }
                                        }) else null,
                                    )
                                }
                                is AgentText -> if (item.thought) ThoughtAccordion(item, active = state.working && messages.lastOrNull() == item)
                                else ReplyBlock(
                                    text = item.text,
                                    live = state.working && messages.lastOrNull() === item,
                                    finished = item.key in answers,
                                    project = project,
                                    // The files belong to the answer, not to every mention on the way there.
                                    showArtifacts = showArtifacts && item.key in answers,
                                    resolveFile = { target ->
                                        val resolved = project?.let { model.findProjectFile(it, target) }
                                        resolved?.second?.takeIf { f -> f.isFile }
                                    },
                                    onOpenTarget = { target ->
                                        val resolvedImg = project?.let { model.findProjectFile(it, target) }?.second
                                            ?.takeIf { it.isFile && it.extension.lowercase() in setOf("png", "jpg", "jpeg", "webp") }
                                        if (resolvedImg != null) lightboxFile = resolvedImg
                                        else model.openChatTarget(target, origin = window, beside = true)
                                    },
                                    onOpenExternal = { file -> model.openExternal(file) },
                                    onCopy = { copyChatText(context, "Agent response", it) },
                                    onRead = if (state.working || voiceController.isListening || voiceController.isAudioClipRecording)
                                        null else { -> readingReply = item.text },
                                )
                                is ToolItem -> ToolStepRow(
                                    item = item,
                                    canOpenFiles = project != null,
                                    showInlineDiffs = showInlineDiffs,
                                    onOpenFile = { path -> model.openChatTarget(path, origin = window, beside = true) },
                                    onOpenGit = openGit,
                                    onCopy = { copyChatText(context, "Tool detail", it) },
                                )
                                is PlanItem -> PlanProgressCard(item)
                                is PermissionItem -> AnsweredApprovalCard(item)
                                is ChatNotice -> NoticeLine(item)
                            }
                        }
                    }
        }
        val turnStatus: @Composable () -> Unit = {
                if (state.working && timelineBlocks.lastOrNull() !is ActivityGroupBlock && messages.lastOrNull() !is AgentText) {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        ThinkingDots()
                    }
                } else if (!state.working && state.lastStopReason != null && timelineBlocks.isNotEmpty()) {
                    val durSec = state.lastTurnDurationMs?.div(1000L)?.coerceAtLeast(1L)
                    val label = when (state.lastStopReason) {
                        "stopped" -> if (durSec != null) "Stopped after ${durSec}s" else "Stopped by user"
                        "error" -> if (durSec != null) "Turn interrupted after ${durSec}s" else "Turn interrupted"
                        else -> if (durSec != null) "Completed in ${durSec}s" else "Completed"
                    }
                    Row(
                        Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Box(
                            Modifier.size(6.dp).clip(CircleShape).background(
                                when (state.lastStopReason) {
                                    "stopped" -> OrionColors.needsYouText
                                    "error" -> OrionColors.failedText
                                    else -> OrionColors.finished
                                },
                            ),
                        )
                        Text(label, style = OrionType.secondary.copy(fontSize = 11.5.sp))
                    }
                }
        }
        val viewport = remember { mutableIntStateOf(0) }
        // Conversation reading canvas
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(
                Modifier.align(Alignment.TopCenter).widthIn(max = 820.dp).fillMaxSize()
                    .onSizeChanged { viewport.intValue = it.height },
                state = list,
                contentPadding = PaddingValues(horizontal = if (narrowWidth) 10.dp else 14.dp, vertical = if (tightHeight) 8.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (tightHeight) 8.dp else 10.dp),
            ) {
                if (emptyTimeline) item {
                    AgentWelcomeHero(
                        agent = agent,
                        agentTitle = agentTitle,
                        projectLabel = projectLabel,
                        needsSignIn = needsSignIn,
                        signIn = if (!state.working && needsSignIn) signInButton else null,
                        connected = state.connected,
                        working = state.working,
                        ended = state.ended,
                        tightHeight = tightHeight,
                        showStarters = !(keyboard && tightHeight),
                        onPickPrompt = { draft = it },
                    )
                }
                val tail = if (first == null && pinned && turnAt >= 0 && timelineBlocks.size - turnAt <= WHOLE_TURN) turnAt else -1
                items(if (tail < 0) timelineBlocks else timelineBlocks.subList(0, tail), key = { it.key }) { blockRow(it) }
                // The turn just asked fills the screen on its own: the question stays at the top and the answer grows below it.
                if (tail >= 0) item("turn:" + timelineBlocks[tail].key) {
                    Column(Modifier.atLeast(viewport), verticalArrangement = Arrangement.spacedBy(if (tightHeight) 8.dp else 10.dp)) {
                        for (at in tail until timelineBlocks.size) key(timelineBlocks[at].key) { blockRow(timelineBlocks[at]) }
                        turnStatus()
                    }
                } else if (first != null) item("first") {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                        Box(Modifier.fillMaxWidth().padding(top = 6.dp), contentAlignment = Alignment.CenterEnd) {
                            Text(first, Modifier.padding(start = 52.dp).landing(window.id, true).clip(BubbleShape)
                                .background(OrionColors.surface3).padding(horizontal = 15.dp, vertical = 10.dp), style = MessageStyle)
                        }
                        ThinkingDots("Starting $agentTitle")
                    }
                }
                items(recovered, key = { "backup-" + it.key }) { message ->
                    UnsentMessage(message, dismiss = { backup?.dismiss(message) }) {
                        editingMessage = MessageEdit(message, null)
                    }
                }
                items(state.unsent, key = { "unsent-" + it.key }) { message ->
                    UnsentMessage(message) { editingMessage = MessageEdit(message, null) }
                }
                if (tail < 0) item("status") { turnStatus() }
            }
            if (hasTimeline && timeline.canJump) Box(
                Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp).size(44.dp).clip(CircleShape).background(OrionColors.surface3)
                    .clickable(role = Role.Button, onClick = timeline::latest).semantics { contentDescription = "Jump to latest" },
                contentAlignment = Alignment.Center,
            ) { Icon(OrionIcons.ChevronDown, null, Modifier.size(16.dp), tint = OrionColors.label) }
        }

        val approvalGuard = remember(chat) { ApprovalGuard() }
        pendingApprovals.firstOrNull()?.let { approval ->
            key(chat, approval.key) {
                PendingApprovalCard(
                    approval, pendingApprovals.size, compact = compactApproval, guard = approvalGuard,
                    modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 820.dp).fillMaxWidth()
                        .padding(horizontal = 10.dp, vertical = 4.dp),
                    choose = { option ->
                        if (chat != null && model.chat(window.id) === chat &&
                            store.state.value.agentHandoffTarget(window, agent) != null) {
                            synchronized(chat) {
                                val live = chat.state.value
                                if (!live.ended && live.connected && live.items.any { it === approval }) {
                                    chat.choose(approval.key, option)
                                }
                            }
                        }
                    },
                )
            }
        }

        // Inline / slash-command or @ file-mention autocomplete directly above composer
        if (!state.ended) {
            val slashQuery = if (draft.startsWith("/") && '\n' !in draft && ' ' !in draft) draft.removePrefix("/") else null
            val matchingCommands = remember(slashQuery, state.commands) {
                if (slashQuery == null) emptyList()
                else state.commands.distinctBy { it.name }.filter { it.name.contains(slashQuery, ignoreCase = true) }.take(5)
            }
            val atToken = remember(draft) {
                val tail = draft.substringAfterLast(' ', draft).substringAfterLast('\n')
                if (tail.startsWith("@") && tail.length >= 1) tail.removePrefix("@") else null
            }
            val matchingFiles = remember(atToken, quickFiles, references) {
                if (atToken == null) emptyList()
                else quickFiles.filter { !it.isDirectory && it.relativePath !in references && it.name.contains(atToken, ignoreCase = true) }.take(5)
            }

            if (matchingCommands.isNotEmpty()) {
                InlineCommandPopup(
                    commands = matchingCommands,
                    onPick = { cmd -> draft = "/${cmd.name.removePrefix("/")} " },
                )
            } else if (matchingFiles.isNotEmpty()) {
                InlineFilePopup(
                    entries = matchingFiles,
                    onPick = { entry ->
                        if (references.size < 8) references = references + entry.relativePath
                        val idx = draft.lastIndexOf("@$atToken")
                        if (idx >= 0) draft = draft.substring(0, idx).trimEnd() + if (idx > 0) " " else ""
                    },
                )
            }
        }

        if (backup?.writeFailed == true) {
            PillButton("Retry queue backup", backup::retryWrite, style = PillStyle.Tinted)
        }
        if (state.ended && !asleep && draft.isNotBlank()) UnsentDraft(draft, compact = tightHeight)
        if (!emptyTimeline && !state.working && needsSignIn) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.Center) {
                signInButton()
            }
        }
        // Disconnected footer (only when transcript is empty) or Pro Desktop Composer
        if (state.ended && !asleep) {
            if (messages.isEmpty() && !needsSignIn) {
                Row(
                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = 820.dp).fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    val staged = chat == null && draft.isNotBlank()
                    Text(if (staged) "Connect to edit and send" else "Session ended",
                        Modifier.weight(1f), style = OrionType.secondary)
                    PillButton(if (staged) "Connect" else "Reconnect", { model.startChat(window, agent) }, style = PillStyle.Primary)
                }
            }
        } else {
            ComposerBox(Modifier.align(Alignment.CenterHorizontally).widthIn(max = 820.dp)
                .padding(horizontal = if (narrowWidth) 6.dp else 10.dp, vertical = if (keyboard || tightHeight) 4.dp else 6.dp)) {
                DraftSaveNotice(draftState)
                if (voiceController.isListening || voiceController.isAudioClipRecording || voiceController.statusText != null) {
                    Row(
                        Modifier.fillMaxWidth().padding(bottom = 6.dp).clip(RoundedCornerShape(12.dp))
                            .background(OrionColors.accentTint).padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (voiceController.isListening || voiceController.isAudioClipRecording) {
                            Box(Modifier.size(8.dp).background(OrionColors.failedText, CircleShape))
                        }
                        Text(
                            voiceController.statusText ?: "Listening…",
                            Modifier.weight(1f),
                            style = OrionType.secondary.copy(fontSize = 12.sp, color = OrionColors.label),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            when {
                                voiceController.isAudioClipRecording -> "Attach"
                                voiceController.finishing -> "Cancel"
                                voiceController.isListening -> "Done"
                                else -> "Dismiss"
                            },
                            style = OrionType.rowTitle.copy(fontSize = 11.5.sp, color = OrionColors.accentText),
                            modifier = Modifier.clickable {
                                if (voiceController.isListening || voiceController.isAudioClipRecording) voiceController.toggle()
                                else voiceController.cancel()
                            },
                        )
                    }
                }
                if (references.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        references.forEach { path ->
                            val label = path.substringAfterLast('/')
                            val (_, badgeInk) = fileBadge(label)
                            val resolvedFile = remember(project, path) {
                                if (project != null && attachmentPath(path)) model.resolveProjectFile(project, path)?.takeIf { it.isFile }
                                else null
                            }
                            val isImg = label.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp")
                            val thumbBitmap = rememberChatImage(resolvedFile?.takeIf { isImg }, 96)
                            Row(
                                Modifier.clip(OrionShapes.pill).background(OrionColors.surface2)
                                    .clickable(role = Role.Button) { references = references - path }
                                    .semantics { contentDescription = "Remove attachment: $path" }
                                    .padding(horizontal = if (thumbBitmap != null) 6.dp else 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                if (thumbBitmap != null) {
                                    Image(thumbBitmap, label, Modifier.size(22.dp).clip(CircleShape), contentScale = ContentScale.Crop)
                                } else {
                                    Box(Modifier.size(7.dp).background(badgeInk, CircleShape))
                                }
                                Text(label, style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.label), maxLines = 1)
                                Icon(OrionIcons.Xmark, null, Modifier.size(11.dp), tint = OrionColors.secondaryLabel)
                            }
                        }
                    }
                }
                val recording = voiceController.isListening || voiceController.isAudioClipRecording
                val typed = first == null && (draft.isNotBlank() || references.isNotEmpty())
                MorphComposer(
                    // Model and access stay in reach, as on a desktop, unless the keyboard leaves almost no room.
                    expanded = (composerFocused || typed || state.settings.isNotEmpty() && !tightHeight) && !(keyboard && crampedHeight),
                    field = {
                        ComposerInputField(
                            draft = if (first == null) draft else "",
                            onDraft = { if (first == null) draft = it },
                            placeholder = if (first != null) "Sending…" else if (state.working) "Add a follow-up" else "Message $agentTitle",
                            maxLines = if (keyboard && tightHeight) 3 else if (tightHeight) 4 else 7,
                            onFocus = { composerFocused = it },
                            onCtrlEnter = { send() },
                            modifier = Modifier.fillMaxWidth().onGloballyPositioned { fieldBounds[0] = it.boundsInRoot() },
                        )
                    },
                    lead = { if (project != null) ComposerButton(OrionIcons.Add, "Add files or photos", addContext) },
                    chips = {
                        if (state.settings.isNotEmpty()) ComposerChip(modelOption?.currentLabel ?: state.model.orEmpty().ifEmpty { "Model" },
                            "Model and access: $setup", { focusCategory = "model"; panel = "settings" }, Modifier.padding(start = 4.dp, end = 8.dp),
                            detail = effortOption?.currentLabel,
                            // Working without questions is worth seeing at every glance.
                            leading = if (modeOption?.current in setOf("dangerFullAccess", "bypassPermissions", "bypass")) ({
                                Icon(OrionIcons.Terminal, "Full access", Modifier.size(15.dp), tint = OrionColors.needsYouText) }) else null)
                    },
                    trail = {
                        if (state.working && typed) ComposerButton(OrionIcons.StopSession, "Stop", { model.stopChat(window.id) })
                        if (recording) ComposerButton(OrionIcons.Dictate, "Stop voice input", voiceController.toggle, tint = OrionColors.failedText)
                        else SendButton(
                            mode = if (typed) SendMode.Send else if (state.working || first != null) SendMode.Stop else SendMode.Voice,
                            enabled = if (typed) canSend || canWake else first == null,
                            voiceLabel = "Voice input", voice = OrionIcons.Dictate,
                        ) { if (typed) send() else if (state.working) model.stopChat(window.id) else voiceController.toggle() }
                    },
                )
            }
        }
    }
    }
}

/** Longest turn that is laid out as one piece. Beyond it the answer is taller than any screen. */
private const val WHOLE_TURN = 24

/** Where the latest question starts, or -1 when nothing was asked yet. */
internal fun turnIndex(blocks: List<ChatDisplayBlock>): Int =
    blocks.indexOfLast { it is SingleDisplayBlock && (it.item as? UserMessage)?.queued == false }

/** At least one screen tall. Read only while measuring, so a moving keyboard never recomposes the conversation. */
private fun Modifier.atLeast(viewport: androidx.compose.runtime.IntState) = layout { measurable, constraints ->
    val placed = measurable.measure(constraints)
    layout(placed.width, maxOf(placed.height, viewport.intValue - 32.dp.roundToPx())) { placed.place(0, 0) }
}

/** Three dots while the agent has nothing to show yet. */
@Composable
internal fun ThinkingDots(label: String? = null) {
    val moving = androidx.compose.animation.core.rememberInfiniteTransition(label = "Thinking")
    val at = moving.animateFloat(0f, 1f, androidx.compose.animation.core.infiniteRepeatable(
        androidx.compose.animation.core.tween(1100, easing = androidx.compose.animation.core.LinearEasing)), label = "Dots")
    Row(Modifier.padding(horizontal = 4.dp, vertical = 6.dp).semantics(mergeDescendants = true) { contentDescription = label ?: "Working" },
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        androidx.compose.foundation.Canvas(Modifier.size(30.dp, 12.dp)) {
            repeat(3) { dot ->
                val wave = kotlin.math.sin((at.value - dot * .16f) * 2f * kotlin.math.PI.toFloat()).coerceAtLeast(0f)
                drawCircle(OrionColors.label.copy(alpha = .35f + .6f * wave), 3.dp.toPx(),
                    androidx.compose.ui.geometry.Offset((5 + dot * 10).dp.toPx(), size.height / 2 - wave * 3.dp.toPx()))
            }
        }
        if (label != null) Text(label, style = OrionType.secondary.copy(fontSize = 14.sp))
    }
}

@Composable
private fun ComposerInputField(
    draft: String,
    onDraft: (String) -> Unit,
    placeholder: String,
    maxLines: Int,
    onFocus: (Boolean) -> Unit,
    onCtrlEnter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val textStyle = MessageStyle.copy(color = OrionColors.label)
    BasicTextField(
        value = draft,
        onValueChange = onDraft,
        modifier = modifier.heightIn(min = 44.dp)
            .onFocusChanged { onFocus(it.isFocused) }
            .onPreviewKeyEvent { event ->
                if (!event.isCtrlPressed || event.key != Key.Enter) false
                else {
                    if (event.type == KeyEventType.KeyUp) onCtrlEnter()
                    true
                }
            },
        maxLines = maxLines,
        textStyle = textStyle,
        cursorBrush = SolidColor(OrionColors.accent),
        keyboardOptions = CodeKeyboard,
        decorationBox = { input ->
            Box(Modifier.padding(horizontal = 12.dp, vertical = 10.dp), contentAlignment = Alignment.CenterStart) {
                if (draft.isEmpty()) Text(
                    placeholder,
                    style = textStyle.copy(color = OrionColors.secondaryLabel),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                input()
            }
        },
    )
}

@Composable
private fun ComposerButton(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, onClick: () -> Unit,
                           enabled: Boolean = true, primary: Boolean = false, tint: Color = OrionColors.label) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(enabled = enabled, role = Role.Button, onClick = onClick)
        .semantics { contentDescription = label }, contentAlignment = Alignment.Center) {
        if (primary) Box(Modifier.size(38.dp).background(if (enabled) OrionColors.accentFill else OrionColors.surface3, CircleShape))
        Icon(icon, null, Modifier.size(19.dp), tint = if (!enabled) OrionColors.secondaryLabel else if (primary) OrionColors.onAccent else tint)
    }
}

@Composable
private fun AgentWelcomeHero(
    agent: Agent,
    agentTitle: String,
    projectLabel: String,
    needsSignIn: Boolean,
    signIn: (@Composable () -> Unit)?,
    connected: Boolean,
    working: Boolean,
    ended: Boolean,
    tightHeight: Boolean = false,
    showStarters: Boolean = true,
    onPickPrompt: (String) -> Unit,
) {
    Column(
        Modifier.fillMaxWidth().padding(top = if (tightHeight) 8.dp else 24.dp, bottom = if (tightHeight) 6.dp else 12.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(if (tightHeight) 10.dp else 14.dp),
    ) {
        ChatAgentBadge(agent, if (tightHeight) 38.dp else 54.dp)
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                when {
                    needsSignIn -> "Connect $agentTitle"
                    ended -> "Start a conversation"
                    connected -> "What should $agentTitle work on?"
                    else -> "Starting $agentTitle…"
                },
                style = OrionType.sheetTitle.copy(fontSize = if (tightHeight) 17.5.sp else 21.sp),
                textAlign = TextAlign.Center,
            )
            if (needsSignIn) {
                Text(if (ended) "Sign in to start a conversation." else "You can draft a task before signing in.", style = OrionType.secondary,
                    textAlign = TextAlign.Center)
            } else if (!connected && !ended) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OrionActivitySpinner(size = 14.dp, color = OrionColors.accentText)
                    Text("Preparing workspace in $projectLabel", style = OrionType.secondary)
                }
            }
        }

        signIn?.invoke()
        if (connected && !working && showStarters) {
            val starters = listOf(
                Triple("Explain this project", "Give me a concise tour of this project's architecture, key entry points, and how to run it.", OrionIcons.Folder),
                Triple("Review my changes", "Check git status and summarize recent changes or uncommitted work.", OrionIcons.Changes),
                Triple("Find problems", "Look for failing tests, build warnings, or likely bugs in this project.", OrionIcons.Search),
            )
            Column(Modifier.widthIn(max = 420.dp).fillMaxWidth().padding(top = if (tightHeight) 2.dp else 10.dp)) {
                starters.forEach { (title, prompt, icon) ->
                    Row(Modifier.fillMaxWidth().heightIn(min = 48.dp).clip(OrionShapes.control)
                        .clickable(role = Role.Button) { onPickPrompt(prompt) }.padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(14.dp)) {
                        Icon(icon, null, Modifier.size(18.dp), tint = OrionColors.secondaryLabel)
                        Text(title, style = OrionType.body.copy(fontSize = 15.5.sp), color = OrionColors.label)
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineCommandPopup(commands: List<ChatCommand>, onPick: (ChatCommand) -> Unit) {
    Column(
        Modifier.widthIn(max = 820.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp)).background(OrionColors.surface1)
            .border(.5.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(16.dp)),
    ) {
        commands.forEachIndexed { idx, cmd ->
            Row(
                Modifier.fillMaxWidth().clickable { onPick(cmd) }.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text("/${cmd.name.removePrefix("/")}", style = OrionType.code.copy(fontSize = 13.sp, fontWeight = FontWeight.SemiBold, color = OrionColors.accentText))
                Text(cmd.description, Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 12.sp),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (idx < commands.lastIndex) OrionDivider()
        }
    }
}

@Composable
private fun InlineFilePopup(entries: List<WorkspaceEntry>, onPick: (WorkspaceEntry) -> Unit) {
    Column(
        Modifier.widthIn(max = 820.dp).fillMaxWidth().padding(horizontal = 12.dp, vertical = 2.dp)
            .clip(RoundedCornerShape(16.dp)).background(OrionColors.surface1)
            .border(.5.dp, Color.White.copy(alpha = .12f), RoundedCornerShape(16.dp)),
    ) {
        entries.forEachIndexed { idx, entry ->
            val (ext, tint) = fileBadge(entry.name)
            Row(
                Modifier.fillMaxWidth().clickable { onPick(entry) }.padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Box(Modifier.size(20.dp).clip(RoundedCornerShape(5.dp)).background(tint.copy(alpha = .16f)),
                    contentAlignment = Alignment.Center) {
                    Text(ext, style = OrionType.code.copy(fontSize = 9.sp, fontWeight = FontWeight.Bold, color = tint))
                }
                Text(entry.relativePath, Modifier.weight(1f), style = OrionType.code.copy(fontSize = 13.sp, color = OrionColors.label),
                    maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (idx < entries.lastIndex) OrionDivider()
        }
    }
}

internal fun copyChatText(context: Context, label: String, value: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
}

@Composable
internal fun ChatAgentBadge(agent: Agent, size: Dp) {
    AppGlyph(osApps.first { it.id == agent.name }, size, contentDescription = agent.label)
}

@Composable
internal fun UserBubble(
    item: UserMessage,
    resolveFile: (String) -> java.io.File? = { null },
    onOpenImage: (java.io.File) -> Unit = {},
    onEdit: () -> Unit,
    next: Boolean,
    onSendNow: (() -> Unit)?,
    modifier: Modifier = Modifier,
) {
    val (body, attached) = remember(item.text) {
        val marker = "\n\n$CONTEXT_HEADER\n"
        if (marker !in item.text) item.text to emptyList()
        else {
            val before = item.text.substringBefore(marker)
            val lines = item.text.substringAfter(marker).lines().map { it.removePrefix("- ").trim() }.filter { it.isNotEmpty() }
            before to lines
        }
    }
    var open by remember(item.key) { mutableStateOf(false) }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier.padding(start = 52.dp).then(modifier).clip(BubbleShape)
                .background(if (item.queued) OrionColors.surface2 else OrionColors.surface3)
                .clickable(enabled = !item.queued, onClickLabel = if (open) "Hide actions" else "Show actions") { open = !open }
                .padding(horizontal = 15.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (attached.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    attached.forEach { filePath ->
                        val resolved = remember(filePath) { resolveFile(filePath) }
                        val isImg = resolved != null && filePath.substringAfterLast('.').lowercase() in setOf("png", "jpg", "jpeg", "webp")
                        val thumb = rememberChatImage(resolved?.takeIf { isImg }, 256)
                        if (thumb != null && resolved != null) {
                            Image(
                                thumb,
                                filePath.substringAfterLast('/'),
                                Modifier.size(64.dp).clip(RoundedCornerShape(10.dp)).clickable { onOpenImage(resolved) },
                                contentScale = ContentScale.Crop,
                            )
                        } else {
                            Box(Modifier.clip(OrionShapes.pill).background(Color.Black.copy(alpha = .24f))
                                .padding(horizontal = 8.dp, vertical = 3.dp)) {
                                Text("@${filePath.substringAfterLast('/')}", style = OrionType.code.copy(fontSize = 11.5.sp, color = Color.White))
                            }
                        }
                    }
                }
            }
            if (body.isNotBlank()) TranscriptText(androidx.compose.ui.text.AnnotatedString(body), style = MessageStyle, color = OrionColors.label)
            if (item.queued) Text(if (next) "Up next" else "Queued",
                style = OrionType.secondary.copy(fontSize = 11.5.sp, color = Color.White.copy(alpha = .85f)))
            if (item.queued || open) Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PillButton("Edit", onEdit)
                // Keep the hit targets stable so a second tap cannot fall through to Edit.
                if (item.queued) PillButton("Send now", { onSendNow?.invoke() }, enabled = onSendNow != null)
            }
        }
    }
}

@Composable
private fun ReplyBlock(
    text: String,
    live: Boolean,
    finished: Boolean,
    project: Project?,
    showArtifacts: Boolean,
    resolveFile: (String) -> java.io.File?,
    onOpenTarget: (String) -> Unit,
    onOpenExternal: (java.io.File) -> Unit,
    onCopy: (String) -> Unit,
    onRead: (() -> Unit)?,
) {
    var copiedReply by remember { mutableStateOf(false) }
    LaunchedEffect(copiedReply) {
        if (copiedReply) { delay(1500); copiedReply = false }
    }
    val latestResolve by rememberUpdatedState(resolveFile)
    var refs by remember(project?.id) { mutableStateOf(emptyList<Triple<String, java.io.File?, Boolean>>()) }
    LaunchedEffect(text, showArtifacts, project?.id) {
        refs = if (!showArtifacts) emptyList() else withContext(Dispatchers.IO) {
            extractReferencedTargets(text).asSequence().mapNotNull { ref ->
                if (ref.isUrl) Triple(ref.target, null, true)
                else latestResolve(ref.target)?.takeIf { it.isFile }?.let { Triple(ref.target, it, false) }
            }.distinctBy { (t, f, _) -> f?.absolutePath ?: t }.take(8).toList()
        }
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Box(Modifier.softEnd(live)) { RichMarkdownBlock(
            text = text,
            onCopyCode = onCopy,
            onOpenTarget = onOpenTarget,
            resolveImageFile = resolveFile,
            selectable = true,
        ) }
        if (showArtifacts && refs.isNotEmpty()) {
            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                refs.forEach { (target, file, isUrl) ->
                    ArtifactReferenceCard(
                        target = target,
                        file = file,
                        isUrl = isUrl,
                        onOpen = { onOpenTarget(target) },
                        onExternal = file?.let { { onOpenExternal(it) } },
                    )
                }
            }
        }
        val opened = remember { finished }
        androidx.compose.animation.AnimatedVisibility(finished, enter = if (opened) androidx.compose.animation.EnterTransition.None
            else androidx.compose.animation.fadeIn(OrionMotion.enter(260)), exit = androidx.compose.animation.ExitTransition.None) {
            Row(Modifier.offset(x = (-12).dp)) {
                ReplyAction(if (copiedReply) OrionIcons.Check else OrionIcons.Copy, "Copy response",
                    if (copiedReply) OrionColors.finished else OrionColors.secondaryLabel) { onCopy(text); copiedReply = true }
                if (onRead != null && text.isNotBlank()) ReplyAction(OrionIcons.OpenWindow, "Read reply", OrionColors.secondaryLabel, onRead)
            }
        }
    }
}

@Composable
private fun ReplyAction(icon: androidx.compose.ui.graphics.vector.ImageVector, label: String, tint: Color, onClick: () -> Unit) {
    Box(Modifier.size(44.dp).clip(CircleShape).clickable(role = Role.Button, onClick = onClick), contentAlignment = Alignment.Center) {
        androidx.compose.animation.AnimatedContent(icon, transitionSpec = {
            (androidx.compose.animation.fadeIn(OrionMotion.enter(120)) + androidx.compose.animation.scaleIn(OrionMotion.pop(), initialScale = .5f)) togetherWith
                androidx.compose.animation.fadeOut(OrionMotion.exit(80))
        }, label = "Reply action") { Icon(it, label, Modifier.size(18.dp), tint = tint) }
    }
}

/** While words are still arriving the newest line is faint, and settles once the answer is done. */
@Composable
private fun Modifier.softEnd(live: Boolean): Modifier {
    val fade by androidx.compose.animation.core.animateFloatAsState(if (live) 1f else 0f, OrionMotion.exit(320), label = "Reply end")
    if (fade == 0f) return this
    return graphicsLayer { compositingStrategy = androidx.compose.ui.graphics.CompositingStrategy.Offscreen }.drawWithContent {
        drawContent()
        val soft = 34.dp.toPx().coerceAtMost(size.height)
        drawRect(androidx.compose.ui.graphics.Brush.verticalGradient(listOf(Color.Black, Color.Black.copy(alpha = 1f - .8f * fade)),
            startY = size.height - soft, endY = size.height), topLeft = androidx.compose.ui.geometry.Offset(0f, size.height - soft),
            size = androidx.compose.ui.geometry.Size(size.width, soft), blendMode = androidx.compose.ui.graphics.BlendMode.DstIn)
    }
}

@Composable
private fun ArtifactReferenceCard(
    target: String,
    file: java.io.File?,
    isUrl: Boolean,
    onOpen: () -> Unit,
    onExternal: (() -> Unit)?,
) {
    val name = if (isUrl) target.substringAfter("://").ifBlank { target } else (file?.name ?: target.substringAfterLast('/'))
    val fmt = remember(name, isUrl) { if (isUrl) PreviewFormat.Html else classifyFileFormat(name) }
    val (badge, badgeInk) = remember(name, isUrl) { if (isUrl) "WEB" to OrionColors.accentText else fileBadge(name) }
    val subtitle = when {
        isUrl -> "Local / web preview"
        file != null -> "${fmt.label} · ${formatByteSize(file.length())}"
        else -> fmt.label
    }
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(OrionColors.surface1)
            .border(.5.dp, Color.White.copy(alpha = .10f), RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onOpen)
            .padding(horizontal = 10.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier.size(34.dp).clip(RoundedCornerShape(9.dp)).background(badgeInk.copy(alpha = .16f)),
            contentAlignment = Alignment.Center,
        ) {
            Text(badge, style = OrionType.rowTitle.copy(fontSize = 10.5.sp), color = badgeInk, maxLines = 1)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
            Text(name, style = OrionType.rowTitle.copy(fontSize = 13.5.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, style = OrionType.secondary.copy(fontSize = 11.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
        PillButton("Open", onOpen, style = PillStyle.Tinted)
        if (onExternal != null && !isUrl) {
            Box(
                Modifier.size(30.dp).clip(CircleShape).background(OrionColors.surface2)
                    .clickable(role = Role.Button, onClick = onExternal)
                    .semantics { contentDescription = "Open $name with Android app" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(OrionIcons.OpenWindow, null, Modifier.size(14.dp), tint = OrionColors.secondaryLabel)
            }
        }
    }
}

@Composable
private fun ThoughtAccordion(item: AgentText, active: Boolean) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clip(OrionShapes.control).clickable(onClickLabel = if (open) "Hide" else "Show") { open = !open }
        .padding(horizontal = 4.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(if (active) "Thinking" else "Thought it through", style = OrionType.body.copy(fontSize = 15.sp), color = OrionColors.secondaryLabel)
            Icon(if (open) OrionIcons.ChevronDown else OrionIcons.ChevronRight, null, Modifier.size(12.dp), tint = OrionColors.secondaryLabel)
        }
        if (open) {
            Row(Modifier.fillMaxWidth()) {
                Box(Modifier.width(2.dp).heightIn(min = 16.dp).background(OrionColors.accent.copy(alpha = .4f), CircleShape))
                Spacer(Modifier.width(8.dp))
                Box(Modifier.weight(1f)) {
                    RichMarkdownProse(item.text.trim())
                }
            }
        }
    }
}

@Composable
private fun ToolStepRow(
    item: ToolItem,
    canOpenFiles: Boolean,
    showInlineDiffs: Boolean,
    onOpenFile: (String) -> Unit,
    onOpenGit: () -> Unit,
    onCopy: (String) -> Unit,
) {
    var expanded by rememberSaveable(item.key) { mutableStateOf(false) }
    val (verb, verbTint) = when (item.kind) {
        "read" -> "Read" to OrionColors.accentText
        "edit" -> "Edited" to OrionColors.finished
        "delete" -> "Deleted" to OrionColors.failedText
        "move" -> "Moved" to OrionColors.needsYouText
        "search" -> "Searched" to OrionColors.accentText
        "execute" -> "Ran" to OrionColors.needsYouText
        "control" -> "Orion" to OrionColors.accentText
        "fetch" -> "Fetched" to OrionColors.accentText
        "think" -> "Think" to OrionColors.secondaryLabel
        else -> "Tool" to OrionColors.secondaryLabel
    }
    val openablePaths = remember(item.files, item.detail, item.kind) {
        if (item.files.isNotEmpty()) item.files.map { it.path }.distinct()
        else item.detail.lines().map(String::trim)
            .filter { it.isNotBlank() && !it.startsWith("$") && !it.startsWith("in ") && ('/' in it || '.' in it) }
            .distinct()
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(OrionColors.surface1)
            .border(.5.dp, Color.White.copy(alpha = if (item.status != "completed" && item.status != "failed") .16f else .08f),
                RoundedCornerShape(12.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = 40.dp)
                .clickable(role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 11.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Box(Modifier.clip(RoundedCornerShape(6.dp)).background(verbTint.copy(alpha = .14f)).padding(horizontal = 7.dp, vertical = 2.dp)) {
                Text(verb, style = OrionType.rowTitle.copy(fontSize = 11.sp, color = verbTint), maxLines = 1)
            }
            Text(commandLabel(item.title).ifBlank { item.detail }, Modifier.weight(1f),
                style = OrionType.code.copy(fontSize = 12.5.sp, color = OrionColors.label),
                maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (item.added > 0 || item.removed > 0) {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (item.added > 0) Text("+${item.added}", style = OrionType.code.copy(fontSize = 11.5.sp, color = OrionColors.finished))
                    if (item.removed > 0) Text("-${item.removed}", style = OrionType.code.copy(fontSize = 11.5.sp, color = OrionColors.failedText))
                }
            }
            when (item.status) {
                "completed" -> StatusGlyph(OrionJobState.Finished, size = 14.dp)
                "failed" -> StatusGlyph(OrionJobState.Failed, size = 14.dp)
                else -> OrionActivitySpinner(size = 13.dp, color = OrionColors.accentText)
            }
            Icon(OrionIcons.ChevronDown, null, Modifier.size(12.dp), tint = OrionColors.secondaryLabel)
        }
        if (expanded) {
            Column(Modifier.padding(start = 11.dp, end = 11.dp, bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                if (item.files.isNotEmpty() && canOpenFiles) {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        item.files.forEach { fileChange ->
                            val fname = fileChange.path.substringAfterLast('/')
                            val (badge, badgeInk) = fileBadge(fname)
                            Row(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                    .background(OrionColors.bg)
                                    .clickable { onOpenFile(fileChange.path) }
                                    .padding(horizontal = 9.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(badge, style = OrionType.code.copy(fontSize = 10.5.sp, fontWeight = FontWeight.SemiBold), color = badgeInk)
                                Text(fileChange.path, Modifier.weight(1f), style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.label),
                                    maxLines = 1, overflow = TextOverflow.Ellipsis)
                                if (fileChange.added > 0) Text("+${fileChange.added}", style = OrionType.code.copy(fontSize = 11.sp, color = OrionColors.finished))
                                if (fileChange.removed > 0) Text("-${fileChange.removed}", style = OrionType.code.copy(fontSize = 11.sp, color = OrionColors.failedText))
                                Text("Open", style = OrionType.rowTitle.copy(fontSize = 11.5.sp, color = OrionColors.accentText))
                            }
                        }
                    }
                } else if (item.detail.isNotBlank() || item.title.isNotBlank()) {
                    SelectionContainer {
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(OrionColors.bg).padding(9.dp)) {
                            Text(item.detail.ifBlank { item.title }, style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.secondaryLabel))
                        }
                    }
                }
                if (showInlineDiffs && item.diff.isNotBlank()) {
                    ToolInlineDiffBox(item.diff)
                }
                if (item.output.isNotBlank()) {
                    SelectionContainer {
                        Box(
                            Modifier.fillMaxWidth().heightIn(max = 220.dp).clip(RoundedCornerShape(8.dp))
                                .background(OrionColors.bg).verticalScroll(rememberScrollState()).padding(9.dp),
                        ) {
                            Text(item.output, style = OrionType.code.copy(fontSize = 11.5.sp, lineHeight = 16.sp, color = OrionColors.label))
                        }
                    }
                }
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    if (canOpenFiles && item.files.isEmpty()) {
                        openablePaths.take(4).forEach { p ->
                            PillButton("Open ${p.substringAfterLast('/')}", { onOpenFile(p) }, style = PillStyle.Tinted)
                        }
                    }
                    if (item.kind == "edit" || item.added > 0 || item.removed > 0) PillButton("Open Git changes", onOpenGit, style = PillStyle.Neutral)
                    PillButton("Copy", { onCopy(item.diff.ifBlank { item.output.ifBlank { item.detail.ifBlank { item.title } } }) }, style = PillStyle.Neutral)
                }
            }
        }
    }
}

@Composable
private fun ToolInlineDiffBox(diff: String) {
    val lines = remember(diff) { diff.lines().take(60) }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
            .background(OrionColors.bg)
            .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(8.dp))
            .horizontalScroll(rememberScrollState())
            .padding(vertical = 6.dp),
    ) {
        lines.forEach { line ->
            val bg = when {
                line.startsWith("+") && !line.startsWith("+++") -> OrionColors.finished.copy(alpha = .14f)
                line.startsWith("-") && !line.startsWith("---") -> OrionColors.failed.copy(alpha = .16f)
                else -> Color.Transparent
            }
            val fg = when {
                line.startsWith("+") && !line.startsWith("+++") -> OrionColors.finished
                line.startsWith("-") && !line.startsWith("---") -> OrionColors.failedText
                line.startsWith("@@") -> OrionColors.accentText
                else -> OrionColors.secondaryLabel
            }
            Text(
                line.ifEmpty { " " },
                Modifier.fillMaxWidth().background(bg).padding(horizontal = 10.dp, vertical = 1.dp),
                style = OrionType.code.copy(fontSize = 11.5.sp, lineHeight = 16.sp, color = fg),
                softWrap = false,
            )
        }
    }
}

@Composable
private fun PlanProgressCard(item: PlanItem) {
    val done = item.entries.count { it.second == "completed" }
    val total = item.entries.size.coerceAtLeast(1)
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp))
            .background(OrionColors.surface1)
            .border(.5.dp, Color.White.copy(alpha = .09f), RoundedCornerShape(16.dp))
            .padding(14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text("PLAN", Modifier.weight(1f), style = OrionType.section)
            Text("$done / ${item.entries.size}", style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.accentText))
        }
        OrionLinearProgress(
            progress = done.toFloat() / total.toFloat(),
            modifier = Modifier.fillMaxWidth(),
            color = OrionColors.accent,
            trackColor = OrionColors.progressTrack,
        )
        item.entries.forEach { (text, status) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                when (status) {
                    "completed" -> StatusGlyph(OrionJobState.Finished, size = 15.dp)
                    "in_progress" -> OrionActivitySpinner(size = 15.dp, color = OrionColors.accentText)
                    else -> Box(Modifier.size(15.dp).border(1.5.dp, OrionColors.secondaryLabel.copy(alpha = .6f), CircleShape))
                }
                Text(
                    text,
                    style = OrionType.body.copy(
                        fontSize = 14.5.sp,
                        textDecoration = if (status == "completed") TextDecoration.LineThrough else null,
                    ),
                    color = if (status == "completed") OrionColors.secondaryLabel else OrionColors.label,
                )
            }
        }
    }
}

@Composable
private fun NoticeLine(item: ChatNotice) {
    val bg = if (item.error) OrionColors.failed.copy(alpha = .12f) else OrionColors.surface1
    val fg = if (item.error) OrionColors.failedText else OrionColors.secondaryLabel
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(bg)
            .padding(horizontal = 12.dp, vertical = 8.dp),
    ) {
        Text(item.text, style = OrionType.secondary.copy(fontSize = 13.sp, color = fg))
    }
}

@Composable
private fun AnsweredApprovalCard(item: PermissionItem) {
    var showFull by rememberSaveable(item.key) { mutableStateOf(false) }
    val longPayload = item.title.length > 220 || item.title.count { it == '\n' } >= 4 || item.detail.length > 200
    val chosenOption = item.options.firstOrNull { it.id == item.chosen }
    val rejected = chosenOption?.kind?.startsWith("reject") == true || item.chosen == "decline" || item.chosen == "deny"
    val cancelled = item.chosen == null || item.chosen == "cancelled" || chosenOption == null
    val statusState = when {
        cancelled -> OrionJobState.Interrupted
        rejected -> OrionJobState.Failed
        else -> OrionJobState.Finished
    }
    val statusLabel = when {
        cancelled -> "Cancelled"
        rejected -> "Denied"
        else -> "Approved"
    }
    val statusTint = when {
        cancelled -> OrionColors.secondaryLabel
        rejected -> OrionColors.failedText
        else -> OrionColors.finished
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(OrionColors.surface1)
            .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(14.dp))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            StatusGlyph(statusState, size = 14.dp)
            Text(statusLabel, style = OrionType.rowTitle.copy(fontSize = 13.sp, color = statusTint))
            if (chosenOption != null) {
                Text(
                    "· ${chosenOption.name}",
                    Modifier.weight(1f),
                    style = OrionType.secondary.copy(fontSize = 12.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            } else {
                Spacer(Modifier.weight(1f))
            }
            if (longPayload) {
                Text(
                    if (showFull) "Collapse" else "Show full",
                    style = OrionType.rowTitle.copy(fontSize = 11.5.sp, color = OrionColors.accentText),
                    modifier = Modifier.clip(OrionShapes.pill).clickable { showFull = !showFull }.padding(horizontal = 6.dp, vertical = 2.dp),
                )
            }
        }
        SelectionContainer {
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(OrionColors.bg).padding(10.dp)) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        item.title,
                        style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.label),
                        maxLines = if (showFull) Int.MAX_VALUE else 4,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (item.detail.isNotBlank() && item.detail != item.title) {
                        Text(
                            item.detail,
                            style = OrionType.code.copy(fontSize = 11.5.sp, color = OrionColors.secondaryLabel),
                            maxLines = if (showFull) Int.MAX_VALUE else 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}
