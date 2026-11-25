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
    primary = Color(0xffffad8c),
    onPrimary = Color(0xff412017),
    primaryContainer = Color(0xff63342c),
    onPrimaryContainer = Color(0xffffdfd2),
    secondary = Color(0xffd9bcdb),
    onSecondary = Color(0xff37263a),
    secondaryContainer = Color(0xff443048),
    onSecondaryContainer = Color(0xfff1dbf0),
    background = Color(0xff17101a),
    surface = Color(0xff211721),
    surfaceContainerLow = Color(0xff271b28),
    surfaceContainer = Color(0xff2c202e),
    surfaceContainerHigh = Color(0xff362737),
    surfaceContainerHighest = Color(0xff403044),
    surfaceVariant = Color(0xff3c2b3f),
    onSurface = Color(0xfff5eaf3),
    onSurfaceVariant = Color(0xffd2becf),
    outline = Color(0xff978295),
    outlineVariant = Color(0xff533d53),
)
