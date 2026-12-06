package com.legion.orion.rebuild.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.ShellJob
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.ui.shell.nameOf
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.CancellationException

@Composable
internal fun AgentSettingsSheet(
    state: AgentChatState,
    initialFocusCategory: String?,
    projectName: String,
    gitAccountLabel: String,
    signedIn: Boolean?,
    follow: Boolean,
    showActivity: Boolean,
    showThinking: Boolean,
    showArtifacts: Boolean,
    showInlineDiffs: Boolean,
    onFollow: (Boolean) -> Unit,
    onActivity: (Boolean) -> Unit,
    onThinking: (Boolean) -> Unit,
    onArtifacts: (Boolean) -> Unit,
    onInlineDiffs: (Boolean) -> Unit,
    onChoose: (String, String) -> Unit,
    openTerminal: () -> Unit,
    openAccount: () -> Unit,
    openGitAccount: () -> Unit,
    openInstructions: (String) -> Unit,
    onInsertCommand: (String) -> Unit,
    dismiss: () -> Unit,
) {
    val adjustable = state.connected && !state.working && !state.configuring && !state.ended
    val agentTitle = state.agent.label.removeSuffix(" CLI")
    val scroll = rememberScrollState()
    var tab by rememberSaveable(state.agent.name) { mutableIntStateOf(0) } // 0 = Controls, 1 = Workspace & MCP, 2 = Display
    val modelSetting = state.settings.firstOrNull { it.category == "model" }
    val effortSetting = state.settings.firstOrNull { it.category == "thought_level" }
    val modeSetting = state.settings.firstOrNull { it.category == "mode" }
    val extraSettings = state.settings.filter { it.category !in setOf("model", "thought_level", "mode") }
    val instructionsPath = when (state.agent) {
        Agent.Claude -> "~/.claude/CLAUDE.md"
        Agent.Codex -> "~/.codex/AGENTS.md"
        Agent.Gemini -> "~/.gemini/GEMINI.md"
        Agent.Antigravity, Agent.Grok -> "AGENTS.md"
    }

    val config = androidx.compose.ui.platform.LocalConfiguration.current
    val sheetMaxH = (config.screenHeightDp.dp * .82f).coerceIn(260.dp, 640.dp)
    OrionSheet("$agentTitle settings", dismiss, showTitle = false) {
        Column(Modifier.fillMaxWidth().heightIn(max = sheetMaxH), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                ChatAgentBadge(state.agent, 36.dp)
                Column(Modifier.weight(1f)) {
                    Text(agentTitle, style = OrionType.sheetTitle, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        when {
                            state.configuring -> "Applying configuration…"
                            state.working -> "Locked while agent is working"
                            !state.connected -> "Reconnect session to change provider controls"
                            else -> "$projectName · Ready"
                        },
                        style = OrionType.secondary.copy(
                            color = if (state.configuring || state.working) OrionColors.needsYouText else OrionColors.secondaryLabel,
                        ),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                PillButton("Done", dismiss, style = PillStyle.Tinted)
            }

            SegmentedControl(
                listOf("Controls", "Workspace", "Display"),
                tab,
                { tab = it },
                trackColor = OrionColors.surface2,
                segmentHeight = 32.dp,
            )

            Column(Modifier.weight(1f, fill = false).verticalScroll(scroll), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                when (tab) {
                    0 -> {
                        if (effortSetting != null) SettingSectionCard(effortSetting, adjustable, onChoose)
                        if (modeSetting != null) SettingSectionCard(modeSetting, adjustable, onChoose)
                        if (modelSetting != null) {
                            SettingSectionCard(modelSetting, adjustable, onChoose)
                        } else {
                            SectionHeader("Model")
                            ListCard { OrionRow("Active model", value = state.model ?: "Provider default") }
                        }
                        extraSettings.forEach { option -> SettingSectionCard(option, adjustable, onChoose) }

                        SectionHeader("Account & CLI")
                        ListCard {
                            OrionRow(
                                title = "Provider account",
                                value = if (signedIn == true) "Signed in" else "Manage",
                                divider = true,
                                onClick = openAccount,
                            )
                            OrionRow(
                                title = "Open $agentTitle CLI in Terminal",
                                onClick = openTerminal,
                                trailing = { Icon(OrionIcons.Terminal, null, Modifier.size(16.dp), tint = OrionColors.accentText) },
                            )
                        }
                    }
                    1 -> {
                        SectionHeader("Project & Instructions")
                        ListCard {
                            OrionRow("Working folder", value = projectName, divider = true)
                            OrionRow(
                                title = "Git account",
                                value = gitAccountLabel,
                                divider = true,
                                onClick = openGitAccount,
                            )
                            OrionRow(
                                title = "Agent instructions",
                                value = instructionsPath,
                                divider = false,
                                onClick = { openInstructions(instructionsPath) },
                                trailing = { Text("Edit", style = OrionType.rowTitle.copy(fontSize = 13.sp, color = OrionColors.accentText)) },
                            )
                        }

                        SectionHeader("MCP Servers (${state.mcpServers.size})")
                        ListCard {
                            if (state.mcpServers.isEmpty()) {
                                Text(
                                    "No active MCP servers reported in this session. Configure MCP servers in $agentTitle CLI or Terminal.",
                                    Modifier.padding(14.dp),
                                    style = OrionType.secondary.copy(fontSize = 13.sp),
                                )
                            } else {
                                state.mcpServers.forEachIndexed { idx, server ->
                                    OrionRow(server, value = "Connected", divider = idx < state.mcpServers.lastIndex)
                                }
                            }
                        }

                        if (state.commands.isNotEmpty()) {
                            SectionHeader("Slash Commands (${state.commands.size})")
                            ListCard {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    state.commands.take(12).forEach { cmd ->
                                        Row(
                                            Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp))
                                                .clickable { onInsertCommand("/${cmd.name.removePrefix("/")}") }
                                                .padding(horizontal = 6.dp, vertical = 6.dp),
                                            verticalAlignment = Alignment.CenterVertically,
                                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                                        ) {
                                            Text("/${cmd.name.removePrefix("/")}", style = OrionType.code.copy(fontSize = 13.sp, color = OrionColors.accentText))
                                            Text(cmd.description, Modifier.weight(1f), style = OrionType.secondary.copy(fontSize = 12.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                                        }
                                    }
                                }
                            }
                        }

                        if (state.tools.isNotEmpty()) {
                            SectionHeader("Session Tools (${state.tools.size})")
                            ListCard {
                                Text(
                                    state.tools.joinToString(", "),
                                    Modifier.padding(14.dp),
                                    style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.secondaryLabel),
                                )
                            }
                        }
                    }
                    else -> {
                        SectionHeader("Chat Appearance & Behavior")
                        ListCard {
                            OrionRow("Auto-scroll to latest message", divider = true, onClick = { onFollow(!follow) },
                                trailing = { OrionSwitch(follow, null) })
                            OrionRow("Show tool activity cards", divider = true, onClick = { onActivity(!showActivity) },
                                trailing = { OrionSwitch(showActivity, null) })
                            OrionRow("Show thinking & reasoning trace", divider = true, onClick = { onThinking(!showThinking) },
                                trailing = { OrionSwitch(showThinking, null) })
                            OrionRow("Show artifact preview cards", divider = true, onClick = { onArtifacts(!showArtifacts) },
                                trailing = { OrionSwitch(showArtifacts, null) })
                            OrionRow("Show inline diffs inside tool cards", onClick = { onInlineDiffs(!showInlineDiffs) },
                                trailing = { OrionSwitch(showInlineDiffs, null) })
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSectionCard(
    option: ChatSetting,
    adjustable: Boolean,
    onChoose: (String, String) -> Unit,
) {
    SectionHeader(option.label)
    ListCard {
        if (option.description.isNotBlank()) {
            Text(option.description, Modifier.padding(start = 14.dp, end = 14.dp, top = 12.dp, bottom = 4.dp),
                style = OrionType.secondary.copy(fontSize = 12.5.sp))
        }
        val useSegmented = option.category == "thought_level" && option.choices.size in 2..4
        if (useSegmented) {
            val selectedIdx = option.choices.indexOfFirst { it.value == option.current }.coerceAtLeast(0)
            Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                SegmentedControl(
                    option.choices.map { it.label },
                    selectedIdx,
                    { idx ->
                        val picked = option.choices[idx]
                        if (adjustable && picked.value != option.current) onChoose(option.id, picked.value)
                    },
                    trackColor = OrionColors.surface2,
                    segmentHeight = 34.dp,
                )
                option.choices.getOrNull(selectedIdx)?.description?.takeIf { it.isNotBlank() }?.let { caption ->
                    Text(caption, style = OrionType.secondary.copy(fontSize = 12.5.sp))
                }
            }
        } else {
            option.choices.forEachIndexed { idx, choice ->
                val selected = choice.value == option.current
                val enabled = adjustable && !selected
                Row(
                    Modifier.fillMaxWidth().heightIn(min = 50.dp)
                        .clickable(enabled = enabled, role = Role.RadioButton) { onChoose(option.id, choice.value) }
                        .padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    RadioMark(selected = selected, enabled = adjustable)
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(
                            choice.label,
                            style = OrionType.rowTitle.copy(
                                color = if (selected) OrionColors.label else if (adjustable) OrionColors.label else OrionColors.secondaryLabel,
                            ),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        if (choice.description.isNotBlank()) {
                            Text(choice.description, style = OrionType.secondary.copy(fontSize = 12.5.sp))
                        }
                    }
                    if (selected) {
                        Icon(OrionIcons.Check, null, Modifier.size(16.dp), tint = OrionColors.accentText)
                    }
                }
                if (idx < option.choices.lastIndex) HorizontalRule()
            }
        }
    }
}

@Composable
private fun RadioMark(selected: Boolean, enabled: Boolean) {
    val stroke = when {
        selected -> OrionColors.accentFill
        enabled -> OrionColors.secondaryLabel.copy(alpha = .5f)
        else -> OrionColors.surface4
    }
    Box(
        Modifier.size(20.dp).clip(CircleShape)
            .background(if (selected) OrionColors.accentFill.copy(alpha = .18f) else Color.Transparent)
            .border(if (selected) 2.dp else 1.5.dp, stroke, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        if (selected) Box(Modifier.size(8.dp).background(OrionColors.accentFill, CircleShape))
    }
}

@Composable
internal fun AgentContextSheet(
    project: Project,
    model: WorkspaceViewModel,
    selected: List<String>,
    onToggle: (String) -> Unit,
    onImported: (String) -> Unit,
    dismiss: () -> Unit,
) {
    var directory by rememberSaveable(project.id) { mutableStateOf("") }
    var query by rememberSaveable(project.id, directory) { mutableStateOf("") }
    var entries by remember(project.id, directory) { mutableStateOf<List<WorkspaceEntry>?>(null) }
    var error by remember(project.id, directory) { mutableStateOf<String?>(null) }
    LaunchedEffect(project, directory) {
        try {
            entries = model.agentContextEntries(project, directory)
        } catch (failure: Exception) {
            if (failure is CancellationException) throw failure
            error = failure.message ?: "Could not open this folder"
        }
    }
    val import = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) model.importAgentContextFile(project, uri, onImported)
    }
    val visible = entries.orEmpty().filter { it.name.contains(query.trim(), ignoreCase = true) }
    val segments = remember(directory) { directory.split('/').filter(String::isNotBlank) }

    val contextSheetMaxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * .82f).coerceIn(260.dp, 580.dp)
    OrionSheet("Attach files", dismiss, showTitle = false) {
        Column(Modifier.fillMaxWidth().heightIn(max = contextSheetMaxH), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Attach files to prompt", style = OrionType.sheetTitle)
                    Text("${selected.size} / 8 files attached", style = OrionType.secondary)
                }
                if (selected.size < 8) PillButton("Import", { import.launch(arrayOf("*/*")) }, style = PillStyle.Neutral)
                PillButton("Done", dismiss, style = PillStyle.Primary)
            }

            if (selected.isNotEmpty()) {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    selected.forEach { path ->
                        val name = path.substringAfterLast('/')
                        val (_, tint) = fileBadge(name)
                        Row(
                            Modifier.clip(OrionShapes.pill).background(OrionColors.surface2)
                                .clickable { onToggle(path) }.padding(horizontal = 10.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Box(Modifier.size(7.dp).background(tint, CircleShape))
                            Text(name, style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.label), maxLines = 1)
                            Text("×", style = OrionType.rowTitle.copy(fontSize = 13.sp, color = OrionColors.secondaryLabel))
                        }
                    }
                }
            }

            // Clickable breadcrumb strip
            Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    project.name,
                    Modifier.clip(RoundedCornerShape(6.dp)).clickable { directory = "" }.padding(horizontal = 6.dp, vertical = 4.dp),
                    style = OrionType.code.copy(
                        fontSize = 12.5.sp,
                        color = if (segments.isEmpty()) OrionColors.label else OrionColors.accentText,
                        fontWeight = FontWeight.SemiBold,
                    ),
                )
                segments.forEachIndexed { idx, part ->
                    Text("/", style = OrionType.code.copy(fontSize = 12.sp, color = OrionColors.secondaryLabel))
                    val target = segments.take(idx + 1).joinToString("/")
                    val last = idx == segments.lastIndex
                    Text(
                        part,
                        Modifier.clip(RoundedCornerShape(6.dp)).clickable(enabled = !last) { directory = target }
                            .padding(horizontal = 6.dp, vertical = 4.dp),
                        style = OrionType.code.copy(
                            fontSize = 12.5.sp,
                            color = if (last) OrionColors.label else OrionColors.accentText,
                        ),
                    )
                }
            }

            OrionField(query, { query = it }, "Filter files in ${directory.ifEmpty { project.name }}")

            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).clip(RoundedCornerShape(16.dp)).background(OrionColors.surface2)) {
                if (visible.isEmpty()) item {
                    Text(error ?: if (entries == null) "Reading folder…" else "No matching files",
                        Modifier.padding(14.dp), style = OrionType.secondary)
                }
                items(visible, key = { it.relativePath }) { entry ->
                    val checked = entry.relativePath in selected
                    Row(
                        Modifier.fillMaxWidth().heightIn(min = 48.dp)
                            .clickable(role = Role.Button) {
                                if (entry.isDirectory) directory = entry.relativePath else onToggle(entry.relativePath)
                            }.padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (entry.isDirectory) {
                            Icon(OrionIcons.Folder, null, Modifier.size(20.dp), tint = Color(0xFF36A3FF))
                        } else {
                            val (ext, tint) = fileBadge(entry.name)
                            Box(Modifier.size(24.dp).clip(RoundedCornerShape(6.dp)).background(tint.copy(alpha = .16f)),
                                contentAlignment = Alignment.Center) {
                                Text(ext, style = OrionType.code.copy(fontSize = 9.5.sp, fontWeight = FontWeight.Bold, color = tint))
                            }
                        }
                        Text(entry.name, Modifier.weight(1f), style = OrionType.body, color = OrionColors.label,
                            maxLines = 1, overflow = TextOverflow.Ellipsis)
                        when {
                            entry.isDirectory -> Text("›", style = OrionType.rowTitle.copy(color = OrionColors.secondaryLabel))
                            checked -> Icon(OrionIcons.Check, "Attached", Modifier.size(18.dp), tint = OrionColors.accentText)
                        }
                    }
                    HorizontalRule()
                }
            }
        }
    }
}

