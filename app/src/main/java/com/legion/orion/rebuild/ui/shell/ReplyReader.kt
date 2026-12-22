package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.AgentText
import com.legion.orion.rebuild.ui.ChatItem
import com.legion.orion.rebuild.ui.UserMessage
import com.legion.orion.rebuild.ui.theme.OrionType
import com.legion.orion.rebuild.ui.theme.PillButton
import com.legion.orion.rebuild.ui.theme.PillStyle

/** Never cross an unanswered prompt or speak reasoning, approvals, commands or tool output. */
internal fun latestReply(items: List<ChatItem>): String? {
    for (item in items.asReversed()) {
        when (item) {
            is UserMessage -> if (!item.queued) return null
            is AgentText -> if (!item.thought && item.text.isNotBlank()) return item.text
            else -> Unit
        }
    }
    return null
}

/** A fixed, visible snapshot. Reading is always requested separately from opening it. */
@Composable
internal fun ReplyReader(title: String, reply: String?, message: String, back: () -> Unit) {
    val speech = rememberResultSpeech()
    DisposableEffect(reply) { onDispose { speech.stop() } }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(title, style = OrionType.rowTitle, maxLines = 2)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PillButton("Back", { speech.stop(); back() })
            if (speech.active) PillButton("Stop reading", { speech.stop() }, style = PillStyle.Tinted)
            else if (reply != null) PillButton("Read aloud", { speech.read(reply) }, style = PillStyle.Primary)
        }
        Text(speech.error ?: when {
            speech.speaking -> "Reading reply"
            speech.active -> "Preparing voice"
            reply == null -> message
            else -> "Offline English voice"
        }, style = OrionType.secondary)
        if (reply != null) {
            val pages = remember(reply) {
                val cursor = SpeechSequence(reply, 4096)
                buildList {
                    while (true) {
                        add(cursor.next() ?: break)
                        cursor.complete(cursor.pending)
                    }
                }
            }
            LazyColumn(Modifier.weight(1f, fill = false)) {
                items(pages) { page -> Text(page, style = OrionType.body) }
            }
        }
    }
}
