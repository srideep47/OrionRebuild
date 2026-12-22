package com.legion.orion.rebuild.ui.theme

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.TextUnit
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import kotlin.math.roundToInt

enum class TileSize(val side: Dp, val corner: Dp, val typeSize: TextUnit) {
    Mini(16.dp, 4.dp, 9.sp),
    KeyBar(20.dp, 6.dp, 10.sp),
    Overview(22.dp, 6.dp, 10.sp),
    Shelf(24.dp, 7.dp, 12.sp),
    Project(44.dp, 12.dp, 20.sp),
    Dock(54.dp, 15.dp, 15.sp),
    Launcher(58.dp, 15.dp, 17.sp),
    Home(62.dp, 17.dp, 24.sp),
}

@Composable
fun ProjectTile(
    monogram: String,
    color: Color,
    modifier: Modifier = Modifier,
    size: TileSize = TileSize.Shelf,
    textColor: Color = Color.Black,
    badge: Color? = null,
    badgeDescription: String? = null,
) {
    Box(
        modifier.size(size.side).background(color, RoundedCornerShape(size.corner)),
        contentAlignment = Alignment.Center,
    ) {
        Text(monogram, color = textColor, style = OrionType.body.copy(
            fontSize = size.typeSize, lineHeight = TextUnit.Unspecified, fontWeight = FontWeight.Bold,
        ), maxLines = 1)
        if (badge != null) {
            val circle = OrionShapes.pill
            Box(Modifier.align(Alignment.TopEnd).offset(x = 3.dp, y = (-3).dp)
                .size(14.dp).background(badge, circle).border(2.dp, OrionColors.surface1, circle)
                .semantics { badgeDescription?.let { contentDescription = it } })
        }
    }
}

enum class PillStyle { Primary, Neutral, Tinted, Destructive, Plain, Success, Attention }

@Composable
fun PillButton(
    label: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    style: PillStyle = PillStyle.Neutral,
    enabled: Boolean = true,
    leading: (@Composable () -> Unit)? = null,
) {
    val (fill, ink) = when (style) {
        PillStyle.Primary -> OrionColors.accentFill to OrionColors.onAccent
        PillStyle.Neutral -> OrionColors.surface3 to OrionColors.label
        PillStyle.Tinted -> OrionColors.accentTint to OrionColors.accentText
        PillStyle.Destructive -> OrionColors.surface3 to OrionColors.failedText
        PillStyle.Plain -> Color.Transparent to OrionColors.accentText
        PillStyle.Success -> OrionColors.finished.copy(alpha = .2f) to OrionColors.finished
        PillStyle.Attention -> OrionColors.needsYou.copy(alpha = .2f) to OrionColors.needsYouText
    }
    val shape = OrionShapes.control
    val background by animateColorAsState(if (enabled) fill else OrionColors.surface2, OrionMotion.move(145), label = "Button fill")
    val foreground by animateColorAsState(if (enabled) ink else OrionColors.secondaryLabel, OrionMotion.move(145), label = "Button label")
    Box(
        modifier.heightIn(min = 44.dp).clip(shape)
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.background(background, shape)
                .heightIn(min = 36.dp).padding(horizontal = 12.dp, vertical = 5.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            Text(label, style = OrionType.body.copy(fontSize = 14.sp, fontWeight = FontWeight.SemiBold),
                color = foreground)
        }
    }
}

