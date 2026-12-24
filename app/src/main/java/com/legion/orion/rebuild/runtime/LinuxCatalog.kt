package com.legion.orion.rebuild.runtime

/** A desktop program from Ubuntu's own archive that runs on this phone's processor. [launcher] is the file it installs. */
internal class LinuxCatalogApp(val name: String, val about: String, val packages: List<String>, val launcher: String)

internal object LinuxCatalog {
    /** The display that Linux windows are drawn on. Installed once, with the first program that has a window. */
    val display = listOf("tigervnc-standalone-server", "openbox", "dbus-x11", "xfonts-base", "fonts-dejavu-core", "adwaita-icon-theme")
    const val DISPLAY_SERVER = "/usr/bin/Xtigervnc"
    const val DESKTOP_LAUNCHER = "org.orion.LinuxDesktop"

    val apps = listOf(
        LinuxCatalogApp("Geany", "Light code editor and IDE", listOf("geany"), "geany"),
        LinuxCatalogApp("DB Browser for SQLite", "Open, edit and query database files", listOf("sqlitebrowser"), "sqlitebrowser"),
        LinuxCatalogApp("Meld", "Compare and merge files and folders", listOf("meld"), "org.gnome.Meld"),
        LinuxCatalogApp("Thonny", "Python editor with a step-by-step debugger", listOf("thonny"), "org.thonny.Thonny"),
        LinuxCatalogApp("GIMP", "Photo and image editing", listOf("gimp"), "gimp"),
        LinuxCatalogApp("Inkscape", "Vector drawing, logos and SVG", listOf("inkscape"), "org.inkscape.Inkscape"),
        LinuxCatalogApp("LibreOffice", "Documents, spreadsheets and slides", listOf("libreoffice-writer", "libreoffice-calc", "libreoffice-impress", "libreoffice-gtk3"), "libreoffice-startcenter"),
        LinuxCatalogApp("FileZilla", "Move files to and from servers", listOf("filezilla"), "filezilla"),
        LinuxCatalogApp("KiCad", "Design circuits and circuit boards", listOf("kicad"), "org.kicad.kicad"),
        LinuxCatalogApp("Full Linux desktop", "XFCE with its own panel, files and windows", listOf("xfce4", "xfce4-terminal"), DESKTOP_LAUNCHER),
    )

    /** XFCE brings its own window manager, so the plain one steps aside first. */
    val desktopLauncher = """
        [Desktop Entry]
        Type=Application
        Name=Linux desktop
        Exec=/usr/bin/env ORION_OWN_WINDOWS=1 /usr/bin/startxfce4
        Icon=xfce4-logo
        Terminal=false
        X-Orion-Graphical=true
    """.trimIndent() + "\n"

    /** Runs without questions. The package lists are fetched first when this Ubuntu has none or they are over a week old. */
    val installScript = """
        set -e
        export DEBIAN_FRONTEND=noninteractive
        if [ -z "$(find /var/lib/apt/lists -maxdepth 1 -name '*_Packages*' -mtime -7 -print -quit 2>/dev/null)" ]; then apt-get update; fi
        # Forcing every small file to disk on its own makes a phone many times slower than the unpacking itself.
        apt-get install -y --no-install-recommends -o Dpkg::Options::=--force-unsafe-io -- "$@"
        sync
    """.trimIndent()
}
