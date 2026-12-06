package com.legion.orion.rebuild.ui

import android.graphics.BitmapFactory
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.LinkAnnotation
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.TextLinkStyles
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withLink
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.ui.theme.OrionColors
import com.legion.orion.rebuild.ui.theme.OrionIcons
import com.legion.orion.rebuild.ui.theme.OrionShapes
import com.legion.orion.rebuild.ui.theme.OrionType
import kotlinx.coroutines.delay
import java.io.File
import java.net.URI

private val inlineRichRegex = Regex(
    "`([^`]+)`|\\[([^\\]]+)]\\(([^)]+)\\)|~~([^~]+)~~|\\*\\*([^*]+)\\*\\*|\\*([^*\\n]+)\\*|(https?://[^\\s<>()\\]]+)"
)

private val markdownImageRegex = Regex("^!\\[([^\\]]*)]\\(([^)]+)\\)\\s*$")
private val tableSeparatorRegex = Regex("^\\|?(\\s*:?-{3,}:?\\s*\\|)+(\\s*:?-{3,}:?\\s*)?\\|?$")

private val artifactFilePathRegex = Regex(
    "(?:file://[^\\s<>()\\]\"'`]+)|(?:(?:/|~/)?(?:[A-Za-z0-9._-]+/)*[A-Za-z0-9._-]+\\.(?:md|markdown|txt|csv|tsv|xlsx|xlsm|xls|docx|doc|pptx|pdf|html|htm|png|jpg|jpeg|webp|gif|bmp|svg|json|yaml|yml|xml|apk|zip|mp3|wav|m4a|ogg|mp4|webm|kt|java|py|ts|tsx|js|jsx|rs|go|c|cpp|h|sh|log|diff|patch))\\b",
    RegexOption.IGNORE_CASE,
)

private val localhostUrlRegex = Regex("https?://(?:localhost|127\\.0\\.0\\.1)(?::\\d+)?[^\\s<>()\\]\"'`]*", RegexOption.IGNORE_CASE)

internal data class ExtractedReference(val target: String, val isUrl: Boolean)

internal fun extractReferencedTargets(text: String): List<ExtractedReference> {
    if (text.isBlank()) return emptyList()
    val seen = LinkedHashSet<String>()
    val results = ArrayList<ExtractedReference>()
    fun add(raw: String, isUrl: Boolean) {
        val cleaned = raw.trim().trimEnd('.', ',', ';', ':', '!', '?', ')', ']', '"', '\'', '`')
        if (cleaned.isBlank() || !seen.add(cleaned)) return
        results.add(ExtractedReference(cleaned, isUrl))
    }
    val linkRegex = Regex("\\[([^\\]]+)]\\(([^)]+)\\)")
    linkRegex.findAll(text).forEach { m ->
        val target = m.groupValues[2].trim().removePrefix("<").removeSuffix(">")
        val isRemote = target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)
        add(target, isRemote)
    }
    localhostUrlRegex.findAll(text).forEach { m -> add(m.value, true) }
    artifactFilePathRegex.findAll(text).forEach { m -> add(m.value, false) }
    return results
}

internal fun resolveLocalTarget(rawTarget: String, projectRoot: File?): String? {
    var target = rawTarget.trim().removePrefix("<").removeSuffix(">")
    if (target.startsWith("http://", ignoreCase = true) || target.startsWith("https://", ignoreCase = true)) return null
    if (target.startsWith("file://", ignoreCase = true)) {
        target = runCatching { URI(target).path }.getOrDefault(target.removePrefix("file://")) ?: return null
    }
    // Strip optional :line or :line-line suffix cleanly
    target = target.replace(Regex(":\\d+(?::\\d+)?(?:-\\d+)?$"), "")
    if (target.isBlank()) return null
    if (projectRoot == null) return target.removePrefix("./")

    val rootCanon = runCatching { projectRoot.canonicalFile }.getOrDefault(projectRoot)
    val rootPath = rootCanon.path.replace('\\', '/').trimEnd('/')
    val normalized = target.replace('\\', '/')
    if (normalized.startsWith("$rootPath/")) return normalized.removePrefix("$rootPath/")
    // Support PRoot guest paths like /root/Projects/Name/... or ~/Projects/...
    val rootMarker = "/root/"
    val markerIdx = rootPath.indexOf(rootMarker)
    if (markerIdx >= 0) {
        val guestRoot = rootPath.substring(markerIdx) // e.g. /root/Projects/Atlas Foundry
        if (normalized.startsWith("$guestRoot/")) return normalized.removePrefix("$guestRoot/")
        if (normalized.startsWith("~/")) {
            val guestSub = guestRoot.removePrefix("/root/")
            val relFromHome = normalized.removePrefix("~/")
            if (relFromHome.startsWith("$guestSub/")) return relFromHome.removePrefix("$guestSub/")
        }
    } else if (rootPath.endsWith("/root")) {
        if (normalized.startsWith("/root/")) return normalized.removePrefix("/root/")
        if (normalized.startsWith("~/")) return normalized.removePrefix("~/")
    }
    val rel = normalized.removePrefix("./").trimStart('/')
    if (rel.isNotEmpty() && !normalized.startsWith("/")) return rel
    return normalized
}

