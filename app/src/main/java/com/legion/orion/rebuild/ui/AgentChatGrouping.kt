package com.legion.orion.rebuild.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.ui.theme.*
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.io.File

internal sealed interface ChatDisplayBlock {
    val key: String
}

internal data class SingleDisplayBlock(val item: ChatItem) : ChatDisplayBlock {
    override val key: String get() = item.key
}

internal data class ActivityGroupBlock(
    override val key: String,
    val items: List<ChatItem>,
    val active: Boolean,
) : ChatDisplayBlock

private val TOOL_IMAGE_REGEX = Regex(
    "(?:[A-Za-z0-9._~/-]+)\\.(?:png|jpg|jpeg|webp)\\b",
    RegexOption.IGNORE_CASE,
)
private val TOOL_IMAGE_EXTENSIONS = setOf("png", "jpg", "jpeg", "webp")

internal fun extractToolImageTargets(items: List<ChatItem>): List<String> {
    val out = LinkedHashSet<String>()
    items.forEach { item ->
        val tool = item as? ToolItem ?: return@forEach
        tool.files.forEach { file ->
            val path = file.path
            if (path.substringAfterLast('.').lowercase() in TOOL_IMAGE_EXTENSIONS) out.add(path)
        }
        for (source in sequenceOf(tool.detail, tool.output)) {
            TOOL_IMAGE_REGEX.findAll(source).forEach { m ->
                val v = m.value.trim()
                if (v.isNotBlank()) out.add(v)
            }
        }
    }
    return out.toList()
}

private fun isIntermediateActivity(item: ChatItem): Boolean = when (item) {
    is AgentText -> item.thought
    is ToolItem, is PlanItem -> true
    is PermissionItem -> item.chosen != null
    else -> false
}

/**
 * Encloses consecutive intermediate reasoning, tool executions, plans, and settled approvals
 * into compact collapsible [ActivityGroupBlock] timelines so long agent runs stay clean and readable
 * like ChatGPT, Claude Code, and ZCode.
 */
internal fun buildChatDisplayBlocks(
    items: List<ChatItem>,
    working: Boolean,
    activateTrailing: Boolean = working,
): List<ChatDisplayBlock> {
    if (items.isEmpty()) return emptyList()
    val result = ArrayList<ChatDisplayBlock>(items.size)
    val buffer = ArrayList<ChatItem>()

    fun flush(isLastSlice: Boolean) {
        if (buffer.isEmpty()) return
        val groupActive = isLastSlice && activateTrailing
        val hasPlanOnly = buffer.size == 1 && buffer[0] is PlanItem
        val hasToolOrMulti = buffer.size >= 2 || buffer.any { it is ToolItem }
        if (hasPlanOnly && !working) {
            result.add(SingleDisplayBlock(buffer[0]))
        } else if (hasToolOrMulti || buffer.any { it is AgentText && it.thought } || buffer.any { it is PermissionItem }) {
            result.add(
                ActivityGroupBlock(
                    key = "activity-${buffer.first().key}",
                    items = buffer.toList(),
                    active = groupActive,
                ),
            )
        } else {
            buffer.forEach { result.add(SingleDisplayBlock(it)) }
        }
        buffer.clear()
    }

    items.forEachIndexed { index, item ->
        if (isIntermediateActivity(item)) {
            buffer.add(item)
        } else {
            flush(isLastSlice = false)
            result.add(SingleDisplayBlock(item))
        }
        if (index == items.lastIndex) {
            flush(isLastSlice = true)
        }
    }
    return result
}

private val shellWrapper = Regex("^(?:/usr)?(?:/bin/)?(?:ba|z)?sh -l?c (['\"])([\\s\\S]*)\\1$")

private val shellStart = Regex("^(?:/usr)?(?:/bin/)?(?:ba|z)?sh -l?c ['\"]")

/** What a command does, on one line. For labels only: anything the owner approves shows the exact command. */
internal fun commandLabel(raw: String): String {
    val script = shellWrapper.find(raw.trim())?.groupValues?.get(2)
        // Longer scripts mix quotes. Their first line still says what they do.
        ?: raw.takeIf { '\n' in it }?.let { shellStart.replaceFirst(it, "") } ?: return raw
    val lines = script.lines().map(String::trim).filter(String::isNotEmpty)
    return lines.firstOrNull { !it.startsWith("set -") } ?: lines.firstOrNull() ?: raw
}

