package com.legion.orion.rebuild.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.theme.*

@Composable
internal fun WorkspaceSetup(
    state: WorkspaceUiState,
    retry: () -> Unit,
    openWorkspace: () -> Unit,
) {
    val app = androidx.compose.ui.platform.LocalContext.current.applicationInfo
    val desktopPreview = !state.ready && state.setupFailed && !state.startup.running &&
        app.flags and android.content.pm.ApplicationInfo.FLAG_DEBUGGABLE != 0 &&
        android.os.Build.SUPPORTED_ABIS.firstOrNull()?.startsWith("x86") == true &&
        android.os.Build.HARDWARE in setOf("ranchu", "goldfish")
    Box(Modifier.fillMaxSize().background(OrionColors.bg), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (state.startup.running) "Setting up Orion" else "Workspace setup", style = OrionType.largeTitle)
            Text("Orion prepares Ubuntu and your development tools. Sign in to each provider when you’re ready to use it.",
                style = OrionType.secondary)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WorkspaceSetupSteps(state)
            }
            if (desktopPreview) {
                Text("Emulator preview runs the desktop UI only. Ubuntu and agent tools remain unavailable.",
                    style = OrionType.secondary)
                PillButton("Preview desktop UI", openWorkspace, modifier = Modifier.fillMaxWidth())
            }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (!state.startup.running && (!state.ready || !state.startup.toolsReady)) {
                    PillButton("Retry setup", retry, style = PillStyle.Primary)
                }
                if (state.ready) {
                    PillButton(if (state.startup.running) "Open workspace while setup runs" else "Open workspace",
                        openWorkspace, style = if (state.startup.running) PillStyle.Neutral else PillStyle.Primary)
                }
            }
        }
    }
}

@Composable
internal fun WorkspaceSetupSteps(state: WorkspaceUiState) {
    val runtime = SetupStep(when {
        state.ready -> SetupPhase.Ready
        state.setupFailed -> SetupPhase.Failed
        else -> SetupPhase.Running
    }, state.setup)
    val setup = state.startup
    val steps = listOf("Ubuntu workspace" to runtime, "Android build tools" to setup.android) +
        Agent.entries.map { it.label to setup.agent(it) }
    val required = steps.filter { it.second.phase != SetupPhase.Optional }
    val completed = required.count { it.second.phase == SetupPhase.Ready }
    Text("$completed of ${required.size} ready", style = OrionType.rowTitle)
    OrionLinearProgress(progress = completed.toFloat() / required.size, modifier = Modifier.fillMaxWidth())
    if (setup.waitingForNetwork) {
        Text("Setup resumes when the phone connects to the internet.", style = OrionType.secondary)
    }
    steps.forEach { (title, step) -> SetupTaskCard(title, step) }
}

@Composable
internal fun AgentSetupProgress(agent: Agent, step: SetupStep, retry: (() -> Unit)?) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text("Preparing ${agent.label}", style = OrionType.largeTitle)
        Text("Orion will open this session when the executable is ready.", style = OrionType.secondary)
        SetupTaskCard(agent.label, step)
        if (retry != null) PillButton("Retry setup", retry, style = PillStyle.Primary)
    }
}

@Composable
private fun SetupTaskCard(title: String, step: SetupStep) {
    Pane(color = OrionColors.surface1) {
        Column(Modifier.fillMaxWidth().padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(title, Modifier.weight(1f), style = OrionType.rowTitle)
                if (step.phase == SetupPhase.Running) {
                    OrionActivitySpinner(size = 15.dp, color = OrionColors.accent)
                }
                Text(step.phase.label, style = OrionType.secondary.copy(color = when (step.phase) {
                    SetupPhase.Ready -> OrionColors.finished
                    SetupPhase.Failed -> OrionColors.failedText
                    else -> OrionColors.secondaryLabel
                }))
            }
            if (step.detail.isNotBlank()) Text(step.detail, style = OrionType.secondary)
            if (step.phase != SetupPhase.Ready && step.output.isNotEmpty()) {
                Text(step.output.filterNot { it == step.detail }.takeLast(3).joinToString("\n"), style = OrionType.code)
            }
        }
    }
}
