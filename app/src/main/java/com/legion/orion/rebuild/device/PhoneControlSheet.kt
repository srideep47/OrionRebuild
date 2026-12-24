package com.legion.orion.rebuild.device

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.LifecycleResumeEffect
import com.legion.orion.rebuild.ui.theme.*

@Composable
internal fun rememberPhoneControlOn(): Boolean {
    val context = LocalContext.current
    var on by remember { mutableStateOf(OrionDeviceService.enabled(context)) }
    // Android's own page changes this, so look again when the owner comes back from it.
    LifecycleResumeEffect(Unit) { on = OrionDeviceService.enabled(context); onPauseOrDispose { } }
    return on
}

/** One place for everything about Orion using other apps: the switch, who may be used, and what it did. */
@Composable
internal fun PhoneControlSheet(phone: PhoneControl, on: Boolean, dismiss: () -> Unit) {
    val context = LocalContext.current
    OrionSheet("Use other apps", dismiss) {
        Column(Modifier.verticalScroll(rememberScrollState()).padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text("Ask Orion to do something in another app and it can open it, read the screen, press buttons and type. " +
                "It asks once per app and again before it sends, buys or deletes. Payment, password and permission screens stay closed to it.",
                style = OrionType.secondary)
            if (!on) {
                PillButton("Turn on in Android", { PhoneControl.openSettings(context) }, Modifier.fillMaxWidth(), style = PillStyle.Primary)
                Text("In Android's list, open Downloaded apps, choose Orion phone control and switch it on.", style = OrionType.secondary)
            } else {
                // A cleaner app or a crash can cut the connection while Android still shows the switch as on.
                if (OrionDeviceService.active == null) {
                    Text("It is on, but Android has not connected it. Turn it off and on again.", style = OrionType.secondary.copy(color = OrionColors.needsYouText))
                    PillButton("Open the switch", { PhoneControl.openSettings(context) }, Modifier.fillMaxWidth(), style = PillStyle.Primary)
                } else ListCard(color = OrionColors.surface2) {
                    OrionRow("Phone control", value = "On", disclosure = true, onClick = { PhoneControl.openSettings(context) })
                }
                if (phone.always.isNotEmpty()) {
                    SectionHeader("Always allowed")
                    ListCard(color = OrionColors.surface2) {
                        val apps = remember(phone.always) { phone.always.map { it to phone.label(it) }.sortedBy { it.second.lowercase() } }
                        apps.forEachIndexed { index, (id, name) ->
                            OrionRow(name, divider = index < apps.lastIndex, trailing = { PillButton("Remove", { phone.forget(id) }) })
                        }
                    }
                }
                SectionHeader("What Orion did")
                if (phone.steps.isEmpty()) Text("Nothing yet.", style = OrionType.secondary)
                else ListCard(color = OrionColors.surface2) {
                    phone.steps.take(12).forEachIndexed { index, step ->
                        OrionRow(step.what, subtitle = step.app, value = android.text.format.DateUtils.getRelativeTimeSpanString(step.at).toString(), divider = index < minOf(phone.steps.lastIndex, 11))
                    }
                }
            }
        }
    }
}
