package com.legion.orion.rebuild.ui.shell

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
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.runtime.LinuxDesktopApp
import com.legion.orion.rebuild.shell.ShellState
import com.legion.orion.rebuild.shell.ShellStore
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

internal data class AssistantOutcome(
    val title: String,
    val detail: String,
    val destructive: Boolean = false,
    val undo: (() -> Unit)? = null,
    val run: () -> Unit,
)

internal sealed interface AssistantCommandPlan {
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
    closeActiveWindow: () -> Boolean,
    restoreClosed: (() -> Unit)?,
    stopAllJobs: () -> Int,
    unpinDesk: () -> Unit,
): AssistantCommandPlan {
    val clean = raw.trim()
    val lower = clean.lowercase(Locale.ROOT)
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
        lower.contains("desk mode") || lower.contains("desk layout") || lower.contains("monitor layout") ->
            AssistantCommandPlan.LocalAction(
                AssistantOutcome("Toggle Desk Layout", "Switches between automatic display adaptation and explicit floating Desktop mode.",
                    undo = unpinDesk, run = toggleDeskLayout)
            )
        lower.startsWith("close window") || lower == "close" ->
            AssistantCommandPlan.LocalAction(
                AssistantOutcome("Close active window", "Closes the focused window (keeps any background job safe).",
                    undo = restoreClosed, run = { closeActiveWindow() })
            )
        lower.startsWith("stop all") || lower.startsWith("kill all") ->
            AssistantCommandPlan.LocalAction(
                AssistantOutcome("Stop all background jobs", "Terminates running agents, shells, and builds across windows.",
                    destructive = true, run = { stopAllJobs() })
            )
        lower.startsWith("new project") || lower.startsWith("create project") -> {
            val name = clean.substringAfter("project", "").trim().takeIf { it.isNotBlank() }
            AssistantCommandPlan.LocalAction(
                AssistantOutcome(
                    title = if (name != null) "Create project “$name”" else "Open New Project sheet",
                    detail = if (name != null) "Creates ~/Projects/$name and initializes workspace." else "Choose folder name, starter template, or HTTPS clone.",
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
                "codex" to "Codex", "antigravity" to "Antigravity", "gemini" to "Gemini",
                "grok" to "Grok", "grok build" to "Grok",
                "orion agent" to "Orion", "browser" to "browser", "git" to "git",
                "build" to "build", "build & run" to "build",
                "linux" to "linux", "linux apps" to "linux",
                "store" to "store", "app store" to "store",
                "activity" to "activity", "settings" to "settings",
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

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun SystemAssistantSheet(
    shell: ShellState,
    state: WorkspaceUiState,
    model: WorkspaceViewModel,
    prefs: DesktopPrefs,
    openApp: (String) -> Unit,
    openFolderRel: (String) -> Unit,
    showDesktop: () -> Unit,
    openSwitcher: () -> Unit,
    openActivity: () -> Unit,
    openControl: () -> Unit,
    openNewProject: (String?) -> Unit,
    closeActiveWindow: () -> Boolean,
    stopAllJobs: () -> Int,
    dismiss: () -> Unit,
) {
    var query by rememberSaveable { mutableStateOf("") }
    var pickingModel by remember { mutableStateOf(false) }
    var lastResult by remember { mutableStateOf<AssistantOutcome?>(null) }
    var pendingConfirm by remember { mutableStateOf<AssistantOutcome?>(null) }

    val signedInAgents = remember(state.ready) { Agent.entries.associateWith { model.isSignedIn(it) == true } }
    val providerOptions = Agent.entries.map { it.name } + "Orion"
    val chosenName = prefs.assistantProvider
    val chosenLabel = Agent.entries.firstOrNull { it.name == chosenName }?.label
        ?: if (prefs.customAgent.configured) "Orion (${prefs.customAgent.model})" else "Orion Agent"

    fun submit(input: String) {
        val trimmed = input.trim()
        if (trimmed.isEmpty()) return
        val plan = planAssistantCommand(
            raw = trimmed,
            openAppById = openApp,
            openFolderByQuery = { rel ->
                openFolderRel(rel)
                true
            },
            showDesktop = showDesktop,
            openSwitcher = openSwitcher,
            openActivity = openActivity,
            openControl = openControl,
            newProject = openNewProject,
            toggleDeskLayout = {
                prefs.updateLayoutMode(if (prefs.layoutMode == DeskLayoutMode.Desk) DeskLayoutMode.Auto else DeskLayoutMode.Desk)
            },
            closeActiveWindow = closeActiveWindow,
            restoreClosed = shell.activeWindow?.let { w -> { openApp(w.appId()) } },
            stopAllJobs = stopAllJobs,
            unpinDesk = { prefs.updateLayoutMode(DeskLayoutMode.Auto) },
        )
        when (plan) {
            is AssistantCommandPlan.LocalAction -> {
                if (plan.outcome.destructive) {
                    pendingConfirm = plan.outcome
                } else {
                    plan.outcome.run()
                    lastResult = plan.outcome
                    query = ""
                }
            }
            is AssistantCommandPlan.DelegateAgent -> {
                // Hand open-ended tasks straight to the chosen agent window so real project work runs safely.
                val agent = Agent.entries.firstOrNull { it.name == chosenName }
                dismiss()
                if (agent != null) {
                    openApp(agent.name)
                    model.notice("Choose or create a folder for ${agent.label}: “$trimmed”")
                } else {
                    openApp("Orion")
                }
            }
        }
    }

    OrionSheet("Ask Orion", dismiss, showTitle = false) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AssistantOrb(36)
            Column(Modifier.weight(1f)) {
                Text("Orion Assistant", style = OrionType.sheetTitle.copy(fontSize = 20.sp))
                Text("Controls OS windows, folders, toggles, and agents", style = OrionType.secondary.copy(fontSize = 12.5.sp))
            }
            PillButton(chosenLabel, { pickingModel = !pickingModel }, style = PillStyle.Tinted)
        }
        Spacer(Modifier.height(10.dp))
        if (pickingModel) {
            ListCard(color = OrionColors.surface2) {
                providerOptions.forEachIndexed { idx, id ->
                    val agent = Agent.entries.firstOrNull { it.name == id }
                    val label = agent?.label ?: "Orion Agent (${prefs.customAgent.model.ifBlank { "Custom API" }})"
                    val status = when {
                        id == chosenName -> "Selected"
                        agent != null && signedInAgents[agent] == true -> "Signed in"
                        agent != null -> "Needs sign-in"
                        prefs.customAgent.configured -> "Configured"
                        else -> "Setup needed"
                    }
                    OrionRow(label, value = status, divider = idx < providerOptions.lastIndex, onClick = {
                        prefs.updateAssistantProvider(id)
                        pickingModel = false
                    })
                }
            }
            Spacer(Modifier.height(10.dp))
        }
        pendingConfirm?.let { confirm ->
            ListCard(color = OrionColors.failed.copy(alpha = .15f)) {
                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(confirm.title, style = OrionType.rowTitle.copy(color = OrionColors.failedText))
                    Text(confirm.detail, style = OrionType.secondary)
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        PillButton("Cancel", { pendingConfirm = null })
                        PillButton("Confirm", {
                            confirm.run()
                            pendingConfirm = null
                            lastResult = confirm
                        }, style = PillStyle.Destructive)
                    }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        lastResult?.let { done ->
            ListCard(color = OrionColors.surface2) {
                Row(Modifier.fillMaxWidth().padding(12.dp), verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Column(Modifier.weight(1f)) {
                        Text(done.title, style = OrionType.rowTitle.copy(color = OrionColors.finished, fontSize = 14.sp))
                        Text(done.detail, style = OrionType.secondary.copy(fontSize = 12.5.sp))
                    }
                    done.undo?.let { undo -> PillButton("Undo", { undo(); lastResult = null }, style = PillStyle.Tinted) }
                }
            }
            Spacer(Modifier.height(8.dp))
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OrionField(query, { query = it }, "Open app, toggle Desk Layout, or ask anything…", Modifier.weight(1f), focus = true, fill = OrionColors.surface2)
            PillButton("Run", { submit(query) }, style = PillStyle.Primary, enabled = query.isNotBlank())
        }
        Spacer(Modifier.height(10.dp))
        SectionHeader("Quick OS actions")
        Spacer(Modifier.height(6.dp))
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            listOf("Show desktop", "All windows", "Open Files", "Open Terminal", "Open Editor", "Toggle Desk Layout", "New project")
                .forEach { suggestion ->
                    PillButton(suggestion, { submit(suggestion) })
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
                            Box(Modifier.size(32.dp).clip(RoundedCornerShape(8.dp)).background(Color(0xFF252D41)),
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
    shell: ShellState,
    state: WorkspaceUiState,
    model: WorkspaceViewModel,
    linuxApps: List<LinuxDesktopApp>,
    onOpenLinuxApp: (LinuxDesktopApp) -> Unit,
    onOpenTool: (WindowType, String?, String?) -> Unit,
    onOpenOrionAgent: () -> Unit,
    dismiss: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    val activeSessions = shell.jobs.count { it.active }
    val signedIn = remember(state.ready) { Agent.entries.associateWith { model.isSignedIn(it) == true } }

    OrionSheet("App Store", dismiss, subtitle = "AI agents, Linux workstations & updates") {
        SegmentedControl(listOf("Discover", "AI Agents", "Linux", "Updates"), tab, { tab = it },
            trackColor = OrionColors.surface2, segmentHeight = 32.dp)
        Spacer(Modifier.height(10.dp))
        Column(Modifier.heightIn(max = 440.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            when (tab) {
                0 -> {
                    SectionHeader("Built for Orion Desktop")
                    ListCard(color = OrionColors.surface2) {
                        OrionRow("Code Editor", value = "Multi-tab + Ask Agent", divider = true,
                            onClick = { dismiss(); onOpenTool(WindowType.Editor, DRIVE_ID, null) })
                        OrionRow("Orion Agent (Custom API)", value = "Configure endpoint", divider = true,
                            onClick = { dismiss(); onOpenOrionAgent() })
                        OrionRow("Files & Orion Drive", value = "Ubuntu-grade explorer", divider = true,
                            onClick = { dismiss(); onOpenTool(WindowType.Files, DRIVE_ID, null) })
                        OrionRow("Ubuntu Packages (APT)", value = "${linuxApps.size} installed",
                            onClick = { dismiss(); onOpenTool(WindowType.Packages, DRIVE_ID, null) })
                    }
                    if (linuxApps.isNotEmpty()) {
                        SectionHeader("Installed Linux Launchers")
                        ListCard(color = OrionColors.surface2) {
                            linuxApps.take(8).forEachIndexed { idx, app ->
                                OrionRow(app.name, value = if (app.graphical) "X11 GUI" else if (app.opensWeb) "Workbench" else "Terminal",
                                    divider = idx < minOf(linuxApps.lastIndex, 7),
                                    onClick = { dismiss(); onOpenLinuxApp(app) })
                            }
                        }
                    }
                }
                1 -> {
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
                            val isSigned = signedIn[agent] == true
                            OrionRow(
                                title = agent.label,
                                value = if (isSigned) "Signed in" else "Setup",
                                divider = true,
                                onClick = { dismiss(); onOpenTool(WindowType.Agent, DRIVE_ID, agent.name) },
                                leading = {
                                    Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(OrionColors.surface3),
                                        contentAlignment = Alignment.Center) {
                                        Text(agentMonogram(agent.name), style = OrionType.rowTitle.copy(fontSize = 11.sp))
                                    }
                                },
                            )
                        }
                        OrionRow("Orion Agent (Custom Model)", value = "Open setup",
                            onClick = { dismiss(); onOpenOrionAgent() },
                            leading = {
                                Box(Modifier.size(30.dp).clip(RoundedCornerShape(8.dp)).background(OrionColors.accentFill),
                                    contentAlignment = Alignment.Center) {
                                    Text("OA", style = OrionType.rowTitle.copy(fontSize = 11.sp), color = Color.White)
                                }
                            })
                    }
                }
                2 -> {
                    SectionHeader("Developer Toolchains")
                    ListCard(color = OrionColors.surface2) {
                        listOf(
                            Triple("Python + Git + ripgrep", "python3 python3-pip python3-venv git ripgrep", "Essential Python & search"),
                            Triple("Node.js + npm", "nodejs npm", "Expo / React Native / Web servers"),
                            Triple("C / C++ & CMake", "build-essential cmake gdb", "Native ARM64 compiling"),
                            Triple("Open Install Tool (APT)", "", "Search or upgrade any Ubuntu package"),
                        ).forEachIndexed { idx, (label, pkgs, desc) ->
                            OrionRow(label, value = desc, divider = idx < 3, onClick = {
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
                        OrionRow("Agent setup & CLI updates", value = "Providers update independently", onClick = {
                            dismiss(); onOpenTool(WindowType.Agent, DRIVE_ID, null)
                        })
                    }
                }
            }
        }
    }
}
