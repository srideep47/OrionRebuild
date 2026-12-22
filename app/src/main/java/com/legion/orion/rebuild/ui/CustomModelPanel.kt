package com.legion.orion.rebuild.ui

import androidx.compose.runtime.rememberCoroutineScope
import kotlinx.coroutines.launch
import androidx.compose.foundation.*
import androidx.compose.foundation.lazy.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.ui.Alignment
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.delay
import androidx.compose.material3.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import com.legion.orion.rebuild.ui.shell.DesktopPrefs
import com.legion.orion.rebuild.ui.shell.ReplyReader
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID

/** A project still owns its conversation when Ubuntu is unavailable. */
internal class CustomToolAccess(projectId: String?, private val ready: Boolean) {
    companion object {
        private fun scoped(id: String?) = !id.isNullOrBlank() && id != DRIVE_ID
        fun canUse(id: String?, ready: Boolean) = ready && scoped(id)
    }
    val enabled = canUse(projectId, ready)
    val status = if (enabled) "Ask before each tool" else "Tools off"
    val notice = if (scoped(projectId) && !ready) "Chat only. Project tools require Ubuntu." else null
    val picker = if (ready) "Each project has a separate conversation. Only approved tool results go to the model."
        else "Each project keeps its own chat and draft. Project tools require Ubuntu."
    val guidance = when {
        enabled -> "Review each file or command request before it runs. Approved results are sent to the model."
        scoped(projectId) -> "Your draft and messages stay in this project. Orion cannot read files or run commands in this chat right now."
        ready -> "Chat without sharing files, or pick a workspace below to use project tools."
        else -> "Chat without project tools. Choose a workspace to open its separate conversation."
    }
}

@Composable
internal fun CustomModelPanel(id: String, prefs: DesktopPrefs, model: WorkspaceViewModel,
    selected: String?, select: (String?) -> Unit, settings: () -> Unit, accounts: () -> Unit,
) {
    val workspace by model.state.collectAsStateWithLifecycle()
    val config = prefs.customAgent
    val revision = prefs.connectionRevision
    CustomModelWindow(id, config, workspace, prefs.keyState == "ready", selected, select, settings, accounts,
        sessionFor = { model.customSession(id, config.endpoint, config.model, it) },
        draftFor = { model.agentDraft(id, it) },
        interruptedFor = { model.interruptedPrompts(id, it) },
        send = { session, prompt, tools -> model.askCustomModel(id, session, prefs, revision, config, prompt, tools) },
        stopTurn = { session, target -> model.stopCustomModel(id, session, target) })
}

@Composable
internal fun CustomModelWindow(
    id: String, config: CustomAgentConfig, workspace: WorkspaceUiState, configured: Boolean,
    selected: String?, select: (String?) -> Unit, settings: () -> Unit, accounts: () -> Unit,
    sessionFor: (com.legion.orion.rebuild.workspace.Project?) -> CustomModelSession,
    draftFor: (String?) -> AgentDrafts.Draft,
    interruptedFor: (CustomModelSession) -> List<AgentDrafts.Draft>,
    send: (CustomModelSession, String, Boolean) -> Unit,
    stopTurn: (CustomModelSession, ModelStop?) -> Unit,
) {
    key(id, config.endpoint, config.model, selected) {
        CustomConversation(config, workspace, configured, selected, select, settings, accounts,
            sessionFor, draftFor, interruptedFor, send, stopTurn)
    }
}

