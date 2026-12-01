package com.legion.orion.rebuild.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.ui.shell.agentMonogram
import com.legion.orion.rebuild.ui.shell.agentColor
import com.legion.orion.rebuild.ui.shell.LocalProjectActions
import com.legion.orion.rebuild.ui.shell.LocalProjectFrame
import com.legion.orion.rebuild.ui.shell.ShellIcon
import com.legion.orion.rebuild.ui.shell.nameOf
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project

/** Orion's native agent window (the AgentChat design): conversation, plan, tool calls and approvals. */
@Composable
internal fun AgentChatWindow(window: ShellWindow, agent: Agent, model: WorkspaceViewModel, projects: List<Project>) {
    var officialApps by rememberSaveable(window.id) { mutableStateOf(false) }
    val hasOfficialApp = OfficialAgentApp.entries.any { it.agent == agent }
    if (officialApps) OfficialAgentApps(window.projectId, agent,
        openSourceTerminal = if (model.hasSourceBuild(agent)) ({ model.openSourceTerminal(window, agent) }) else null,
        dismiss = { officialApps = false })
    val chat = model.chat(window.id)
    if (chat == null) {
        Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center, horizontalAlignment = Alignment.CenterHorizontally) {
            Text("This conversation ended when Orion stopped.", style = OrionType.secondary.copy(fontSize = 15.sp))
            Spacer(Modifier.height(12.dp))
            PillButton("New conversation", { model.startChat(window, agent) }, style = PillStyle.Primary)
            if (hasOfficialApp) PillButton("Official apps", { officialApps = true })
        }
        return
    }
    val state by chat.state.collectAsStateWithLifecycle()
    var draft by rememberSaveable(window.id) { mutableStateOf("") }
    val list = rememberLazyListState()
    LaunchedEffect(state.items.size, (state.items.lastOrNull() as? AgentText)?.text?.length) {
        if (state.items.isNotEmpty()) list.animateScrollToItem(state.items.lastIndex)
    }
    val canSend = state.connected && !state.ended && draft.isNotBlank()
    val send = { if (canSend) { chat.send(draft); draft = "" } }
    val framed = LocalProjectFrame.current
    val actions = LocalProjectActions.current
    Column(Modifier.fillMaxSize()) {
        // v3: one chip names the agent and opens the picker; the project header above names the project.
        if (framed) Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(Modifier.height(36.dp).clip(CircleShape).background(OrionColors.surface1)
                .clickable(role = Role.Button) { actions?.pickAgent?.invoke() }
                .semantics { contentDescription = "Agent: ${agent.label}. Change agent" }
                .padding(start = 6.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.size(26.dp).clip(RoundedCornerShape(8.dp)).background(agentColor(agent)), contentAlignment = Alignment.Center) {
                    Text(agentMonogram(agent.name), style = OrionType.rowTitle.copy(fontSize = 11.sp, fontWeight = FontWeight.Bold), color = Color.Black)
                }
                Text(listOfNotNull(agent.label.removeSuffix(" CLI"), state.model).joinToString(" · "),
                    style = OrionType.rowTitle.copy(fontSize = 14.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Icon(OrionIcons.ChevronDown, null, Modifier.size(14.dp), tint = OrionColors.secondaryLabel)
            }
            Spacer(Modifier.weight(1f))
            Text(if (state.ended) "Ended" else if (!state.connected) "Connecting…" else if (state.working) "Working" else "Ready",
                style = OrionType.secondary.copy(fontSize = 13.sp))
            ShellIcon(OrionIcons.Terminal, "Show ${agent.label} in its terminal", { model.switchAgentView(window, agent, chat = false) },
                fill = Color.Transparent, side = 40.dp, size = 19.dp)
            if (hasOfficialApp) ShellIcon(OrionIcons.Browser, "Official apps for ${agent.label}", { officialApps = true },
                fill = Color.Transparent, side = 40.dp, size = 19.dp)
        } else Row(Modifier.fillMaxWidth().padding(start = 10.dp, end = 2.dp, top = 8.dp, bottom = 6.dp), verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.weight(1f)) {
                Text(state.items.filterIsInstance<UserMessage>().firstOrNull()?.text?.lineSequence()?.first()?.take(40) ?: agent.label,
                    style = OrionType.rowTitle.copy(fontSize = 20.sp, fontWeight = FontWeight.Bold), maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(listOfNotNull(agent.label, projects.nameOf(window.projectId)).joinToString(" · "),
                    style = OrionType.secondary.copy(fontSize = 13.sp), maxLines = 1)
            }
            Box(Modifier.width(138.dp)) {
                SegmentedControl(listOf("Chat", "Terminal"), 0, { if (it == 1) model.switchAgentView(window, agent, chat = false) },
                    trackColor = OrionColors.surface1, segmentHeight = 32.dp)
            }
            if (hasOfficialApp) ShellIcon(OrionIcons.Browser, "Official apps for ${agent.label}", { officialApps = true })
        }
        LazyColumn(Modifier.weight(1f).fillMaxWidth(), state = list, contentPadding = PaddingValues(vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (state.items.isEmpty()) item {
                Column(Modifier.fillMaxWidth().padding(top = 60.dp), horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Box(Modifier.size(64.dp).clip(RoundedCornerShape(18.dp)).background(OrionColors.surface2), contentAlignment = Alignment.Center) {
                        Text(agentMonogram(agent.name), style = OrionType.sheetTitle)
                    }
                    Text(if (state.connected) "What should ${agent.label} work on?" else "Starting ${agent.label}…",
                        style = OrionType.rowTitle.copy(fontSize = 18.sp), color = OrionColors.label)
                    Text("Project · ${projects.nameOf(window.projectId)}",
                        style = OrionType.secondary.copy(fontSize = 14.sp))
                }
            }
            items(state.items, key = { it.key }) { item ->
                when (item) {
                    is UserMessage -> UserBubble(item)
                    is AgentText -> if (item.thought) ThoughtText(item) else ReplyText(item.text)
                    is ToolItem -> ToolCard(item)
                    is PlanItem -> PlanCard(item)
                    is PermissionItem -> PermissionCard(item) { chat.choose(item.key, it) }
                    is ChatNotice -> Text(item.text, Modifier.padding(horizontal = 6.dp),
                        style = OrionType.secondary.copy(fontSize = 14.sp, color = if (item.error) OrionColors.failedText else OrionColors.secondaryLabel))
                }
            }
            if (state.working && state.items.lastOrNull() !is AgentText) item {
                Row(Modifier.padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    CircularProgressIndicator(Modifier.size(14.dp), color = OrionColors.accent, strokeWidth = 2.dp)
                    Text("Working…", style = OrionType.secondary.copy(fontSize = 14.sp))
                }
            }
        }
        if (!framed) Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            InfoChip(listOfNotNull(state.model ?: "Default model", state.effort).joinToString(" · "))
            InfoChip(if (state.ended) "Ended" else if (!state.connected) "Connecting…" else if (state.working) "Working" else "Ready")
            if (state.ended) PillButton("Retry", { model.startChat(window, agent) })
        } else if (state.ended) PillButton("Start again", { model.startChat(window, agent) }, Modifier.padding(vertical = 4.dp))
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            BasicTextField(draft, { draft = it }, Modifier.weight(1f).heightIn(min = 52.dp).clip(RoundedCornerShape(26.dp))
                .background(OrionColors.surface1).padding(horizontal = 18.dp, vertical = 15.dp),
                textStyle = OrionType.body.copy(fontSize = 16.sp, color = OrionColors.label), cursorBrush = SolidColor(OrionColors.accent),
                maxLines = 6, enabled = !state.ended,
                keyboardOptions = CodeKeyboard,
                decorationBox = { input ->
                    Box {
                        if (draft.isEmpty()) Text(if (state.working) "Message while it works…" else "Message ${agent.label}…",
                            style = OrionType.body.copy(fontSize = 16.sp, color = OrionColors.secondaryLabel))
                        input()
                    }
                })
            val stop = state.working && draft.isBlank()
            Box(Modifier.size(52.dp).clip(CircleShape)
                .background(if (canSend) OrionColors.accent else OrionColors.surface2)
                .clickable(enabled = stop || canSend, role = Role.Button) { if (stop) chat.cancel() else send() }
                .semantics { contentDescription = if (stop) "Stop" else "Send" }, contentAlignment = Alignment.Center) {
                if (stop) Box(Modifier.size(16.dp).clip(RoundedCornerShape(4.dp)).background(OrionColors.failed))
                else Icon(OrionIcons.Send, null, Modifier.size(20.dp), tint = OrionColors.label)
            }
        }
        Spacer(Modifier.height(6.dp))
    }
}