internal fun richInlineText(
    content: String,
    onOpenTarget: ((String) -> Unit)? = null,
): AnnotatedString = buildAnnotatedString {
    var cursor = 0
    inlineRichRegex.findAll(content).forEach { match ->
        append(content.substring(cursor, match.range.first))
        when {
            match.groups[1] != null -> withStyle(
                SpanStyle(fontFamily = FontFamily.Monospace, fontSize = 13.5.sp, background = Color(0xFF23252C), color = Color(0xFFE5E7EB))
            ) { append(" ${match.groupValues[1]} ") }
            match.groups[2] != null -> {
                val label = match.groupValues[2]
                val target = match.groupValues[3].trim()
                if (onOpenTarget != null) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = target,
                            styles = TextLinkStyles(SpanStyle(color = OrionColors.accentText, textDecoration = TextDecoration.Underline)),
                        ) { onOpenTarget(target) }
                    ) { append(label) }
                } else {
                    withStyle(SpanStyle(color = OrionColors.accentText, textDecoration = TextDecoration.Underline)) { append(label) }
                }
            }
            match.groups[4] != null -> withStyle(SpanStyle(textDecoration = TextDecoration.LineThrough, color = OrionColors.secondaryLabel)) {
                append(match.groupValues[4])
            }
            match.groups[5] != null -> withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(match.groupValues[5]) }
            match.groups[6] != null -> withStyle(SpanStyle(fontStyle = FontStyle.Italic)) { append(match.groupValues[6]) }
            match.groups[7] != null -> {
                val url = match.groupValues[7]
                if (onOpenTarget != null) {
                    withLink(
                        LinkAnnotation.Clickable(
                            tag = url,
                            styles = TextLinkStyles(SpanStyle(color = OrionColors.accentText, textDecoration = TextDecoration.Underline)),
                        ) { onOpenTarget(url) }
                    ) { append(url) }
                } else {
                    withStyle(SpanStyle(color = OrionColors.accentText, textDecoration = TextDecoration.Underline)) { append(url) }
                }
            }
        }
        cursor = match.range.last + 1
    }
    append(content.substring(cursor))
}

@Composable
internal fun RichMarkdownBlock(
    text: String,
    onCopyCode: (String) -> Unit,
    onOpenTarget: ((String) -> Unit)? = null,
    resolveImageFile: ((String) -> File?)? = null,
    selectable: Boolean = true,
) {
    val segments = remember(text) { text.split("```") }
    val inner: @Composable () -> Unit = {
        Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            segments.forEachIndexed { idx, part ->
                if (idx % 2 == 1) {
                    val code = part.substringAfter('\n', part).trimEnd()
                    val language = if ('\n' in part) part.substringBefore('\n').trim() else ""
                    MarkdownCodeWell(language = language, code = code, onCopy = { onCopyCode(code) })
                } else if (part.isNotBlank()) {
                    RichMarkdownProse(part, onOpenTarget, resolveImageFile)
                }
            }
        }
    }
    if (selectable) SelectionContainer { inner() } else inner()
}

