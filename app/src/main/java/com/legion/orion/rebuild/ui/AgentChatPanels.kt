package com.legion.orion.rebuild.ui

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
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
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.shell.ShellJob
import com.legion.orion.rebuild.shell.ShellStore
import com.legion.orion.rebuild.shell.ShellWindow
import com.legion.orion.rebuild.shell.WindowType
import com.legion.orion.rebuild.ui.shell.nameOf
import com.legion.orion.rebuild.ui.theme.*
import com.legion.orion.rebuild.workspace.Project
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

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
    openPlugins: () -> Unit,
    pluginsLabel: String,
    openDoctor: (() -> Unit)?,
    openOfficial: (() -> Unit)?,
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
                            state.configuring -> "Applying…"
                            state.working -> "You can change these when it finishes"
                            !state.connected -> "Reconnect to change these"
                            else -> projectName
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
                        SectionHeader("Model & Reasoning")
                        ListCard {
                            if (modelSetting != null) {
                                IosDropdownSettingRow(
                                    label = "Model",
                                    option = modelSetting,
                                    adjustable = adjustable,
                                    initiallyExpanded = initialFocusCategory == "model",
                                    divider = effortSetting != null || modeSetting != null,
                                    onChoose = onChoose,
                                )
                            } else {
                                OrionRow(
                                    "Model",
                                    value = state.model ?: "Provider default",
                                    divider = effortSetting != null || modeSetting != null,
                                )
                            }
                            if (effortSetting != null) {
                                if (effortSetting.choices.size in 2..4) {
                                    val selectedIdx = effortSetting.choices.indexOfFirst { it.value == effortSetting.current }.coerceAtLeast(0)
                                    Column(Modifier.padding(horizontal = 14.dp, vertical = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                        Text(effortSetting.label, style = OrionType.rowTitle.copy(fontSize = 14.sp), color = OrionColors.label)
                                        SegmentedControl(
                                            effortSetting.choices.map { it.label },
                                            selectedIdx,
                                            { idx ->
                                                val picked = effortSetting.choices[idx]
                                                if (adjustable && picked.value != effortSetting.current) onChoose(effortSetting.id, picked.value)
                                            },
                                            trackColor = OrionColors.surface1,
                                            segmentHeight = 32.dp,
                                        )
                                    }
                                    if (modeSetting != null) HorizontalRule()
                                } else {
                                    IosDropdownSettingRow(
                                        label = effortSetting.label,
                                        option = effortSetting,
                                        adjustable = adjustable,
                                        initiallyExpanded = initialFocusCategory == "thought_level",
                                        divider = modeSetting != null,
                                        onChoose = onChoose,
                                    )
                                }
                            }
                            if (modeSetting != null) {
                                IosDropdownSettingRow(
                                    label = "Permission mode",
                                    option = modeSetting,
                                    adjustable = adjustable,
                                    initiallyExpanded = initialFocusCategory == "mode",
                                    divider = false,
                                    onChoose = onChoose,
                                )
                            }
                        }

                        if (extraSettings.isNotEmpty()) {
                            SectionHeader("Additional Options")
                            ListCard {
                                extraSettings.forEachIndexed { idx, option ->
                                    IosDropdownSettingRow(
                                        label = option.label,
                                        option = option,
                                        adjustable = adjustable,
                                        divider = idx < extraSettings.lastIndex,
                                        onChoose = onChoose,
                                    )
                                }
                            }
                        }

                        SectionHeader("Account & CLI")
                        ListCard {
                            OrionRow(
                                title = "Provider account",
                                value = if (signedIn == true) "Saved sign-in" else "Manage",
                                divider = true,
                                disclosure = true,
                                onClick = openAccount,
                            )
                            OrionRow(
                                title = "Open $agentTitle CLI in Terminal",
                                disclosure = true,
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
                                disclosure = true,
                                onClick = openGitAccount,
                            )
                            OrionRow(
                                title = "Agent instructions",
                                value = instructionsPath,
                                divider = true,
                                disclosure = true,
                                onClick = { openInstructions(instructionsPath) },
                                trailing = { Text("Edit", style = OrionType.rowTitle.copy(fontSize = 13.sp, color = OrionColors.accentText)) },
                            )
                            OrionRow("Plugins", value = pluginsLabel, divider = openDoctor != null || openOfficial != null, disclosure = true, onClick = openPlugins)
                            if (openDoctor != null) OrionRow("Check developer tools", divider = openOfficial != null, disclosure = true, onClick = openDoctor)
                            if (openOfficial != null) OrionRow("Official apps", divider = false, disclosure = true, onClick = openOfficial)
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
                                    state.commands.forEach { cmd ->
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
private fun IosDropdownSettingRow(
    label: String,
    option: ChatSetting,
    adjustable: Boolean,
    initiallyExpanded: Boolean = false,
    divider: Boolean,
    onChoose: (String, String) -> Unit,
) {
    var expanded by remember(option.id, initiallyExpanded) { mutableStateOf(initiallyExpanded) }
    val selectedChoice = option.choices.firstOrNull { it.value == option.current }
    val valueText = selectedChoice?.label ?: option.currentLabel ?: "Default"

    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .heightIn(min = 50.dp)
                .clickable(enabled = adjustable || expanded, role = Role.Button) { expanded = !expanded }
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(label, style = OrionType.rowTitle.copy(fontSize = 14.5.sp), color = OrionColors.label)
                selectedChoice?.description?.takeIf { it.isNotBlank() }?.let { desc ->
                    Text(desc, style = OrionType.secondary.copy(fontSize = 11.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            }
            Row(
                Modifier
                    .clip(OrionShapes.pill)
                    .background(if (expanded) OrionColors.accentTint else OrionColors.surface3)
                    .padding(horizontal = 10.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Text(
                    valueText,
                    Modifier.widthIn(max = 150.dp),
                    style = OrionType.secondary.copy(
                        fontSize = 12.5.sp,
                        fontWeight = FontWeight.Medium,
                        color = if (adjustable) OrionColors.accentText else OrionColors.secondaryLabel,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Icon(
                    OrionIcons.ChevronUpDown,
                    null,
                    Modifier.size(12.dp),
                    tint = if (adjustable) OrionColors.accentText else OrionColors.secondaryLabel,
                )
            }
        }

        AnimatedVisibility(
            visible = expanded,
            enter = expandVertically(OrionMotion.enter(180)) + fadeIn(OrionMotion.enter(140)),
            exit = shrinkVertically(OrionMotion.exit(150)) + fadeOut(OrionMotion.exit(120)),
        ) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(start = 12.dp, end = 12.dp, bottom = 10.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(OrionColors.surface2.copy(alpha = 0.72f))
                    .border(.5.dp, Color.White.copy(alpha = 0.08f), RoundedCornerShape(12.dp)),
            ) {
                option.choices.forEachIndexed { idx, choice ->
                    val isSelected = choice.value == option.current
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .heightIn(min = 44.dp)
                            .clickable(enabled = adjustable, role = Role.RadioButton) {
                                expanded = false
                                if (choice.value != option.current) onChoose(option.id, choice.value)
                            }
                            .padding(horizontal = 12.dp, vertical = 8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                choice.label,
                                style = OrionType.rowTitle.copy(
                                    fontSize = 14.sp,
                                    fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Normal,
                                ),
                                color = if (isSelected) OrionColors.accentText else if (adjustable) OrionColors.label else OrionColors.secondaryLabel,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (choice.description.isNotBlank()) {
                                Text(
                                    choice.description,
                                    style = OrionType.secondary.copy(fontSize = 11.5.sp),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                        if (isSelected) {
                            Icon(OrionIcons.Check, null, Modifier.size(16.dp), tint = OrionColors.accentText)
                        }
                    }
                    if (idx < option.choices.lastIndex) HorizontalRule()
                }
            }
        }
        if (divider) HorizontalRule()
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
                            Icon(OrionIcons.Xmark, null, Modifier.size(11.dp), tint = OrionColors.secondaryLabel)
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
                            Icon(OrionIcons.Folder, null, Modifier.size(20.dp), tint = OrionColors.accentText)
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
internal fun AgentConversationPicker(
    current: ShellWindow,
    agent: Agent,
    model: WorkspaceViewModel,
    store: ShellStore,
    chat: Boolean,
    dismiss: () -> Unit,
    chooseSession: Boolean = false,
) {
    val shell by store.state.collectAsStateWithLifecycle()
    val workspace by model.state.collectAsStateWithLifecycle()
    val build = current.ui["agentBuild"]
    var history by remember(current.id, current.projectId, agent, build) {
        mutableStateOf<Result<List<AgentConversation>>?>(null)
    }
    LaunchedEffect(current.id, current.projectId, agent, build) {
        history = try {
            Result.success(model.agentConversations(current, agent))
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            Result.failure(error)
        }
    }
    val local = shell.windows.filter {
        it.type == WindowType.Agent && it.projectId != null && it.ui["setup"] != "true" &&
            Agent.entries.any { agent -> agent.name == it.ui["provider"] } &&
            (!chooseSession || it.id != current.id) &&
            (chat && !chooseSession || it.projectId == current.projectId && it.ui["provider"] == agent.name &&
                it.ui["agentBuild"] == build)
    }
    val vendorHistory = history?.getOrNull()?.let { model.unlistedAgentConversations(current, agent, it) }.orEmpty()
    AgentSessionsSheet(
        conversations = local,
        jobs = shell.jobs,
        current = current,
        projects = workspace.projects,
        new = { dismiss(); model.newAgentConversation(current, agent, chat) },
        open = { target -> dismiss(); model.openAgentConversation(target, chat) },
        onTogglePin = { target -> store.windows.pin(target.id) },
        dismiss = dismiss,
        agent = agent,
        providerHistory = vendorHistory,
        providerStatus = when {
            history == null -> "Loading ${agent.label} history for this folder…"
            history?.isFailure == true -> "${agent.label} history is unavailable in this folder."
            chooseSession && vendorHistory.isEmpty() -> "Choose a saved conversation or start a new chat."
            else -> null
        },
        openProvider = { selected -> dismiss(); model.openProviderConversation(current, agent, selected, chat) },
    )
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
    agent: Agent,
    providerHistory: List<AgentConversation>,
    providerStatus: String?,
    openProvider: (AgentConversation) -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var filterTab by rememberSaveable { mutableIntStateOf(0) } // 0 = All, 1 = This project, 2 = Pinned
    var providerFilter by rememberSaveable { mutableStateOf("All") }

    val availableProviders = remember(conversations) {
        val present = conversations.mapNotNull { it.ui["provider"] }.toSet()
        Agent.entries.filter { it.name in present }
    }

    val scopeFiltered = remember(conversations, filterTab, current.projectId) {
        conversations.filter { w ->
            when (filterTab) {
                1 -> w.projectId == current.projectId
                2 -> w.pinned
                else -> true
            }
        }
    }

    val filtered = remember(scopeFiltered, providerFilter, projects, query, current.id) {
        val term = query.trim()
        scopeFiltered
            .filter { w -> providerFilter == "All" || w.ui["provider"] == providerFilter }
            .filter { w ->
                term.isEmpty() || listOf(
                    w.title,
                    projects.nameOf(w.projectId),
                    w.ui["provider"].orEmpty(),
                    w.ui["chatPreview"].orEmpty(),
                ).any { it.contains(term, ignoreCase = true) }
            }
            .sortedWith(
                compareByDescending<ShellWindow> { it.id == current.id }
                    .thenByDescending { it.pinned }
                    .thenByDescending { it.open },
            )
    }

    val allCount = conversations.size
    val projectCount = remember(conversations, current.projectId) { conversations.count { it.projectId == current.projectId } }
    val pinnedCount = remember(conversations) { conversations.count { it.pinned } }
    val providerRows = remember(providerHistory, filterTab, providerFilter, query, agent) {
        if (filterTab == 2 || providerFilter != "All" && providerFilter != agent.name) emptyList()
        else providerHistory.filter { row -> row.title.contains(query.trim(), ignoreCase = true) || row.id.contains(query.trim(), ignoreCase = true) }
    }

    val threadsSheetMaxH = (androidx.compose.ui.platform.LocalConfiguration.current.screenHeightDp.dp * .84f).coerceIn(280.dp, 640.dp)
    OrionSheet("Conversations", dismiss, showTitle = false) {
        Column(Modifier.fillMaxWidth().heightIn(max = threadsSheetMaxH), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f)) {
                    Text("Conversations", style = OrionType.sheetTitle)
                    val total = allCount + providerHistory.size
                    Text("${filtered.size + providerRows.size} of $total conversation${if (total == 1) "" else "s"}", style = OrionType.secondary)
                }
                PillButton("+ New", new, style = PillStyle.Primary)
            }

            // iOS segmented scope selector
            SegmentedControl(
                listOf("All ($allCount)", "This project ($projectCount)", "Pinned ($pinnedCount)"),
                filterTab,
                { filterTab = it },
                trackColor = OrionColors.surface2,
                segmentHeight = 32.dp,
            )

            if (availableProviders.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    ProviderFilterChip(
                        label = "All Agents",
                        count = scopeFiltered.size,
                        selected = providerFilter == "All",
                        dotColor = OrionColors.accentText,
                        onClick = { providerFilter = "All" },
                    )
                    availableProviders.forEach { agent ->
                        val count = scopeFiltered.count { it.ui["provider"] == agent.name }
                        ProviderFilterChip(
                            label = agent.label.removeSuffix(" CLI"),
                            count = count,
                            selected = providerFilter == agent.name,
                            dotColor = com.legion.orion.rebuild.ui.shell.agentColor(agent),
                            onClick = { providerFilter = if (providerFilter == agent.name) "All" else agent.name },
                        )
                    }
                }
            }

            OrionField(query, { query = it }, "Search conversations, projects, or prompts…")

            LazyColumn(
                Modifier.fillMaxWidth().weight(1f, fill = false),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (filterTab != 2 && (providerFilter == "All" || providerFilter == agent.name)) {
                    if (providerStatus != null) item(key = "provider-status") { Text(providerStatus, style = OrionType.secondary) }
                    if (providerRows.isNotEmpty()) item(key = "provider-header") {
                        Text("${agent.label} history in this folder", style = OrionType.section, modifier = Modifier.padding(horizontal = 4.dp))
                    }
                    items(providerRows, key = { "provider-${it.id}" }) { row ->
                        ListCard {
                            OrionRow(row.title.ifBlank { "${agent.label} conversation" },
                                subtitle = row.id, onClick = { openProvider(row) })
                        }
                    }
                }
                if (filtered.isEmpty() && providerRows.isEmpty() && providerStatus == null) item {
                    ListCard {
                        Text(
                            "No matching conversations",
                            Modifier.padding(16.dp),
                            style = OrionType.secondary,
                        )
                    }
                } else if (filtered.isNotEmpty() && filterTab == 0) {
                    val groupedByProject = filtered.groupBy { it.projectId.orEmpty() }
                        .entries
                        .sortedWith(compareByDescending<Map.Entry<String, List<ShellWindow>>> { it.key == current.projectId }
                            .thenBy { projects.nameOf(it.key) })
                    groupedByProject.forEach { (projId, threads) ->
                        item(key = "header-$projId") {
                            Row(
                                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 2.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(7.dp),
                            ) {
                                com.legion.orion.rebuild.ui.shell.ProjectMark(projects, projId.ifEmpty { null }, TileSize.Mini)
                                Text(
                                    projects.nameOf(projId.ifEmpty { null }),
                                    Modifier.weight(1f),
                                    style = OrionType.section.copy(color = OrionColors.label),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    "${threads.size}",
                                    style = OrionType.secondary.copy(fontSize = 11.5.sp),
                                )
                            }
                        }
                        item(key = "group-$projId") {
                            Column(
                                Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface2),
                            ) {
                                threads.forEachIndexed { idx, thread ->
                                    ConversationThreadRow(
                                        thread = thread,
                                        current = current,
                                        jobs = jobs,
                                        projects = projects,
                                        showDivider = idx < threads.lastIndex,
                                        onOpen = { open(thread) },
                                        onTogglePin = { onTogglePin(thread) },
                                    )
                                }
                            }
                        }
                    }
                } else if (filtered.isNotEmpty()) {
                    item(key = "flat-group") {
                        Column(
                            Modifier.fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface2),
                        ) {
                            filtered.forEachIndexed { idx, thread ->
                                ConversationThreadRow(
                                    thread = thread,
                                    current = current,
                                    jobs = jobs,
                                    projects = projects,
                                    showDivider = idx < filtered.lastIndex,
                                    onOpen = { open(thread) },
                                    onTogglePin = { onTogglePin(thread) },
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ConversationThreadRow(
    thread: ShellWindow,
    current: ShellWindow,
    jobs: List<ShellJob>,
    projects: List<Project>,
    showDivider: Boolean,
    onOpen: () -> Unit,
    onTogglePin: () -> Unit,
) {
    val job = jobs.firstOrNull { it.windowId == thread.id }
    val provider = Agent.entries.firstOrNull { it.name == thread.ui["provider"] }
    val folder = projects.nameOf(thread.projectId)
    val chatTitle = thread.ui["chatPreview"]?.takeIf { it.isNotBlank() } ?: thread.title
    val providerName = provider?.label?.removeSuffix(" CLI") ?: "Agent"

    Column {
        Row(
            Modifier
                .fillMaxWidth()
                .background(if (thread.id == current.id) OrionColors.accentTint.copy(alpha = .42f) else Color.Transparent)
                .clickable(role = Role.Button, onClick = onOpen)
                .padding(horizontal = 13.dp, vertical = 11.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(11.dp),
        ) {
            if (provider != null) ChatAgentBadge(provider, 34.dp)
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text(
                        chatTitle,
                        Modifier.weight(1f, fill = false),
                        style = OrionType.rowTitle.copy(fontSize = 14.5.sp),
                        color = OrionColors.label,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    when {
                        job?.state == OrionJobState.NeedsYou -> StatusGlyph(OrionJobState.NeedsYou, size = 14.dp)
                        job?.active == true -> StatusGlyph(OrionJobState.Running, size = 14.dp)
                        thread.id == current.id -> Box(
                            Modifier.clip(OrionShapes.pill).background(OrionColors.accent.copy(alpha = .2f))
                                .padding(horizontal = 7.dp, vertical = 2.dp),
                        ) {
                            Text("Active", style = OrionType.secondary.copy(fontSize = 10.5.sp, color = OrionColors.accentText, fontWeight = FontWeight.SemiBold))
                        }
                        !thread.open -> Text("Saved", style = OrionType.secondary.copy(fontSize = 11.sp))
                    }
                }
                Text(
                    "$providerName · $folder",
                    style = OrionType.secondary.copy(fontSize = 12.sp),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .clickable(role = Role.Button, onClick = onTogglePin)
                    .semantics { contentDescription = if (thread.pinned) "Unpin thread" else "Pin thread" },
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    OrionIcons.Pin,
                    null,
                    Modifier.size(16.dp),
                    tint = if (thread.pinned) OrionColors.accentText else OrionColors.secondaryLabel.copy(alpha = .45f),
                )
            }
        }
        if (showDivider) HorizontalRule()
    }
}

@Composable
private fun ProviderFilterChip(
    label: String,
    count: Int,
    selected: Boolean,
    dotColor: Color,
    onClick: () -> Unit,
) {
    Row(
        Modifier
            .clip(OrionShapes.pill)
            .background(if (selected) OrionColors.accentFill else OrionColors.surface2)
            .clickable(role = Role.Tab, onClick = onClick)
            .padding(horizontal = 11.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(5.dp),
    ) {
        Box(Modifier.size(7.dp).clip(CircleShape).background(if (selected) OrionColors.onAccent else dotColor))
        Text(
            "$label ($count)",
            style = OrionType.secondary.copy(
                fontSize = 12.sp,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = if (selected) OrionColors.onAccent else OrionColors.label,
            ),
            maxLines = 1,
        )
    }
}

// Key by the immutable slice, not a structural comparison of the entire message list.
// Earlier results remain usable while the live turn streams.
@Composable
private fun rememberTranscriptHits(slice: ChatTranscriptSlice, needle: String): List<TranscriptHit>? {
    if (needle.isEmpty() || slice.messages.isEmpty()) return emptyList()
    var hits by remember(slice, needle) { mutableStateOf<List<TranscriptHit>?>(null) }
    LaunchedEffect(slice, needle) {
        hits = withContext(Dispatchers.Default) { findTranscriptHits(slice.messages, needle) }
    }
    return hits
}

// Finish each scan, then pick up the newest frame. Cancelling every scan on the
// next token can indefinitely starve a large response and clear the visible hits.
@Composable
internal fun rememberLiveTranscriptHits(slice: ChatTranscriptSlice, needle: String): List<TranscriptHit>? {
    if (needle.isEmpty() || slice.messages.isEmpty()) return emptyList()
    val latest by rememberUpdatedState(slice)
    var hits by remember(needle) { mutableStateOf<List<TranscriptHit>?>(null) }
    LaunchedEffect(needle) {
        snapshotFlow { latest }.collect { frame ->
            hits = withContext(Dispatchers.Default) { findTranscriptHits(frame.messages, needle) }
            delay(80)
        }
    }
    // Never retain a tool round, a cancelled turn, or a rewritten match.
    return hits?.takeIf { results -> results.all { it.stillMatches(slice.messages, needle) } }
}

@Composable
internal fun AgentTranscriptSearch(
    earlier: ChatTranscriptSlice,
    current: ChatTranscriptSlice,
    onJump: (TranscriptMatch) -> Unit,
    dismiss: () -> Unit,
    queryState: MutableState<String>? = null,
) {
    val field: MutableState<String> = queryState ?: rememberSaveable { mutableStateOf("") }
    var query by field
    val needle = query.trim()
    var ready by remember(needle) { mutableStateOf(false) }
    LaunchedEffect(needle) {
        if (needle.isNotEmpty()) {
            delay(140)
            ready = true
        }
    }
    val active = if (ready) needle else ""
    val history = rememberTranscriptHits(earlier, active)
    val turn = rememberLiveTranscriptHits(current, active)
    val pending = needle.isNotEmpty() && (!ready || history == null || turn == null)
    // Never insert older results above a live match that the user is about to tap.
    val matches = if (history == null) emptyList() else chatSlices(history, turn.orEmpty())
    val configuration = androidx.compose.ui.platform.LocalConfiguration.current
    val compact = configuration.screenHeightDp <= 480 && configuration.screenWidthDp >= 515
    val subtitle = if (matches.isEmpty()) null else if (matches.size == 1) "1 match" else matches.size.toString() + " matches"
    OrionSheet("Find in thread", dismiss, subtitle = subtitle, showTitle = !compact) {
        val keyboard = androidx.compose.ui.platform.LocalSoftwareKeyboardController.current
        val field: @Composable () -> Unit = {
            OrionField(query, { query = it }, "Search messages and replies", focus = !compact,
                onDone = { keyboard?.hide() })
        }
        val results: @Composable (Modifier) -> Unit = { modifier ->
            LazyColumn(modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(OrionColors.surface2)) {
                if (matches.isEmpty()) item {
                    Text(when {
                        pending -> "Searching..."
                        needle.isEmpty() -> "Enter text to search this conversation"
                        else -> "No matching messages"
                    },
                        Modifier.padding(14.dp), style = OrionType.secondary)
                }
                items(matches, key = { it.key }) { hit ->
                    OrionRow(remember(hit) { hit.preview() }, divider = true, onClick = {
                        if (query.trim() == active) onJump(TranscriptMatch(hit.key, active, hit.offset))
                    })
                }
            }
        }
        if (compact) {
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Column(Modifier.weight(2f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Text("Find in thread", style = OrionType.rowTitle)
                    field()
                    subtitle?.let { Text(it, style = OrionType.secondary) }
                }
                results(Modifier.weight(3f).height(200.dp))
            }
        } else {
            field()
            results(Modifier.height(360.dp).weight(1f, fill = false))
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
    OrionDivider()
}
