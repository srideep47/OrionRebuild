package com.legion.orion.rebuild

import android.os.Bundle
import android.util.Log
import android.view.WindowManager
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.graphicsLayer
import com.legion.orion.rebuild.shell.*
import com.legion.orion.rebuild.ui.shell.ShellOverview
import com.legion.orion.rebuild.ui.theme.OrionColors
import com.legion.orion.rebuild.ui.theme.OrionTheme
import kotlinx.coroutines.delay

/** Profile the production grid in isolation. No agent, Linux, account or user project is opened. */
class OverviewBenchmarkActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        val texture = intent.getBooleanExtra("texture", false)
        val count = intent.getIntExtra("windows", 16).coerceIn(1, 64)
        val reuse = intent.getBooleanExtra("reuse", false)
        val retained = intent.getBooleanExtra("retained", false)
        val layout = listOf(WindowType.Agent, WindowType.Files, WindowType.Agent, WindowType.Preview,
            WindowType.Agent, WindowType.Agent, WindowType.Files, WindowType.Terminal)
        val fixture = ShellState(windows = List(count) { i ->
            val type = layout[i % layout.size]
            ShellWindow("fixture-$i", type, null, type.label + " " + i,
                ui = if (type == WindowType.Agent) mapOf("provider" to "Codex") else emptyMap())
        })
        setContent {
            OrionTheme {
                var shown by remember { mutableStateOf(false) }
                var warmed by remember { mutableStateOf(false) }
                LaunchedEffect(Unit) {
                    delay(700)
                    repeat(2) {
                        shown = true
                        delay(550)
                        warmed = true
                        shown = false
                        delay(550)
                    }
                    Log.i("OrionGridQA", "warm")
                    delay(1500)
                    repeat(10) {
                        shown = true
                        delay(400)
                        shown = false
                        delay(400)
                    }
                    Log.i("OrionGridQA", "done")
                }
                Box(Modifier.fillMaxSize().background(OrionColors.bg).statusBarsPadding()) {
                    if (retained || texture) {
                        Box(Modifier.graphicsLayer {
                            compositingStrategy = if (texture) CompositingStrategy.Offscreen else CompositingStrategy.Auto
                            translationX = if (shown) 0f else size.width + 1
                        }) {
                            ShellOverview(shell = fixture, projects = emptyList(), focusSearch = false,
                                open = {}, menu = {}, closeWindow = {}, closeMany = {}, launch = {},
                                done = {}, readJobLog = { "" })
                        }
                    } else if (shown || (reuse && warmed)) {
                        Box(Modifier.layout { measurable, constraints ->
                            val grid = measurable.measure(constraints)
                            layout(grid.width, grid.height) { if (shown) grid.place(0, 0) }
                        }) {
                            ShellOverview(shell = fixture, projects = emptyList(), focusSearch = false,
                                open = {}, menu = {}, closeWindow = {}, closeMany = {}, launch = {},
                                done = {}, readJobLog = { "" })
                        }
                    }
                }
            }
        }
    }
}
