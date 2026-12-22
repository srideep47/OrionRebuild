package com.legion.orion.rebuild.ui

import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.semantics.Role
import com.legion.orion.rebuild.R
import com.legion.orion.rebuild.ui.shell.rememberKeyboardVisible
import com.legion.orion.rebuild.ui.theme.KeyBar
import com.legion.orion.rebuild.ui.theme.OrionColors
import com.legion.orion.rebuild.ui.theme.OrionIcons
import com.legion.orion.rebuild.ui.theme.OrionKeyModifiers
import com.legion.orion.rebuild.ui.theme.OrionKeyTool
import com.legion.orion.rebuild.ui.theme.*
import androidx.compose.foundation.border
import androidx.compose.ui.text.style.TextAlign
import com.legion.orion.rebuild.runtime.VmGuest
import com.legion.orion.rebuild.workspace.ProjectCommands
import com.legion.orion.rebuild.workspace.Starter
import com.legion.orion.terminal.TerminalSession
import com.legion.orion.terminal.TerminalView

@Composable
internal fun Setup(state: WorkspaceUiState, retry: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(28.dp), verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally) {
        Text("Orion", style = OrionType.largeTitle.copy(fontSize = 34.sp))
        Spacer(Modifier.height(10.dp))
        Text(state.setup, style = OrionType.secondary.copy(fontSize = 15.sp), textAlign = TextAlign.Center)
        Spacer(Modifier.height(22.dp))
        if (state.setupFailed) PillButton("Retry", retry, style = PillStyle.Primary)
        else OrionLinearProgress(modifier = Modifier.width(180.dp))
    }
}

private val starterDetail = mapOf(
    Starter.Empty to "Empty folder, ready for any stack",
    Starter.Android to "Java, APK built on the phone",
    Starter.Native to "C with a native ARM64 build",
)

