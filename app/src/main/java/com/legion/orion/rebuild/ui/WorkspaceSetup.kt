package com.legion.orion.rebuild.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.LinearProgressIndicator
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
    Box(Modifier.fillMaxSize().background(OrionColors.bg), contentAlignment = Alignment.TopCenter) {
        Column(Modifier.widthIn(max = 600.dp).fillMaxSize().padding(horizontal = 18.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(if (state.startup.running) "Setting up Orion" else "Workspace setup", style = OrionType.largeTitle)
            Text("Orion prepares Ubuntu, Android build tools, and the five AI tools. Sign in to each provider when you’re ready to use it.",
                style = OrionType.secondary)
            Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                WorkspaceSetupSteps(state)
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
    val completed = steps.count { it.second.phase == SetupPhase.Ready }
    Text("$completed of ${steps.size} ready", style = OrionType.rowTitle)
    LinearProgressIndicator(progress = { completed.toFloat() / steps.size }, modifier = Modifier.fillMaxWidth(),
        color = OrionColors.accent, trackColor = OrionColors.surface2)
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
                    CircularProgressIndicator(Modifier.size(15.dp), color = OrionColors.accent, strokeWidth = 2.dp)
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
