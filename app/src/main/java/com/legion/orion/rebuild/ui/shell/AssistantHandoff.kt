package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusDirection
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.shell.archivedAt
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.Agent
import com.legion.orion.rebuild.ui.AgentText
import com.legion.orion.rebuild.ui.ChatItem
import com.legion.orion.rebuild.ui.UserMessage
import com.legion.orion.rebuild.ui.WorkspaceViewModel
import com.legion.orion.rebuild.ui.customSessionKey
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

private const val TASK = "assistantTask"
private const val MAX_HANDOFF = 12_000
internal val ShellWindow.assistantTaskId get() = ui[TASK] ?: id

internal fun ShellState.linkedChats(task: String) = windows.filter { window ->
    window.type == WindowType.Agent && window.ui[ASSISTANT_ORIGIN] == "1" &&
        (window.open || window.jobIds.isNotEmpty() || window.archivedAt != null) && window.assistantTaskId == task &&
        (window.ui["provider"] == "Orion" || Agent.entries.any { it.name == window.ui["provider"] })
}

/** Keep session identity separate. Reuse a project only after an explicit local choice. */
internal fun handoffUi(source: ShellWindow, destination: String, project: Project? = null): Map<String, String> {
    require(project == null || project.id == source.assistantProjectId)
    require(destination != source.ui["provider"] &&
        (destination == "Orion" || Agent.entries.any { it.name == destination }))
    return mapOf("provider" to destination, ASSISTANT_ORIGIN to "1", TASK to source.assistantTaskId) +
        (project?.let { projectChatUi(destination, it) } ?: emptyMap())
}

/** Keep the original boundaries even when the message itself contains a heading. */
internal class HandoffExchange(val question: String, val answer: String?) {
    val full = if (answer == null) question else "Request\n$question\n\nLast reply\n$answer"
}

internal enum class HandoffPart(val label: String) {
    Both("Both"), Question("Question only"), Answer("Answer only")
}

/** Each edit replaces the snapshot. A delayed choice can only act on the exact preview. */
internal class HandoffText(
    val value: String = "",
    val exchange: HandoffExchange? = null,
    val part: HandoffPart = HandoffPart.Both,
) {
    val canStage get() = value.length <= MAX_HANDOFF && value.isNotBlank()

    fun choose(reviewed: HandoffText, selection: HandoffPart): HandoffText {
        if (this !== reviewed || exchange?.answer == null || selection == part) return this
        val content = when (selection) {
            HandoffPart.Both -> exchange.full
            HandoffPart.Question -> exchange.question
            HandoffPart.Answer -> exchange.answer
        }
        return HandoffText(content, exchange, selection)
    }
}

internal fun lastExchange(items: List<ChatItem>): HandoffExchange? {
    val index = items.indexOfLast { it is UserMessage && !it.queued }
    if (index < 0) return null
    val request = (items[index] as UserMessage).text.trim()
    if (request.isEmpty()) return null
    val reply = items.asSequence().drop(index + 1).filterIsInstance<AgentText>()
        .lastOrNull { !it.thought && it.text.isNotBlank() }?.text?.trim()
    return HandoffExchange(request, reply)
}

/** Only pair a visible answer with the question it actually followed. */
internal fun completedExchange(items: List<ChatItem>): HandoffExchange? {
    var answer: String? = null
    for (item in items.asReversed()) {
        when (item) {
            is AgentText -> if (answer == null && !item.thought && item.text.isNotBlank()) answer = item.text.trim()
            is UserMessage -> {
                if (!item.queued && item.text.isNotBlank() && answer != null) {
                    return HandoffExchange(item.text.trim(), answer)
                }
                answer = null
            }
            else -> Unit
        }
    }
    return null
}

internal class HandoffSourceChanged : IllegalStateException()

