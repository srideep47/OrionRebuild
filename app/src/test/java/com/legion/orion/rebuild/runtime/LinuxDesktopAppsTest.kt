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

    @Test fun packagedProgramsAppearWithoutAnOrionLauncher() {
        val guest = folder.newFolder("guest")
        val system = File(guest, "usr/share/applications").apply { mkdirs() }
        val own = File(guest, "root/.local/share/applications").apply { mkdirs() }
        fun entry(dir: File, id: String, vararg more: String) = File(dir, "$id.desktop").writeText(
            (listOf("[Desktop Entry]", "Type=Application", "Name=$id", "Exec=$id %F") + more).joinToString("\n"))
        entry(system, "geany", "Terminal=false")
        entry(system, "vim", "Terminal=true")
        entry(system, "openbox", "NoDisplay=true")
        entry(system, "xfce-panel", "OnlyShowIn=XFCE;")
        entry(system, "gimp")
        entry(own, "gimp", "Terminal=false", "X-Orion-Graphical=true", "Comment=mine")
        val apps = LinuxDesktopApps.installed(guest, own)
        assertEquals(listOf("geany", "gimp"), apps.map { it.name })
        assertTrue(apps.all { it.graphical })
        assertEquals(listOf("geany"), apps[0].command)
    }

    @Test fun theCatalogNamesAreSafeForApt() {
        val names = LinuxCatalog.display + LinuxCatalog.apps.flatMap { it.packages }
        assertTrue(names.all { it.matches(Regex("[a-z0-9][a-z0-9+.-]+")) })
        assertTrue(LinuxDesktopApps.parse(LinuxCatalog.DESKTOP_LAUNCHER, LinuxCatalog.desktopLauncher)!!.graphical)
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
