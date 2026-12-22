package com.legion.orion.rebuild.ui.shell

import com.legion.orion.rebuild.ui.theme.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.ui.draw.clip
import androidx.compose.foundation.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.input.key.*
import kotlinx.coroutines.flow.StateFlow

private val ice = OrionColors.accentText

@Composable
internal fun LivePill(
    modifier: Modifier, status: String, vision: Vision, frame: FrameState, muted: Boolean,
    controlling: Boolean, ownerMode: Boolean, action: String, muteFocus: FocusRequester,
    toggleMute: () -> Unit, select: (Vision) -> Unit, toggleControl: () -> Unit, end: () -> Unit,
    down: Boolean, move: () -> Unit, expand: () -> Unit, review: DeskReview?,
    keyboardOnly: Boolean, initial: String, send: (String) -> Boolean, reply: String,
    mic: StateFlow<Float>, voice: StateFlow<Float>,
) {
    val ready = status == "Live"
    var menu by remember { mutableStateOf(false) }
    var typing by remember { mutableStateOf(keyboardOnly) }
    var text by remember { mutableStateOf(initial) }
    var error by remember { mutableStateOf(false) }
    val focus = LocalFocusManager.current
    val waiting = review != null
    fun submit() {
        if (text.isBlank() || waiting || !ready) return
        error = !send(text.trim())
        if (!error) {
            text = ""
            focus.clearFocus()
            if (!keyboardOnly) typing = false
        }
    }
    LaunchedEffect(review) { if (waiting) focus.clearFocus() }
    val state = when {
        !ready -> status
        waiting -> "Review request"
        muted -> "Mic muted"
        controlling -> if (ownerMode) "Owner mode" else "Control on"
        vision == Vision.Screen -> "View only"
        keyboardOnly -> "Text only"
        else -> "Listening"
    }
    val subtitle = when {
        !ready -> "Orion Live"
        waiting -> "Waiting for you"
        vision != Vision.Off && frame != FrameState.Queued -> vision.indicator(frame)
        controlling -> action.ifBlank { vision.indicator(frame) ?: "CLI ready" }
        vision != Vision.Off -> vision.indicator(frame)
        keyboardOnly -> "Mic off"
        else -> "Orion Live"
    }
    val edge = when {
        waiting || typing -> WindowInsetsSides.Vertical
        down -> WindowInsetsSides.Bottom
        else -> WindowInsetsSides.Top
    }
    Surface(modifier.windowInsetsPadding(WindowInsets.safeDrawing.only(edge + WindowInsetsSides.Horizontal))
        // At the bottom it rests above the composer or the session bar, unless the keyboard has already covered it.
        .padding(bottom = if (down && WindowInsets.ime.getBottom(androidx.compose.ui.platform.LocalDensity.current) == 0) 76.dp else 0.dp)
        .padding(horizontal = 8.dp, vertical = 6.dp).widthIn(max = 520.dp).fillMaxWidth().focusGroup(),
        shape = RoundedCornerShape(28.dp), color = Color(0xFF07080B), contentColor = Color.White,
        shadowElevation = 10.dp, border = BorderStroke(1.dp, OrionColors.surface3)) {
        // Short landscape windows and the IME must never cut off the review actions.
        val panelScroll = rememberScrollState()
        LaunchedEffect(review, typing) { panelScroll.scrollTo(0) }
        Box {
        if (!waiting && !typing) LiveAura(Modifier.matchParentSize(), mic.takeIf { ready && !muted }, voice.takeIf { ready }, moving = ready && !muted)
        Column(Modifier.verticalScroll(panelScroll).padding(horizontal = 6.dp, vertical = 4.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).heightIn(min = 48.dp).clip(RoundedCornerShape(22.dp))
                    .clickable(enabled = !waiting && !keyboardOnly && text.isBlank(), onClickLabel = "Open the call", onClick = expand)
                    .padding(start = 14.dp), verticalArrangement = Arrangement.Center) {
                    Text(state, color = Color.White, fontWeight = FontWeight.SemiBold, fontSize = 14.sp,
                        lineHeight = 18.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(subtitle.orEmpty(), color = ice, fontSize = 11.5.sp, lineHeight = 15.sp,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (!waiting) Box {
                    StageIcon(OrionIcons.More, "Live options", if (keyboardOnly) Modifier.focusRequester(muteFocus) else Modifier, enabled = ready) { menu = true }
                    if (menu) OrionContextMenu(buildList {
                        add(OrionMenuAction(if (controlling) "Stop control" else "Enable control", { if (!muted) toggleControl() }, OrionIcons.Pointer,
                            subtitle = if (muted) "Unmute first" else if (controlling) null else "Let Orion open and arrange windows"))
                        if (vision == Vision.Off) {
                            add(OrionMenuAction("Share Orion", { select(Vision.Screen) }, OrionIcons.Monitor))
                            if (!keyboardOnly) add(OrionMenuAction("Use the camera", { expand(); select(Vision.Rear) }, OrionIcons.Video))
                        } else add(OrionMenuAction("Stop sharing", { select(Vision.Off) }, OrionIcons.Xmark))
                        add(OrionMenuAction(if (typing) "Hide typing" else "Type", { typing = !typing }, OrionIcons.Keyboard))
                        add(OrionMenuAction(if (down) "Move up" else "Move down", move, OrionIcons.Swap))
                    }, { menu = false })
                }
                if (!keyboardOnly) StageIcon(OrionIcons.Dictate, if (muted) "Unmute" else "Mute",
                    Modifier.focusRequester(muteFocus).then(if (muted) Modifier.clip(CircleShape).background(Color.White) else Modifier),
                    enabled = ready, tint = if (muted) Color.Black else Color.White, onClick = toggleMute)
                StageIcon(OrionIcons.Xmark, "End call", size = 16, tint = OrionColors.failedText, onClick = end)
            }
            if (review != null) key(review) {
                HorizontalDivider(color = OrionColors.surface4)
                Row(Modifier.fillMaxWidth().padding(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(review.title, Modifier.weight(1f), fontWeight = FontWeight.SemiBold)
                    ReviewCountdown(review)
                }
                SelectionContainerText(review.details)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    SmallLiveButton("Cancel") { review.answer.complete(false) }
                    Button({ review.answer.complete(true) }) { Text("Approve once") }
                }
            } else if (typing) {
                if (reply.isNotBlank()) Text(reply, Modifier.fillMaxWidth().heightIn(max = 110.dp)
                    .verticalScroll(rememberScrollState()).padding(8.dp), fontSize = 14.sp, lineHeight = 19.sp,
                    color = OrionColors.label)
                OutlinedTextField(text, { if (it.length <= 4096) { text = it; error = false } },
                    Modifier.fillMaxWidth().padding(bottom = 6.dp).onPreviewKeyEvent {
                        if (it.key == Key.Enter && !it.isShiftPressed) {
                            if (it.type == KeyEventType.KeyUp) submit()
                            true
                        } else false
                    }, enabled = ready, maxLines = 3,
                    shape = RoundedCornerShape(20.dp),
                    colors = OutlinedTextFieldDefaults.colors(focusedTextColor = Color.White, unfocusedTextColor = Color.White,
                        focusedBorderColor = ice, unfocusedBorderColor = OrionColors.surface4),
                    placeholder = { Text(if (controlling) "What should I do?" else "Ask Orion", color = ice) },
                    trailingIcon = { SmallLiveButton("Send", enabled = ready && text.isNotBlank(), onClick = ::submit) },
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Send, autoCorrectEnabled = false), keyboardActions = KeyboardActions(onSend = { submit() }))
                if (error) Text("Could not send. Try again.", color = OrionColors.failedText)
            }
        }
        }
    }
}