/** Recheck on the UI dispatcher after the encrypted file read, before showing any text. */
internal suspend fun readHandoffHistory(
    currentKey: () -> String?, busy: (String) -> Boolean, read: suspend (String) -> List<ChatItem>,
): List<ChatItem>? {
    val key = currentKey() ?: throw HandoffSourceChanged()
    if (busy(key)) return null
    val items = read(key)
    if (currentKey() != key) throw HandoffSourceChanged()
    return items.takeUnless { busy(key) }
}

internal data class SavedHandoff(
    val provider: String, val window: String, val selection: AssistantSelectionOrder.Ticket? = null,
)

/** Capture the original connection at the Hand off tap, before the chooser is composed. */
internal class HandoffRequest(val source: ShellWindow, val reviewed: DraftEndpoint) {
    var editor by mutableStateOf(HandoffText())
        private set
    private var closed = false
    private var ticket by mutableStateOf<Any?>(null)
    val saving get() = ticket != null
    var saveFailed by mutableStateOf(false)
        private set
    var saved by mutableStateOf<SavedHandoff?>(null)
        private set

    // Never retain an activity or an editor callback across recreation. An old receipt
    // cannot authorize a retry, even when both prompts and provider names are identical.
    fun stage(
        provider: String, selection: AssistantSelectionOrder.Ticket? = null, start: ((String?) -> Unit) -> Boolean,
    ): Boolean {
        if (closed || saving || saved != null || !editor.canStage || provider == source.ui["provider"]) return false
        val token = Any()
        ticket = token
        saveFailed = false
        var accepted = false
        try {
            accepted = start { id ->
                if (ticket === token) {
                    ticket = null
                    saveFailed = id == null
                    if (id != null) {
                        saved = SavedHandoff(provider, id, selection)
                        editor = HandoffText()
                    }
                }
            }
            return accepted
        } finally {
            if (!accepted && ticket === token) ticket = null
        }
    }

    fun update(value: HandoffText) {
        if (!closed && !saving && saved == null) editor = value
    }

    fun renew(endpoint: DraftEndpoint) = HandoffRequest(source, endpoint).also { it.update(editor) }

    fun clear() {
        ticket = null
        closed = true
        editor = HandoffText()
    }

    fun current(destination: String?, endpoint: DraftEndpoint?): Boolean =
        (source.ui["provider"] != "Orion" && destination != "Orion") || reviewed == endpoint

    fun canReadSource(project: Project?): Boolean =
        source.ui["provider"] != "Orion" || (reviewed.endpoint.isNotBlank() && reviewed.model.isNotBlank() &&
            source.assistantProjectId == project?.id && (project == null || project.supportsProvider("Orion")))

    fun historyKey(
        shell: ShellState, catalog: List<Project>, project: Project?, endpoint: DraftEndpoint?,
    ): String? {
        if (source.ui["provider"] != "Orion" || reviewed != endpoint || !canReadSource(project) ||
            shell.assistantTarget("Orion", source) == null) return null
        if (project != null && catalog.singleOrNull { it.id == project.id } != project) return null
        return customSessionKey(source.id, reviewed.endpoint, reviewed.model, project?.id)
    }
}