@Composable
internal fun RichMarkdownProse(
    text: String,
    onOpenTarget: ((String) -> Unit)? = null,
    resolveImageFile: ((String) -> File?)? = null,
) {
    val lines = remember(text) { text.lines() }
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        var i = 0
        while (i < lines.size) {
            val line = lines[i]
            val trimmed = line.trim()
            if (trimmed.isEmpty()) {
                i++
                continue
            }
            // Detect GFM Markdown table
            if ('|' in trimmed && i + 1 < lines.size && tableSeparatorRegex.matches(lines[i + 1].trim())) {
                val headers = parseMarkdownTableRow(trimmed)
                val rows = ArrayList<List<String>>()
                i += 2
                while (i < lines.size && '|' in lines[i]) {
                    val rTrim = lines[i].trim()
                    if (rTrim.isEmpty()) break
                    rows.add(parseMarkdownTableRow(rTrim))
                    i++
                }
                MarkdownTableCard(headers = headers, rows = rows, onOpenTarget = onOpenTarget)
                continue
            }
            val imgMatch = markdownImageRegex.matchEntire(trimmed)
            if (imgMatch != null) {
                val alt = imgMatch.groupValues[1]
                val target = imgMatch.groupValues[2].trim()
                val file = resolveImageFile?.invoke(target)
                if (file != null && file.isFile) {
                    InlineMarkdownImage(file = file, alt = alt, onClick = { onOpenTarget?.invoke(target) })
                } else {
                    Text(
                        richInlineText("[$alt]($target)", onOpenTarget),
                        style = OrionType.body.copy(fontSize = 14.sp),
                    )
                }
                i++
                continue
            }
            when {
                trimmed == "---" || trimmed == "***" || trimmed == "___" ->
                    HorizontalDivider(Modifier.padding(vertical = 4.dp), thickness = .5.dp, color = OrionColors.separator)
                trimmed.startsWith("### ") ->
                    Text(richInlineText(trimmed.removePrefix("### "), onOpenTarget),
                        style = OrionType.rowTitle.copy(fontSize = 15.5.sp), color = OrionColors.label)
                trimmed.startsWith("## ") ->
                    Text(richInlineText(trimmed.removePrefix("## "), onOpenTarget),
                        style = OrionType.section.copy(fontSize = 17.sp), color = OrionColors.label)
                trimmed.startsWith("# ") ->
                    Text(richInlineText(trimmed.removePrefix("# "), onOpenTarget),
                        style = OrionType.sheetTitle.copy(fontSize = 19.sp), color = OrionColors.label)
                trimmed.startsWith("> ") -> {
                    Row(Modifier.fillMaxWidth().clip(RoundedCornerShape(6.dp)).background(OrionColors.surface1.copy(alpha = .5f))
                        .padding(horizontal = 10.dp, vertical = 6.dp)) {
                        Box(Modifier.width(3.dp).heightIn(min = 18.dp).background(OrionColors.accentText.copy(alpha = .7f), RoundedCornerShape(2.dp)))
                        Spacer(Modifier.width(10.dp))
                        Text(richInlineText(trimmed.removePrefix("> "), onOpenTarget),
                            style = OrionType.body.copy(fontSize = 15.sp, lineHeight = 22.sp, fontStyle = FontStyle.Italic), color = OrionColors.secondaryLabel)
                    }
                }
                trimmed.startsWith("- [x] ") || trimmed.startsWith("- [X] ") || trimmed.startsWith("- [ ] ") -> {
                    val checked = trimmed[3] != ' '
                    val body = trimmed.substring(6)
                    Row(Modifier.padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                        Box(
                            Modifier.padding(top = 4.dp).size(15.dp).clip(RoundedCornerShape(4.dp))
                                .background(if (checked) OrionColors.finished.copy(alpha = .22f) else OrionColors.surface2)
                                .border(1.dp, if (checked) OrionColors.finished else OrionColors.secondaryLabel.copy(alpha = .5f), RoundedCornerShape(4.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            if (checked) Icon(OrionIcons.Check, null, Modifier.size(10.dp), tint = OrionColors.finished)
                        }
                        Text(richInlineText(body, onOpenTarget), Modifier.weight(1f),
                            style = OrionType.body.copy(fontSize = 15.5.sp, lineHeight = 22.sp), color = OrionColors.label)
                    }
                }
                trimmed.startsWith("- ") || trimmed.startsWith("* ") -> {
                    Row(Modifier.padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                        Text("•", style = OrionType.body.copy(fontSize = 15.5.sp), color = OrionColors.secondaryLabel)
                        Text(richInlineText(trimmed.drop(2), onOpenTarget), Modifier.weight(1f),
                            style = OrionType.body.copy(fontSize = 15.5.sp, lineHeight = 22.sp), color = OrionColors.label)
                    }
                }
                trimmed.matches(Regex("^\\d+\\.\\s+.*")) -> {
                    val num = trimmed.substringBefore('.')
                    val body = trimmed.substringAfter('.').trimStart()
                    Row(Modifier.padding(start = 4.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Top) {
                        Text("$num.", style = OrionType.rowTitle.copy(fontSize = 14.5.sp), color = OrionColors.secondaryLabel)
                        Text(richInlineText(body, onOpenTarget), Modifier.weight(1f),
                            style = OrionType.body.copy(fontSize = 15.5.sp, lineHeight = 22.sp), color = OrionColors.label)
                    }
                }
                else -> {
                    Text(richInlineText(line, onOpenTarget), style = OrionType.body.copy(fontSize = 15.5.sp, lineHeight = 23.sp), color = OrionColors.label)
                }
            }
            i++
        }
    }
}

internal fun parseMarkdownTableRow(row: String): List<String> =
    row.trim().removePrefix("|").removeSuffix("|").split('|').map { it.trim() }

@Composable
private fun MarkdownTableCard(
    headers: List<String>,
    rows: List<List<String>>,
    onOpenTarget: ((String) -> Unit)?,
) {
    val colCount = maxOf(headers.size, rows.maxOfOrNull { it.size } ?: 0).coerceAtLeast(1)
    Box(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
            .background(OrionColors.surface1)
            .border(.5.dp, Color.White.copy(alpha = .10f), RoundedCornerShape(12.dp))
            .horizontalScroll(rememberScrollState()),
    ) {
        Column {
            Row(Modifier.background(OrionColors.surface2.copy(alpha = .85f))) {
                for (c in 0 until colCount) {
                    val cell = headers.getOrElse(c) { "" }
                    Box(Modifier.widthIn(min = 96.dp, max = 220.dp).padding(horizontal = 10.dp, vertical = 8.dp)) {
                        Text(
                            richInlineText(cell, onOpenTarget),
                            style = OrionType.rowTitle.copy(fontSize = 12.5.sp),
                            color = OrionColors.label,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
            rows.forEachIndexed { idx, row ->
                HorizontalDivider(thickness = .5.dp, color = OrionColors.separator)
                Row(Modifier.background(if (idx % 2 == 1) OrionColors.surface2.copy(alpha = .25f) else Color.Transparent)) {
                    for (c in 0 until colCount) {
                        val cell = row.getOrElse(c) { "" }
                        Box(Modifier.widthIn(min = 96.dp, max = 220.dp).padding(horizontal = 10.dp, vertical = 7.dp)) {
                            Text(
                                richInlineText(cell, onOpenTarget),
                                style = OrionType.body.copy(fontSize = 12.5.sp, lineHeight = 18.sp),
                                color = OrionColors.label,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun InlineMarkdownImage(file: File, alt: String, onClick: () -> Unit) {
    val bitmap = remember(file.path, file.lastModified()) {
        runCatching {
            val opts = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, opts)
            var sample = 1
            while (opts.outWidth / sample > 1200 || opts.outHeight / sample > 1200) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })?.asImageBitmap()
        }.getOrNull()
    }
    if (bitmap != null) {
        Column(
            Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp))
                .background(OrionColors.surface1)
                .border(.5.dp, Color.White.copy(alpha = .10f), RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onClick)
                .padding(6.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Image(bitmap, alt.ifBlank { file.name }, Modifier.fillMaxWidth().heightIn(max = 260.dp).clip(RoundedCornerShape(8.dp)), contentScale = ContentScale.Fit)
            if (alt.isNotBlank()) Text(alt, style = OrionType.secondary.copy(fontSize = 11.5.sp), modifier = Modifier.padding(horizontal = 4.dp))
        }
    }
}

@Composable
internal fun MarkdownCodeWell(language: String, code: String, onCopy: () -> Unit) {
    var copied by remember { mutableStateOf(false) }
    LaunchedEffect(copied) {
        if (copied) { delay(1500); copied = false }
    }
    Column(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(14.dp))
            .background(Color(0xFF14151A))
            .border(.5.dp, Color.White.copy(alpha = .10f), RoundedCornerShape(14.dp)),
    ) {
        Row(
            Modifier.fillMaxWidth().background(Color(0xFF1C1D24)).padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(language.ifBlank { "code" }.lowercase(), Modifier.weight(1f),
                style = OrionType.code.copy(fontSize = 11.5.sp, color = OrionColors.secondaryLabel))
            Row(
                Modifier.clip(OrionShapes.pill).clickable(role = Role.Button) { onCopy(); copied = true }
                    .semantics { contentDescription = "Copy code" }
                    .padding(horizontal = 6.dp, vertical = 2.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Icon(if (copied) OrionIcons.Check else OrionIcons.Copy, null, Modifier.size(13.dp),
                    tint = if (copied) OrionColors.finished else OrionColors.secondaryLabel)
                Text(if (copied) "Copied" else "Copy", style = OrionType.secondary.copy(fontSize = 11.5.sp),
                    color = if (copied) OrionColors.finished else OrionColors.secondaryLabel)
            }
        }
        Box(Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()).padding(12.dp)) {
            Text(code, style = OrionType.code.copy(fontSize = 13.sp, lineHeight = 19.sp, color = Color(0xFFE5E7EB)))
        }
    }
}
