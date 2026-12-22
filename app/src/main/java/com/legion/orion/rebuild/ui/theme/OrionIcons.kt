package com.legion.orion.rebuild.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/** Geometry from the Orion design canvas. Apply contextual tint at the point of use. */
object OrionIcons {
    val Dictate: ImageVector by lazy {
        glyph("Dictate") {
            stroke(box(9f, 3f, 6f, 12f, 3f), 1.9f, cap = StrokeCap.Round)
            stroke("M5 11a7 7 0 0 0 14 0M12 18v3", 1.9f, cap = StrokeCap.Round)
        }
    }

    val StopSession: ImageVector by lazy {
        glyph("StopSession") {
            fill(box(5f, 5f, 14f, 14f, 3f), OrionColors.failed)
        }
    }

    val Overview: ImageVector by lazy {
        glyph("Overview") {
            stroke(box(3.5f, 3.5f, 7f, 7f, 2f), 1.8f)
            stroke(box(13.5f, 3.5f, 7f, 7f, 2f), 1.8f)
            stroke(box(3.5f, 13.5f, 7f, 7f, 2f), 1.8f)
            stroke(box(13.5f, 13.5f, 7f, 7f, 2f), 1.8f)
        }
    }

    val Add: ImageVector by lazy {
        glyph("Add") {
            stroke("M12 5v14M5 12h14", 2f, cap = StrokeCap.Round)
        }
    }