@Composable
internal fun HandoffReview(
    request: HandoffRequest,
    sourceLabel: String,
    project: Project?,
    prefs: DesktopPrefs,
    model: WorkspaceViewModel,
    customLabel: String,
    cancel: () -> Unit,
    renew: () -> Unit,
    stage: (String, String, Project?) -> Boolean,
) {
    val source = request.source
    val custom = prefs.customAgent
    val saved = if (request.canReadSource(project) && request.current(null, prefs.draftEndpoint("Orion"))) {
        val draft = remember(source.id, project, custom.endpoint, custom.model) {
            model.assistantDraft(source, custom, project)
        }
        val text by draft
        text.takeIf { draft.loaded }
    } else null
    HandoffContent(request, sourceLabel, project, prefs, customLabel, saved,
        statuses = providerLabels(model, prefs),
        readExchange = {
            if (source.ui["provider"] == "Orion") model.savedCustomExchange(request, prefs, project)
            else {
                val live = model.chat(source.id)?.state?.value
                if (live?.working == true) null else live?.items ?: model.savedChat(source.id)
            }
        }, cancel = cancel, renew = renew, stage = stage)
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun HandoffContent(
    request: HandoffRequest, sourceLabel: String, project: Project?, prefs: DesktopPrefs,
    customLabel: String, saved: String?, readExchange: suspend () -> List<ChatItem>?,
    cancel: () -> Unit, renew: () -> Unit, stage: (String, String, Project?) -> Boolean,
    statuses: Map<String, String> = emptyMap(),
) {
    if (request.saving || request.saved != null) {
        Text("Saving handoff…", style = OrionType.rowTitle)
        Text("Nothing is sent.", style = OrionType.secondary)
        return
    }
    val source = request.source
    val provider = source.ui["provider"]
    val choices = Agent.entries.associate { it.name to it.label } + ("Orion" to customLabel)
    val scope = rememberCoroutineScope()
    // Old dialog callbacks must not affect a replacement view of the same request.
    var attached by remember(request) { mutableStateOf(true) }
    DisposableEffect(request) { onDispose { attached = false } }
    val reviewed = request.editor
    val text = reviewed.value
    var destination by remember(request) { mutableStateOf<String?>(null) }
    val endpointChanged = !request.current(destination, prefs.draftEndpoint("Orion"))
    var includeProject by remember(request, destination, project) { mutableStateOf(false) }
    var loading by remember { mutableStateOf(false) }
    var problem by remember(request) { mutableStateOf<String?>(null) }
    var submitted by remember(request) { mutableStateOf(false) }
    fun insert(value: String?, exchange: HandoffExchange? = null) {
        if (!attached || request.editor !== reviewed || text.isNotEmpty()) return
        if (value.isNullOrBlank()) {
            problem = "No saved exchange found. Write a short summary instead."
            return
        }
        request.update(HandoffText(value, exchange))
        problem = null
    }
    Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Review handoff", Modifier.weight(1f), style = OrionType.sheetTitle)
            PillButton("Cancel", { if (attached) cancel() })
        }
        Text(listOfNotNull("From $sourceLabel", source.title.takeUnless { it == sourceLabel }, project?.name)
            .distinct().joinToString(" · "), style = OrionType.secondary)
        if (request.saveFailed) {
            Text("Could not confirm the new draft. Your edits are here. Check the destination chat before trying again.",
                style = OrionType.secondary.copy(color = OrionColors.failedText))
        }
        val selected = destination?.let { choices[it] }
        if (selected == null) {
            if (text.isNotEmpty()) {
                Text("Your draft is here. Choose a destination to continue editing.", style = OrionType.secondary)
            }
            Text("Choose a new conversation", style = OrionType.rowTitle)
            ListCard(color = OrionColors.surface2) {
                choices.filterKeys { it != provider }.forEach { (id, name) ->
                    OrionRow(name, subtitle = statuses[id], onClick = { destination = id }, disclosure = true)
                }
            }
            Text("Your existing chats and running jobs stay where they are.", style = OrionType.secondary)
            return@Column
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("To $selected", Modifier.weight(1f), style = OrionType.rowTitle)
            PillButton("Change", { destination = null }, enabled = !loading)
        }
        statuses[destination]?.let { Text(it, style = OrionType.secondary) }
        Text("Check the text for secrets. The handoff does not attach files or copy account permissions.",
            style = OrionType.secondary)
        if (project != null && project.supportsProvider(destination.orEmpty())) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text(if (includeProject) "Use " + project.name else "Choose workspace later", style = OrionType.rowTitle)
                    Text(if (includeProject) project.id else "Reuse " + project.name + " for the new chat?",
                        style = OrionType.secondary)
                }
                PillButton(if (includeProject) "Remove" else "Use project", { includeProject = !includeProject })
            }
        }
        if (text.isEmpty() && !request.canReadSource(project)) {
            Text("Open the original model and workspace to use saved text, or write a summary.",
                style = OrionType.secondary)
        } else if (text.isEmpty()) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                if (!endpointChanged && !saved.isNullOrBlank()) {
                    PillButton("Use saved draft", { insert(saved) }, enabled = !loading)
                }
                if (!endpointChanged) {
                    PillButton(if (loading) "Loading…" else "Last exchange", {
                        if (loading || text.isNotEmpty()) return@PillButton
                        loading = true
                        scope.launch {
                            try {
                                val items = readExchange()
                                if (items == null) problem = "Wait for the reply or write a summary."
                                else if (text.isEmpty() && request.current(destination, prefs.draftEndpoint("Orion"))) {
                                    val exchange = if (provider == "Orion") completedExchange(items) else lastExchange(items)
                                    insert(exchange?.full, exchange)
                                }
                            } catch (e: CancellationException) {
                                throw e
                            } catch (_: HandoffSourceChanged) {
                                problem = "Open the original model and workspace to read this exchange."
                            } catch (_: Exception) {
                                problem = "Could not read this chat. Write a summary instead."
                            } finally {
                                loading = false
                            }
                        }
                    }, enabled = !loading)
                }
            }
        }
        if (reviewed.exchange?.answer != null && !endpointChanged) {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                HandoffPart.entries.forEach { part ->
                    androidx.compose.material3.FilterChip(
                        selected = reviewed.part == part,
                        onClick = { if (attached) request.update(request.editor.choose(reviewed, part)) },
                        label = { Text(part.label) },
                    )
                }
            }
        }
        Text("${text.length} / $MAX_HANDOFF characters", style = OrionType.secondary,
            color = if (text.length > MAX_HANDOFF) OrionColors.failedText else OrionColors.secondaryLabel)
        val focus = LocalFocusManager.current
        OutlinedTextField(text, {
            if (attached && it != request.editor.value) request.update(HandoffText(it))
            problem = null
        }, Modifier.fillMaxWidth().onPreviewKeyEvent { event ->
            // Multiline editors otherwise insert a tab into the reviewed handoff.
            if (event.key != Key.Tab || event.isCtrlPressed || event.isAltPressed || event.isMetaPressed) {
                false
            } else {
                if (event.type == KeyEventType.KeyDown && event.nativeKeyEvent.repeatCount == 0) {
                    focus.moveFocus(if (event.isShiftPressed) FocusDirection.Previous else FocusDirection.Next)
                }
                true
            }
        },
            enabled = !loading, minLines = 3, maxLines = 7,
            placeholder = { Text("What should the next agent know?", color = OrionColors.secondaryLabel) },
            colors = OutlinedTextFieldDefaults.colors(focusedTextColor = OrionColors.label,
                unfocusedTextColor = OrionColors.label, cursorColor = OrionColors.accentText,
                focusedBorderColor = OrionColors.accentText))
        val warning = when {
            endpointChanged -> "The saved connection changed. Choose the destination again. Your edits stay here."
            text.length > MAX_HANDOFF -> "Over the limit by ${text.length - MAX_HANDOFF}. Shorten the draft before continuing."
            else -> problem
        }
        if (warning != null) Text(warning, style = OrionType.secondary.copy(color = OrionColors.failedText))
        if (endpointChanged) PillButton("Review new connection", { if (attached) renew() }, enabled = !loading && !submitted)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Nothing is sent.", Modifier.weight(1f), style = OrionType.secondary)
            PillButton("Create draft", {
                val target = destination ?: return@PillButton
                if (attached && !submitted && !loading && !endpointChanged && request.editor === reviewed && reviewed.canStage) {
                    submitted = true
                    if (!stage(target, text, project.takeIf { includeProject })) {
                        submitted = false
                        problem = "Source changed. Cancel and reopen the handoff."
                    }
                }
            }, enabled = !loading && !submitted && !endpointChanged && reviewed.canStage,
                style = PillStyle.Primary)
        }
    }
}
