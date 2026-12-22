package com.legion.orion.rebuild.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.focusable
import androidx.compose.ui.focus.*
import androidx.compose.ui.input.key.*
import androidx.compose.ui.platform.LocalWindowInfo
import androidx.compose.ui.semantics.*
import kotlinx.coroutines.launch
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.shell.CustomAgentConfig
import com.legion.orion.rebuild.ui.theme.*

@Composable
internal fun RecoverCustomPrompt(session: CustomModelSession, draftState: AgentDrafts.Draft, prompt: String?) {
    val draft: String by draftState
    LaunchedEffect(session, prompt, draftState, draftState.loaded, draftState.transferring) {
        if (prompt == null || !draftState.loaded || draftState.transferring) return@LaunchedEffect
        if (draftState.stageIfEmpty(prompt) || draft == prompt) session.promptRestored(prompt)
    }
}

@Composable
internal fun PreviousCustomRequest(prompt: String, draft: AgentDrafts.Draft, session: CustomModelSession) {
    Text("Previous request", style = OrionType.rowTitle)
    SelectionContainer {
        Text(prompt, Modifier.heightIn(max = 100.dp).verticalScroll(rememberScrollState()), style = OrionType.body)
    }
    if (draft.canStage) PillButton("Restore request", {
        if (session.state.value.retryPrompt == prompt && draft.stageIfEmpty(prompt)) session.promptRestored(prompt)
    })
}

@Composable
internal fun CustomToolReview(
    call: ModelCall, project: String, config: CustomAgentConfig, prompt: String,
    answer: (Boolean) -> Unit, stop: () -> Unit,
) {
    val operation = when (call.name) {
        OrionWorkspaceTools.READ -> "Read file"
        OrionWorkspaceTools.WRITE -> "Write file"
        OrionWorkspaceTools.LIST -> "List files"
        OrionWorkspaceTools.EXECUTE -> "Run command"
        else -> "Unsupported tool"
    }
    val warning = when (call.name) {
        OrionWorkspaceTools.EXECUTE -> "Commands can access the shared Linux environment. Output goes to the model."
        OrionWorkspaceTools.WRITE -> "This can replace a file. The result goes to the model."
        else -> "Approved output goes to the model."
    }
    val host = config.endpoint.substringAfter("://").substringBefore('/')
    val scroll = rememberScrollState()
    val scope = rememberCoroutineScope()
    val (titleFocus, denyFocus, stopFocus, allowFocus) = remember { FocusRequester.createRefs() }
    val active = LocalWindowActive.current && LocalWindowInfo.current.isWindowFocused
    LaunchedEffect(active, call) {
        // Enter held in the previous editor must not accept a newly arrived tool.
        if (active) titleFocus.requestFocus()
    }
    val supported = call.name == OrionWorkspaceTools.READ || call.name == OrionWorkspaceTools.WRITE ||
        call.name == OrionWorkspaceTools.LIST || call.name == OrionWorkspaceTools.EXECUTE
    BoxWithConstraints(Modifier.fillMaxSize().padding(horizontal = 10.dp, vertical = 4.dp)
        .semantics { paneTitle = "Review workspace action" }
        .onPreviewKeyEvent { event ->
            if (!active || event.type != KeyEventType.KeyDown || event.isAltPressed ||
                event.isMetaPressed || event.isShiftPressed) return@onPreviewKeyEvent false
            val page = (scroll.viewportSize * 9 / 10).coerceAtLeast(1)
            val offset = when (event.nativeKeyEvent.keyCode) {
                android.view.KeyEvent.KEYCODE_PAGE_UP -> scroll.value - page
                android.view.KeyEvent.KEYCODE_PAGE_DOWN -> scroll.value + page
                android.view.KeyEvent.KEYCODE_MOVE_HOME -> 0
                android.view.KeyEvent.KEYCODE_MOVE_END -> scroll.maxValue
                else -> return@onPreviewKeyEvent false
            }
            scope.launch { scroll.scrollTo(offset.coerceIn(0, scroll.maxValue)) }
            true
        }) {
        val scale = LocalDensity.current.fontScale.coerceAtLeast(1f)
        val narrow = maxWidth < 294.dp * scale
        val short = maxHeight < 270.dp
        val details: @Composable (Modifier) -> Unit = { modifier ->
            Column(modifier.verticalScroll(scroll).padding(vertical = 4.dp),
                verticalArrangement = Arrangement.spacedBy(if (short) 4.dp else 8.dp)) {
                Text(operation + " in " + project, Modifier.semantics { heading() }
                    .focusRequester(titleFocus).focusProperties { next = denyFocus }.focusable(),
                    style = OrionType.rowTitle)
                Text(config.model + "  /  " + host, style = OrionType.secondary)
                Text(warning, style = OrionType.secondary)
                HorizontalDivider(color = OrionColors.surface3)
                SelectionContainer { Text(call.arguments, style = OrionType.code) }
                if (prompt.isNotBlank()) {
                    HorizontalDivider(color = OrionColors.surface3)
                    Text("Your request", style = OrionType.rowTitle)
                    SelectionContainer { Text(prompt, style = OrionType.body) }
                }
            }
        }
        val deny: @Composable () -> Unit = {
            PillButton("Deny", { answer(false) }, Modifier.focusRequester(denyFocus)
                .focusProperties { previous = titleFocus; next = stopFocus })
        }
        val stopButton: @Composable () -> Unit = {
            PillButton("Stop", stop, Modifier.focusRequester(stopFocus)
                .focusProperties { previous = denyFocus; if (supported) next = allowFocus }, style = PillStyle.Destructive)
        }
        val allow: @Composable () -> Unit = {
            PillButton("Allow once", { answer(true) }, Modifier.focusRequester(allowFocus)
                .focusProperties { previous = stopFocus }, style = PillStyle.Primary, enabled = supported)
        }
        if (short && maxWidth >= 390.dp * scale) {
            Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                details(Modifier.weight(1f))
                Column(Modifier.verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.End) {
                    deny()
                    stopButton()
                    allow()
                }
            }
        } else {
            Column(Modifier.fillMaxSize()) {
                details(Modifier.weight(1f).fillMaxWidth())
                HorizontalDivider(color = OrionColors.surface3)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    deny()
                    stopButton()
                    if (!narrow) allow()
                }
                if (narrow) Box(Modifier.align(Alignment.End)) { allow() }
            }
        }
    }
}
