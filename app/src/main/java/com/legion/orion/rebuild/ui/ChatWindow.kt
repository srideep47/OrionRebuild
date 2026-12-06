package com.legion.orion.rebuild.ui

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.animateColorAsState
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
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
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
import androidx.compose.ui.text.input.KeyboardCapitalization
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
import com.legion.orion.rebuild.ui.shell.LocalLaunch
import com.legion.orion.rebuild.ui.shell.LocalProjectActions
import com.legion.orion.rebuild.ui.shell.ShellIcon
import com.legion.orion.rebuild.ui.shell.agentColor
import com.legion.orion.rebuild.ui.shell.agentMonogram
import com.legion.orion.rebuild.ui.shell.nameOf
import com.legion.orion.rebuild.ui.shell.rememberKeyboardVisible
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

private const val CONTEXT_HEADER = "Project files to consider (paths relative to the current workspace):"

/** Pro desktop AI workspace window unified across Claude Code, Codex, Antigravity, Gemini & Grok. */
@Composable
internal fun AgentChatWindow(window: ShellWindow, agent: Agent, model: WorkspaceViewModel, projects: List<Project>) {
    val context = LocalContext.current
    val store = remember(context) { ShellStore.get(context) }
    val shell by store.state.collectAsStateWithLifecycle()
    val launch = LocalLaunch.current
    val actions = LocalProjectActions.current
    val keyboard = rememberKeyboardVisible()
    val scope = rememberCoroutineScope()
    val project = projects.firstOrNull { it.id == window.projectId }
    val projectLabel = project?.name ?: projects.nameOf(window.projectId)
    val signIn by model.signIn.collectAsStateWithLifecycle()
    val chat = model.chat(window.id)
    var saved by remember(window.id) { mutableStateOf<List<ChatItem>>(emptyList()) }
    LaunchedEffect(window.id, chat) {
        saved = if (chat == null) model.savedChat(window.id) else emptyList()
    }
    val state = if (chat == null) AgentChatState(agent, items = saved, ended = true)
        else chat.state.collectAsStateWithLifecycle().value
    val hasOfficial = OfficialAgentApp.entries.any { it.agent == agent }
    val missingSignIn = remember(agent, signIn?.phase, state.connected) {
        agent != Agent.Claude && model.isSignedIn(agent) == false
    }
    val authenticationError = remember(state.items) {
        state.items.lastOrNull { it is ChatNotice && it.error }?.let { it as ChatNotice }?.text?.let { text ->
            listOf("not logged in", "not authenticated", "auth_required", "authentication required", "login required",
                "sign in to continue", "native chat needs an anthropic api key")
                .any { text.contains(it, ignoreCase = true) }
        } == true
    }
    val needsSignIn = authenticationError || missingSignIn && (state.connected || state.ended) &&
        state.items.none { it is AgentText && !it.thought }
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
    var menu by remember { mutableStateOf(false) }
    var draft by rememberSaveable(window.id) { mutableStateOf("") }
    var editingMessage by rememberSaveable(window.id) { mutableStateOf<String?>(null) }
    var messageEdit by rememberSaveable(window.id) { mutableStateOf("") }
    var references by rememberSaveable(window.id) { mutableStateOf<List<String>>(emptyList()) }
    var jumpIndex by remember { mutableStateOf<Int?>(null) }
    var composerFocused by remember { mutableStateOf(false) }

    val follow = window.ui["chatFollow"] != "off"
    val showActivity = window.ui["chatActivity"] != "off"
    val showThinking = window.ui["chatThinking"] != "off"
    val showArtifacts = window.ui["chatArtifacts"] != "off"
    val showInlineDiffs = window.ui["chatInlineDiffs"] != "off"
    val list = rememberLazyListState()
    val pendingApprovals = remember(state.items) { state.items.filterIsInstance<PermissionItem>().filter { it.chosen == null } }
    val messages = remember(state.items, showActivity, showThinking) {
        state.items.filterNot { it is PermissionItem && it.chosen == null }
            .filter { item ->
                when (item) {
                    is AgentText -> !item.thought || (showActivity && showThinking)
                    is ToolItem, is PlanItem -> showActivity
                    else -> true
                }
            }
    }
    val editTools = remember(state.items) { state.items.filterIsInstance<ToolItem>().filter { it.kind == "edit" || it.added > 0 || it.removed > 0 } }
    val totalAdded = remember(editTools) { editTools.sumOf { it.added } }
    val totalRemoved = remember(editTools) { editTools.sumOf { it.removed } }

    // Cache project root entries for inline @ file mention autocomplete.
    var quickFiles by remember(project?.id) { mutableStateOf<List<WorkspaceEntry>>(emptyList()) }
    LaunchedEffect(project?.id) {
        if (project != null) {
            quickFiles = runCatching { model.agentContextEntries(project, "") }.getOrDefault(emptyList())
        }
    }

    val preview = messages.firstOrNull { it is UserMessage && !it.queued }?.messageText()?.lineSequence()?.firstOrNull()?.take(120)
    LaunchedEffect(window.id, preview) {
        if (!preview.isNullOrBlank() && preview != window.ui["chatPreview"]) {
            store.windows.saveUi(window.id, mapOf("chatPreview" to preview))
        }
    }
    LaunchedEffect(messages.size, (messages.lastOrNull() as? AgentText)?.text?.length, follow) {
        if (follow && messages.isNotEmpty() && !list.isScrollInProgress) list.scrollToItem(messages.lastIndex)
    }
    LaunchedEffect(jumpIndex) {
        jumpIndex?.takeIf { it in messages.indices }?.let { list.scrollToItem(it) }
        jumpIndex = null
    }

    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("text/markdown")) { uri ->
        if (uri != null) model.exportChat(uri, conversationMarkdown(window.title, agent, state.items))
    }

    val canSend = state.connected && !state.ended && !state.configuring && (draft.isNotBlank() || references.isNotEmpty())
    val send = {
        if (canSend) {
            val prompt = buildString {
                append(draft.trim())
                if (references.isNotEmpty()) {
                    if (isNotEmpty()) append("\n\n")
                    appendLine(CONTEXT_HEADER)
                    references.forEach { appendLine("- $it") }
                }
            }
            chat?.send(prompt)
            draft = ""
            references = emptyList()
        }
    }
    val openSettings: (String?) -> Unit = { category -> focusCategory = category; panel = "settings" }
    val addContext = { if (project != null) panel = "files" }
    val closePanel = { panel = "" }
    val agentTitle = agent.label.removeSuffix(" CLI")
    val modelOption = state.settings.firstOrNull { it.category == "model" }
    val effortOption = state.settings.firstOrNull { it.category == "thought_level" }
    val modeOption = state.settings.firstOrNull { it.category == "mode" }
    val activeModelSummary = listOfNotNull(
        state.model?.takeIf { it.isNotBlank() },
        effortOption?.currentLabel?.takeIf { it.isNotBlank() },
    ).joinToString(" · ").ifEmpty { "Model" }
    val workspaceState by model.state.collectAsStateWithLifecycle()
    val (_, gitAccountSummary) = remember(workspaceState.gitAccounts, workspaceState.projectGitBindings, project?.id) {
        resolveProjectGitSummary(workspaceState.gitAccounts, project?.id?.let { workspaceState.projectGitBindings[it] })
    }

    when (panel) {
        "settings" -> AgentSettingsSheet(
            state = state,
            initialFocusCategory = focusCategory,
            projectName = projectLabel,
            gitAccountLabel = gitAccountSummary,
            signedIn = remember(agent, signIn?.phase) { model.isSignedIn(agent) },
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
            onChoose = { id, value -> chat?.setOption(id, value) },
            openTerminal = { closePanel(); openTerminal() },
            openAccount = { panel = "account" },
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
        "account" -> AgentSetupSheet(agent, model, remember(agent, signIn?.phase) { model.isSignedIn(agent) }, closePanel)
        "sessions" -> AgentSessionsSheet(
            conversations = shell.windows.filter { it.type == WindowType.Agent && it.ui["view"] == "chat" },
            jobs = shell.jobs,
            current = window,
            projects = projects,
            new = { closePanel(); newChat() },
            open = { target -> closePanel(); store.windows.focus(target.id) },
            onTogglePin = { target -> store.windows.pin(target.id) },
            dismiss = closePanel,
        )
        "official" -> OfficialAgentApps(
            projectId = window.projectId,
            provider = agent,
            openSourceTerminal = if (model.hasSourceBuild(agent)) ({ model.openSourceTerminal(window, agent) }) else null,
            dismiss = closePanel,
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
            messages = messages,
            onJump = { index ->
                store.windows.saveUi(window.id, mapOf("chatFollow" to "off"))
                jumpIndex = index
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
        "rename" -> TextPrompt("Rename conversation", "Conversation name", "Rename", closePanel) { title ->
            store.windows.rename(window.id, title.trim().take(80))
            closePanel()
        }
    }
    if (LocalWindowActive.current) signIn?.let { AgentSignInSheet(it, model) }
    if (LocalWindowActive.current) editingMessage?.let { itemKey ->
        val queued = state.items.any { it is UserMessage && it.key == itemKey && it.queued }
        val canSendRevision = chat != null && state.connected && !state.ended
        OrionSheet(if (queued) "Edit queued message" else "Edit sent message", { editingMessage = null }) {
            BasicTextField(
                value = messageEdit,
                onValueChange = { messageEdit = it },
                modifier = Modifier.fillMaxWidth().heightIn(min = 80.dp, max = 240.dp)
                    .clip(RoundedCornerShape(12.dp)).background(OrionColors.surface2).padding(12.dp)
                    .semantics { contentDescription = "Message text" },
                textStyle = OrionType.body.copy(color = OrionColors.label),
                cursorBrush = SolidColor(OrionColors.accent),
            )
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
                PillButton("Cancel", { editingMessage = null }, style = PillStyle.Plain)
                PillButton(
                    if (queued) "Save edit" else if (canSendRevision) "Send revision" else "Use as draft",
                    {
                        if (queued) {
                            if (chat?.editQueued(itemKey, messageEdit) == true) editingMessage = null
                        } else {
                            if (canSendRevision) chat?.send(messageEdit)
                            else {
                                draft = messageEdit
                                references = emptyList()
                            }
                            editingMessage = null
                        }
                    },
                    style = PillStyle.Primary, enabled = messageEdit.isNotBlank(),
                )
            }
        }
    }

    BoxWithConstraints(Modifier.fillMaxSize().background(OrionColors.bg)) {
        val narrowWidth = maxWidth < 340.dp
        val tightHeight = maxHeight < 460.dp
        val compactApproval = maxHeight < 360.dp
        Column(Modifier.fillMaxSize()) {
        // Single unified Desktop conversation bar — zero secondary toolbars.
        UnifiedConversationBar(
            agent = agent,
            agentTitle = agentTitle,
            projectLabel = projectLabel,
            modelSummary = if (narrowWidth || tightHeight) "" else activeModelSummary,
            tightHeight = tightHeight,
            connected = state.connected,
            working = state.working,
            ended = state.ended,
            totalAdded = totalAdded,
            totalRemoved = totalRemoved,
            hasEdits = editTools.isNotEmpty(),
            canPickAgent = actions != null,
            pinned = window.pinned,
            hasTranscript = messages.any { it.messageText() != null },
            hasOfficial = hasOfficial,
            menuOpen = menu,
            onMenuToggle = { menu = it },
            onPickAgent = { actions?.pickAgent?.invoke() },
            onOpenGit = openGit,
            onNewChat = newChat,
            onOpenSessions = { panel = "sessions" },
            onOpenSettings = { openSettings(null) },
            onOpenBeside = openToolBeside,
            onOpenTerminal = openTerminal,
            onRename = { panel = "rename" },
            onTogglePin = { store.windows.pin(window.id) },
            onSearch = { panel = "search" },
            onCopyAll = { copyChatText(context, "Conversation", conversationMarkdown(window.title, agent, state.items)) },
            onExportAll = { export.launch("orion-conversation.md") },
            onOpenOfficial = { panel = "official" },
            onOpenAccount = { panel = "account" },
            hasProject = project != null,
        )

        if (state.ended && !needsSignIn && messages.isNotEmpty()) {
            SavedTranscriptBanner(
                onReconnect = { model.startChat(window, agent) },
                onNewChat = newChat,
            )
        }

        // Conversation reading canvas
        Box(Modifier.fillMaxWidth().weight(1f)) {
            LazyColumn(
                Modifier.align(Alignment.TopCenter).widthIn(max = 820.dp).fillMaxSize(),
                state = list,
                contentPadding = PaddingValues(horizontal = if (narrowWidth) 10.dp else 14.dp, vertical = if (tightHeight) 8.dp else 16.dp),
                verticalArrangement = Arrangement.spacedBy(if (tightHeight) 8.dp else 10.dp),
            ) {
                if (messages.isEmpty() && pendingApprovals.isEmpty()) item {
                    AgentWelcomeHero(
                        agent = agent,
                        agentTitle = agentTitle,
                        projectLabel = projectLabel,
                        modelSummary = activeModelSummary,
                        connected = state.connected,
                        working = state.working,
                        ended = state.ended,
                        tightHeight = tightHeight,
                        showStarters = !(keyboard && tightHeight),
                        onPickPrompt = { draft = it },
                    )
                }
                items(messages, key = { it.key }) { item ->
                    when (item) {
                        is UserMessage -> Box(Modifier.padding(top = 6.dp, bottom = 2.dp)) {
                            UserBubble(
                                item,
                                onEdit = { messageEdit = item.text; editingMessage = item.key },
                                onSendNow = if (item.queued && chat != null) ({ chat.sendNow(item.key) }) else null,
                            )
                        }
                        is AgentText -> if (item.thought) ThoughtAccordion(item, active = state.working && messages.lastOrNull() == item)
                        else ReplyBlock(
                            text = item.text,
                            project = project,
                            showArtifacts = showArtifacts,
                            resolveFile = { target ->
                                val resolved = project?.let { model.findProjectFile(it, target) }
                                resolved?.second?.takeIf { f -> f.isFile }
                            },
                            onOpenTarget = { target -> model.openChatTarget(target, origin = window, beside = true) },
                            onOpenExternal = { file -> model.openExternal(file) },
                            onCopy = { copyChatText(context, "Agent response", it) },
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
                if (state.working && messages.lastOrNull() !is AgentText) item {
                    Row(Modifier.padding(horizontal = 4.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        CircularProgressIndicator(Modifier.size(13.dp), color = OrionColors.accentText, strokeWidth = 2.dp)
                        Text("Working…", style = OrionType.secondary.copy(fontSize = 13.sp))
                    }
                }
            }
            if (!follow && list.canScrollForward && messages.isNotEmpty()) {
                PillButton(
                    "Jump to latest",
                    { scope.launch { list.scrollToItem(messages.lastIndex) } },
                    Modifier.align(Alignment.BottomCenter).padding(bottom = 10.dp),
                    style = PillStyle.Tinted,
                )
            }
        }

        pendingApprovals.firstOrNull()?.let { approval ->
            PendingApprovalCard(
                approval, pendingApprovals.size, compact = compactApproval,
                modifier = Modifier.align(Alignment.CenterHorizontally).widthIn(max = 820.dp).fillMaxWidth()
                    .padding(horizontal = 10.dp, vertical = 4.dp),
                choose = { chat?.choose(approval.key, it) },
            )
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

        if (!state.working && needsSignIn) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp), horizontalArrangement = Arrangement.Center) {
                if (agent == Agent.Claude) PillButton("Claude Code account options", { panel = "account" }, style = PillStyle.Tinted)
                else PillButton("Sign in to ${agent.label.removeSuffix(" CLI")}", {
                    model.startSignIn(agent, window)
                }, style = PillStyle.Tinted)
            }
        }
        // Disconnected footer (only when transcript is empty) or Pro Desktop Composer
        if (state.ended) {
            if (messages.isEmpty() && !needsSignIn) {
                Row(
                    Modifier.align(Alignment.CenterHorizontally).widthIn(max = 820.dp).fillMaxWidth()
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text("Session ended", Modifier.weight(1f), style = OrionType.secondary)
                    PillButton("Reconnect", { model.startChat(window, agent) }, style = PillStyle.Primary)
                }
            }
        } else {
            val compactComposer = keyboard || tightHeight
            val composerShape = RoundedCornerShape(if (keyboard) 24.dp else if (tightHeight) 18.dp else 22.dp)
            val borderColor by animateColorAsState(
                if (composerFocused) Color.White.copy(alpha = .24f) else Color.White.copy(alpha = .10f),
                OrionMotion.move(140),
                label = "Composer border",
            )
            Column(
                Modifier.align(Alignment.CenterHorizontally).widthIn(max = 820.dp).fillMaxWidth()
                    .padding(horizontal = if (narrowWidth) 6.dp else 10.dp, vertical = if (compactComposer) 4.dp else 6.dp)
                    .clip(composerShape)
                    .background(OrionColors.surface1)
                    .border(1.dp, borderColor, composerShape)
                    .padding(horizontal = if (keyboard) 8.dp else 10.dp, vertical = if (compactComposer) 4.dp else 8.dp),
            ) {
                if (references.isNotEmpty()) {
                    Row(
                        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(bottom = 6.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        references.forEach { path ->
                            val label = path.substringAfterLast('/')
                            val (_, badgeInk) = fileBadge(label)
                            Row(
                                Modifier.clip(OrionShapes.pill).background(OrionColors.surface2)
                                    .clickable(role = Role.Button) { references = references - path }
                                    .semantics { contentDescription = "Remove file context: $path" }
                                    .padding(horizontal = 10.dp, vertical = 5.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(Modifier.size(7.dp).background(badgeInk, CircleShape))
                                Text(label, style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.label), maxLines = 1)
                                Text("×", style = OrionType.rowTitle.copy(fontSize = 12.sp, color = OrionColors.secondaryLabel))
                            }
                        }
                    }
                }
                // Keep ComposerInputField in one stable keyed slot so opening/closing the keyboard never drops IME focus.
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    if (keyboard && project != null) {
                        Box(Modifier.padding(bottom = 1.dp)) { ComposerAddButton(addContext, size = 34.dp) }
                    }
                    key("composer_input") {
                        ComposerInputField(
                            draft = draft,
                            onDraft = { draft = it },
                            placeholder = when {
                                keyboard && state.working -> "Queue a follow-up…"
                                keyboard -> "Message $agentTitle…"
                                state.working -> "Queue a follow-up for $agentTitle…"
                                else -> "Message $agentTitle… (@ files, / commands)"
                            },
                            minHeight = if (keyboard) 36.dp else if (tightHeight) 34.dp else 44.dp,
                            maxLines = if (keyboard && tightHeight) 3 else if (keyboard || tightHeight) 4 else 6,
                            onFocus = { composerFocused = it },
                            onCtrlEnter = { send() },
                            modifier = Modifier.weight(1f).padding(
                                horizontal = if (keyboard) 4.dp else 6.dp,
                                vertical = if (keyboard) 6.dp else if (tightHeight) 4.dp else 6.dp,
                            ),
                        )
                    }
                    if (keyboard) {
                        if (state.working) {
                            Box(
                                Modifier.padding(bottom = 1.dp).size(34.dp).clip(CircleShape)
                                    .background(OrionColors.failed.copy(alpha = .16f))
                                    .border(.5.dp, OrionColors.failed.copy(alpha = .45f), CircleShape)
                                    .clickable(role = Role.Button) { chat?.cancel() }
                                    .semantics { contentDescription = "Stop" },
                                contentAlignment = Alignment.Center,
                            ) {
                                Box(Modifier.size(10.dp).background(OrionColors.failedText, RoundedCornerShape(2.dp)))
                            }
                        }
                        ComposerSendButton(canSend = canSend, onClick = { send() }, size = 36.dp)
                    }
                }
                if (!keyboard) {
                    Spacer(Modifier.height(4.dp))
                    Row(
                        Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        if (project != null) ComposerAddButton(addContext, size = 34.dp)
                        Row(
                            Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            ComposerSelectorPill(
                                label = activeModelSummary,
                                onClick = { openSettings(modelOption?.id) },
                            )
                            if (modeOption != null) {
                                val modeLabel = when (modeOption.current) {
                                    "default", "ask" -> "Ask"
                                    "plan" -> "Plan"
                                    "workspaceWrite" -> "Workspace"
                                    "dangerFullAccess" -> "Full access"
                                    "bypassPermissions", "bypass", "yolo", "dontAsk" -> "Bypass"
                                    "acceptEdits", "autoEdit" -> "Auto-edits"
                                    else -> modeOption.currentLabel ?: modeOption.label
                                }
                                val isUnrestricted = modeOption.current in setOf("dangerFullAccess", "bypassPermissions", "bypass", "yolo", "dontAsk")
                                ComposerSelectorPill(
                                    label = modeLabel,
                                    accent = modeOption.current == "plan" || isUnrestricted,
                                    onClick = { openSettings("mode") },
                                )
                            }
                        }
                        if (state.working) {
                            Row(
                                Modifier.height(34.dp).clip(OrionShapes.pill)
                                    .background(OrionColors.failed.copy(alpha = .16f))
                                    .border(.5.dp, OrionColors.failed.copy(alpha = .45f), OrionShapes.pill)
                                    .clickable(role = Role.Button) { chat?.cancel() }
                                    .semantics { contentDescription = "Stop" }
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Box(Modifier.size(8.dp).background(OrionColors.failedText, RoundedCornerShape(2.dp)))
                                Text("Stop", style = OrionType.rowTitle.copy(fontSize = 12.5.sp, color = OrionColors.failedText))
                            }
                        }
                        ComposerSendButton(canSend = canSend, onClick = { send() }, size = 38.dp)
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun ComposerInputField(
    draft: String,
    onDraft: (String) -> Unit,
    placeholder: String,
    minHeight: Dp,
    maxLines: Int,
    onFocus: (Boolean) -> Unit,
    onCtrlEnter: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BasicTextField(
        value = draft,
        onValueChange = onDraft,
        modifier = modifier.heightIn(min = minHeight)
            .onFocusChanged { onFocus(it.isFocused) }
            .onPreviewKeyEvent { event ->
                if (!event.isCtrlPressed || event.key != Key.Enter) false
                else {
                    if (event.type == KeyEventType.KeyUp) onCtrlEnter()
                    true
                }
            },
        maxLines = maxLines,
        textStyle = OrionType.body.copy(fontSize = 15.5.sp, lineHeight = 22.sp, color = OrionColors.label),
        cursorBrush = SolidColor(OrionColors.accent),
        keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Sentences, autoCorrectEnabled = true),
        decorationBox = { input ->
            Box {
                if (draft.isEmpty()) Text(
                    placeholder,
                    style = OrionType.body.copy(fontSize = 15.5.sp, color = OrionColors.secondaryLabel),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                input()
            }
        },
    )
}

@Composable
private fun ComposerAddButton(onClick: () -> Unit, size: Dp = 34.dp) {
    Box(
        Modifier.size(size).clip(CircleShape).background(OrionColors.surface2)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Add file context" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(OrionIcons.Add, null, Modifier.size(18.dp), tint = OrionColors.label)
    }
}

@Composable
private fun ComposerSendButton(canSend: Boolean, onClick: () -> Unit, size: Dp = 38.dp) {
    Box(
        Modifier.size(size).clip(CircleShape)
            .background(if (canSend) OrionColors.accentFill else OrionColors.surface2)
            .clickable(enabled = canSend, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = "Send" },
        contentAlignment = Alignment.Center,
    ) {
        Icon(OrionIcons.Send, null, Modifier.size(18.dp), tint = if (canSend) Color.White else OrionColors.secondaryLabel)
    }
}

@Composable
private fun UnifiedConversationBar(
    agent: Agent,
    agentTitle: String,
    projectLabel: String,
    modelSummary: String,
    tightHeight: Boolean = false,
    connected: Boolean,
    working: Boolean,
    ended: Boolean,
    totalAdded: Int,
    totalRemoved: Int,
    hasEdits: Boolean,
    canPickAgent: Boolean,
    pinned: Boolean,
    hasTranscript: Boolean,
    hasOfficial: Boolean,
    menuOpen: Boolean,
    onMenuToggle: (Boolean) -> Unit,
    onPickAgent: () -> Unit,
    onOpenGit: () -> Unit,
    onNewChat: () -> Unit,
    onOpenSessions: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenBeside: (WindowType) -> Unit,
    onOpenTerminal: () -> Unit,
    onRename: () -> Unit,
    onTogglePin: () -> Unit,
    onSearch: () -> Unit,
    onCopyAll: () -> Unit,
    onExportAll: () -> Unit,
    onOpenOfficial: () -> Unit,
    onOpenAccount: () -> Unit,
    hasProject: Boolean,
) {
    Column(Modifier.fillMaxWidth().background(OrionColors.bg)) {
        Row(
            Modifier.fillMaxWidth().heightIn(min = if (tightHeight) 42.dp else 48.dp)
                .padding(horizontal = 10.dp, vertical = if (tightHeight) 2.dp else 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Row(
                Modifier.weight(1f).heightIn(min = 40.dp).clip(RoundedCornerShape(10.dp))
                    .clickable(enabled = canPickAgent, role = Role.Button, onClick = onPickAgent)
                    .semantics { contentDescription = "Agent: ${agent.label}. Change agent" }
                    .padding(horizontal = 6.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(9.dp),
            ) {
                Box {
                    ChatAgentBadge(agent, 28.dp)
                    val dot = when {
                        ended -> OrionColors.secondaryLabel
                        working -> OrionColors.accentText
                        connected -> OrionColors.finished
                        else -> OrionColors.needsYou
                    }
                    Box(Modifier.align(Alignment.BottomEnd).size(9.dp).background(dot, CircleShape)
                        .border(1.5.dp, OrionColors.bg, CircleShape))
                }
                Column(Modifier.weight(1f)) {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(agentTitle, style = OrionType.rowTitle.copy(fontSize = 14.5.sp), color = OrionColors.label,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        if (canPickAgent) Icon(OrionIcons.ChevronDown, null, Modifier.size(12.dp), tint = OrionColors.secondaryLabel)
                    }
                    Text(
                        if (modelSummary.isNotBlank() && modelSummary != "Model") "$projectLabel · $modelSummary" else projectLabel,
                        style = OrionType.secondary.copy(fontSize = 12.sp),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            if (hasProject && (hasEdits || totalAdded > 0 || totalRemoved > 0)) {
                Row(
                    Modifier.height(32.dp).clip(OrionShapes.pill)
                        .background(OrionColors.surface2)
                        .border(.5.dp, Color.White.copy(alpha = .10f), OrionShapes.pill)
                        .clickable(role = Role.Button, onClick = onOpenGit)
                        .semantics { contentDescription = "Review project changes" }
                        .padding(horizontal = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    if (totalAdded > 0 || totalRemoved > 0) {
                        if (totalAdded > 0) Text("+$totalAdded", style = OrionType.code.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = OrionColors.finished))
                        if (totalRemoved > 0) Text("-$totalRemoved", style = OrionType.code.copy(fontSize = 11.5.sp, fontWeight = FontWeight.SemiBold, color = OrionColors.failedText))
                    } else {
                        Text("Changes", style = OrionType.rowTitle.copy(fontSize = 11.5.sp, color = OrionColors.label))
                    }
                }
            }

            ShellIcon(OrionIcons.NewSession, "New conversation", onNewChat, fill = Color.Transparent, side = 32.dp, corner = 9.dp, size = 17.dp)
            ShellIcon(OrionIcons.Chat, "Conversations", onOpenSessions, fill = Color.Transparent, side = 32.dp, corner = 9.dp, size = 17.dp)
            Box {
                ShellIcon(OrionIcons.More, "Conversation actions", { onMenuToggle(true) }, fill = Color.Transparent, side = 32.dp, corner = 9.dp, size = 17.dp)
                if (menuOpen) OrionContextMenu(buildList {
                    add(OrionMenuAction("Agent controls & model…", { onMenuToggle(false); onOpenSettings() }, OrionIcons.Settings, dividerAfter = hasProject))
                    if (hasProject) {
                        add(OrionMenuAction("Open Git Changes beside", { onMenuToggle(false); onOpenBeside(WindowType.Git) }, OrionIcons.Changes))
                        add(OrionMenuAction("Open Files beside", { onMenuToggle(false); onOpenBeside(WindowType.Files) }, OrionIcons.Files))
                        add(OrionMenuAction("Open Terminal beside", { onMenuToggle(false); onOpenBeside(WindowType.Terminal) }, OrionIcons.Terminal))
                        add(OrionMenuAction("Open Build & Run beside", { onMenuToggle(false); onOpenBeside(WindowType.Build) }, OrionIcons.Build, dividerAfter = true))
                    }
                    add(OrionMenuAction("Switch to CLI Terminal", { onMenuToggle(false); onOpenTerminal() }, OrionIcons.Terminal))
                    add(OrionMenuAction("Rename thread", { onMenuToggle(false); onRename() }))
                    add(OrionMenuAction(if (pinned) "Unpin thread" else "Pin thread", { onMenuToggle(false); onTogglePin() }, OrionIcons.Pin, dividerAfter = true))
                    if (hasTranscript) {
                        add(OrionMenuAction("Find in thread", { onMenuToggle(false); onSearch() }, OrionIcons.Find))
                        add(OrionMenuAction("Copy conversation", { onMenuToggle(false); onCopyAll() }, OrionIcons.Copy))
                        add(OrionMenuAction("Export Markdown", { onMenuToggle(false); onExportAll() }, OrionIcons.Download, dividerAfter = true))
                    }
                    add(OrionMenuAction("Account & sign-in", { onMenuToggle(false); onOpenAccount() }))
                    if (hasOfficial) add(OrionMenuAction("Official apps for $agentTitle", { onMenuToggle(false); onOpenOfficial() }, OrionIcons.Browser))
                }, onDismiss = { onMenuToggle(false) })
            }
        }
        HorizontalDivider(thickness = .5.dp, color = OrionColors.separator)
    }
}

@Composable
private fun SavedTranscriptBanner(onReconnect: () -> Unit, onNewChat: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(OrionColors.surface1).padding(horizontal = 14.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Viewing saved transcript", Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 12.5.sp))
        PillButton("Reconnect", onReconnect, style = PillStyle.Neutral)
        PillButton("New thread", onNewChat, style = PillStyle.Primary)
    }
}

@Composable
private fun AgentWelcomeHero(
    agent: Agent,
    agentTitle: String,
    projectLabel: String,
    modelSummary: String,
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
                    ended -> "Start a conversation"
                    connected -> "What should $agentTitle work on?"
                    else -> "Starting $agentTitle…"
                },
                style = OrionType.sheetTitle.copy(fontSize = if (tightHeight) 17.5.sp else 21.sp),
                textAlign = TextAlign.Center,
            )
            if (!connected && !ended) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(13.dp), color = OrionColors.accentText, strokeWidth = 2.dp)
                    Text("Preparing workspace in $projectLabel", style = OrionType.secondary)
                }
            } else {
                Text("$projectLabel · $modelSummary", style = OrionType.secondary)
            }
        }

        if (connected && !working && showStarters) {
            val starters = listOf(
                "Explain architecture" to "Give me a concise tour of this project's architecture, key entry points, and how to run it.",
                "Inspect recent changes" to "Check git status and summarize recent changes or uncommitted work.",
                "Find issues & verify" to "Look for failing tests, build warnings, or likely bugs in this project.",
                "Plan a change" to "Help me design the next feature carefully step by step before editing files.",
            )
            BoxWithConstraints(Modifier.widthIn(max = 600.dp).fillMaxWidth().padding(top = if (tightHeight) 2.dp else 6.dp)) {
                val twoColumns = maxWidth >= 460.dp || (tightHeight && maxWidth >= 300.dp)
                if (twoColumns) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        starters.chunked(2).forEach { pair ->
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                pair.forEach { (title, prompt) ->
                                    StarterPromptCard(title, prompt, tightHeight, Modifier.weight(1f)) { onPickPrompt(prompt) }
                                }
                            }
                        }
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        starters.forEach { (title, prompt) ->
                            StarterPromptCard(title, prompt, tightHeight, Modifier.fillMaxWidth()) { onPickPrompt(prompt) }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StarterPromptCard(title: String, detail: String, compact: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Column(
        modifier.clip(RoundedCornerShape(14.dp))
            .background(OrionColors.surface1)
            .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(if (compact) 9.dp else 12.dp),
        verticalArrangement = Arrangement.spacedBy(3.dp),
    ) {
        Text(title, style = OrionType.rowTitle.copy(fontSize = if (compact) 13.sp else 14.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(detail, style = OrionType.secondary.copy(fontSize = if (compact) 11.5.sp else 12.sp), maxLines = if (compact) 1 else 2, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun ComposerSelectorPill(label: String, accent: Boolean = false, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Row(
        modifier.height(34.dp).clip(OrionShapes.pill)
            .background(if (accent) OrionColors.accentTint else OrionColors.surface2)
            .clickable(role = Role.Button, onClick = onClick)
            .padding(horizontal = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(label, Modifier.widthIn(max = 160.dp), style = OrionType.rowTitle.copy(fontSize = 12.5.sp),
            color = if (accent) OrionColors.accentText else OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Icon(OrionIcons.ChevronDown, null, Modifier.size(11.dp), tint = if (accent) OrionColors.accentText else OrionColors.secondaryLabel)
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
            if (idx < commands.lastIndex) HorizontalDivider(color = OrionColors.separator)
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
            if (idx < entries.lastIndex) HorizontalDivider(color = OrionColors.separator)
        }
    }
}

private fun copyChatText(context: Context, label: String, value: String) {
    context.getSystemService(ClipboardManager::class.java).setPrimaryClip(ClipData.newPlainText(label, value))
}

@Composable
internal fun ChatAgentBadge(agent: Agent, size: Dp) {
    Box(Modifier.size(size).clip(RoundedCornerShape(size * .28f)).background(agentColor(agent)), contentAlignment = Alignment.Center) {
        Text(agentMonogram(agent.name), style = OrionType.rowTitle.copy(fontSize = (size.value * .36f).sp),
            color = Color.Black, maxLines = 1)
    }
}

@Composable
private fun UserBubble(item: UserMessage, onEdit: () -> Unit, onSendNow: (() -> Unit)?) {
    val (body, attached) = remember(item.text) {
        val marker = "\n\n$CONTEXT_HEADER\n"
        if (marker !in item.text) item.text to emptyList()
        else {
            val before = item.text.substringBefore(marker)
            val lines = item.text.substringAfter(marker).lines().map { it.removePrefix("- ").trim() }.filter { it.isNotEmpty() }
            before to lines
        }
    }
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(
            Modifier.padding(start = 52.dp).clip(RoundedCornerShape(18.dp))
                .background(if (item.queued) OrionColors.accentFill.copy(alpha = .5f) else OrionColors.accentFill)
                .padding(horizontal = 15.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            if (attached.isNotEmpty()) {
                Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    attached.forEach { file ->
                        Box(Modifier.clip(OrionShapes.pill).background(Color.Black.copy(alpha = .24f))
                            .padding(horizontal = 8.dp, vertical = 3.dp)) {
                            Text("@${file.substringAfterLast('/')}", style = OrionType.code.copy(fontSize = 11.5.sp, color = Color.White))
                        }
                    }
                }
            }
            if (body.isNotBlank()) Text(body, style = OrionType.body.copy(fontSize = 15.5.sp, lineHeight = 22.sp), color = Color.White)
            if (item.queued) Text("Queued",
                style = OrionType.secondary.copy(fontSize = 11.5.sp, color = Color.White.copy(alpha = .85f)))
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                PillButton("Edit", onEdit)
                if (onSendNow != null) PillButton("Send now", onSendNow)
            }
        }
    }
}

@Composable
private fun ReplyBlock(
    text: String,
    project: Project?,
    showArtifacts: Boolean,
    resolveFile: (String) -> java.io.File?,
    onOpenTarget: (String) -> Unit,
    onOpenExternal: (java.io.File) -> Unit,
    onCopy: (String) -> Unit,
) {
    var copiedReply by remember { mutableStateOf(false) }
    LaunchedEffect(copiedReply) {
        if (copiedReply) { delay(1500); copiedReply = false }
    }
    val refs = remember(text, showArtifacts, project?.id) {
        if (!showArtifacts) emptyList()
        else extractReferencedTargets(text).mapNotNull { ref ->
            if (ref.isUrl) Triple(ref.target, null as java.io.File?, true)
            else {
                val resolved = resolveFile(ref.target)
                if (resolved != null && resolved.isFile) Triple(ref.target, resolved, false) else null
            }
        }.distinctBy { (t, f, _) -> f?.absolutePath ?: t }.take(8)
    }
    Column(Modifier.fillMaxWidth().padding(horizontal = 2.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        RichMarkdownBlock(
            text = text,
            onCopyCode = onCopy,
            onOpenTarget = onOpenTarget,
            resolveImageFile = resolveFile,
            selectable = true,
        )
        if (refs.isNotEmpty()) {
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
        Row(verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier.clip(OrionShapes.pill).clickable(role = Role.Button) { onCopy(text); copiedReply = true }
                    .semantics { contentDescription = "Copy response" }
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(if (copiedReply) OrionIcons.Check else OrionIcons.Copy, null, Modifier.size(13.dp),
                    tint = if (copiedReply) OrionColors.finished else OrionColors.secondaryLabel)
                Text(if (copiedReply) "Copied" else "Copy",
                    style = OrionType.secondary.copy(fontSize = 12.sp, color = if (copiedReply) OrionColors.finished else OrionColors.secondaryLabel))
            }
        }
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
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(OrionColors.surface1.copy(alpha = .72f))
            .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(12.dp))
            .clickable { open = !open }.padding(horizontal = 12.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(7.dp)) {
            if (active) CircularProgressIndicator(Modifier.size(12.dp), color = OrionColors.accentText, strokeWidth = 1.5.dp)
            else Icon(OrionIcons.AgentTools, null, Modifier.size(13.dp), tint = OrionColors.secondaryLabel)
            Text(if (active) "Thinking…" else if (open) "Thought process" else "Thought process · tap to expand",
                Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 12.5.sp, fontStyle = FontStyle.Italic))
            Icon(OrionIcons.ChevronDown, null, Modifier.size(12.dp), tint = OrionColors.secondaryLabel)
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
            Text(item.title.ifBlank { item.detail }, Modifier.weight(1f),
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
                else -> CircularProgressIndicator(Modifier.size(13.dp), color = OrionColors.accentText, strokeWidth = 2.dp)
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
                                    .background(Color(0xFF0D0E12))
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
                        Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(Color(0xFF0D0E12)).padding(9.dp)) {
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
                                .background(Color(0xFF0A0B0E)).verticalScroll(rememberScrollState()).padding(9.dp),
                        ) {
                            Text(item.output, style = OrionType.code.copy(fontSize = 11.5.sp, lineHeight = 16.sp, color = Color(0xFFD1D5DB)))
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
            .background(Color(0xFF0D0E12))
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
        LinearProgressIndicator(
            progress = { done.toFloat() / total.toFloat() },
            modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
            color = OrionColors.accentFill,
            trackColor = OrionColors.surface3,
        )
        item.entries.forEach { (text, status) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(9.dp)) {
                when (status) {
                    "completed" -> StatusGlyph(OrionJobState.Finished, size = 15.dp)
                    "in_progress" -> CircularProgressIndicator(Modifier.size(15.dp), color = OrionColors.accentText, strokeWidth = 2.dp)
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
            Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(Color(0xFF0D0E12)).padding(10.dp)) {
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