/** The New project sheet from the design: starter cards, a grouped details card and one clear action. */
@Composable
internal fun NewProjectDialog(
    onDismiss: () -> Unit, suggestedName: String, accounts: List<com.legion.orion.rebuild.runtime.GitAccount>,
    addAccount: @Composable (() -> Unit) -> Unit, onCreate: (String, Starter, CloneReview?, Boolean) -> Unit,
) {
    var name by rememberSaveable { mutableStateOf(suggestedName) }
    // A pasted URL may contain credentials. Keep it out of Android saved state.
    var remote by remember { mutableStateOf("") }
    var clonePending by rememberSaveable { mutableStateOf(false) }
    var reviewing by remember { mutableStateOf(false) }
    var adding by remember { mutableStateOf(false) }
    var starter by rememberSaveable { mutableStateOf(Starter.Empty) }
    var initializeGit by rememberSaveable { mutableStateOf(true) }
    val clone = remote.isNotBlank() || clonePending
    val parsed = remember(remote) { CloneRemote.parse(remote) }
    val problem = projectNameIssue(name) ?: if (clone && parsed == null)
        "Use an HTTPS repository URL without credentials, query parameters or fragments." else null
    if (adding) {
        addAccount { adding = false }
        return
    }
    if (reviewing && parsed != null) {
        CloneReviewDialog(name.trim(), parsed, accounts, { reviewing = false }, { adding = true }) {
            onCreate(it.destination, Starter.Empty, it, false)
        }
        return
    }
    val create: () -> Unit = {
        if (problem == null) {
            if (clone) reviewing = true else onCreate(name.trim(), starter, null, initializeGit)
        }
    }
    OrionSheet("New project", onDismiss, showTitle = false) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Cancel", Modifier.clickable(role = Role.Button, onClick = onDismiss).padding(vertical = 8.dp),
                style = OrionType.body.copy(fontSize = 17.sp), color = OrionColors.accentText)
            Text("New project", Modifier.weight(1f), style = OrionType.rowTitle.copy(fontSize = 17.sp),
                color = OrionColors.label, textAlign = TextAlign.Center)
            Text(if (clone) "Review" else "Create", Modifier.clickable(enabled = problem == null, role = Role.Button, onClick = create)
                .padding(vertical = 8.dp), style = OrionType.rowTitle.copy(fontSize = 17.sp),
                color = if (problem == null) OrionColors.accentText else OrionColors.secondaryLabel)
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (!clone) {
                SectionHeader("Start from")
                Starter.entries.chunked(2).forEach { pair ->
                    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        pair.forEach { option ->
                            val selected = option == starter
                            Column(Modifier.weight(1f).fillMaxHeight().clip(RoundedCornerShape(16.dp))
                                .background(if (selected) OrionColors.accent.copy(alpha = .16f) else OrionColors.surface2)
                                .then(if (selected) Modifier.border(2.dp, OrionColors.accent, RoundedCornerShape(16.dp)) else Modifier)
                                .clickable(role = Role.RadioButton) { starter = option }.padding(14.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(option.label, style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
                                Text(starterDetail[option].orEmpty(), style = OrionType.secondary.copy(fontSize = 13.5.sp))
                            }
                        }
                        if (pair.size == 1) Spacer(Modifier.weight(1f))
                    }
                }
            }
            SectionHeader("Details")
            ListCard(color = OrionColors.surface2) {
                FormRow("Name") {
                    OrionField(name, { name = it }, "my-project", mono = true, fill = Color.Transparent, focus = true,
                        keyboard = CodeKeyboard)
                }
                Spacer(Modifier.fillMaxWidth().padding(start = 16.dp).height(.5.dp).background(OrionColors.separator))
                FormRow("Clone") {
                    OrionField(remote, { remote = it; clonePending = it.isNotBlank() }, "Git URL (optional)", mono = true, fill = Color.Transparent, keyboard = CodeKeyboard)
                }
                if (!clone) {
                    Spacer(Modifier.fillMaxWidth().padding(start = 16.dp).height(.5.dp).background(OrionColors.separator))
                    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(horizontal = 16.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text("Start a Git repository", Modifier.weight(1f), style = OrionType.body.copy(fontSize = 16.sp), color = OrionColors.label)
                        OrionSwitch(initializeGit, { initializeGit = it })
                    }
                }
            }
        }
        if (clonePending && remote.isBlank()) {
            Text("Re-enter the repository URL after reopening.", style = OrionType.secondary)
            PillButton("Use a starter instead", { clonePending = false })
        } else if (problem != null && (name.isNotBlank() || clone)) Text(problem, style = OrionType.secondary)
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(18.dp))
            .background(if (problem == null) OrionColors.accentFill else OrionColors.surface2)
            .clickable(enabled = problem == null, role = Role.Button, onClick = create), contentAlignment = Alignment.Center) {
            Text(if (clone) "Review clone" else "Create project", style = OrionType.rowTitle.copy(fontSize = 17.sp),
                color = if (problem == null) OrionColors.onAccent else OrionColors.secondaryLabel)
        }
    }
}

@Composable
private fun FormRow(label: String, field: @Composable () -> Unit) {
    Row(Modifier.fillMaxWidth().heightIn(min = 52.dp).padding(start = 16.dp, end = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.width(72.dp), style = OrionType.body.copy(fontSize = 16.sp), color = OrionColors.secondaryLabel)
        Box(Modifier.weight(1f)) { field() }
    }
}

