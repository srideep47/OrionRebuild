package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.focusGroup
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.layout.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp

/** One slot per activity. The sheet never receives the transcript, socket or a way to start capture. */
internal val LocalLiveControls = staticCompositionLocalOf<LiveControlSlot?> { null }

internal class LiveControlSlot {
    // Read the actual controller state on the UI thread, including pending permission
    // requests. A second window must never discard another window's unfinished clip.
    private val inputs = mutableSetOf<() -> Boolean>()
    private var connecting = false
    private val pending = mutableSetOf<() -> Boolean>()
    private var reader: Reading? = null
    var prompt by mutableStateOf<Reading?>(null)
        private set

    fun registerPermission(waiting: () -> Boolean): () -> Unit {
        pending.add(waiting)
        return { pending.remove(waiting) }
    }

    // One token per utterance, even if the same reader is restarted in the same window.
    inner class Reading(private val cancel: () -> Unit) {
        fun dismiss() { if (prompt === this) prompt = null }
        fun stop() {
            if (reader !== this || prompt !== this) return
            dismiss()
            cancel()
        }
    }

    fun registerReading(cancel: () -> Unit): () -> Unit {
        check(reader == null)
        val token = Reading(cancel)
        reader = token
        return {
            token.dismiss()
            if (reader === token) reader = null
        }
    }

    /** Called only for a user request. Never stores the blocked command or its microphone callback. */
    fun conflict(except: (() -> Boolean)? = null): String? {
        val reason = reason(except)
        if (reason != null) prompt = reader
        return reason
    }

    private fun reason(except: (() -> Boolean)?): String? = when {
        reader != null -> "Orion is reading aloud. Try again after playback stops."
        current?.live == true -> "End the active Gemini Live call first."
        connecting || current != null -> "Gemini Live is connecting. End the call first."
        pending.any { it() } -> "Finish the microphone permission request first."
        inputs.any { it !== except && it() } -> "Finish voice input in the other window first."
        else -> null
    }

    fun registerInput(busy: () -> Boolean): () -> Unit {
        inputs.add(busy)
        return { inputs.remove(busy) }
    }

    fun busy(except: (() -> Boolean)? = null): Boolean =
        reason(except) != null

    fun reserveCall(): Boolean {
        if (busy()) return false
        connecting = true
        return true
    }

    fun releaseCall() { connecting = false }

    var current by mutableStateOf<Controls?>(null)
        private set

    fun install(live: Boolean, muted: Boolean, source: Vision, mute: () -> Unit,
                stopSharing: () -> Unit, end: () -> Unit, frame: () -> FrameState = { FrameState.Paused }, keyboardOnly: Boolean = false): Controls =
        Controls(live, muted, source, mute, stopSharing, end, frame, keyboardOnly).also { current = it }

    inner class Controls(
        val live: Boolean, val muted: Boolean, val source: Vision,
        private val toggle: () -> Unit, private val stop: () -> Unit, private val hangUp: () -> Unit, val frame: () -> FrameState, val keyboardOnly: Boolean,
    ) {
        private var muteRequested = false
        private var stopRequested = false

        fun detach() { if (current === this) current = null }

        fun toggleMute() {
            if (current !== this || !live || keyboardOnly || muteRequested) return
            muteRequested = true
            toggle()
        }

        fun stopSharing() {
            if (current !== this || source == Vision.Off || stopRequested) return
            stopRequested = true
            stop()
        }

        fun endCall() {
            if (current !== this) return
            detach()
            hangUp()
        }
    }
}

@Composable
internal fun LiveSheetBar(controls: LiveControlSlot.Controls, muteFocus: FocusRequester, compact: Boolean = false) {
    val sharing = controls.source.indicator(controls.frame())
    val status = when {
        !controls.live -> "Connecting"
        controls.keyboardOnly -> "Text only · Mic off"
        controls.muted -> "Mic muted"
        else -> "Mic live"
    }
    val actions = if (compact) Modifier.horizontalScroll(rememberScrollState()) else Modifier
    Row(Modifier.fillMaxWidth().focusGroup().then(actions), verticalAlignment = Alignment.CenterVertically) {
        if (!compact) Text(status, Modifier.weight(1f), maxLines = 2, overflow = TextOverflow.Ellipsis,
            style = MaterialTheme.typography.labelLarge)
        if (!controls.keyboardOnly) TextButton(controls::toggleMute, Modifier.focusRequester(muteFocus), enabled = controls.live) {
            Text(if (controls.muted) "Unmute" else "Mute")
        }
        Button(controls::endCall, if (controls.keyboardOnly) Modifier.focusRequester(muteFocus) else Modifier, colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
            Text("End call")
        }
        if (compact && sharing != null) TextButton(controls::stopSharing) { Text("Stop sharing") }
    }
    if (compact) {
        Text(listOfNotNull(status, sharing).joinToString(" / "), Modifier.padding(start = 8.dp),
            maxLines = 1, overflow = TextOverflow.Ellipsis, style = MaterialTheme.typography.labelMedium)
        return
    }
    if (sharing != null) Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
        Text(sharing, Modifier.weight(1f), style = MaterialTheme.typography.labelMedium)
        TextButton(controls::stopSharing) { Text("Stop sharing") }
    }
    HorizontalDivider(Modifier.padding(bottom = 6.dp))
}

@Composable
internal fun ReadingConflictDialog(slot: LiveControlSlot) {
    val token = slot.prompt ?: return
    key(token) {
        AlertDialog(
            onDismissRequest = token::dismiss,
            title = { Text("Orion is reading aloud") },
            text = { Text("Stop playback to use voice. You will need to start voice again. Your jobs will keep running.") },
            confirmButton = { TextButton(token::stop) { Text("Stop reading") } },
            dismissButton = { TextButton(token::dismiss) { Text("Keep reading") } },
        )
    }
}
