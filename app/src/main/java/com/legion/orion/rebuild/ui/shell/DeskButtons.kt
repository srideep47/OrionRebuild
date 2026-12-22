package com.legion.orion.rebuild.ui.shell

import android.view.View
import android.view.ViewGroup
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.semantics.*
import androidx.compose.ui.geometry.Rect

internal data class DeskButton(val id: Int, val label: String, val bounds: Rect, val invoke: () -> Boolean)

/** Traverse only Orion's tagged desktop in the current activity. Never target the Live
 * overlay, another Android app, a password field, a WebView DOM or an approval sheet. */
internal fun deskButtons(root: View): List<DeskButton> {
    val out = mutableListOf<DeskButton>()
    var budget = 1200
    fun scan(node: SemanticsNode, onDesk: Boolean) {
        if (--budget < 0 || out.size >= 80) return
        val c = node.config
        if (c.contains(SemanticsProperties.Password) || c.contains(SemanticsProperties.InvisibleToUser)) return
        val inside = onDesk || c.getOrNull(SemanticsProperties.TestTag) == "orion-desktop"
        val click = c.getOrNull(SemanticsActions.OnClick)
        val action = click?.action
        if (inside && action != null && !c.contains(SemanticsProperties.Disabled) &&
            !c.contains(SemanticsProperties.EditableText)) {
            val label = (c.getOrNull(SemanticsProperties.ContentDescription)?.firstOrNull()
                ?: c.getOrNull(SemanticsProperties.Text)?.firstOrNull()?.text ?: click.label).orEmpty().trim()
            val bounds = node.boundsInWindow
            if (label.length in 1..72 && label.none { it.isISOControl() } &&
                !bounds.isEmpty && bounds.center.x in 0f..root.width.toFloat() && bounds.center.y in 0f..root.height.toFloat() &&
                !forbiddenControl.containsMatchIn(label)) {
                out += DeskButton(node.id, label, bounds, action)
            }
        }
        for (child in node.children) scan(child, inside)
    }
    fun visit(view: View) {
        if (!view.isShown || view.alpha == 0f) return
        if (view is RootForTest) scan(view.semanticsOwner.rootSemanticsNode, false)
        else if (view is ViewGroup) for (i in 0 until view.childCount) visit(view.getChildAt(i))
    }
    visit(root)
    return out
}

private val forbiddenControl = Regex(
    """(?i)\b(approve|allow|confirm|grant|permission|authorize|sign in|password|secret|token|credential|api key|delete|install|send|purchase|pay|accept|agree|yes|bypass|share|publish|push)\b"""
)