@Composable
private fun CustomConversation(
    config: CustomAgentConfig, workspace: WorkspaceUiState, configured: Boolean,
    selected: String?, select: (String?) -> Unit, settings: () -> Unit, accounts: () -> Unit,
    sessionFor: (com.legion.orion.rebuild.workspace.Project?) -> CustomModelSession,
    draftFor: (String?) -> AgentDrafts.Draft,
    interruptedFor: (CustomModelSession) -> List<AgentDrafts.Draft>,
    send: (CustomModelSession, String, Boolean) -> Unit,
    stopTurn: (CustomModelSession, ModelStop?) -> Unit,
) {
    val projects = workspace.projects.filter { it.id != DRIVE_ID }
    val project = projects.firstOrNull { it.id == selected }
    val access = remember(project?.id, workspace.ready) { CustomToolAccess(project?.id, workspace.ready) }
    val active = LocalWindowActive.current
    var picking by remember(active) { mutableStateOf(false) }
    if (active && picking) OrionSheet("Choose a workspace", { picking = false }) {
        var query by remember { mutableStateOf("") }
        val filtered = remember(projects, query) {
            val term = query.trim()
            projects.filter { it.name.contains(term, true) || it.id.contains(term, true) }
        }
        fun choose(next: String?) {
            if (!picking) return
            picking = false
            select(next)
        }
        LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false)) {
            item {
                OrionField(query, { query = it }, "Filter by name or ID", fill = OrionColors.surface2,
                    keyboard = CodeKeyboard, interceptEnterBeforeIme = true,
                    onDone = { if (query.isNotBlank()) filtered.singleOrNull()?.let { choose(it.id) } })
                Text(access.picker,
                    style = OrionType.secondary)
                TextButton({ choose(null) }) { Text("Chat only") }
            }
            if (filtered.isEmpty()) item {
                Text(if (projects.isEmpty()) "No projects available." else "No matching project.",
                    style = OrionType.secondary)
            }
            items(filtered, key = { it.id }) { entry ->
                OrionRow(entry.name, subtitle = entry.id.removePrefix("dir:"), onClick = { choose(entry.id) })
            }
        }
        TextButton({ picking = false }) { Text("Cancel") }
    }
    if (selected != null && project == null) {
        Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).padding(20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (workspace.ready) "Workspace unavailable" else "Opening workspace…", style = OrionType.rowTitle)
            Text("This conversation stays tied to its original folder. Choose another workspace to open its own chat and draft.", style = OrionType.secondary)
            PillButton("Choose workspace", { picking = true }, style = PillStyle.Tinted)
        }
        return
    }
    val session = remember { sessionFor(project) }
    val retryScope = rememberCoroutineScope()
    LaunchedEffect(session) { session.restore() }
    val state by key(session) { session.state.collectAsStateWithLifecycle() }
    var readingReply by remember(session, state.busy, LocalWindowActive.current) { mutableStateOf<String?>(null) }
    if (LocalWindowActive.current) readingReply?.let { reply ->
        OrionSheet("Reply", { readingReply = null }) {
            ReplyReader(config.model, reply, "") { readingReply = null }
        }
    }
    val draftState = remember(session) { draftFor(session.key) }
    val unassigned = remember { draftFor(null) }
    val interrupted = remember(session) { interruptedFor(session) }
    var draft: String by draftState
    RecoverCustomPrompt(session, draftState, state.retryPrompt)
    // Capture the target at composition time, never resolve a later turn by window alone.
    val stopTarget = state.stopTarget
    val stop = { stopTurn(session, stopTarget) }
    state.pending?.let { call ->
        key(call) {
            CustomToolReview(call, project?.name ?: "Workspace unavailable", config,
                state.items.filterIsInstance<UserMessage>().lastOrNull()?.text.orEmpty(),
                answer = { session.respond(call, it) }, stop = stop)
        }
        return
    }
    val list = remember(session) { LazyListState() }
    val follow = rememberTimelineFollow(list, state.items.isNotEmpty() || state.busy || state.error != null)
    var searching by remember(active, session) { mutableStateOf(false) }
    var selectedMatch by remember(session) { mutableStateOf<TranscriptMatch?>(null) }
    var highlight by remember(session) { mutableStateOf<TranscriptMatch?>(null) }
    val canSearch = state.items.isNotEmpty() || state.partial.isNotBlank()
    if (active && searching) {
        val history = remember(state.items) { ChatTranscriptSlice(state.items, false, false) }
        val live = remember(state.partialKey, state.partial) {
            val reply = state.partialKey?.let { AgentText(it, state.partial, false) }
            ChatTranscriptSlice(listOfNotNull(reply), false, false)
        }
        AgentTranscriptSearch(history, live, onJump = {
            searching = false
            highlight = null
            selectedMatch = it
        }, dismiss = { searching = false })
    }
    LaunchedEffect(selectedMatch) {
        val match = selectedMatch ?: return@LaunchedEffect
        // A streaming row becomes a saved row with the same key. Retry, stop and tool
        // rounds can replace it, so never fall back to a stale row number.
        val row = state.items.indexOfFirst { it.key == match.key }
        val index = if (match.key == state.partialKey) state.items.size else row
        if (index >= 0) {
            follow.reveal(index)
            highlight = match
            delay(6000)
            highlight = null
        }
        selectedMatch = null
    }
    var options by remember(active) { mutableStateOf(false) }
    val controls: @Composable () -> Unit = {
        Row(verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { options = false; picking = true }, enabled = !state.busy, modifier = Modifier.weight(1f, fill = false)) {
                Text(project?.name ?: "Chat only", maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, false))
                Icon(OrionIcons.ChevronDown, "Change workspace", Modifier.size(18.dp))
            }
            Text(access.status, style = OrionType.secondary)
        }
        if (active) {
            InterruptedRequests(interrupted, draftState, config.model, project?.name ?: "Chat only",
                project?.id, busy = state.busy || state.savePending)
            SavedDraftButton(unassigned, draftState, config.model, project?.name ?: "Chat only",
                project?.id, busy = state.busy || state.savePending)
        }
    }
    if (active && options) {
        OrionSheet("Chat options", { options = false }) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                Text(config.model, style = OrionType.rowTitle)
                Text(config.endpoint.substringAfter("://").substringBefore('/'), style = OrionType.secondary)
                access.notice?.let { Text(it, style = OrionType.secondary) }
                controls()
                HorizontalDivider(color = OrionColors.surface2)
                if (canSearch) TextButton({ options = false; searching = true }) { Text("Find in thread") }
                TextButton({ options = false; settings() }, enabled = !state.busy) { Text("Model settings") }
                TextButton({ options = false; accounts() }, enabled = !state.busy) { Text("CLI & Accounts") }
            }
        }
    }
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val compact = maxHeight < 420.dp || maxWidth < 300.dp
        Column(Modifier.fillMaxSize().padding(horizontal = if (compact) 6.dp else 14.dp)) {
            if (compact) {
                val hasDrafts = unassigned.hasDraftEntry || interrupted.any { it.hasDraftEntry }
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text(config.model, style = OrionType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(project?.let { if (access.enabled) it.name else "Tools off / " + it.name } ?: "Chat only", style = OrionType.secondary, maxLines = 1,
                            overflow = TextOverflow.Ellipsis)
                    }
                    if (hasDrafts) TextButton({ options = true }) { Text("Drafts") }
                    IconButton(onClick = { options = true }) { Icon(OrionIcons.More, "Chat options") }
                }
            } else {
                Row(Modifier.fillMaxWidth().padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    com.legion.orion.rebuild.ui.shell.AssistantOrb(30)
                    Column(Modifier.weight(1f)) {
                        Text(config.model, style = OrionType.rowTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        Text(config.endpoint.substringAfter("://").substringBefore('/'), style = OrionType.secondary, maxLines = 1)
                    }
                    if (canSearch) IconButton(onClick = { searching = true }) {
                        Icon(OrionIcons.Find, "Find in thread")
                    }
                    IconButton(onClick = accounts, enabled = !state.busy) {
                        Icon(OrionIcons.Terminal, "CLI & Accounts")
                    }
                    IconButton(onClick = settings, enabled = !state.busy) {
                        Icon(OrionIcons.Settings, "Model settings")
                    }
                }
                HorizontalDivider(color = OrionColors.surface2)
                access.notice?.let { Text(it, style = OrionType.secondary) }
            }
            LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = if (compact) 3.dp else 12.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp)) {
                if (state.items.isEmpty() && state.loaded && !state.busy && state.error == null) item {
                    Column(Modifier.fillMaxWidth().padding(vertical = 24.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(when {
                            project == null -> "Start a conversation"
                            access.enabled -> "Work in " + project.name
                            else -> "Chat in " + project.name
                        },
                            style = OrionType.sheetTitle)
                        Text(access.guidance, style = OrionType.secondary)
                        if (project == null) {
                            PillButton("Choose workspace", { picking = true }, style = PillStyle.Tinted,
                                leading = { Icon(OrionIcons.Folder, null, Modifier.size(18.dp)) })
                        }
                        if (draftState.canStage && access.enabled) {
                            listOf("Explain the structure of this project", "How do I run the tests?").forEach { text ->
                                PillButton(text, { draftState.stageIfEmpty(text) }, style = PillStyle.Tinted)
                            }
                        }
                    }
                }
                items(state.items, key = { it.key }) { item ->
                    val user = item is UserMessage
                    Column(Modifier.fillMaxWidth(), horizontalAlignment = if (user) Alignment.End else Alignment.Start) {
                        Text(if (user) "You" else config.model, style = OrionType.secondary)
                        SelectionContainer {
                            CompositionLocalProvider(LocalTranscriptMatch provides highlight?.takeIf { it.key == item.key }) {
                                TranscriptText(AnnotatedString(item.messageText().orEmpty()),
                                    modifier = if (user) Modifier.padding(top = 4.dp).background(OrionColors.accentTint,
                                        RoundedCornerShape(16.dp)).padding(12.dp) else Modifier.padding(top = 4.dp),
                                    style = OrionType.body)
                            }
                        }
                        if (item is AgentText && !item.thought && item.text.isNotBlank() && !state.busy)
                            PillButton("Read reply", { readingReply = item.text }, style = PillStyle.Plain)
                    }
                }
                if (state.busy) item(key = state.partialKey) {
                    // Keep the same header and inset as the final reply so a reader's line stays put.
                    if (state.savePending) Text("Saving reply...", style = OrionType.body)
                    else Column(Modifier.fillMaxWidth()) {
                        Text(config.model, style = OrionType.secondary)
                        CompositionLocalProvider(LocalTranscriptMatch provides highlight?.takeIf { it.key == state.partialKey }) {
                            TranscriptText(AnnotatedString(state.partial.ifBlank { "Waiting for reply\u2026" }),
                                Modifier.padding(top = 4.dp), style = OrionType.body)
                        }
                    }
                }
                state.error?.let { message -> item {
                    Column(Modifier.fillMaxWidth().background(OrionColors.surface1, RoundedCornerShape(16.dp)).padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(message, style = OrionType.body.copy(color = OrionColors.failedText))
                        when {
                            !state.loaded -> PillButton("Retry opening", { retryScope.launch { session.restore() } })
                            state.savePending -> PillButton("Retry save", { retryScope.launch { session.retrySave() } })
                            else -> {
                                val previous = state.retryPrompt
                                if (previous != null) PreviousCustomRequest(previous, draftState, session)
                                else if (draft.isNotBlank()) Text("Your draft is ready to edit or resend.", style = OrionType.secondary)
                                PillButton("Model settings", settings)
                            }
                        }
                    }
                } }
            }
            if (!compact && !options) controls()
            DraftSaveNotice(draftState)
            val canSend = draftState.loaded && !draftState.transferring && !state.savePending && !state.busy && configured && state.loaded && draft.isNotBlank() && draft.length <= 32_000
            if (draft.length > 32_000) Text("Shorten your message to 32,000 characters.", style = OrionType.secondary)
            Row(Modifier.fillMaxWidth().padding(bottom = if (compact) 2.dp else 10.dp)
                .background(OrionColors.surface1, RoundedCornerShape(22.dp))
                .border(1.dp, OrionColors.surface3, RoundedCornerShape(22.dp)).padding(5.dp),
                verticalAlignment = Alignment.CenterVertically) {
                BasicTextField(draft, { draft = it }, enabled = draftState.loaded && !draftState.transferring, modifier = Modifier.weight(1f).padding(horizontal = 12.dp, vertical = 7.dp),
                    textStyle = OrionType.body.copy(color = OrionColors.label), cursorBrush = SolidColor(OrionColors.accentText),
                    keyboardOptions = CodeKeyboard, maxLines = if (compact) 2 else 6, decorationBox = { field ->
                        Box {
                            if (draft.isEmpty()) Text("Message Orion Agent", style = OrionType.secondary)
                            field()
                        }
                    })
                if (follow.canJump) {
                    IconButton(onClick = follow::latest) {
                        Icon(OrionIcons.ChevronDown, "Jump to latest", Modifier.size(20.dp))
                    }
                }
                if (state.busy && !state.savePending) {
                    IconButton(onClick = stop) {
                        Icon(OrionIcons.CloseWindow, "Stop response", Modifier.size(20.dp))
                    }
                } else FilledIconButton(onClick = {
                    send(session, draft.trim(), access.enabled)
                }, enabled = canSend) { Icon(OrionIcons.Send, "Send message", Modifier.size(19.dp)) }
            }
        }
    }
}