@Composable
private fun InfoChip(text: String) {
    Box(Modifier.height(34.dp).clip(OrionShapes.pill).background(OrionColors.surface1).padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center) {
        Text(text, style = OrionType.rowTitle.copy(fontSize = 13.5.sp), color = OrionColors.label, maxLines = 1)
    }
}

@Composable
private fun UserBubble(item: UserMessage) {
    Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.CenterEnd) {
        Column(Modifier.padding(start = 56.dp).clip(RoundedCornerShape(22.dp))
            .background(if (item.queued) OrionColors.accent.copy(alpha = .45f) else OrionColors.accent).padding(horizontal = 16.dp, vertical = 11.dp)) {
            Text(item.text, style = OrionType.body.copy(fontSize = 16.5.sp, lineHeight = 23.sp), color = OrionColors.label)
            if (item.queued) Text("Sends when the current step finishes", style = OrionType.secondary.copy(fontSize = 12.sp, color = OrionColors.label.copy(alpha = .8f)))
        }
    }
}

/** Reply text with fenced code blocks shown as code. */
@Composable
private fun ReplyText(text: String) {
    SelectionContainer {
        Column(Modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            text.split("```").forEachIndexed { i, part ->
                if (i % 2 == 1) {
                    val code = part.substringAfter('\n', part).trimEnd()
                    Text(code, Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(OrionColors.surface1).padding(12.dp),
                        style = OrionType.code.copy(fontSize = 13.sp, color = OrionColors.label))
                } else if (part.isNotBlank()) {
                    Text(part.trim().replace("**", ""), style = OrionType.body.copy(fontSize = 16.5.sp, lineHeight = 24.sp), color = OrionColors.label)
                }
            }
        }
    }
}

