package com.legion.orion.rebuild.ui.shell

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.unit.dp
import com.legion.orion.rebuild.ui.*
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** Kept in the editor ViewModel only. Never parcel queries, matches or transcript text. */
internal class AssistantSearchReview(
    val owner: String,
    val destination: DraftDestination,
    val selectedId: String?,
    val window: com.legion.orion.rebuild.shell.ShellWindow,
) {
    val query = mutableStateOf("")
    var selected by mutableStateOf<TranscriptMatch?>(null)
    var messages: List<ChatItem>? = null
}

/** Only sent text and replies. Do not offer execution, attachment links or automatic speech. */
@Composable
internal fun ColumnScope.AssistantThreadReader(
    review: AssistantSearchReview, title: String, items: List<ChatItem>, hint: String, current: () -> Boolean, close: () -> Unit,
) {
    var history by remember(items) { mutableStateOf<ChatTranscriptSlice?>(null) }
    LaunchedEffect(items) {
        history = withContext(Dispatchers.Default) {
            ChatTranscriptSlice(items.filter { it.messageText() != null }, false, false)
        }
    }
    val saved = history
    val match = review.selected
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        PillButton("Back", close)
        if (match != null) PillButton("Find again", { review.selected = null })
    }
    Text(title, style = OrionType.rowTitle, maxLines = 1)
    when {
        saved == null -> Text("Loading conversation", style = OrionType.secondary)
        saved.messages.isEmpty() -> Text(if (items.singleOrNull() is ChatNotice) hint else "No saved messages yet.",
            style = OrionType.secondary)
        match == null -> {
            val empty = remember { ChatTranscriptSlice(emptyList(), false, false) }
            AgentTranscriptSearch(saved, empty, onJump = { if (current()) review.selected = it else close() },
                dismiss = close, queryState = review.query)
        }
        else -> {
            val item = saved.messages.firstOrNull { it.key == match.key } ?: return
            val text = item.messageText() ?: return
            Text(if (item is UserMessage) "You" else "Assistant", style = OrionType.secondary)
            // Keep layout bounded even when a transcript has a megabyte-long single line.
            val anchor = remember(match) { TranscriptMatch(match.key, match.needle, match.offset) }
            val excerpt = remember(match) { matchContext(text, match.offset, match.needle.length) }
            Column(Modifier.fillMaxWidth().weight(1f, fill = false).verticalScroll(rememberScrollState())) {
                SelectionContainer {
                    CompositionLocalProvider(LocalTranscriptMatch provides anchor) {
                        TranscriptText(AnnotatedString(excerpt), style = OrionType.body)
                    }
                }
            }
        }
    }
}

internal fun matchContext(text: String, offset: Int, length: Int): String {
    var start = maxOf(0, offset - 640)
    var end = offset + minOf(text.length - offset, length.coerceAtMost(2048) + 1400)
    if (start > 0 && text[start].isLowSurrogate()) start--
    if (end < text.length && text[end].isLowSurrogate()) end++
    return (if (start > 0) "..." else "") + text.substring(start, end) + if (end < text.length) "..." else ""
}