@Composable
internal fun AgentSessionsSheet(
    conversations: List<ShellWindow>,
    jobs: List<ShellJob>,
    current: ShellWindow,
    projects: List<Project>,
    new: () -> Unit,
    open: (ShellWindow) -> Unit,
    onTogglePin: (ShellWindow) -> Unit,
    dismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filterTab by rememberSaveable { mutableIntStateOf(0) } // 0 = All, 1 = This project, 2 = Pinned
    val filtered = remember(conversations, projects, query, filterTab, current.projectId) {
        val term = query.trim()
        conversations.filter { w ->
            when (filterTab) {
                1 -> w.projectId == current.projectId
                2 -> w.pinned
                else -> true
            }
        }.filter { w ->
            listOf(w.title, projects.nameOf(w.projectId), w.ui["provider"].orEmpty(), w.ui["chatPreview"].orEmpty())
                .any { it.contains(term, ignoreCase = true) }
        }.sortedWith(compareByDescending<ShellWindow> { it.id == current.id }.thenByDescending { it.pinned }.thenByDescending { it.open })
    }

    val threadsSheetMaxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * .82f).coerceIn(260.dp, 600.dp)
    OrionSheet("Threads", dismiss, showTitle = false) {
        Column(Modifier.fillMaxWidth().heightIn(max = threadsSheetMaxH), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Conversations", style = OrionType.sheetTitle)
                    Text("${conversations.size} thread${if (conversations.size == 1) "" else "s"}", style = OrionType.secondary)
                }
                PillButton("New thread", new, style = PillStyle.Primary)
            }

            SegmentedControl(listOf("All", "This project", "Pinned"), filterTab, { filterTab = it },
                trackColor = OrionColors.surface2, segmentHeight = 32.dp)
            OrionField(query, { query = it }, "Search threads, folders, or previews")

            LazyColumn(Modifier.fillMaxWidth().weight(1f, fill = false).clip(RoundedCornerShape(16.dp)).background(OrionColors.surface2)) {
                if (filtered.isEmpty()) item { Text("No matching conversations", Modifier.padding(14.dp), style = OrionType.secondary) }
                items(filtered, key = { it.id }) { thread ->
                    val job = jobs.firstOrNull { it.windowId == thread.id }
                    val provider = Agent.entries.firstOrNull { it.name == thread.ui["provider"] }
                    val folder = projects.nameOf(thread.projectId)
                    Row(
                        Modifier.fillMaxWidth()
                            .background(if (thread.id == current.id) OrionColors.accentTint.copy(alpha = .45f) else Color.Transparent)
                            .clickable(role = Role.Button) { open(thread) }
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (provider != null) ChatAgentBadge(provider, 32.dp)
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                Text(thread.title, Modifier.weight(1f, fill = false), style = OrionType.rowTitle,
                                    color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                when {
                                    job?.state == OrionJobState.NeedsYou -> StatusGlyph(OrionJobState.NeedsYou, size = 14.dp)
                                    job?.active == true -> StatusGlyph(OrionJobState.Running, size = 14.dp)
                                    thread.id == current.id -> Text("Active", style = OrionType.secondary.copy(fontSize = 11.sp, color = OrionColors.accentText, fontWeight = FontWeight.SemiBold))
                                    !thread.open -> Text("Saved", style = OrionType.secondary.copy(fontSize = 11.sp))
                                }
                            }
                            val sub = thread.ui["chatPreview"]?.let { "$folder · $it" } ?: folder
                            Text(sub, style = OrionType.secondary.copy(fontSize = 12.5.sp), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                        Box(
                            Modifier.size(34.dp).clip(CircleShape)
                                .clickable(role = Role.Button) { onTogglePin(thread) }
                                .semantics { contentDescription = if (thread.pinned) "Unpin thread" else "Pin thread" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(OrionIcons.Pin, null, Modifier.size(16.dp),
                                tint = if (thread.pinned) OrionColors.accentText else OrionColors.secondaryLabel.copy(alpha = .5f))
                        }
                    }
                    HorizontalRule()
                }
            }
        }
    }
}

