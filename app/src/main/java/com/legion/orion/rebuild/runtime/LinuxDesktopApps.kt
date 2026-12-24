package com.legion.orion.rebuild.runtime

import android.os.FileObserver
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import java.io.File
import java.net.URI

internal const val LINUX_APP_ID = "linuxDesktopApp"
internal const val LINUX_APP_ERROR = "linuxDesktopAppError"

internal data class LinuxDesktopApp(
    val id: String,
    val name: String,
    val command: List<String>,
    val opensWeb: Boolean,
    val graphical: Boolean = false,
    val icon: String? = null,
    val iconFile: File? = null,
)

internal object LinuxDesktopApps {
    @Suppress("DEPRECATION") // FileObserver(File, ...) requires Android 10.
    fun watch(directory: File) = callbackFlow {
        val changes = FileObserver.CLOSE_WRITE or FileObserver.MOVED_TO or FileObserver.MOVED_FROM or FileObserver.DELETE
        val observer = object : FileObserver(directory.absolutePath, changes) {
            override fun onEvent(event: Int, path: String?) {
                if (path?.endsWith(".desktop") == true) trySend(Unit)
            }
        }
        observer.startWatching()
        trySend(Unit)
        awaitClose { observer.stopWatching() }
    }.conflate()

    /** The user's own launchers, then everything Ubuntu packages installed. A launcher of the same name in the user's folder wins. */
    fun installed(guest: File, own: File): List<LinuxDesktopApp> {
        val mine = list(own, guest)
        val known = own.listFiles().orEmpty().mapTo(mutableSetOf()) { it.nameWithoutExtension }
        val system = listOf("usr/local/share/applications", "usr/share/applications").flatMap { list(File(guest, it), guest, system = true) }
            .filter { it.id.removePrefix("linux:") !in known }.distinctBy { it.id }
        return (mine + system).sortedWith(compareBy<LinuxDesktopApp, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id })
    }

    fun list(directory: File, guest: File, system: Boolean = false): List<LinuxDesktopApp> = directory.listFiles().orEmpty()
        .asSequence()
        .filter { it.extension == "desktop" && it.isFile && it.length() in 1..65_536 }
        .mapNotNull { file ->
            runCatching {
                if (file.canonicalFile.parentFile != directory.canonicalFile) null
                else parse(file.nameWithoutExtension, file.readText(), system)?.let { app -> app.copy(iconFile = iconFile(guest, app.icon)) }
            }.getOrNull()
        }
        .sortedWith(compareBy<LinuxDesktopApp, String>(String.CASE_INSENSITIVE_ORDER) { it.name }.thenBy { it.id })
        .toList()

    private fun iconFile(guest: File, icon: String?): File? {
        if (icon.isNullOrBlank()) return null
        val candidates = when {
            icon.startsWith('/') -> listOf(icon.removePrefix("/"))
            icon.matches(Regex("[A-Za-z0-9_.-]{1,128}")) -> {
                val filename = if (icon.endsWith(".png")) icon else "$icon.png"
                val sizes = listOf(192, 128, 256, 96, 64, 48)
                listOf("root/.local/share/icons", "usr/share/icons").flatMap { base ->
                    sizes.map { size -> "$base/hicolor/${size}x$size/apps/$filename" }
                } + "usr/share/pixmaps/$filename"
            }
            else -> return null
        }
        val root = guest.canonicalFile.toPath()
        return candidates.asSequence().map { File(guest, it).canonicalFile }.firstOrNull { file ->
            file.extension == "png" && file.toPath().startsWith(root) && file.isFile && file.length() in 1..524_288
        }
    }

    /**
     * [system] launchers come from Ubuntu packages and know nothing about Orion: a program with a window is graphical,
     * and terminal programs stay in the terminal so that Home does not fill up with tools.
     */
    fun parse(id: String, text: String, system: Boolean = false): LinuxDesktopApp? {
        if (!id.matches(Regex("[A-Za-z0-9_.-]{1,200}"))) return null
        val fields = linkedMapOf<String, String>()
        var inEntry = false
        for (line in text.lineSequence()) {
            val entry = line.trim()
            if (entry.startsWith('[')) {
                if (inEntry) break
                inEntry = entry == "[Desktop Entry]"
            } else if (inEntry && !entry.startsWith('#')) {
                val equals = entry.indexOf('=')
                if (equals > 0) fields[entry.substring(0, equals).trimEnd()] = entry.substring(equals + 1)
            }
        }
        if (fields["Type"] != "Application" || fields["Hidden"] == "true" || fields["NoDisplay"] == "true") return null
        val opensWeb = fields["X-Orion-Workbench"] == "true"
        val graphical = fields["X-Orion-Graphical"] == "true" || system && !opensWeb && fields["Terminal"] != "true"
        if (system && (!graphical || !fields["OnlyShowIn"].isNullOrBlank() || fields["Categories"].orEmpty().split(';').any { it == "Settings" || it == "Screensaver" })) return null
        if (opensWeb && graphical || !opensWeb && !graphical && fields["Terminal"] != "true") return null
        val name = fields["Name"]?.let(::unescape)?.trim()?.takeIf { it.isNotBlank() && it.none(Char::isISOControl) } ?: return null
        val command = fields["Exec"]?.let(::unescape)?.let { commandLine(it, name) } ?: return null
        val cwd = fields["Path"]?.let(::unescape)?.takeIf { it.startsWith('/') && it.none(Char::isISOControl) }
        val argv = if (cwd == null) command else listOf("/usr/bin/env", "--chdir=$cwd", "--") + command
        return LinuxDesktopApp("linux:$id", name.take(100), argv, opensWeb, graphical, fields["Icon"]?.let(::unescape))
    }

    private fun unescape(value: String): String = Regex("\\\\([sntr\\\\])").replace(value) { match ->
        when (match.groupValues[1]) {
            "s" -> " "
            "n" -> "\n"
            "t" -> "\t"
            "r" -> "\r"
            else -> "\\"
        }
    }

    /** Decode arguments directly. Desktop launch commands are not shell syntax. */
    private fun commandLine(value: String, name: String): List<String>? {
        val args = mutableListOf<String>()
        val token = StringBuilder()
        var quoted = false
        var escaped = false
        var started = false
        fun finishArgument() {
            args.add(token.toString())
            token.clear()
            started = false
        }
        for (char in value) {
            when {
                escaped -> { token.append(char); escaped = false }
                quoted && char == '\\' -> escaped = true
                char == '"' -> { quoted = !quoted; started = true }
                !quoted && char.isWhitespace() -> if (started) finishArgument()
                else -> { token.append(char); started = true }
            }
        }
        if (quoted || escaped) return null
        if (started) finishArgument()
        val argv = mutableListOf<String>()
        for (arg in args) {
            when (arg) {
                "%f", "%F", "%u", "%U", "%i" -> Unit
                "%c" -> argv.add(name)
                else -> {
                    if (arg.replace("%%", "").contains('%') || arg.any(Char::isISOControl)) return null
                    argv.add(arg.replace("%%", "%"))
                }
            }
        }
        return argv.takeIf { it.firstOrNull()?.let { file -> file.isNotBlank() && !file.startsWith('-') && '=' !in file } == true }
    }
}

internal class LinuxAppUrlReader(private val onReady: (String) -> Unit) {
    private var pending = ""
    private var delivered = false

    fun accept(bytes: ByteArray) {
        if (delivered) return
        val lines = (pending + bytes.toString(Charsets.UTF_8)).split('\n')
        pending = lines.last().takeLast(2048)
        for (line in lines.dropLast(1)) {
            val address = line.trim()
            val uri = runCatching { URI(address) }.getOrNull() ?: continue
            if (uri.scheme == "http" && uri.host in setOf("127.0.0.1", "localhost") && uri.userInfo == null && uri.port in 1..65535) {
                delivered = true
                onReady(address)
                return
            }
        }
    }
}