@Composable
internal fun TerminalContent(session: TerminalSession, modifier: Modifier = Modifier, keys: Boolean = true) {
    val position = LocalWindowPosition.current
    var view by remember(session) { mutableStateOf<TerminalView?>(null) }
    val modifiers = remember(session) { OrionKeyModifiers() }
    Column(modifier.fillMaxWidth()) {
        key(session) {
            AndroidView(
                factory = { context ->
                    TerminalView(context, session, position?.value("terminal") ?: -1) { line ->
                        position?.save("terminal", line)
                    }.also { terminal ->
                        terminal.stickyCtrl = { modifiers.ctrl }
                        terminal.stickyAlt = { modifiers.alt }
                        terminal.consumeSticky = { if (modifiers.ctrl || modifiers.alt) modifiers.consume("") }
                        view = terminal
                    }
                },
                onRelease = { terminal ->
                    terminal.release()
                    if (view === terminal) view = null
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            val keyboard = rememberKeyboardVisible()
            val nav = LocalWindowNav.current
            val host = LocalView.current
            if (keys && keyboard) {
                KeyBar(
                    tool = OrionKeyTool.Terminal,
                    windowTitle = nav?.title ?: "Terminal",
                    onSwitchWindow = { nav?.overview?.invoke() },
                    onHide = { hideKeyboard(host) },
                    onKey = { view?.sendKey(it.key, it.ctrl, it.alt) },
                    returnTitle = nav?.returnTitle,
                    onReturn = { nav?.onReturn?.invoke() },
                    modifiers = modifiers,
                    windowIcon = { Icon(OrionIcons.Terminal, null, Modifier.size(16.dp), tint = OrionColors.label) },
                )
            } else if (keys) {
                Row(Modifier.fillMaxWidth().padding(horizontal = 6.dp, vertical = 3.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp), verticalAlignment = Alignment.CenterVertically) {
                    Row(Modifier.weight(1f).horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                        for ((label, stroke) in listOf(
                            "↑" to OrionKeyStroke("ArrowUp"), "↓" to OrionKeyStroke("ArrowDown"), "Esc" to OrionKeyStroke("Escape"),
                            "Tab" to OrionKeyStroke("Tab"), "Ctrl C" to OrionKeyStroke("c", ctrl = true), "←" to OrionKeyStroke("ArrowLeft"), "→" to OrionKeyStroke("ArrowRight"),
                            "Ctrl D" to OrionKeyStroke("d", ctrl = true), "Ctrl L" to OrionKeyStroke("l", ctrl = true), "|" to OrionKeyStroke("|"), "~" to OrionKeyStroke("~"),
                        )) KeyCap(label) { view?.sendKey(stroke.key, stroke.ctrl, stroke.alt) }
                        KeyCap("Paste") { view?.pasteClipboard() }
                    }
                    KeyCap("Enter") { view?.sendKey("Enter", modifiers.ctrl, modifiers.alt) }
                    KeyCap("Keyboard") { view?.showKeyboard() }
                }
            }
        }
    }
}

@Composable
private fun KeyCap(label: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 44.dp).widthIn(min = 44.dp).clip(RoundedCornerShape(9.dp)).background(OrionColors.surface2)
        .clickable(role = Role.Button, onClick = onClick).padding(horizontal = 10.dp), contentAlignment = Alignment.Center) {
        Text(label, style = OrionType.code.copy(fontSize = 14.sp, color = OrionColors.label), maxLines = 1)
    }
}

@Composable
internal fun ProjectCommandsDialog(commands: ProjectCommands, close: () -> Unit, save: (ProjectCommands) -> Unit) {
    var build by rememberSaveable(commands.build) { mutableStateOf(commands.build) }
    var run by rememberSaveable(commands.run) { mutableStateOf(commands.run) }
    OrionAlert("Project commands", close, listOf(
        AlertAction("Cancel", close),
        AlertAction("Save", { save(ProjectCommands(build, run)) }, primary = true),
    ), message = "Bash runs these from the project folder.") {
        Text("Build", Modifier.fillMaxWidth(), style = OrionType.secondary.copy(fontSize = 13.sp))
        OrionField(build, { build = it }, "make", mono = true, keyboard = LiteralKeyboard, focus = true)
        Spacer(Modifier.height(4.dp))
        Text("Run", Modifier.fillMaxWidth(), style = OrionType.secondary.copy(fontSize = 13.sp))
        OrionField(run, { run = it }, "./app", mono = true, keyboard = LiteralKeyboard)
    }
}

