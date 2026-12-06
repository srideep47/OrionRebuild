package com.legion.orion.rebuild.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Stable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp

enum class OrionKeyTool { Agent, Terminal, Editor }

data class OrionKeyStroke(val key: String, val ctrl: Boolean = false, val alt: Boolean = false)

/** Share this with the terminal so typing a key using the IME also consumes sticky modifiers. */
@Stable
class OrionKeyModifiers {
    var ctrl by mutableStateOf(false)
        private set
    var alt by mutableStateOf(false)
        private set

    fun toggleCtrl() { ctrl = !ctrl }
    fun toggleAlt() { alt = !alt }
    fun consume(key: String): OrionKeyStroke {
        val result = OrionKeyStroke(key, ctrl, alt)
        ctrl = false
        alt = false
        return result
    }
}

private data class ToolKey(val label: String, val key: String = label, val description: String = key)

private val terminalKeys = listOf(
    ToolKey("Esc", "Escape"), ToolKey("Tab"), ToolKey("Ctrl"), ToolKey("Alt"),
    ToolKey("↑", "ArrowUp", "Up"), ToolKey("↓", "ArrowDown", "Down"),
    ToolKey("←", "ArrowLeft", "Left"), ToolKey("→", "ArrowRight", "Right"),
    ToolKey("|"), ToolKey("~"),
)
private val editorKeys = listOf(
    ToolKey("Tab", description = "Indent"), ToolKey("Undo"), ToolKey("("), ToolKey(")"),
    ToolKey(":"), ToolKey("="), ToolKey("\""), ToolKey("←", "ArrowLeft", "Cursor left"),
    ToolKey("→", "ArrowRight", "Cursor right"),
)