    val Return: ImageVector by lazy {
        glyph("Return") {
            stroke("M9 14L4 9l5-5", 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke("M4 9h11a5 5 0 0 1 0 10h-3", 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Back: ImageVector by lazy {
        glyph("Back") {
            stroke("M15 5l-7 7 7 7", 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Reload: ImageVector by lazy {
        glyph("Reload") {
            stroke("M20 12a8 8 0 1 1-2.3-5.6", 1.8f, cap = StrokeCap.Round)
            stroke("M20 4v5h-5", 1.8f, cap = StrokeCap.Round)
        }
    }

    val Phone: ImageVector by lazy {
        glyph("Phone") {
            stroke(box(6f, 2.5f, 12f, 19f, 3f), 1.7f)
        }
    }

    val Play: ImageVector by lazy {
        glyph("Play") {
            fill("M7 4.5v15l12.5-7.5z")
        }
    }

    val Monitor: ImageVector by lazy {
        glyph("Monitor") {
            stroke(box(3f, 4f, 18f, 12f, 2f), 1.7f)
            stroke("M8 20h8M12 16v4", 1.7f)
        }
    }

    val Cube: ImageVector by lazy {
        glyph("Cube") {
            stroke("M12 3l8 4.5v9L12 21l-8-4.5v-9zM4 7.5l8 4.5 8-4.5M12 12v9",
                1.7f, join = StrokeJoin.Round)
        }
    }

    val Pointer: ImageVector by lazy {
        glyph("Pointer", 18f, 22f) {
            fill("M2 2l13 11h-7l-4 6z")
            stroke("M2 2l13 11h-7l-4 6z", 1.2f, join = StrokeJoin.Round, color = Color.Black)
        }
    }

    val Search: ImageVector by lazy {
        glyph("Search") {
            stroke(circle(11f, 11f, 7f), 2f, cap = StrokeCap.Round)
            stroke("M20 20l-3.5-3.5", 2f, cap = StrokeCap.Round)
        }
    }

    val More: ImageVector by lazy {
        glyph("More") {
            fill(circle(5f, 12f, 1.8f))
            fill(circle(12f, 12f, 1.8f))
            fill(circle(19f, 12f, 1.8f))
        }
    }

    val Check: ImageVector by lazy {
        glyph("Check") {
            stroke("M5 12.5l4.5 4.5L19 7.5", 3.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Share: ImageVector by lazy {
        glyph("Share") {
            stroke("M12 15V3M7 8l5-5 5 5", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke("M5 12v7a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2v-7", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Files: ImageVector by lazy {
        glyph("Files") {
            stroke("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", 1.7f, join = StrokeJoin.Round)
        }
    }

    val Download: ImageVector by lazy {
        glyph("Download") {
            stroke("M12 3v12M7 10l5 5 5-5", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke("M4 19h16", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Delete: ImageVector by lazy {
        glyph("Delete") {
            stroke("M4 7h16M10 11v6M14 11v6M6 7l1 13h10l1-13M9 7V4h6v3", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val SelectFiles: ImageVector by lazy {
        glyph("SelectFiles") {
            stroke(circle(12f, 12f, 9f), 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke("M8 12.2l2.7 2.7L16 9.6", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Settings: ImageVector by lazy {
        glyph("Settings") {
            stroke(circle(12f, 12f, 3f), 1.8f, cap = StrokeCap.Round)
            stroke("M12 2v3M12 19v3M4.9 4.9l2.1 2.1M17 17l2.1 2.1M2 12h3M19 12h3M4.9 19.1L7 17M17 7l2.1-2.1", 1.8f, cap = StrokeCap.Round)
        }
    }

    val Browser: ImageVector by lazy {
        glyph("Browser") {
            stroke(circle(12f, 12f, 9f), 1.7f)
            stroke("M3 12h18M12 3c3 3.2 3 14.8 0 18M12 3c-3 3.2-3 14.8 0 18", 1.7f)
        }
    }

    val Git: ImageVector by lazy {
        glyph("Git") {
            stroke(circle(6f, 6f, 2.2f), 1.7f, cap = StrokeCap.Round)
            stroke(circle(6f, 18f, 2.2f), 1.7f, cap = StrokeCap.Round)
            stroke(circle(18f, 8f, 2.2f), 1.7f, cap = StrokeCap.Round)
            stroke("M6 8.2v7.6M18 10.2c0 4-6 3-10.5 6.2", 1.7f, cap = StrokeCap.Round)
        }
    }

    val Send: ImageVector by lazy {
        glyph("Send") {
            stroke("M12 19V5M6 11l6-6 6 6", 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Attach: ImageVector by lazy {
        glyph("Attach") {
            stroke("M21 11l-8.5 8.5a5 5 0 0 1-7-7L14 4a3.5 3.5 0 0 1 5 5l-8.5 8.5a2 2 0 0 1-3-3L15 7", 1.9f, cap = StrokeCap.Round)
        }
    }

    val ChevronDown: ImageVector by lazy {
        glyph("ChevronDown") {
            stroke("M6 9l6 6 6-6", 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val ChevronRight: ImageVector by lazy {
        glyph("ChevronRight") {
            stroke("M9 6l6 6-6 6", 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val ChevronUpDown: ImageVector by lazy {
        glyph("ChevronUpDown") {
            stroke("M7.5 9.5L12 5l4.5 4.5M7.5 14.5L12 19l4.5-4.5", 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Xmark: ImageVector by lazy {
        glyph("Xmark") {
            stroke("M6.5 6.5l11 11M17.5 6.5l-11 11", 2.0f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val ClearCircle: ImageVector by lazy {
        glyph("ClearCircle") {
            stroke(circle(12f, 12f, 9f), 1.8f)
            stroke("M9 9l6 6M15 9l-6 6", 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Camera: ImageVector by lazy {
        glyph("Camera") {
            stroke("M4 8.5a2 2 0 0 1 2-2h2.2l1.3-2h5l1.3 2H18a2 2 0 0 1 2 2v9a2 2 0 0 1-2 2H6a2 2 0 0 1-2-2z", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke(circle(12f, 13f, 3.2f), 1.8f)
        }
    }

    val Photo: ImageVector by lazy {
        glyph("Photo") {
            stroke(box(3.5f, 4.5f, 17f, 15f, 2.5f), 1.8f)
            fill(circle(8.5f, 9.5f, 1.4f))
            stroke("M4.5 17l4.8-4.8a1.2 1.2 0 0 1 1.7 0l2.2 2.2 2.3-2.3a1.2 1.2 0 0 1 1.7 0L19.5 15", 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Video: ImageVector by lazy {
        glyph("Video") {
            stroke(box(3f, 6.5f, 13f, 11f, 2.5f), 1.8f)
            stroke("M16 10l5-2.5v9L16 14z", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val AgentOrion: ImageVector by lazy {
        glyph("AgentOrion") {
            stroke(circle(12f, 12f, 8.5f), 1.8f)
            fill(circle(8.2f, 13.2f, 1.4f))
            fill(circle(12f, 12f, 1.5f))
            fill(circle(15.8f, 10.8f, 1.4f))
        }
    }

    val Editor: ImageVector by lazy {
        glyph("Editor") {
            stroke("M8 7l-5 5 5 5M16 7l5 5-5 5", 1.7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Terminal: ImageVector by lazy {
        glyph("Terminal") {
            stroke("M5 7l5 5-5 5M12 17h7", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Build: ImageVector by lazy {
        glyph("Build") {
            stroke("M12 3l8 4.5v9L12 21l-8-4.5v-9z", 1.7f, join = StrokeJoin.Round)
            stroke("M4 7.5l8 4.5 8-4.5M12 12v9", 1.7f, join = StrokeJoin.Round)
        }
    }

    val LinuxDesktop: ImageVector by lazy {
        glyph("LinuxDesktop") {
            stroke(box(3f, 4f, 18f, 13f, 2f), 1.7f)
            stroke("M8 21h8M12 17v4", 1.7f)
        }
    }

    val RemotePC: ImageVector by lazy {
        glyph("RemotePC") {
            stroke(box(3f, 5f, 18f, 6f, 2f), 1.7f, cap = StrokeCap.Round)
            stroke(box(3f, 13f, 18f, 6f, 2f), 1.7f, cap = StrokeCap.Round)
            fill(circle(7f, 8f, 0.8f))
            stroke(circle(7f, 8f, 0.8f), 1.7f, cap = StrokeCap.Round)
            fill(circle(7f, 16f, 0.8f))
            stroke(circle(7f, 16f, 0.8f), 1.7f, cap = StrokeCap.Round)
        }
    }

    val Recover: ImageVector by lazy {
        glyph("Recover") {
            stroke("M4 12a8 8 0 1 0 2.3-5.6", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke("M4 4v5h5", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val AllApps: ImageVector by lazy {
        glyph("AllApps") {
            stroke(box(4f, 4f, 6f, 6f, 1.8f), 1.8f)
            stroke(box(14f, 4f, 6f, 6f, 1.8f), 1.8f)
            stroke(box(4f, 14f, 6f, 6f, 1.8f), 1.8f)
            stroke(box(14f, 14f, 6f, 6f, 1.8f), 1.8f)
        }
    }

    val Appearance: ImageVector by lazy {
        glyph("Appearance") {
            stroke(circle(12f, 12f, 8f), 2f)
            fill("M12 4a8 8 0 0 0 0 16z")
            stroke("M12 4a8 8 0 0 0 0 16z", 2f)
        }
    }

    val Shelf: ImageVector by lazy {
        glyph("Shelf") {
            stroke(box(3f, 15f, 18f, 6f, 2f), 2f)
        }
    }

    val Keyboard: ImageVector by lazy {
        glyph("Keyboard") {
            stroke(box(2f, 6f, 20f, 12f, 2f), 2f)
            stroke("M6 10h.01M10 10h.01M14 10h.01M18 10h.01M7 14h10", 2f)
        }
    }

    val AgentTools: ImageVector by lazy {
        glyph("AgentTools") {
            fill("M12 3l1.8 5.2L19 10l-5.2 1.8L12 17l-1.8-5.2L5 10l5.2-1.8z")
        }
    }

    val Notifications: ImageVector by lazy {
        glyph("Notifications") {
            stroke("M6 8a6 6 0 0 1 12 0c0 7 3 8 3 8H3s3-1 3-8M10 20a2 2 0 0 0 4 0", 2f)
        }
    }

    val Battery: ImageVector by lazy {
        glyph("Battery") {
            stroke(box(3f, 7f, 16f, 10f, 2f), 2f)
            stroke("M21 11v2", 2f)
            fill(box(5f, 9f, 8f, 6f, 0f))
        }
    }

    val Activity: ImageVector by lazy {
        glyph("Activity") {
            stroke("M4 12h4l3-8 4 16 3-8h2", 2f)
        }
    }

    val VirtualMachine: ImageVector by lazy {
        glyph("VirtualMachine") {
            stroke(box(3f, 4f, 18f, 12f, 2f), 2f)
        }
    }

    val RemoteMachines: ImageVector by lazy {
        glyph("RemoteMachines") {
            stroke(box(3f, 5f, 18f, 6f, 2f), 2f)
            stroke(box(3f, 13f, 18f, 6f, 2f), 2f)
        }
    }

    val Update: ImageVector by lazy {
        glyph("Update") {
            stroke("M12 4v12M7 11l5 5 5-5M5 20h14", 2f, cap = StrokeCap.Round)
        }
    }

    val Backup: ImageVector by lazy {
        glyph("Backup") {
            stroke("M4 7h16v13H4zM9 4h6v3", 2f)
        }
    }

    val OpenWindow: ImageVector by lazy {
        glyph("OpenWindow") {
            stroke("M14 4h6v6M20 4l-8 8M18 14v5a1 1 0 0 1-1 1H5a1 1 0 0 1-1-1V7a1 1 0 0 1 1-1h5", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Split: ImageVector by lazy {
        glyph("Split") {
            stroke(box(3.5f, 4.5f, 17f, 15f, 3f), 1.8f)
            stroke("M3.5 12h17", 1.8f)
        }
    }

    val ReviewDiff: ImageVector by lazy {
        glyph("ReviewDiff") {
            stroke("M12 4v8M8 8h8M8 18h8", 1.8f, cap = StrokeCap.Round)
        }
    }

    val Pin: ImageVector by lazy {
        glyph("Pin") {
            stroke("M9 4h6l-1 6 4 3H6l4-3zM12 13v7", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val CloseWindow: ImageVector by lazy {
        glyph("CloseWindow") {
            stroke(box(3.5f, 4.5f, 17f, 15f, 3f), 1.8f, cap = StrokeCap.Round)
            stroke("M9.5 10l5 5M14.5 10l-5 5", 1.8f, cap = StrokeCap.Round)
        }
    }

    val StopJob: ImageVector by lazy {
        glyph("StopJob") {
            fill(box(6f, 6f, 12f, 12f, 2.5f))
        }
    }

    val NewSession: ImageVector by lazy {
        glyph("NewSession") {
            stroke("M12 5v14M5 12h14", 2.2f, cap = StrokeCap.Round)
        }
    }

    val InstallTool: ImageVector by lazy {
        glyph("InstallTool") {
            stroke("M12 5v14M5 12h14", 2f, cap = StrokeCap.Round)
        }
    }

    val ReturnKey: ImageVector by lazy {
        glyph("ReturnKey") {
            stroke("M9 14L4 9l5-5", 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke("M4 9h11a5 5 0 0 1 0 10h-3", 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val DisplaySettings: ImageVector by lazy {
        glyph("DisplaySettings") {
            stroke(box(3f, 4f, 18f, 12f, 2f), 2f)
            stroke("M8 20h8M12 16v4", 2f)
        }
    }

    val MoveFiles: ImageVector by lazy {
        glyph("MoveFiles") {
            stroke("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z", 1.8f, join = StrokeJoin.Round)
        }
    }

    val Folder: ImageVector by lazy {
        glyph("Folder") {
            fill("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2z")
        }
    }

    val BrowserToolbar: ImageVector by lazy {
        glyph("BrowserToolbar") {
            stroke(circle(12f, 12f, 9f), 1.8f)
            stroke("M3 12h18M12 3c3 3.2 3 14.8 0 18M12 3c-3 3.2-3 14.8 0 18", 1.8f)
        }
    }

    val BrowserWindow: ImageVector by lazy {
        glyph("BrowserWindow") {
            stroke(circle(12f, 12f, 9f), 2f)
            stroke("M3 12h18M12 3c3 3.2 3 14.8 0 18M12 3c-3 3.2-3 14.8 0 18", 2f)
        }
    }

    val SendCompact: ImageVector by lazy {
        glyph("SendCompact") {
            stroke("M12 19V5M6 11l6-6 6 6", 2.2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val EditorWindow: ImageVector by lazy {
        glyph("EditorWindow") {
            stroke("M8 7l-5 5 5 5M16 7l5 5-5 5", 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Chat: ImageVector by lazy {
        glyph("Chat") {
            stroke("M12 4c4.7 0 8.5 3.2 8.5 7.2s-3.8 7.2-8.5 7.2c-1.1 0-2.1-.2-3.1-.5L4.5 19.8l1.2-3.7C4.3 14.8 3.5 13.1 3.5 11.2 3.5 7.2 7.3 4 12 4z",
                1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Changes: ImageVector by lazy {
        glyph("Changes") {
            stroke(circle(6f, 6f, 2.2f), 1.7f)
            stroke(circle(18f, 18f, 2.2f), 1.7f)
            stroke("M6 8.2V13a4 4 0 0 0 4 4h5.6M18 15.8V11a4 4 0 0 0-4-4H8.4", 1.7f, cap = StrokeCap.Round)
        }
    }

    val Wifi: ImageVector by lazy {
        glyph("Wifi") {
            stroke("M2.5 9a14 14 0 0 1 19 0M5.5 12.3a9.5 9.5 0 0 1 13 0M8.6 15.5a5 5 0 0 1 6.8 0", 2f, cap = StrokeCap.Round)
            fill(circle(12f, 19f, 1.6f))
        }
    }

    val Bluetooth: ImageVector by lazy {
        glyph("Bluetooth") {
            stroke("M7 7l10 10-5 4V3l5 4L7 17", 1.9f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Flashlight: ImageVector by lazy {
        glyph("Flashlight") {
            stroke("M8 3h8v4l-2 3v11h-4V10L8 7z", 1.8f, join = StrokeJoin.Round)
            stroke("M12 13v2", 1.8f, cap = StrokeCap.Round)
        }
    }

    val Moon: ImageVector by lazy {
        glyph("Moon") {
            fill("M20 14.5A8.5 8.5 0 0 1 9.5 4a8.5 8.5 0 1 0 10.5 10.5z")
        }
    }

    val Forward: ImageVector by lazy {
        glyph("Forward") {
            stroke("M9 5l7 7-7 7", 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Copy: ImageVector by lazy {
        glyph("Copy") {
            stroke(box(8f, 8f, 12f, 13f, 2f), 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke("M16 8V5a2 2 0 0 0-2-2H5a2 2 0 0 0-2 2v10a2 2 0 0 0 2 2h3", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Redo: ImageVector by lazy {
        glyph("Redo") {
            stroke("M15 14l5-5-5-5", 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke("M20 9H9a5 5 0 0 0 0 10h3", 2f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val Rename: ImageVector by lazy {
        glyph("Rename") {
            stroke("M4 20l1-4.2L16.6 4.2a1.9 1.9 0 0 1 2.7 0l.5.5a1.9 1.9 0 0 1 0 2.7L8.2 19z", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            stroke("M14.4 6.4l3.2 3.2", 1.8f, cap = StrokeCap.Round)
        }
    }

    val Archive: ImageVector by lazy {
        glyph("Archive") {
            stroke(box(3f, 4f, 18f, 4f, 1.5f), 1.8f, join = StrokeJoin.Round)
            stroke("M5 8v11a2 2 0 0 0 2 2h10a2 2 0 0 0 2-2V8", 1.8f, join = StrokeJoin.Round)
            stroke("M10 12h4", 1.8f, cap = StrokeCap.Round)
        }
    }

    val Find: ImageVector by lazy {
        glyph("Find") {
            stroke(circle(10.5f, 10.5f, 6.5f), 1.8f)
            stroke("M19.5 19.5l-4.2-4.2", 1.8f, cap = StrokeCap.Round)
        }
    }

    val Swap: ImageVector by lazy {
        glyph("Swap") {
            stroke("M7 16l-4-4 4-4M3 12h14M17 8l4 4-4 4", 1.8f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        }
    }

    val WorkbenchFolder: ImageVector by lazy {
        glyph("WorkbenchFolder") {
            stroke(box(3.5f, 3.5f, 7.5f, 7.5f, 2f), 1.7f)
            stroke(box(13f, 3.5f, 7.5f, 7.5f, 2f), 1.7f)
            stroke(box(3.5f, 13f, 7.5f, 7.5f, 2f), 1.7f)
            stroke(box(13f, 13f, 7.5f, 7.5f, 2f), 1.7f)
        }
    }

    val catalog: Map<String, ImageVector> by lazy {
        listOf(
            Dictate, StopSession, Overview, Add, Return, Back, Forward, Reload,
            Phone, Play, Monitor, Pointer, Search, More, Check, Copy, Redo, Rename, Archive, Find, Swap, WorkbenchFolder,
            Share, Files, Download, Delete, SelectFiles, Settings, Browser,
            Git, Send, Attach, ChevronDown, ChevronRight, ChevronUpDown, Xmark, ClearCircle,
            Camera, Photo, Video,
            AgentOrion,
            Editor, Build, LinuxDesktop,
            RemotePC, Recover, Appearance, Shelf, Keyboard, AgentTools, Notifications,
            Battery, Activity, VirtualMachine, RemoteMachines, Update, Backup, OpenWindow,
            Split, ReviewDiff, Pin, CloseWindow, StopJob, NewSession, InstallTool,
            ReturnKey, DisplaySettings, MoveFiles, Folder, BrowserToolbar, BrowserWindow, SendCompact,
            EditorWindow,
        ).associateBy { it.name }
    }
}

internal fun glyph(
    name: String,
    width: Float = 24f,
    height: Float = 24f,
    draw: ImageVector.Builder.() -> Unit,
): ImageVector = ImageVector.Builder(name, width.dp, height.dp, width, height).apply(draw).build()

internal fun ImageVector.Builder.fill(data: String, color: Color = Color.White) {
    addPath(pathData = PathParser().parsePathString(data).toNodes(), fill = SolidColor(color))
}

internal fun ImageVector.Builder.stroke(
    data: String,
    width: Float,
    cap: StrokeCap = StrokeCap.Butt,
    join: StrokeJoin = StrokeJoin.Miter,
    color: Color = Color.White,
    trimEnd: Float = 1f,
) {
    addPath(
        pathData = PathParser().parsePathString(data).toNodes(),
        stroke = SolidColor(color),
        strokeLineWidth = width,
        strokeLineCap = cap,
        strokeLineJoin = join,
        trimPathEnd = trimEnd,
    )
}

// Start at three o'clock and travel clockwise, as in an SVG circle.
internal fun circle(cx: Float, cy: Float, r: Float): String =
    "M${cx+r} $cy A$r $r 0 1 1 ${cx-r} $cy A$r $r 0 1 1 ${cx+r} $cy Z"

private fun box(x: Float, y: Float, w: Float, h: Float, r: Float): String {
    if (r == 0f) return "M$x $y h$w v$h h${-w} Z"
    val right = x + w
    val bottom = y + h
    return "M${x+r} $y H${right-r} A$r $r 0 0 1 $right ${y+r} " +
        "V${bottom-r} A$r $r 0 0 1 ${right-r} $bottom H${x+r} " +
        "A$r $r 0 0 1 $x ${bottom-r} V${y+r} A$r $r 0 0 1 ${x+r} $y Z"
}