/** Install tool: Ubuntu packages for every project, with the apt output below. */
@Composable
internal fun PackagesPanel(session: TerminalSession?, run: (String, String) -> Unit, close: () -> Unit) {
    var names by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolTitle("Install tool", "Ubuntu packages shared by all projects")
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            ToolChip("Installed", { run("Installed", "") })
            ToolChip("Refresh", { run("Refresh", "") })
            ToolChip("Upgrade all", { run("Upgrade", "") })
        }
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OrionField(names, { names = it }, "Package names, e.g. gcc make", Modifier.weight(1f), mono = true,
                keyboard = LiteralKeyboard, fill = OrionColors.surface1)
            PillButton("Install", { run("Install", names) }, style = PillStyle.Primary, enabled = names.isNotBlank())
        }
        Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
            if (session != null) TerminalContent(session, Modifier.fillMaxSize())
            else Text("Search, install and update the Ubuntu packages your projects use. Output appears here.",
                Modifier.padding(18.dp), style = OrionType.secondary.copy(fontSize = 15.sp))
        }
    }
}

@Composable
internal fun VmPanel(state: WorkspaceUiState, model: WorkspaceViewModel, preferDesktop: Boolean, close: () -> Unit) {
    val origin = LocalActionWindow.current
    var stopping by remember { mutableStateOf(false) }
    if (stopping) ConfirmStop("Shut down the virtual machine?", { stopping = false }) { model.stopVm() }
    val selectDebian = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { image ->
        if (image != null) model.bootVm(VmGuest.Debian, image, origin = origin)
    }
    val selectUbuntu = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { image ->
        if (image != null) model.bootVm(VmGuest.Ubuntu, image, origin = origin)
    }
    var showDesktop by rememberSaveable(state.vmGuest) { mutableStateOf(preferDesktop || state.vmGuest == VmGuest.Ubuntu) }
    val busy = state.vmPreparing
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        // The window already shows its own name.
        if (!busy && !state.vmRunning) Text("A full ARM64 Linux system in a virtual machine.",
            Modifier.padding(start = 18.dp, end = 18.dp, top = 4.dp), style = OrionType.secondary)
        else ToolTitle(state.vmGuest.label,
            when {
                state.vmRunning -> "Running on this phone"
                busy -> "Starting…"
                else -> ""
            })
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.vmRunning) {
                if (state.vmDisplay != null) PillButton(if (showDesktop) "Console" else "Desktop", { showDesktop = !showDesktop })
                if (!showDesktop || state.vmDisplay == null) PillButton("Open project", { model.openVmProject(origin = origin) }, enabled = state.selected != null)
                PillButton("Shut down", { stopping = true }, style = PillStyle.Destructive)
            }
        }
        if (busy) OrionLinearProgress(modifier = Modifier.fillMaxWidth())
        if (state.vmMessage.isNotEmpty()) Text(state.vmMessage, Modifier.padding(horizontal = 6.dp), style = OrionType.secondary.copy(fontSize = 14.sp))
        when {
            showDesktop && state.vmDisplay != null -> Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp))) {
                DesktopViewer(state.vmDisplay, Modifier.fillMaxSize())
            }
            state.vmSession != null -> Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
                TerminalContent(state.vmSession, Modifier.fillMaxSize())
            }
            !state.vmRunning -> Box(Modifier.padding(horizontal = 12.dp)) { ListCard {
                VmChoice("Ubuntu desktop", if (state.ubuntuDesktopInstalled) "Graphical ARM64 Linux session" else "Import the Ubuntu desktop ZIP first",
                    if (state.ubuntuDesktopInstalled) "Start" else "Import", !busy, divider = true) {
                    if (state.ubuntuDesktopInstalled) model.bootVm(VmGuest.Ubuntu, origin = origin)
                    else selectUbuntu.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                }
                VmChoice("Debian console", "systemd and containers in a terminal", "Start", !busy, divider = true) { model.bootVm(VmGuest.Debian, origin = origin) }
                VmChoice("Debian from a disk file", "Use your own disk image", "Choose", !busy) { selectDebian.launch(arrayOf("*/*")) }
            } }
        }
    }
}

