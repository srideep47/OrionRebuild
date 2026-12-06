package com.legion.orion.rebuild.ui

import android.content.ClipData
import android.content.ClipboardManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.ui.theme.*

@Composable
internal fun PendingApprovalCard(
    item: PermissionItem,
    pendingCount: Int,
    compact: Boolean,
    modifier: Modifier = Modifier,
    choose: (String) -> Unit,
) {
    val context = LocalContext.current
    var showDetails by remember(item.key) { mutableStateOf(false) }
    var showMoreMenu by remember(item.key) { mutableStateOf(false) }
    var copiedDetails by remember(item.key) { mutableStateOf(false) }
    LaunchedEffect(copiedDetails) {
        if (copiedDetails) {
            kotlinx.coroutines.delay(1500)
            copiedDetails = false
        }
    }

    val ordered = remember(item.options) {
        item.options.sortedBy { option ->
            when (option.kind) {
                "allow_once" -> 0
                "reject_once" -> 1
                "allow_always" -> 2
                else -> 3
            }
        }
    }
    val allowOnce = remember(ordered) {
        ordered.firstOrNull { it.kind == "allow_once" } ?: ordered.firstOrNull { !it.kind.startsWith("reject") }
    }
    val rejectOnce = remember(ordered) {
        ordered.firstOrNull { it.kind == "reject_once" } ?: ordered.firstOrNull { it.kind.startsWith("reject") }
    }
    val secondaryOptions = remember(ordered, allowOnce, rejectOnce) {
        ordered.filter { it.id != allowOnce?.id && it.id != rejectOnce?.id }
    }

    val previewText = remember(item.detail, item.title) {
        val raw = item.detail.ifBlank { item.title }
        raw.lines()
            .filterNot { it.startsWith("This command can access") }
            .joinToString("\n")
            .trim()
            .ifBlank { raw }
    }
    val scopeBadge = remember(item.title, item.detail) {
        val sample = "${item.title}\n${item.detail}"
        when {
            sample.contains("Bash", true) || sample.contains("Execute", true) ||
                sample.contains("Run in Orion", true) || sample.contains("command", true) -> "Shell"
            sample.contains("Write", true) || sample.contains("Edit", true) ||
                sample.contains("file", true) -> "File"
            else -> null
        }
    }

    val cardShape = RoundedCornerShape(16.dp)
    BoxWithConstraints(
        modifier
            .clip(cardShape)
            .background(OrionColors.surface1)
            .border(.8.dp, OrionColors.needsYou.copy(alpha = .42f), cardShape)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        val tightLayout = compact || maxWidth < 290.dp || LocalDensity.current.fontScale > 1.3f
        Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            // Header row: status dot + title + scope tag + queue counter + Details trigger
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(7.dp),
            ) {
                Box(Modifier.size(8.dp).background(OrionColors.needsYou, CircleShape))
                Text(
                    if (pendingCount == 1) "Approval needed" else "$pendingCount approvals pending",
                    style = OrionType.rowTitle.copy(fontSize = 13.5.sp, color = OrionColors.label),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (scopeBadge != null) {
                    Box(
                        Modifier.clip(OrionShapes.pill)
                            .background(OrionColors.needsYou.copy(alpha = .14f))
                            .padding(horizontal = 7.dp, vertical = 2.dp),
                    ) {
                        Text(
                            scopeBadge,
                            style = OrionType.rowTitle.copy(fontSize = 10.5.sp, color = OrionColors.needsYouText),
                            maxLines = 1,
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                if (tightLayout && secondaryOptions.isNotEmpty()) {
                    Box {
                        Box(
                            Modifier.size(32.dp).clip(CircleShape)
                                .background(OrionColors.surface2)
                                .clickable(role = Role.Button) { showMoreMenu = true }
                                .semantics { contentDescription = "More approval options" },
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(OrionIcons.More, contentDescription = null, modifier = Modifier.size(15.dp), tint = OrionColors.secondaryLabel)
                        }
                        if (showMoreMenu) OrionContextMenu(
                            secondaryOptions.map { option ->
                                OrionMenuAction(
                                    option.name.ifBlank { option.kind },
                                    { showMoreMenu = false; choose(option.id) },
                                    destructive = option.kind.startsWith("reject"),
                                )
                            },
                            onDismiss = { showMoreMenu = false },
                            compact = true,
                        )
                    }
                }
                Box(
                    Modifier.clip(OrionShapes.pill)
                        .background(OrionColors.surface2)
                        .clickable(role = Role.Button) { showDetails = true }
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                ) {
                    Text(
                        "Details",
                        style = OrionType.rowTitle.copy(fontSize = 11.5.sp, color = OrionColors.accentText),
                        maxLines = 1,
                    )
                }
            }

            // Command / request code preview well (tap to expand full details)
            if (!compact && previewText.isNotBlank()) {
                Box(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(10.dp))
                        .background(Color(0xFF0B0C10))
                        .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(10.dp))
                        .clickable(role = Role.Button) { showDetails = true }
                        .padding(horizontal = 10.dp, vertical = 8.dp),
                ) {
                    Text(
                        previewText,
                        style = OrionType.code.copy(fontSize = 12.sp, lineHeight = 17.sp, color = Color(0xFFE5E7EB)),
                        maxLines = 3,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }

            // Primary 2-button decision bar (always clean 1-line balanced actions)
            if (allowOnce != null || rejectOnce != null) {
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    if (rejectOnce != null) {
                        val fullReject = rejectOnce.name.ifBlank { "Deny" }
                        val shortReject = if (fullReject.length <= 16) fullReject else "Deny"
                        ApprovalDecisionButton(
                            label = shortReject,
                            accessibilityLabel = fullReject,
                            primary = false,
                            destructive = true,
                            onClick = { choose(rejectOnce.id) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (allowOnce != null) {
                        val fullAllow = allowOnce.name.ifBlank { "Allow once" }
                        val shortAllow = if (fullAllow.length <= 18) fullAllow else "Allow once"
                        ApprovalDecisionButton(
                            label = shortAllow,
                            accessibilityLabel = fullAllow,
                            primary = true,
                            destructive = false,
                            onClick = { choose(allowOnce.id) },
                            modifier = Modifier.weight(if (rejectOnce != null) 1.35f else 1f),
                        )
                    }
                }
            }

            // Session / always / follow-up choices stacked cleanly at full width (no cramped 2-column pills)
            if (!tightLayout && secondaryOptions.isNotEmpty()) {
                Column(
                    Modifier.fillMaxWidth()
                        .clip(RoundedCornerShape(11.dp))
                        .background(Color(0xFF121318))
                        .border(.5.dp, Color.White.copy(alpha = .07f), RoundedCornerShape(11.dp)),
                ) {
                    secondaryOptions.forEachIndexed { idx, option ->
                        val isReject = option.kind.startsWith("reject")
                        val label = option.name.ifBlank { option.kind }
                        val tint = if (isReject) OrionColors.failedText else OrionColors.accentText
                        Row(
                            Modifier.fillMaxWidth()
                                .heightIn(min = 38.dp)
                                .clickable(role = Role.Button) { choose(option.id) }
                                .padding(horizontal = 10.dp, vertical = 7.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Icon(
                                if (isReject) OrionIcons.CloseWindow else OrionIcons.Check,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = tint,
                            )
                            Text(
                                label,
                                modifier = Modifier.weight(1f),
                                style = OrionType.body.copy(
                                    fontSize = 12.5.sp,
                                    fontWeight = FontWeight.Medium,
                                    color = if (isReject) OrionColors.failedText.copy(alpha = .92f) else OrionColors.label,
                                ),
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Icon(
                                OrionIcons.Forward,
                                contentDescription = null,
                                modifier = Modifier.size(12.dp),
                                tint = OrionColors.secondaryLabel.copy(alpha = .65f),
                            )
                        }
                        if (idx < secondaryOptions.lastIndex) {
                            HorizontalDivider(thickness = .5.dp, color = OrionColors.separator)
                        }
                    }
                }
            }
        }
    }

    if (showDetails && LocalWindowActive.current) {
        OrionSheet("Approval details", { showDetails = false }) {
            BoxWithConstraints(Modifier.fillMaxWidth()) {
                SelectionContainer(
                    Modifier.fillMaxWidth().heightIn(max = maxHeight * .7f)
                        .clip(RoundedCornerShape(10.dp)).background(Color(0xFF0B0C10))
                        .border(.5.dp, Color.White.copy(alpha = .08f), RoundedCornerShape(10.dp))
                        .verticalScroll(rememberScrollState()).padding(12.dp),
                ) {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(item.title, style = OrionType.code.copy(color = OrionColors.label))
                        if (item.detail.isNotBlank() && item.detail != item.title) {
                            Text(item.detail, style = OrionType.code.copy(color = OrionColors.secondaryLabel))
                        }
                    }
                }
            }
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                PillButton(
                    if (copiedDetails) "Copied" else "Copy",
                    {
                        val full = listOf(item.title, item.detail).filter { it.isNotBlank() }.distinct().joinToString("\n\n")
                        context.getSystemService(ClipboardManager::class.java)
                            ?.setPrimaryClip(ClipData.newPlainText("Approval details", full))
                        copiedDetails = true
                    },
                    style = PillStyle.Neutral,
                )
                PillButton("Done", { showDetails = false }, style = PillStyle.Primary)
            }
        }
    }
}

@Composable
private fun ApprovalDecisionButton(
    label: String,
    accessibilityLabel: String,
    primary: Boolean,
    destructive: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val shape = RoundedCornerShape(11.dp)
    val bg = when {
        primary -> OrionColors.accentFill
        destructive -> Color(0xFF26272C)
        else -> OrionColors.surface2
    }
    val fg = when {
        primary -> Color.White
        destructive -> OrionColors.failedText
        else -> OrionColors.label
    }
    Row(
        modifier
            .height(40.dp)
            .clip(shape)
            .background(bg)
            .then(if (!primary) Modifier.border(.5.dp, Color.White.copy(alpha = .08f), shape) else Modifier)
            .clickable(role = Role.Button, onClick = onClick)
            .semantics { if (accessibilityLabel != label) contentDescription = accessibilityLabel }
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        if (primary) {
            Icon(OrionIcons.Check, contentDescription = null, modifier = Modifier.size(14.dp), tint = Color.White)
        }
        Text(
            label,
            style = OrionType.rowTitle.copy(fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, color = fg),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}