@Composable
private fun ReviewCountdown(review: DeskReview) {
    var seconds by remember(review) { mutableLongStateOf((review.remainingMs() + 999) / 1000) }
    LaunchedEffect(review) {
        while (seconds > 0) {
            kotlinx.coroutines.delay(500)
            seconds = (review.remainingMs() + 999) / 1000
        }
    }
    Text("${seconds}s", fontSize = 12.sp, color = if (seconds <= 10) OrionColors.failedText else ice)
}

@Composable
private fun SelectionContainerText(value: String) {
    androidx.compose.foundation.text.selection.SelectionContainer {
        Text(value, Modifier.fillMaxWidth().heightIn(max = 150.dp).verticalScroll(rememberScrollState()).padding(8.dp),
            fontFamily = FontFamily.Monospace, fontSize = 13.sp, lineHeight = 18.sp, color = OrionColors.label)
    }
}

@Composable
private fun SmallLiveButton(label: String, modifier: Modifier = Modifier, enabled: Boolean = true, onClick: () -> Unit) {
    TextButton(onClick, modifier.defaultMinSize(minWidth = 48.dp), enabled = enabled,
        contentPadding = PaddingValues(horizontal = 8.dp),
        colors = ButtonDefaults.textButtonColors(contentColor = ice, disabledContentColor = Color(0xff8592a8))) {
        Text(label, fontSize = 13.sp, maxLines = 1)
    }
}
