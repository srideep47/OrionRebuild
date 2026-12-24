package com.legion.orion.rebuild.ui.shell

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.legion.orion.rebuild.shell.AssistantPlan
import com.legion.orion.rebuild.shell.PlanStep
import com.legion.orion.rebuild.ui.theme.*

internal const val CARRY_ON = "Carry on with the plan. Check what is already done first."

/** What Orion is seeing through: one line and how far it is, the steps behind a tap. */
@Composable
internal fun PlanCard(plan: AssistantPlan, working: Boolean, carryOn: (() -> Unit)?, forget: (() -> Unit)?, modifier: Modifier = Modifier) {
    var open by rememberSaveable { mutableStateOf(false) }
    val part by animateFloatAsState(plan.done / plan.steps.size.toFloat(), OrionMotion.move(), label = "Plan progress")
    Column(modifier.fillMaxWidth().clip(OrionShapes.card).background(OrionColors.surface2)
        .clickable(role = Role.Button, onClickLabel = if (open) "Hide steps" else "Show steps") { open = !open }) {
        Row(Modifier.fillMaxWidth().heightIn(min = 56.dp).padding(start = 14.dp, end = 10.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f)) {
                Text(plan.goal, style = OrionType.rowTitle.copy(fontSize = 15.sp), color = OrionColors.label, maxLines = if (open) 4 else 1, overflow = TextOverflow.Ellipsis)
                Text(when {
                    plan.finished -> "All ${plan.steps.size} steps done"
                    else -> "${plan.done} of ${plan.steps.size} · next: ${plan.steps[plan.next].text}"
                }, style = OrionType.secondary, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            if (!plan.finished && !working && carryOn != null) PillButton("Carry on", carryOn, style = PillStyle.Tinted)
        }
        val track = OrionColors.surface3
        val fill = OrionColors.accentFill
        Box(Modifier.fillMaxWidth().padding(horizontal = 14.dp).height(3.dp).drawBehind {
            val round = CornerRadius(size.height / 2)
            drawRoundRect(track, cornerRadius = round)
            drawRoundRect(fill, size = Size(size.width * part, size.height), cornerRadius = round)
        })
        AnimatedVisibility(open) {
            Column(Modifier.padding(start = 14.dp, end = 14.dp, top = 10.dp), verticalArrangement = Arrangement.spacedBy(9.dp)) {
                plan.steps.forEachIndexed { index, step ->
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Box(Modifier.padding(top = 1.dp).size(18.dp).clip(CircleShape).background(when (step.state) {
                            PlanStep.DONE -> OrionColors.finished
                            PlanStep.STARTED -> OrionColors.accentFill
                            else -> OrionColors.surface3
                        }), contentAlignment = Alignment.Center) {
                            if (step.state == PlanStep.DONE) Icon(OrionIcons.Check, "Done", Modifier.size(11.dp), tint = OrionColors.bg)
                            else Text("${index + 1}", style = OrionType.secondary.copy(fontSize = 10.sp), color = OrionColors.label)
                        }
                        Column(Modifier.weight(1f)) {
                            Text(step.text, style = OrionType.body.copy(fontSize = 14.sp), color = if (step.state == PlanStep.DONE) OrionColors.secondaryLabel else OrionColors.label)
                            if (step.note.isNotBlank()) Text(step.note, style = OrionType.secondary.copy(fontSize = 12.5.sp))
                        }
                    }
                }
                if (forget != null) PillButton(if (plan.finished) "Clear" else "Forget this plan", forget, style = PillStyle.Plain)
            }
        }
        Spacer(Modifier.height(10.dp))
    }
}
