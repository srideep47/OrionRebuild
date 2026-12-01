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
        else LinearProgressIndicator(Modifier.width(180.dp).clip(OrionShapes.pill), color = OrionColors.accent, trackColor = OrionColors.surface2)
    }
}

private val starterDetail = mapOf(
    Starter.Empty to "Empty folder, ready for any stack",
    Starter.Android to "Kotlin, Gradle, APK built on the phone",
    Starter.Native to "C with a native ARM64 build",
)

/** The New project sheet from the design: starter cards, a grouped details card and one clear action. */
@Composable
internal fun NewProjectDialog(onDismiss: () -> Unit, onCreate: (String, Starter, String, Boolean) -> Unit) {
    var name by rememberSaveable { mutableStateOf("") }
    var remote by rememberSaveable { mutableStateOf("") }
    var starter by rememberSaveable { mutableStateOf(Starter.Empty) }
    var initializeGit by rememberSaveable { mutableStateOf(true) }
    val clone = remote.isNotBlank()
    val create = { if (name.isNotBlank()) onCreate(name.trim(), if (clone) Starter.Empty else starter, remote.trim(), initializeGit) }
    OrionSheet("New project", onDismiss, showTitle = false) {
        Row(Modifier.fillMaxWidth().padding(bottom = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Text("Cancel", Modifier.clickable(role = Role.Button, onClick = onDismiss).padding(vertical = 8.dp),
                style = OrionType.body.copy(fontSize = 17.sp), color = OrionColors.accent)
            Text("New project", Modifier.weight(1f), style = OrionType.rowTitle.copy(fontSize = 17.sp),
                color = OrionColors.label, textAlign = TextAlign.Center)
            Text(if (clone) "Clone" else "Create", Modifier.clickable(enabled = name.isNotBlank(), role = Role.Button, onClick = create)
                .padding(vertical = 8.dp), style = OrionType.rowTitle.copy(fontSize = 17.sp),
                color = if (name.isNotBlank()) OrionColors.accent else OrionColors.secondaryLabel)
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
                    OrionField(remote, { remote = it }, "Git URL (optional)", mono = true, fill = Color.Transparent, keyboard = CodeKeyboard)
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
        Spacer(Modifier.height(14.dp))
        Box(Modifier.fillMaxWidth().height(54.dp).clip(RoundedCornerShape(18.dp))
            .background(if (name.isNotBlank()) OrionColors.accent else OrionColors.surface2)
            .clickable(enabled = name.isNotBlank(), role = Role.Button, onClick = create), contentAlignment = Alignment.Center) {
            Text(if (clone) "Clone project" else "Create project", style = OrionType.rowTitle.copy(fontSize = 17.sp),
                color = if (name.isNotBlank()) OrionColors.label else OrionColors.secondaryLabel)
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
    var rendererLost by remember(session) { mutableStateOf(false) }
    Column(modifier.fillMaxWidth()) {
        if (rendererLost) {
            Column(Modifier.fillMaxSize().padding(16.dp), verticalArrangement = Arrangement.Center) {
                Text("Android closed the terminal display.")
                TextButton(onClick = { rendererLost = false }) { Text("Reconnect terminal display") }
            }
        } else key(session) {
            AndroidView(
                factory = { context ->
                    android.widget.FrameLayout(context).apply {
                        val terminal = TerminalView(
                            context, session, position?.value("terminal") ?: -1,
                            onRendererGone = { lost ->
                                if (view === lost) {
                                    view = null
                                    rendererLost = true
                                }
                            },
                            onViewportChanged = { line -> position?.save("terminal", line) },
                        )
                        view = terminal
                        addView(terminal)
                    }
                },
                onRelease = { host ->
                    (host.getChildAt(0) as? TerminalView)?.let { terminal ->
                        host.removeView(terminal)
                        terminal.release()
                        if (view === terminal) view = null
                    }
                },
                modifier = Modifier.fillMaxWidth().weight(1f),
            )
            val keyboard = rememberKeyboardVisible()
            val nav = LocalWindowNav.current
            val host = LocalView.current
            val modifiers = remember(session) { OrionKeyModifiers() }
            // A sticky Ctrl or Alt from the key bar also applies to the next letter typed on the keyboard.
            DisposableEffect(view, modifiers) {
                view?.inputFilter = { text ->
                    if ((modifiers.ctrl || modifiers.alt) && text.length == 1) modifiers.consume(text).toTerminal() else text
                }
                onDispose { view?.inputFilter = null }
            }
            if (!keys) Unit
            else if (keyboard) {
                KeyBar(OrionKeyTool.Terminal, nav?.title ?: "Terminal", onSwitchWindow = { nav?.overview?.invoke() },
                    onHide = { hideKeyboard(host) }, onKey = { session.send(it.toTerminal()) }, modifiers = modifiers,
                    windowIcon = { Icon(OrionIcons.Terminal, null, Modifier.size(16.dp), tint = OrionColors.label) })
            } else {
                Row(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(horizontal = 6.dp, vertical = 6.dp),
                    horizontalArrangement = Arrangement.spacedBy(5.dp)) {
                    KeyCap("Paste") { view?.pasteClipboard() }
                    for ((label, value) in listOf(
                        "Esc" to "\u001b", "Tab" to "\t", "Ctrl C" to "\u0003",
                        "↑" to "\u001b[A", "↓" to "\u001b[B", "←" to "\u001b[D", "→" to "\u001b[C",
                        "Ctrl D" to "\u0004", "Ctrl L" to "\u000c", "|" to "|", "~" to "~",
                    )) KeyCap(label) { session.send(value) }
                }
            }
        }
    }
}

@Composable
private fun KeyCap(label: String, onClick: () -> Unit) {
    Box(Modifier.heightIn(min = 36.dp).widthIn(min = 44.dp).clip(RoundedCornerShape(9.dp)).background(OrionColors.surface2)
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
        OrionField(build, { build = it }, "make", mono = true, keyboard = CodeKeyboard, focus = true)
        Spacer(Modifier.height(4.dp))
        Text("Run", Modifier.fillMaxWidth(), style = OrionType.secondary.copy(fontSize = 13.sp))
        OrionField(run, { run = it }, "./app", mono = true, keyboard = CodeKeyboard)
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
                keyboard = CodeKeyboard, fill = OrionColors.surface1)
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
    var stopping by remember { mutableStateOf(false) }
    if (stopping) ConfirmStop("Shut down the virtual machine?", { stopping = false }) { model.stopVm() }
    val selectDebian = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { image ->
        if (image != null) model.bootVm(VmGuest.Debian, image)
    }
    val selectUbuntu = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { image ->
        if (image != null) model.bootVm(VmGuest.Ubuntu, image)
    }
    var showDesktop by rememberSaveable(state.vmGuest) { mutableStateOf(preferDesktop || state.vmGuest == VmGuest.Ubuntu) }
    val busy = state.vmPreparing
    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        ToolTitle(if (busy || state.vmRunning) state.vmGuest.label else if (preferDesktop) "Linux desktop" else "Linux VM",
            when {
                state.vmRunning -> "Running on this phone"
                busy -> "Starting…"
                else -> "A full ARM64 Linux system in a virtual machine"
            })
        Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (state.vmRunning) {
                if (state.vmDisplay != null) PillButton(if (showDesktop) "Console" else "Desktop", { showDesktop = !showDesktop })
                if (!showDesktop || state.vmDisplay == null) PillButton("Open project", model::openVmProject, enabled = state.selected != null)
                PillButton("Shut down", { stopping = true }, style = PillStyle.Destructive)
            }
        }
        if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().clip(OrionShapes.pill), color = OrionColors.accent, trackColor = OrionColors.surface2)
        if (state.vmMessage.isNotEmpty()) Text(state.vmMessage, Modifier.padding(horizontal = 6.dp), style = OrionType.secondary.copy(fontSize = 14.sp))
        when {
            showDesktop && state.vmDisplay != null -> Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp))) {
                DesktopViewer(state.vmDisplay, Modifier.fillMaxSize())
            }
            state.vmSession != null -> Box(Modifier.weight(1f).fillMaxWidth().clip(RoundedCornerShape(18.dp)).background(OrionColors.surface1)) {
                TerminalContent(state.vmSession, Modifier.fillMaxSize())
            }
            !state.vmRunning -> ListCard {
                VmChoice("Ubuntu desktop", if (state.ubuntuDesktopInstalled) "Graphical ARM64 Linux session" else "Import the Ubuntu desktop ZIP first",
                    if (state.ubuntuDesktopInstalled) "Start" else "Import", !busy, divider = true) {
                    if (state.ubuntuDesktopInstalled) model.bootVm(VmGuest.Ubuntu)
                    else selectUbuntu.launch(arrayOf("application/zip", "application/x-zip-compressed"))
                }
                VmChoice("Debian console", "systemd and containers in a terminal", "Start", !busy, divider = true) { model.bootVm(VmGuest.Debian) }
                VmChoice("Debian from a disk file", "Use your own disk image", "Choose", !busy) { selectDebian.launch(arrayOf("*/*")) }
            }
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
 * Commands, package names, file names and URLs must be entered exactly. A URI keyboard with no
 * suggestions stops keyboards such as SwiftKey from capitalising, correcting or adding spaces.
 */
internal val CodeKeyboard = KeyboardOptions(
    capitalization = KeyboardCapitalization.None,
    autoCorrectEnabled = false,
    keyboardType = KeyboardType.Uri,
)

@Composable
internal fun TextPrompt(title: String, label: String, action: String, close: () -> Unit, code: Boolean = false, confirm: (String) -> Unit) {
    var value by remember { mutableStateOf("") }
    OrionAlert(title, close, listOf(
        AlertAction("Cancel", close),
        AlertAction(action, { confirm(value) }, primary = true, enabled = value.isNotBlank()),
    )) {
        OrionField(value, { value = it }, label, mono = code, focus = true,
            keyboard = if (code) CodeKeyboard else KeyboardOptions(capitalization = KeyboardCapitalization.Sentences))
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