@Composable
private fun ThoughtText(item: AgentText) {
    var open by remember { mutableStateOf(false) }
    Column(Modifier.fillMaxWidth().clickable { open = !open }.padding(horizontal = 6.dp)) {
        Text(if (open) "Thinking" else "Thinking · tap to show", style = OrionType.secondary.copy(fontSize = 13.sp, fontStyle = FontStyle.Italic))
        if (open) Text(item.text.trim(), style = OrionType.secondary.copy(fontSize = 14.sp, lineHeight = 20.sp))
    }
}

@Composable
private fun ToolCard(item: ToolItem) {
    val verb = when (item.kind) {
        "read" -> "Read"; "edit" -> "Edit"; "delete" -> "Delete"; "move" -> "Move"; "search" -> "Search"
        "execute" -> "Run"; "fetch" -> "Fetch"; "think" -> "Think"; else -> "Tool"
    }
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).clip(RoundedCornerShape(16.dp)).background(OrionColors.surface1)
        .padding(horizontal = 14.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(verb, style = OrionType.code.copy(fontSize = 13.sp, color = OrionColors.secondaryLabel))
        Text(item.detail.ifBlank { item.title }, Modifier.weight(1f), style = OrionType.code.copy(fontSize = 14.sp, color = OrionColors.label),
            maxLines = 2, overflow = TextOverflow.Ellipsis)
        if (item.added > 0 || item.removed > 0) {
            Text("+${item.added}", style = OrionType.code.copy(fontSize = 13.sp, color = OrionColors.finished))
            Text("-${item.removed}", style = OrionType.code.copy(fontSize = 13.sp, color = OrionColors.failedText))
        }
        when (item.status) {
            "completed" -> StatusGlyph(OrionJobState.Finished, size = 16.dp)
            "failed" -> StatusGlyph(OrionJobState.Failed, size = 16.dp)
            else -> CircularProgressIndicator(Modifier.size(14.dp), color = OrionColors.accent, strokeWidth = 2.dp)
        }
    }
}

@Composable
private fun PlanCard(item: PlanItem) {
    val done = item.entries.count { it.second == "completed" }
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("PLAN · $done OF ${item.entries.size}", style = OrionType.section)
        item.entries.forEach { (text, status) ->
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                when (status) {
                    "completed" -> Text("✓", style = OrionType.rowTitle.copy(color = OrionColors.finished))
                    "in_progress" -> CircularProgressIndicator(Modifier.size(16.dp), color = OrionColors.accent, strokeWidth = 2.dp)
                    else -> Box(Modifier.size(16.dp).border(1.5.dp, OrionColors.secondaryLabel, CircleShape))
                }
                Text(text, style = OrionType.body.copy(fontSize = 16.sp,
                    textDecoration = if (status == "completed") TextDecoration.LineThrough else null),
                    color = if (status == "completed") OrionColors.secondaryLabel else OrionColors.label)
            }
        }
    }
}

@Composable
private fun PermissionCard(item: PermissionItem, choose: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)
        .border(1.5.dp, OrionColors.needsYou.copy(alpha = if (item.chosen == null) .7f else 0f), RoundedCornerShape(18.dp)).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            StatusGlyph(if (item.chosen == null) OrionJobState.NeedsYou else OrionJobState.Finished, size = 16.dp)
            Text(if (item.chosen == null) "Needs your OK" else "Answered", style = OrionType.rowTitle.copy(fontSize = 14.sp), color = OrionColors.label)
        }
        Text(item.title, style = OrionType.code.copy(fontSize = 14.sp, color = OrionColors.label))
        if (item.detail.isNotBlank() && item.detail != item.title) SelectionContainer {
            Text(item.detail, style = OrionType.code.copy(fontSize = 13.sp, color = OrionColors.secondaryLabel))
        }
        if (item.chosen == null) Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            item.options.forEach { option ->
                PillButton(option.name.ifBlank { option.kind }, { choose(option.id) },
                    modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp),
                    style = when {
                        option.kind == "allow_once" -> PillStyle.Primary
                        option.kind.startsWith("reject") -> PillStyle.Destructive
                        else -> PillStyle.Neutral
                    })
            }
        } else Text(item.options.firstOrNull { it.id == item.chosen }?.name ?: "Cancelled", style = OrionType.secondary)
    }
}
