package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.DRIVE_ID
import com.legion.orion.rebuild.workspace.FOLDER_PREFIX
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull

internal const val ORION_THREAD = "orionThread"
internal const val ASSISTANT_FOLDER = "Projects/Orion Assistant"

internal fun ShellWindow.directChat(provider: String): Boolean =
    type == WindowType.Agent && open && ui[ASK_ORION] == "1" && ui[ORION_THREAD] == "1" &&
        ui["provider"] == provider && ui["jobId"].isNullOrEmpty() &&
        if (provider == "Orion") projectId == DRIVE_ID && ui["customProject"].isNullOrBlank()
        else ui["view"] == "chat" && projectId == FOLDER_PREFIX + ASSISTANT_FOLDER

/**
 * Only an explicit Send enters this path. Never queue work across a dismissal,
 * reconnect, provider change or edit. A running turn belongs to the normal window.
 */
internal suspend fun sendOrionTurn(
    store: ShellStore, model: WorkspaceViewModel, prefs: DesktopPrefs, expected: DraftDestination,
    existing: ShellWindow?, text: String, stillEditing: () -> Boolean,
): String? {
    val provider = expected.provider
    val agent = Agent.entries.singleOrNull { it.name == provider }
    val config = prefs.customAgent
    val changed = "The message or conversation changed. Check it and send again."
    fun unchanged() = stillEditing() && prefs.providerReviewCurrent(provider, expected.connectionRevision)
    if (!unchanged() || prefs.draftDestination(store.state.value) != expected || text.isBlank()) return changed
    if (agent == null && (provider != "Orion" || !config.configured))
        return "Connect a custom model or choose a signed-in agent."
    if (agent != null && !model.state.value.ready) return "Finish workspace setup before starting a conversation."
    if (existing != null && !existing.directChat(provider)) return "Open the selected chat to continue there."
    val window = existing ?: run {
        val projectId = if (agent == null) DRIVE_ID else model.createFolder(ASSISTANT_FOLDER)?.id
            ?: return "Could not prepare the Orion Assistant folder."
        if (!unchanged() || prefs.draftDestination(store.state.value) != expected) return changed
        val created = store.windows.open(WindowType.Agent, projectId, "Orion", background = true,
            initialUi = mapOf(ASK_ORION to "1", ORION_THREAD to "1", "provider" to provider, "min" to "1", "chatPreview" to text.trim().take(120)) +
                if (agent == null) emptyMap() else mapOf("view" to "chat"))
        if (!prefs.selectConversation(ConversationSelection(created)) { store.state.value }) return changed
        created
    }
    val target = if (existing == null) prefs.draftDestination(window) else expected
    if (target.provider != provider || target.connectionRevision != expected.connectionRevision) return changed
    fun current(): Boolean {
        val snapshot = store.state.value
        val live = snapshot.assistantTarget(provider, window) ?: return false
        return unchanged() && live.directChat(provider) && prefs.draftDestination(snapshot) == target &&
            prefs.selectedReviewCurrent(provider, window.id)
    }
    if (!current()) return changed
    if (agent == null) {
        val session = model.customSession(window.id, config.endpoint, config.model, null)
        session.restore()
        if (!current()) return changed
        return if (model.askCustomModel(window.id, session, prefs, expected.connectionRevision ?: return changed,
                config, text, tools = false, inlinePrompt = true)) null else "Open the chat to check the model or pending reply."
    }
    model.state.value.projects.firstOrNull { it.id == window.projectId }?.let { model.writeAssistantGuide(it) }
    if (!current()) return changed
    val old = model.chat(window.id)
    val client = if (old != null && !old.state.value.ended) old else {
        model.startChat(window, agent)
        withTimeoutOrNull(15_000) {
            snapshotFlow { model.chat(window.id) }.first { it != null && it !== old }
        } ?: return "Could not start ${agent.label}. Check sign-in and workspace setup."
    }
    val frame = withTimeoutOrNull(35_000) {
        client.state.first { it.connected || it.ended }
    } ?: return "Connection timed out. Your message is still here."
    if (!current() || model.chat(window.id) !== client) return changed
    if (frame.ended || !frame.connected) return "Check ${agent.label} sign-in and reopen the chat."
    if (frame.configuring || frame.working || frame.items.any { it is PermissionItem && it.chosen == null })
        return "Finish the current turn or review its request first."
    if (agent == Agent.Codex && existing == null && !client.preferOrionModel()) return ORION_MODEL_MISSING
    return if (client.acceptDraft(text)) null else "The agent disconnected. Your message is still here."
}

internal const val ORION_MODEL_MISSING = "GPT-6.2 Sol High is unavailable. No message was sent."

internal fun NativeAgentChat.preferOrionModel(): Boolean = synchronized(this) {
    fun choice(id: String) = state.value.settings.firstOrNull { it.id == id }
    if (choice("model")?.choices?.none { it.value == ORION_CODEX_MODEL } != false) return false
    setOption("model", ORION_CODEX_MODEL)
    if (choice("effort")?.choices?.none { it.value == ORION_CODEX_EFFORT } != false) return false
    setOption("effort", ORION_CODEX_EFFORT)
    choice("model")?.current == ORION_CODEX_MODEL && choice("effort")?.current == ORION_CODEX_EFFORT
}

