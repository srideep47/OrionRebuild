package com.legion.orion.rebuild

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.viewModels
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.ui.graphics.Color
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.legion.orion.rebuild.ui.Workspace
import com.legion.orion.rebuild.ui.WorkspaceViewModel

class MainActivity : ComponentActivity() {
    private val workspace by viewModels<WorkspaceViewModel>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MaterialTheme(colorScheme = OrionColors) {
                Workspace(workspace.state.collectAsStateWithLifecycle().value, workspace)
            }
        }
    }
}

private val OrionColors = darkColorScheme(
    primary = Color(0xff8af0cd),
    onPrimary = Color(0xff092c25),
    primaryContainer = Color(0xff184237),
    onPrimaryContainer = Color(0xffbcf4df),
    secondary = Color(0xffa8becb),
    secondaryContainer = Color(0xff22343f),
    onSecondaryContainer = Color(0xffe2edf4),
    background = Color(0xff0b1016),
    surface = Color(0xff10151d),
    surfaceContainer = Color(0xff151d27),
    surfaceVariant = Color(0xff1a2430),
    onSurface = Color(0xffe1e9f2),
    onSurfaceVariant = Color(0xffa9b8c6),
    outline = Color(0xff465665),
)