/** The intake draft belongs to this window. The destination belongs to a single model and workspace. */
@Composable
internal fun InterruptedRequests(
    sources: List<AgentDrafts.Draft>, destination: AgentDrafts.Draft, model: String,
    workspace: String, projectId: String?, busy: Boolean,
) {
    val available = sources.filter { it.hasDraftEntry }
    var selected by remember(destination) { mutableStateOf<AgentDrafts.Draft?>(null) }
    val source = selected?.takeIf { it in available } ?: available.firstOrNull() ?: return
    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f, fill = false)) {
            SavedDraftButton(source, destination, model, workspace, projectId, busy, interrupted = true)
        }
        if (available.size > 1) {
            val index = available.indexOf(source)
            TextButton(onClick = { selected = available[(index + 1) % available.size] },
                enabled = !destination.transferring) {
                Text("Next (${index + 1}/${available.size})")
            }
        }
    }
}

@Composable
internal fun SavedDraftButton(
    source: AgentDrafts.Draft, destination: AgentDrafts.Draft, model: String, workspace: String,
    projectId: String?, busy: Boolean, interrupted: Boolean = false,
) {
    val staged: String by source
    DraftSaveNotice(source, if (interrupted) "Interrupted request" else "Incoming draft")
    if (!source.loaded || staged.isBlank()) return
    var review by remember(source, destination, model, projectId) {
        mutableStateOf<AgentDrafts.Draft.Transfer?>(null)
    }
    // Invalidate retained click handlers when the window or the reviewed scope disappears.
    DisposableEffect(source, destination, model, projectId) {
        onDispose { review = null }
    }
    val writing = source.transferring || destination.transferring
    TextButton(onClick = { review = destination.reviewFrom(source) }, enabled = !writing && destination.loaded) {
        Text(when {
            writing -> "Moving draft…"
            interrupted -> "Review interrupted request"
            destination.canStage && !busy -> "Bring saved draft into this chat"
            else -> "Preview saved draft"
        })
    }
    review?.let { request ->
        OrionSheet(if (interrupted) "Interrupted request" else "Saved draft", { review = null }) {
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("$model / $workspace", style = OrionType.rowTitle)
                if (interrupted) Text("Earlier actions may have completed. Check the project before resending.",
                    style = OrionType.secondary)
                if (projectId != null) Text(projectId, style = OrionType.secondary)
                SelectionContainer { Text(request.preview, style = OrionType.body) }
            }
            val hint = when {
                request.preview.length > MAX_AGENT_DRAFT_UNITS -> "Shorten the original draft before moving it."
                !request.current -> "The draft changed. Close and review it again."
                busy -> "Wait for the current task to finish before moving this draft."
                request.duplicate -> "This exact text is already in the editor. Keep one copy without sending it."
                !destination.canStage -> "This chat has its own draft. Both are kept separately. Empty the composer before moving this one."
                else -> "Move into this chat for editing. Nothing will be sent."
            }
            Text(hint, Modifier.padding(vertical = 8.dp), style = OrionType.secondary)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("Close", { review = null })
                if (request.allowed && !busy) PillButton(if (request.duplicate) "Keep one copy" else "Move draft", {
                    if (review === request && !busy && request.confirm()) review = null
                }, style = PillStyle.Primary)
            }
        }
    }
}