@Composable
fun KeyBar(
    tool: OrionKeyTool,
    windowTitle: String,
    onSwitchWindow: () -> Unit,
    onHide: () -> Unit,
    onKey: (OrionKeyStroke) -> Unit,
    modifier: Modifier = Modifier,
    returnTitle: String? = null,
    onReturn: () -> Unit = {},
    suggestions: List<String> = emptyList(),
    windowIcon: (@Composable () -> Unit)? = null,
    modifiers: OrionKeyModifiers = remember(windowTitle, tool) { OrionKeyModifiers() },
) {
    Column(modifier.fillMaxWidth().background(OrionColors.surface1)) {
        Spacer(Modifier.fillMaxWidth().height(.5.dp).background(OrionColors.separator))
        if (tool == OrionKeyTool.Editor) {
            Row(
                Modifier.fillMaxWidth().horizontalScroll(rememberScrollState())
                    .padding(start = 6.dp, top = 5.dp, end = 6.dp, bottom = 7.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                NavigationKeys(windowTitle, windowIcon, returnTitle, onReturn, onSwitchWindow, 42.dp)
                for (key in editorKeys) {
                    KeyButton(
                        key.label, key.description, { onKey(OrionKeyStroke(key.key)) },
                        icon = if (key.key == "Undo") OrionIcons.Return else null,
                        mono = key.key != "Tab",
                    )
                }
                HideKey(onHide, 42.dp)
            }
        } else {
            val height = if (tool == OrionKeyTool.Agent) 40.dp else 34.dp
            Row(
                Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp,
                    top = if (tool == OrionKeyTool.Agent) 4.dp else 1.dp,
                    bottom = if (tool == OrionKeyTool.Agent) 4.dp else 0.dp),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Row(
                    Modifier.weight(1f).horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    NavigationKeys(windowTitle, windowIcon, returnTitle, onReturn, onSwitchWindow, height)
                    if (tool == OrionKeyTool.Agent) {
                        KeyButton("@", "Mention a file", { onKey(OrionKeyStroke("@")) }, visualHeight = height)
                        KeyButton("/", "Slash command", { onKey(OrionKeyStroke("/")) }, visualHeight = height)
                        KeyButton("Attach", "Attach", { onKey(OrionKeyStroke("Attach")) }, icon = OrionIcons.Attach, visualHeight = height)
                    } else {
                        suggestions.forEach { text ->
                            KeyButton(text, "Use suggestion $text", { onKey(modifiers.consume(text)) },
                                mono = true, visualHeight = height)
                        }
                    }
                }
                if (tool == OrionKeyTool.Terminal) {
                    KeyButton("Enter", "Enter", { onKey(modifiers.consume("Enter")) }, visualHeight = height)
                }
                HideKey(onHide, height)
            }
            if (tool == OrionKeyTool.Terminal) {
                BoxWithConstraints(Modifier.fillMaxWidth().padding(start = 6.dp, end = 6.dp, bottom = 7.dp)) {
                    // All ten keys fit on wide layouts. Narrow screens can scroll the key row.
                    val cellWidth = ((maxWidth - 4.dp * (terminalKeys.size - 1)) / terminalKeys.size).coerceAtLeast(44.dp)
                    Row(Modifier.horizontalScroll(rememberScrollState()), horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                        for (key in terminalKeys) {
                            val toggled = when (key.key) {
                                "Ctrl" -> modifiers.ctrl
                                "Alt" -> modifiers.alt
                                else -> null
                            }
                            KeyButton(key.label, key.description, {
                                when (key.key) {
                                    "Ctrl" -> modifiers.toggleCtrl()
                                    "Alt" -> modifiers.toggleAlt()
                                    else -> onKey(modifiers.consume(key.key))
                                }
                            }, capWidth = cellWidth, toggled = toggled)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun NavigationKeys(
    windowTitle: String,
    windowIcon: (@Composable () -> Unit)?,
    returnTitle: String?,
    onReturn: () -> Unit,
    onSwitchWindow: () -> Unit,
    height: Dp,
) {
    if (returnTitle != null) {
        KeyButton(returnTitle, "Return to $returnTitle", onReturn, color = OrionColors.accentText,
            visualHeight = height, leading = { Icon(OrionIcons.ReturnKey, null, Modifier.size(16.dp), tint = OrionColors.accentText) })
    }
    KeyButton(windowTitle, "Switch window, $windowTitle", onSwitchWindow, leading = windowIcon, visualHeight = height)
}

@Composable
private fun HideKey(onHide: () -> Unit, height: Dp) {
    KeyButton("Hide keyboard", "Hide keyboard", onHide, icon = OrionIcons.ChevronDown, visualHeight = height)
}

@Composable
private fun KeyButton(
    label: String,
    description: String,
    onClick: () -> Unit,
    capWidth: Dp? = null,
    icon: ImageVector? = null,
    leading: (@Composable () -> Unit)? = null,
    color: Color = OrionColors.label,
    mono: Boolean = false,
    visualHeight: Dp = 42.dp,
    toggled: Boolean? = null,
) {
    val ink = if (toggled == true) OrionColors.bg else color
    val round = when (visualHeight) {
        40.dp -> 12.dp
        34.dp -> 10.dp
        else -> 9.dp
    }
    // Keep the visible key cap smaller than the finger target, as in the IME references.
    Box(
        Modifier.widthIn(min = 44.dp).heightIn(min = 44.dp)
            .clickable(role = if (toggled == null) Role.Button else Role.Checkbox, onClick = onClick)
            .semantics {
                contentDescription = description
                if (toggled != null) toggleableState = ToggleableState(toggled)
            },
        contentAlignment = Alignment.Center,
    ) {
        Row(
            Modifier.height(visualHeight)
                .then(if (capWidth != null) Modifier.width(capWidth) else Modifier.widthIn(min = 44.dp))
                .background(if (toggled == true) OrionColors.label else OrionColors.surface3, RoundedCornerShape(round))
                .padding(horizontal = if (leading != null || label.length > 4 && icon == null) 10.dp else 4.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            leading?.invoke()
            if (icon != null) {
                Icon(icon, null, Modifier.size(18.dp), tint = ink)
            } else {
                Text(
                    label, Modifier.widthIn(max = 154.dp),
                    style = if (mono) OrionType.code.copy(fontWeight = FontWeight.Medium, fontSize = if (visualHeight == 34.dp) 12.5.sp else 15.sp)
                    else OrionType.body.copy(fontWeight = FontWeight.SemiBold, fontSize = when {
                        visualHeight != 40.dp -> 13.sp
                        label == "@" || label == "/" -> 15.sp
                        else -> 14.sp
                    }),
                    color = ink, maxLines = 1, overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}