internal fun summarizeActivityGroup(items: List<ChatItem>, active: Boolean, stoppedReason: String?): String {
    val tools = items.filterIsInstance<ToolItem>()
    val thoughtCount = items.count { it is AgentText && it.thought }
    val edits = tools.count { it.kind == "edit" || it.added > 0 || it.removed > 0 }
    val added = tools.sumOf { it.added }
    val removed = tools.sumOf { it.removed }
    val runningTool = tools.lastOrNull { it.status != "completed" && it.status != "failed" }

    if (active) {
        val currentLabel = when {
            runningTool != null -> commandLabel(runningTool.title).ifBlank { "Running tool" }
            items.lastOrNull() is AgentText -> "Thinking…"
            else -> "Working…"
        }
        val steps = tools.size + thoughtCount
        return if (steps > 1) "$currentLabel · $steps steps" else currentLabel
    }

    val parts = ArrayList<String>(4)
    if (stoppedReason == "stopped") parts.add("Stopped")
    else if (stoppedReason == "error") parts.add("Interrupted")
    fun count(verb: String, kinds: Set<String>, one: String, many: String = one + "s") {
        val n = tools.count { it.kind in kinds && it.kind != "edit" && it.added == 0 && it.removed == 0 }
        if (n > 0) parts.add("$verb $n ${if (n == 1) one else many}")
    }
    if (edits > 0) parts.add("Edited $edits ${if (edits == 1) "file" else "files"}")
    count("Read", setOf("read"), "file")
    count("Ran", setOf("execute"), "command")
    count("Searched", setOf("search", "fetch"), "time")
    // One step in Orion says what it was. That is shorter than a count and tells more.
    val controls = tools.filter { it.kind == "control" }
    if (controls.size == 1) parts.add(controls[0].title.let { if (it.length > 60) it.take(60) + "…" else it }) else if (controls.size > 1) parts.add("${controls.size} steps in Orion")
    val named = setOf("read", "execute", "search", "fetch", "control")
    val other = tools.count { it.kind !in named && it.kind != "edit" && it.added == 0 && it.removed == 0 }
    if (other > 0) parts.add("Used $other ${if (other == 1) "tool" else "tools"}")
    if (tools.isEmpty() && thoughtCount > 0) parts.add("Thought it through")
    if (added > 0 || removed > 0) parts.add("+$added −$removed")
    return parts.joinToString(" · ").ifEmpty { "${items.size} steps" }
}