@Composable
internal fun AgentTranscriptSearch(
    messages: List<ChatItem>,
    onJump: (Int) -> Unit,
    dismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    val matches = remember(messages, query) {
        val needle = query.trim()
        if (needle.isEmpty()) emptyList() else messages.mapIndexedNotNull { index, message ->
            val text = message.messageText() ?: return@mapIndexedNotNull null
            val offset = text.indexOf(needle, ignoreCase = true)
            if (offset < 0) null else index to text.substring(maxOf(0, offset - 30), minOf(text.length, offset + 85)).replace('\n', ' ')
        }
    }
    OrionSheet("Find in thread", dismiss, subtitle = if (matches.isEmpty()) null else "${matches.size} match${if (matches.size == 1) "" else "es"}") {
        OrionField(query, { query = it }, "Search messages and replies", focus = true)
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).weight(1f, fill = false).clip(RoundedCornerShape(16.dp)).background(OrionColors.surface2)) {
            if (matches.isEmpty()) item {
                Text(if (query.isBlank()) "Enter text to search this conversation" else "No matching messages",
                    Modifier.padding(14.dp), style = OrionType.secondary)
            }
            items(matches, key = { it.first }) { (index, preview) ->
                OrionRow(preview, divider = true, onClick = { onJump(index) })
            }
        }
    }
}

@Composable
internal fun AgentCommandsSheet(commands: List<ChatCommand>, insert: (String) -> Unit, dismiss: () -> Unit) {
    var query by rememberSaveable { mutableStateOf("") }
    val filtered = remember(commands, query) {
        commands.distinctBy { it.name }.filter { it.name.contains(query.trim(), ignoreCase = true) }
    }
    OrionSheet("Slash commands", dismiss, subtitle = "${filtered.size} available") {
        OrionField(query, { query = it }, "Filter commands")
        LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp).weight(1f, fill = false).clip(RoundedCornerShape(16.dp)).background(OrionColors.surface2)) {
            items(filtered, key = { it.name }) { command ->
                val name = "/" + command.name.removePrefix("/")
                Column(Modifier.fillMaxWidth().clickable { insert(name) }.padding(horizontal = 14.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(name, style = OrionType.code.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold, color = OrionColors.accentText))
                    if (command.description.isNotBlank()) {
                        Text(command.description, style = OrionType.secondary.copy(fontSize = 12.5.sp))
                    }
                }
                HorizontalRule()
            }
        }
    }
}

@Composable
private fun HorizontalRule() {
    HorizontalDivider(color = OrionColors.separator)
}
