package com.legion.orion.rebuild.runtime

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import java.io.File

class LinuxDesktopAppsTest {
    @get:Rule val folder = TemporaryFolder()

    @Test fun graphicalAppUsesTheInstalledLinuxIcon() {
        val guest = folder.newFolder("guest")
        val entries = File(guest, "root/.local/share/applications").apply { mkdirs() }
        val icon = File(guest, "root/.local/share/icons/hicolor/192x192/apps/blender.png").apply {
            parentFile.mkdirs()
            writeBytes(byteArrayOf(1))
        }
        File(entries, "org.blender.Blender.desktop").writeText("""
            [Desktop Entry]
            Type=Application
            Name=Blender
            Exec=/usr/bin/blender
            Icon=blender
            Terminal=false
            X-Orion-Graphical=true
        """.trimIndent())
        val app = LinuxDesktopApps.list(entries, guest).single()
        assertTrue(app.graphical)
        assertEquals(icon.canonicalFile, app.iconFile)
    }

    @Test fun readsTheInstalledWorkbenchLauncher() {
        val app = LinuxDesktopApps.parse("org.orion.Workbench.sqlite3", """
            [Desktop Entry]
            Type=Application
            Name=SQLite — Query Planner
            Exec="/root/.local/bin/orion-workbench" "sqlite3"
            Terminal=true
            X-Orion-Workbench=true
        """.trimIndent())!!
        assertEquals("linux:org.orion.Workbench.sqlite3", app.id)
        assertEquals("SQLite — Query Planner", app.name)
        assertEquals(listOf("/root/.local/bin/orion-workbench", "sqlite3"), app.command)
        assertTrue(app.opensWeb)
    }

    @Test fun keepsLiteralArgumentsAndIgnoresFileArgumentsForHomeLaunches() {
        val app = LinuxDesktopApps.parse("terminal-tool", """
            [Desktop Entry]
            Type=Application
            Name=Local Tool
            Exec="/root/Local Tools/tool" "two words" "100%%" %c %f
            Path=/root/Local Tools
            Terminal=true
            [Desktop Action ignored]
            Exec=/ignored
        """.trimIndent())!!
        assertEquals(listOf("/usr/bin/env", "--chdir=/root/Local Tools", "--", "/root/Local Tools/tool",
            "two words", "100%", "Local Tool"), app.command)
    }

    @Test fun ignoresHiddenUnsupportedAndMalformedEntries() {
        val base = "[Desktop Entry]\nType=Application\nName=Test Tool\n"
        assertNull(LinuxDesktopApps.parse("test", base + "Exec=/usr/bin/tool\nHidden=true\nTerminal=true"))
        assertNull(LinuxDesktopApps.parse("test", base + "Exec=/usr/bin/tool\nTerminal=false"))
        assertNull(LinuxDesktopApps.parse("test", base + "Exec=/usr/bin/tool \"open\nTerminal=true"))
    }

    @Test fun detectsACompleteLoopbackAddressAcrossPtyChunks() {
        val urls = mutableListOf<String>()
        val reader = LinuxAppUrlReader(urls::add)
        reader.accept("setup\r\nhttp://external.example:8767/\nhttp://127.0.".toByteArray())
        assertTrue(urls.isEmpty())
        reader.accept("0.1:8767/#sqlite3\r\nhttp://localhost:8767/\n".toByteArray())
        assertEquals(listOf("http://127.0.0.1:8767/#sqlite3"), urls)
    }
}