@Composable
internal fun ActivityGroupCard(
    group: ActivityGroupBlock,
    activeTurnStartedAtMs: Long?,
    stoppedReason: String?,
    canOpenFiles: Boolean,
    showInlineDiffs: Boolean,
    resolveFile: (String) -> File?,
    onOpenFile: (String) -> Unit,
    onOpenImage: (File) -> Unit,
    onOpenGit: () -> Unit,
    onCopy: (String) -> Unit,
    renderToolRow: @Composable (ToolItem) -> Unit,
    renderThoughtRow: @Composable (AgentText, Boolean) -> Unit,
    renderPlanRow: @Composable (PlanItem) -> Unit,
    renderApprovalRow: @Composable (PermissionItem) -> Unit,
) {
    // One quiet line in the conversation. Every step is a tap away, in its own sheet.
    var open by rememberSaveable(group.key) { mutableStateOf(false) }
    var elapsedSec by remember(group.active, activeTurnStartedAtMs) { mutableLongStateOf(0L) }

    LaunchedEffect(group.active, activeTurnStartedAtMs) {
        if (group.active && activeTurnStartedAtMs != null) {
            while (true) {
                elapsedSec = ((System.currentTimeMillis() - activeTurnStartedAtMs) / 1000L).coerceAtLeast(0L)
                delay(1000L)
            }
        }
    }

    val summary = remember(group.items, group.active, stoppedReason) {
        summarizeActivityGroup(group.items, group.active, stoppedReason)
    }
    val tools = remember(group.items) { group.items.filterIsInstance<ToolItem>() }
    val latestResolver by rememberUpdatedState(resolveFile)
    var resolvedImages by remember(group.key) { mutableStateOf(emptyList<Pair<String, File>>()) }
    LaunchedEffect(group.key, tools) {
        resolvedImages = withContext(Dispatchers.IO) {
            extractToolImageTargets(tools).asSequence().mapNotNull { target ->
                latestResolver(target)?.takeIf { it.isFile }?.let { target to it }
            }.distinctBy { (_, file) -> file.absolutePath }.take(6).toList()
        }
    }
    val failed = !group.active && (stoppedReason == "error" || tools.lastOrNull()?.status == "failed")
    if (open) OrionSheet(if (group.active) "Working" else "Steps", { open = false },
        subtitle = if (group.active && elapsedSec > 0) "${elapsedSec}s" else null) {
        LazyColumn(Modifier.weight(1f, fill = false), contentPadding = PaddingValues(bottom = 8.dp)) {
            itemsIndexed(group.items, key = { _, step -> step.key }) { index, step ->
                // A thin line joins the steps, so the order reads at a glance.
                Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min)) {
                    Column(Modifier.width(24.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
                        Spacer(Modifier.width(1.dp).height(16.dp).background(if (index == 0) Color.Transparent else OrionColors.surface3))
                        Box(Modifier.size(8.dp).background(when {
                            step is ToolItem && step.status == "failed" -> OrionColors.failed
                            group.active && index == group.items.lastIndex -> OrionColors.accent
                            else -> OrionColors.surface4
                        }, CircleShape))
                        Spacer(Modifier.width(1.dp).weight(1f).background(if (index == group.items.lastIndex) Color.Transparent else OrionColors.surface3))
                    }
                    Box(Modifier.weight(1f).padding(start = 6.dp, bottom = 6.dp)) {
                        when (step) {
                            is AgentText -> renderThoughtRow(step, group.active && index == group.items.lastIndex)
                            is ToolItem -> renderToolRow(step)
                            is PlanItem -> renderPlanRow(step)
                            is PermissionItem -> renderApprovalRow(step)
                            else -> Unit
                        }
                    }
                }
            }
        }
    }

    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Row(Modifier.clip(OrionShapes.control).clickable(role = Role.Button, onClickLabel = "Show steps") { open = true }
            .heightIn(min = 44.dp).padding(horizontal = 4.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            if (group.active) ThinkingDots()
            Text(summary, Modifier.weight(1f, fill = false), style = OrionType.body.copy(fontSize = 15.sp, lineHeight = 20.sp),
                color = if (failed) OrionColors.failedText else OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
            if (group.active && elapsedSec > 2) Text("${elapsedSec}s", style = OrionType.secondary)
            Icon(OrionIcons.ChevronRight, null, Modifier.size(12.dp), tint = OrionColors.secondaryLabel)
        }

        // Auto-surface any images/screenshots captured during this run outside the collapsed group
        if (resolvedImages.isNotEmpty()) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                resolvedImages.forEach { (target, file) ->
                    ToolCapturedImageTile(file, onClick = { onOpenImage(file) }, onOpenFile = { onOpenFile(target) })
                }
            }
        }
    }
}

@Composable
private fun ToolCapturedImageTile(
    file: File,
    onClick: () -> Unit,
    onOpenFile: () -> Unit,
) {
    val thumb = rememberChatImage(file, 520)
    Column(
        Modifier
            .widthIn(min = 120.dp, max = 210.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(OrionColors.surface1)
            .border(0.5.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(12.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .padding(6.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        if (thumb != null) {
            Image(
                bitmap = thumb,
                contentDescription = file.name,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(112.dp)
                    .clip(RoundedCornerShape(8.dp)),
                contentScale = ContentScale.Crop,
            )
        }
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                file.name,
                Modifier.weight(1f),
                style = OrionType.code.copy(fontSize = 10.5.sp, color = OrionColors.label),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                "View",
                style = OrionType.secondary.copy(fontSize = 10.5.sp, color = OrionColors.accentText),
                modifier = Modifier.clickable(onClick = onOpenFile),
            )
        }
    }
}
