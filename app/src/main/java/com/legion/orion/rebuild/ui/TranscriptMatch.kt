package com.legion.orion.rebuild.ui

import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.style.TextOverflow
import kotlinx.coroutines.launch

/** One navigation per selection, even when the row streams, resizes or re-enters the viewport. */
internal class TranscriptMatch(val key: String, val needle: String, val offset: Int = 0) {
    private var positioned = false

    fun claim(): Boolean {
        if (positioned) return false
        positioned = true
        return true
    }
}

internal val LocalTranscriptMatch = compositionLocalOf<TranscriptMatch?> { null }

@OptIn(androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
internal fun TranscriptText(
    text: AnnotatedString,
    modifier: Modifier = Modifier,
    style: TextStyle,
    color: Color = Color.Unspecified,
    maxLines: Int = Int.MAX_VALUE,
    overflow: TextOverflow = TextOverflow.Clip,
) {
    val match = LocalTranscriptMatch.current
    val start = if (match == null || match.needle.isEmpty()) -1 else text.text.indexOf(match.needle, ignoreCase = true)
    if (match == null || start < 0) {
        Text(text, modifier, style = style, color = color, maxLines = maxLines, overflow = overflow)
        return
    }
    val end = start + match.needle.length
    val marked = remember(text, start, end) {
        AnnotatedString.Builder(text).apply {
            addStyle(SpanStyle(background = Color(0xFFFFDB79), color = Color.Black), start, end)
        }.toAnnotatedString()
    }
    val requester = remember { BringIntoViewRequester() }
    val scope = rememberCoroutineScope()
    Text(marked, modifier.bringIntoViewRequester(requester), style = style, color = color,
        maxLines = maxLines, overflow = overflow, onTextLayout = { layout ->
            if (match.claim()) {
                val first = layout.getBoundingBox(start)
                val last = layout.getBoundingBox(end - 1)
                val bounds = if (first.top == last.top) first.copy(
                    left = minOf(first.left, last.left), right = maxOf(first.right, last.right),
                ) else first
                scope.launch {
                    withFrameNanos { }
                    requester.bringIntoView(bounds.inflate(first.height))
                }
            }
        })
}
