package com.legion.orion.rebuild.ui

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.Saver
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.shell.MAX_RESTORE_UNITS
import com.legion.orion.rebuild.ui.theme.*
import java.lang.ref.WeakReference

/** An edit belongs to the exact client and message the user opened. Restored text is draft-only. */
internal class MessageEdit(private val original: UserMessage?, client: NativeAgentChat?) {
    private val owner = WeakReference(client)
    private var committed = false
    var text by mutableStateOf(original?.text.orEmpty())
    val queued = original?.queued == true
    val backup = queued && client == null

    fun current(client: NativeAgentChat?, frame: AgentChatState): Boolean =
        !committed && original != null && client != null && owner.get() === client &&
            frame.connected && !frame.ended && frame.items.any { it == original }

    fun applyTo(client: NativeAgentChat?): Boolean {
        if (client == null || original == null || text.isBlank()) return false
        return synchronized(client) {
            if (!current(client, client.state.value)) return@synchronized false
            val applied = if (queued) client.editQueued(original.key, text) else client.acceptDraft(text)
            if (applied) committed = true
            applied
        }
    }

    companion object {
        val saver = Saver<MessageEdit?, String>(
            save = { edit -> edit?.text?.takeIf { it.length <= MAX_RESTORE_UNITS } },
            restore = { saved -> MessageEdit(null, null).also { it.text = saved } }
        )
    }
}

@Composable
internal fun UnsentMessage(message: UserMessage, dismiss: (() -> Unit)? = null, recover: () -> Unit) {
    Column(Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(OrionColors.surface2).padding(12.dp)) {
        Text(if (dismiss == null) "Unsent · recover before reconnecting or leaving"
            else "Queue backup · check history before sending again", style = OrionType.secondary)
        Text(message.text.take(500), style = OrionType.body, maxLines = 3,
            overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis)
        Row {
            PillButton("Recover text", recover)
            if (dismiss != null) PillButton("Dismiss", dismiss, style = PillStyle.Plain)
        }
    }
}

@Composable
internal fun MessageEditSheet(
    edit: MessageEdit, client: NativeAgentChat?, frame: AgentChatState,
    apply: () -> Boolean, stage: (String) -> Boolean, close: () -> Unit,
) {
    var error by remember(edit) { mutableStateOf<String?>(null) }
    val current = edit.current(client, frame)
    val recovery = edit.backup || edit.queued && frame.ended
    OrionSheet(if (recovery) "Recover unsent text" else if (edit.queued) "Edit queued message" else "Edit message", close) {
        BasicTextField(
            value = edit.text, onValueChange = { edit.text = it; error = null },
            modifier = Modifier.fillMaxWidth().weight(1f, fill = false).heightIn(min = 80.dp, max = 240.dp)
                .clip(RoundedCornerShape(12.dp)).background(OrionColors.surface2).padding(12.dp)
                .semantics { contentDescription = "Message text" },
            textStyle = OrionType.body.copy(color = OrionColors.label),
            cursorBrush = SolidColor(OrionColors.accent),
        )
        if (!current) Text(if (recovery) "Review references and reattach files before sending."
            else if (edit.queued) "The queue changed. Keep your edit as a draft without sending."
            else "This edit is draft-only. Review it in the composer before sending.", style = OrionType.secondary)
        if (edit.text.length > MAX_RESTORE_UNITS) Text("Large edit · memory only. Copy it before leaving.", style = OrionType.secondary)
        error?.let { Text(it, style = OrionType.secondary, color = OrionColors.failedText) }
        Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.End) {
            PillButton("Cancel", close, style = PillStyle.Plain)
            if (current) PillButton(if (edit.queued) "Save edit" else "Send revision", {
                if (apply()) close() else error = "Message changed or unavailable. Your edit is still here."
            }, style = PillStyle.Primary, enabled = edit.text.isNotBlank())
            else PillButton("Use as draft", {
                if (stage(edit.text)) close() else error = "Cannot replace a draft or attachments. Copy your edit first."
            }, style = PillStyle.Primary, enabled = edit.text.isNotBlank())
        }
    }
}