@Composable
private fun VmChoice(title: String, detail: String, action: String, enabled: Boolean, divider: Boolean = false, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.weight(1f)) {
            Text(title, style = OrionType.rowTitle.copy(fontSize = 16.sp), color = OrionColors.label)
            Text(detail, style = OrionType.secondary.copy(fontSize = 13.5.sp))
        }
        PillButton(action, onClick, style = PillStyle.Tinted, enabled = enabled)
    }
    if (divider) Spacer(Modifier.fillMaxWidth().padding(start = 16.dp).height(.5.dp).background(OrionColors.separator))
}

@Composable
private fun ConfirmStop(title: String, dismiss: () -> Unit, stop: () -> Unit) {
    OrionAlert(title, dismiss, listOf(AlertAction("Cancel", dismiss), AlertAction("Stop", stop, destructive = true)),
        message = "Work running in this process will end.")
}

@Composable
private fun ToolHeading(title: String, content: @Composable RowScope.() -> Unit) {
    Row(
        Modifier.fillMaxWidth().background(MaterialTheme.colorScheme.surfaceContainer)
            .heightIn(min = 48.dp).padding(start = 14.dp, end = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            title, Modifier.weight(1f), style = MaterialTheme.typography.titleSmall,
            maxLines = 1, overflow = TextOverflow.Ellipsis,
        )
        content()
    }
}

@Composable
private fun LogText(text: String) {
    SelectionContainer {
        Text(text, fontFamily = FontFamily.Monospace, fontSize = 12.sp, lineHeight = 18.sp)
    }
}

/**
 * URI layout keeps slashes accessible for paths and URLs. Shell commands need stricter
 * input handling since some IMEs still rewrite hyphens and spaces with this layout.
 */
internal val CodeKeyboard = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Uri,
)

// Use the same literal input mode for the editor and shell syntax. The characters
// stay visible. This changes the IME's suggestion policy, not the visual transformation.
internal val LiteralKeyboard = CodeKeyboard.copy(keyboardType = KeyboardType.Password)

@Composable
internal fun TextPrompt(title: String, label: String, action: String, close: () -> Unit, code: Boolean = false,
                        initial: String = "", confirm: (String) -> Unit) {
    var value by remember { mutableStateOf(initial) }
    // The current name starts selected, so typing replaces it. A file keeps its ending.
    val cursor = remember { com.legion.orion.rebuild.ui.theme.FieldCursor().apply {
        val end = if (code) initial.lastIndexOf('.').takeIf { it > 0 } ?: initial.length else initial.length
        range = androidx.compose.ui.text.TextRange(0, end)
    } }
    OrionAlert(title, close, listOf(
        AlertAction("Cancel", close),
        AlertAction(action, { confirm(value) }, primary = true, enabled = value.isNotBlank()),
    )) {
        OrionField(value, { value = it }, label, mono = code, focus = true, cursor = cursor,
            keyboard = if (code) LiteralKeyboard else KeyboardOptions(capitalization = KeyboardCapitalization.Sentences),
            onDone = { if (value.isNotBlank()) confirm(value) })
    }
}

@Composable
private fun WorkspaceIcon(
    resource: Int,
    contentDescription: String?,
    tint: Color = LocalContentColor.current,
) {
    Icon(painterResource(resource), contentDescription, tint = tint)
}

internal val Panel.icon: Int
    get() = when (this) {
        Panel.Agents -> R.drawable.ic_smart_toy
        Panel.Files -> R.drawable.ic_folder
        Panel.Terminal -> R.drawable.ic_terminal
        Panel.Git -> R.drawable.ic_account_tree
        Panel.Build -> R.drawable.ic_build
    }