@Composable
fun SegmentedControl(
    options: List<String>,
    selected: Int,
    onSelect: (Int) -> Unit,
    modifier: Modifier = Modifier,
    trackColor: Color = OrionColors.segmentTrack,
    selectedColor: Color = OrionColors.segmentSelected,
    segmentHeight: Dp = 28.dp,
) {
    val normalizedTrack = if (trackColor == OrionColors.surface1) OrionColors.segmentTrack else trackColor
    BoxWithConstraints(modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
        val verticalInset = ((44.dp - segmentHeight - 4.dp) / 2).coerceAtLeast(0.dp)
        Spacer(Modifier.matchParentSize().padding(vertical = verticalInset)
            .background(normalizedTrack, OrionShapes.control))
        if (selected in options.indices) {
            val index by animateFloatAsState(selected.toFloat(), OrionMotion.move(185), label = "Tab selection")
            val gap = 2.dp
            val width = ((maxWidth - gap * (options.size + 1)) / options.size).coerceAtLeast(0.dp)
            Spacer(
                Modifier.align(Alignment.CenterStart).offset {
                    IntOffset((gap.toPx() + (width + gap).toPx() * index).roundToInt(), 0)
                }.width(width).height(segmentHeight)
                    .background(selectedColor, OrionShapes.control),
            )
        }
        Row(Modifier.fillMaxWidth().selectableGroup().padding(horizontal = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            options.forEachIndexed { index, option ->
                val isSelected = selected == index
                Box(Modifier.weight(1f).heightIn(min = 44.dp)
                    .selectable(isSelected, role = Role.Tab, onClick = { onSelect(index) })
                    .padding(vertical = verticalInset + 2.dp)
                    .heightIn(min = segmentHeight).padding(horizontal = 4.dp),
                    contentAlignment = Alignment.Center) {
                    Text(option, color = if (isSelected) OrionColors.label else OrionColors.label.copy(alpha = 0.88f),
                        style = OrionType.body.copy(fontSize = 13.sp, fontWeight = if (isSelected) FontWeight.SemiBold else FontWeight.Medium),
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

@Composable
fun SectionHeader(label: String, modifier: Modifier = Modifier, trailing: (@Composable () -> Unit)? = null) {
    Row(modifier.fillMaxWidth().padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
        Text(label, Modifier.weight(1f), color = OrionColors.secondaryLabel, style = OrionType.rowTitle.copy(fontSize = 13.sp))
        trailing?.invoke()
    }
}

@Composable
fun ListCard(
    modifier: Modifier = Modifier,
    color: Color = OrionColors.surface1,
    content: @Composable ColumnScope.() -> Unit,
) {
    val shape = OrionShapes.card
    Column(
        modifier.fillMaxWidth().clip(shape).background(color),
        content = content,
    )
}

/** The leading symbol sits outside the inset separator as on the Settings screen. */
@Composable
fun OrionRow(
    title: String,
    modifier: Modifier = Modifier,
    value: String? = null,
    subtitle: String? = null,
    divider: Boolean = false,
    disclosure: Boolean = false,
    onClick: (() -> Unit)? = null,
    leading: (@Composable () -> Unit)? = null,
    trailing: (@Composable () -> Unit)? = null,
) {
    val action = if (onClick == null) Modifier else Modifier.clickable(role = Role.Button, onClick = onClick)
    Row(modifier.fillMaxWidth().then(action).padding(start = 12.dp, end = 14.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        leading?.invoke()
        Box(Modifier.weight(1f)) {
            Row(Modifier.heightIn(min = 48.dp).fillMaxWidth().padding(vertical = if (subtitle != null) 8.dp else 0.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(title, style = OrionType.body.copy(fontSize = 15.5.sp), color = OrionColors.label, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    if (subtitle != null) {
                        Text(subtitle, style = OrionType.secondary.copy(fontSize = 12.5.sp), maxLines = 2, overflow = TextOverflow.Ellipsis)
                    }
                }
                if (value != null) Text(value, style = OrionType.secondary.copy(fontSize = 14.5.sp), color = OrionColors.secondaryLabel, maxLines = 1, overflow = TextOverflow.Ellipsis)
                trailing?.invoke()
                if (disclosure) {
                    Icon(OrionIcons.ChevronRight, null, Modifier.size(13.dp), tint = OrionColors.secondaryLabel.copy(alpha = 0.65f))
                }
            }
            if (divider) Spacer(Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(.5.dp).background(OrionColors.separatorVibrant))
        }
    }
}