private val AgentDrafts.Draft.hasDraftEntry: Boolean
    get() {
        val text by this
        return readFailed || recovered != null || saveIssue != null || text.isNotBlank()
    }

@Composable
internal fun DraftSaveNotice(draft: AgentDrafts.Draft, label: String = "Chat draft") {
    if (!draft.loaded) {
        var review by remember(draft) { mutableStateOf<AgentDrafts.Draft.Recovery?>(null) }
        Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text(when {
                draft.readFailed -> "$label unavailable. Edits stay in memory."
                draft.recovered != null -> "$label has two versions."
                else -> "Opening " + label.lowercase() + "…"
            }, Modifier.weight(1f), style = OrionType.secondary)
            if (draft.readFailed) PillButton("Retry", draft::retryRead,
                Modifier.semantics { contentDescription = "Retry " + label.lowercase() })
            if (draft.recovered != null) PillButton("Compare", { review = draft.reviewRecovery() })
        }
        review?.let { choice ->
            OrionSheet("Compare drafts", { review = null }, subtitle = label) {
                DraftComparison(choice) { review = null }
            }
        }
        return
    }
    val issue = draft.saveIssue ?: return
    Row(Modifier.fillMaxWidth().padding(6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text("$label · " + when (issue) {
            DraftSaveIssue.Retrying -> "Saving draft…"
            DraftSaveIssue.TooLarge -> "Edits only in memory. Shorten to $MAX_AGENT_DRAFT_UNITS or save a copy. Reopening may restore an older draft."
            DraftSaveIssue.WriteFailed -> "Edits only in memory. Retry or copy them before closing. An older draft may return."
            DraftSaveIssue.ClearFailed -> "Could not clear the saved copy. It may return when you reopen."
        }, Modifier.weight(1f), style = OrionType.secondary, color = OrionColors.failedText)
        if (issue == DraftSaveIssue.WriteFailed || issue == DraftSaveIssue.ClearFailed) {
            PillButton("Retry save", draft::retrySave, enabled = !draft.transferring)
        }
    }
}

@Composable
internal fun ColumnScope.DraftComparison(choice: AgentDrafts.Draft.Recovery, close: () -> Unit) {
    var saved by remember(choice) { mutableStateOf(true) }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        for (original in listOf(true, false)) {
            val active = saved == original
            PillButton(if (original) "Saved copy" else "Current edits", { saved = original },
                Modifier.weight(1f).semantics { selected = active },
                style = if (active) PillStyle.Tinted else PillStyle.Neutral)
        }
    }
    key(saved) {
        Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())
            .padding(vertical = 8.dp)) {
            SelectionContainer { Text(if (saved) choice.saved else choice.local, style = OrionType.body) }
        }
    }
    Text(if (choice.current) "Only the version you keep will remain."
        else "Edits changed. Close and compare again.", style = OrionType.secondary)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        PillButton("Cancel", close)
        val useSaved = saved
        PillButton(if (useSaved) "Keep saved copy" else "Keep current edits",
            { if (saved == useSaved && choice.resolve(useSaved)) close() },
            Modifier.weight(1f), enabled = choice.current)
    }
}