internal fun List<ChatItem>.conversationLines(): List<ChatItem> = asReversed().filter {
    when (it) {
        is UserMessage -> !it.queued
        is AgentText -> !it.thought && it.text.isNotBlank()
        is ChatNotice -> it.error
        else -> false
    }
}

@Composable
internal fun OrionThread(window: ShellWindow, model: WorkspaceViewModel, prefs: DesktopPrefs,
                         activeTurn: AgentJobStop?, stop: (AgentJobStop) -> Unit,
                         open: () -> Unit, more: () -> Unit, options: Boolean) {
    val client = model.chat(window.id)
    val custom = if (window.ui["provider"] == "Orion" && prefs.customAgent.configured) {
        model.customSession(window.id, prefs.customAgent.endpoint, prefs.customAgent.model, null)
    } else null
    val native = if (client != null) remember(client) { client.state.presentationFrames() }
        .collectAsStateWithLifecycle(remember(client) { client.state.replayCache.single() }).value else null
    val api = custom?.state?.collectAsStateWithLifecycle()?.value
    var saved by remember(window.id) { mutableStateOf<List<ChatItem>>(emptyList()) }
    LaunchedEffect(window.id, client, custom) {
        if (custom != null) custom.restore()
        else if (client == null && window.ui["provider"] != "Orion") saved = model.savedChat(window.id)
    }
    val items = native?.items ?: api?.items ?: saved
    val lines = remember(items) { items.conversationLines().asReversed() }
    val working = native?.working == true || api?.busy == true
    // A reply read in this sheet is read everywhere.
    val store = ShellStore.get(androidx.compose.ui.platform.LocalContext.current)
    val read = store.state.collectAsStateWithLifecycle().value.jobs
        .filter { it.windowId == window.id && it.state == OrionJobState.Finished && !it.seen }.map { it.id }
    LaunchedEffect(read, working) { if (!working) read.forEach(store.jobs::markSeen) }
    val pending = items.lastOrNull { it is PermissionItem && it.chosen == null } != null || api?.pending != null
    val partial = api?.partial.orEmpty()
    val list = key(window.id) { rememberLazyListState() }
    val hasContent = lines.isNotEmpty() || partial.isNotBlank()
    val timeline = rememberTimelineFollow(list, hasContent)
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(when {
                pending -> "Approval needed"
                working -> "Working…"
                native?.ended == true -> "Disconnected"
                else -> native?.model ?: "Conversation"
            }, Modifier.weight(1f), style = OrionType.secondary, maxLines = 2)
            PillButton(if (pending) "Review" else "Full chat", open, style = if (pending) PillStyle.Tinted else PillStyle.Plain)
            if (activeTurn != null && working && !pending) {
                // A press on a finished reply may never cancel its successor.
                key(activeTurn) { PillButton("Stop", { stop(activeTurn) }, style = PillStyle.Destructive) }
            } else PillButton(if (options) "Less" else "More", more, style = PillStyle.Plain)
        }
        if (api?.error != null) Text(api.error, style = OrionType.secondary, color = OrionColors.failedText)
        if (hasContent) {
            // Share full chat's measured follow behavior so a new keyed row cannot
            // land below the composer while the reader is already at the latest reply.
            val available = androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp
            val transcriptHeight = (available - 280).coerceAtLeast(86).dp
            LazyColumn(Modifier.fillMaxWidth().heightIn(max = transcriptHeight), state = list,
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(lines, key = { it.key }) { line ->
                    when (line) {
                        is UserMessage -> MessageLine(line.text, true)
                        is AgentText -> MessageLine(line.text, false)
                        is ChatNotice -> Text(line.text, color = OrionColors.failedText, style = OrionType.secondary)
                        else -> Unit
                    }
                }
                if (partial.isNotBlank()) item { MessageLine(partial, false) }
            }
            if (timeline.canJump) {
                PillButton("Latest reply", timeline::latest, Modifier.align(Alignment.CenterHorizontally),
                    style = PillStyle.Tinted)
            }
        }
    }
}

@Composable
private fun MessageLine(text: String, user: Boolean) {
    Box(Modifier.fillMaxWidth(), contentAlignment = if (user) Alignment.CenterEnd else Alignment.CenterStart) {
        // The same bubble and the same formatting as in the agents' own apps.
        if (user) SelectionContainer {
            Text(text, Modifier.padding(start = 52.dp).background(OrionColors.surface3, com.legion.orion.rebuild.ui.BubbleShape)
                .padding(horizontal = 15.dp, vertical = 10.dp), style = com.legion.orion.rebuild.ui.MessageStyle)
        } else {
            val context = androidx.compose.ui.platform.LocalContext.current
            Box(Modifier.padding(horizontal = 4.dp)) {
                com.legion.orion.rebuild.ui.RichMarkdownBlock(text, onCopyCode = { com.legion.orion.rebuild.ui.copyChatText(context, "Code", it) })
            }
        }
    }
}
