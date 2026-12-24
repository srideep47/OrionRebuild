package com.legion.orion.rebuild.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.net.LinkProperties
import android.net.Network
import android.os.Build
import android.util.Log
import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.channels.awaitClose
import kotlinx.coroutines.flow.callbackFlow
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.File
import java.io.IOException
import java.nio.file.Files
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.GZIPInputStream

class LinuxRuntime(
    private val context: Context,
    private val bridgeEnvironment: (File) -> List<String> = { emptyList() },
) {
    private val runtime = File(context.filesDir, "linux-v1")
    private val guest = File(runtime, "ubuntu")
    private val mutex = Mutex()
    private val connectivity = context.getSystemService(ConnectivityManager::class.java)
    val hasNetwork: Boolean get() = connectivity.activeNetwork != null
    private val guestPath = "/root/.local/bin:/root/.local/node/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin"

    /** An unknown or externally resolved executable always takes the full verification path. */
    internal fun executableStamp(binary: String): String? = runCatching {
        val candidates = if (binary.startsWith('/')) listOf(binary) else guestPath.split(':').map { "$it/$binary" }
        val entry = candidates.map(::guestFile).firstOrNull { it.isFile && it.canExecute() } ?: return null
        val guestRoot = guest.canonicalFile.toPath()
        val executable = entry.canonicalFile
        val loader = guestFile("/lib/ld-linux-aarch64.so.1")
        val node = guestFile("/root/.local/node/bin/node")
        listOf(executable, loader, node).map { path ->
            if (!path.isFile) "missing:${path.name}" else {
                val resolved = path.canonicalFile.toPath()
                if (!resolved.startsWith(guestRoot)) return null
                val attrs = Files.readAttributes(resolved, BasicFileAttributes::class.java)
                "${guestRoot.relativize(resolved)}:${attrs.fileKey()}:${attrs.size()}:${attrs.lastModifiedTime()}"
            }
        }.joinToString("|")
    }.getOrNull()

    suspend fun prepare(onProgress: (String) -> Unit) = withContext(Dispatchers.IO) {
        mutex.withLock {
            require(Build.SUPPORTED_ABIS.contains("arm64-v8a")) { "Orion requires an ARM64 Android device." }
            if (!File(runtime, ".ready").isFile) {
                val staging = File(runtime.parentFile, "linux-install")
                staging.deleteRecursivelySafely()
                check(staging.mkdir()) { "Could not create Linux installation directory." }

                try {
                    onProgress("Installing the Linux runtime")
                    context.assets.open("linux/proot-bundle-arm64.tar.xz").use { input ->
                        unpack(XZCompressorInputStream(input.buffered()), staging) {}
                    }
                    val root = File(staging, "ubuntu").apply { mkdir() }
                    onProgress("Unpacking Ubuntu ARM64")
                    context.assets.open("linux/ubuntu-noble-arm64.tgz").use { input ->
                        unpack(GZIPInputStream(input.buffered()), root) {
                            onProgress("Unpacking Ubuntu · $it files")
                        }
                    }
                    listOf(
                        "root", "home", "tmp", "run", "workspace", "dev/pts", "proc", "sys",
                        "var/log", "var/cache/apt/archives/partial", "var/lib/apt/lists/partial",
                    ).forEach {
                        File(root, it).mkdirs()
                    }
                    File(staging, "tmp").mkdir()
                    check(File(root, "usr/bin/git").canExecute()) { "The Ubuntu image is missing Git." }
                    File(staging, ".ready").writeText("ubuntu-noble-arm64\n")
                    check(!runtime.exists() && staging.renameTo(runtime)) { "Could not publish the Linux image." }
                } finally {
                    staging.deleteRecursivelySafely()
                }
            }
            File(guest, "root/.hushlogin").createNewFile()
            val command = File(guest, "usr/local/bin/orionctl")
            val launcher = context.assets.open("linux/orionctl").bufferedReader().use { it.readText() }
            if (!command.isFile || command.readText() != launcher) {
                command.parentFile?.mkdirs()
                command.writeText(launcher)
            }
            command.setExecutable(true, false)
            connectivity.getLinkProperties(connectivity.activeNetwork)?.let { updateDns(it) }
            // Agents read this to learn the phone, the Linux limits and how Orion builds and previews.
            runCatching { AgentGuide(context, guest).write() }.onFailure { Log.w("OrionLinux", "Could not write the agent guide", it) }
        }
    }

    fun interactiveTerminal(project: File, defaults: List<String>, record: (ByteArray) -> Unit): TerminalSession {
        writePromptFile()
        return terminal(project, defaults + listOf("/bin/bash", "--rcfile", "/etc/orion-bashrc", "-i"), record)
    }

    fun terminal(project: File, command: List<String>, record: (ByteArray) -> Unit = {}): TerminalSession {
        writeBrowserOpener()
        return TerminalSession(arguments(project, command), hostEnvironment(), project, record)
    }

    /** A launcher can exit after it prints the URL while its server keeps running under PRoot. */
    internal fun webApp(project: File, command: List<String>, record: (ByteArray) -> Unit): TerminalSession =
        TerminalSession(arguments(project, command, killOnExit = false), hostEnvironment(), project, record)

    private val x11Session by lazy { context.assets.open("linux/orion-x11-session.sh").bufferedReader().use { it.readText() } }

    internal fun graphicalApp(project: File, guestSocket: String, geometry: String, scale: Int, command: List<String>,
                              record: (ByteArray) -> Unit): TerminalSession =
        terminal(project, listOf("/usr/bin/env", "ORION_SCALE=$scale", "/bin/bash", "-c", x11Session, "orion-x11", guestSocket, geometry) + command, record)

    /**
     * Orion's interactive prompt: the folder relative to the project and the Git branch, e.g. `~/src main $`.
     * The project lives at /workspaces/<id>, which is noise in every prompt. Only Bash builtins run per prompt,
     * because starting a process through PRoot is slow.
     */
    /**
     * There is no browser inside Linux. CLIs that open one for sign-in (Codex, Grok, Antigravity, gh) call
     * xdg-open or $BROWSER; this opener writes an OSC 7777 sequence to the terminal, and Orion's terminal
     * opens the URL in the Android browser. The loopback callback then reaches the CLI on this phone.
     */
    /** A path inside the Ubuntu guest, for reading state such as an agent's saved sign-in. */
    fun guestFile(path: String) = File(guest, path.removePrefix("/"))

    private fun writeBrowserOpener() {
        val text = """
            #!/bin/sh
            url="${'$'}1"
            [ -n "${'$'}url" ] || exit 1
            if [ -w /dev/tty ]; then printf '\033]7777;open;%s\007' "${'$'}url" > /dev/tty
            else printf '\033]7777;open;%s\007' "${'$'}url" >&2; fi
            printf 'Opened in your browser: %s\n' "${'$'}url" >&2
        """.trimIndent() + "\n"
        for (name in listOf("orion-open", "xdg-open", "sensible-browser", "www-browser")) {
            val file = File(guest, "usr/local/bin/$name")
            if (!file.isFile || file.readText() != text) {
                file.parentFile?.mkdirs()
                file.writeText(text)
            }
            file.setExecutable(true, false)
        }
    }

    private fun writePromptFile() {
        val file = File(guest, "etc/orion-bashrc")
        val text = """
            [ -f /root/.bashrc ] && . /root/.bashrc
            __orion_prompt() {
                local home='~' branch=""
                local folder="${'$'}{PWD/#${'$'}ORION_WORKSPACE/${'$'}home}"
                if [ -r "${'$'}ORION_WORKSPACE/.git/HEAD" ]; then
                    read -r branch < "${'$'}ORION_WORKSPACE/.git/HEAD"
                    case "${'$'}branch" in "ref: refs/heads/"*) branch=" ${'$'}{branch#ref: refs/heads/}" ;; *) branch=" ${'$'}{branch:0:7}" ;; esac
                fi
                PS1="\[\e[38;5;247m\]${'$'}folder\[\e[38;5;141m\]${'$'}branch\[\e[0m\] \$ "
            }
            PROMPT_COMMAND=__orion_prompt
        """.trimIndent() + "\n"
        if (!file.isFile || file.readText() != text) file.writeText(text)
    }

    fun androidTerminal(project: File, record: (ByteArray) -> Unit) =
        TerminalSession(listOf("/system/bin/sh", "-i"), System.getenv() + mapOf(
            "HOME" to context.filesDir.path, "TMPDIR" to context.cacheDir.path, "TERM" to "xterm-256color",
        ), project, record)

    /** A Linux process with plain pipes, for programs that speak a protocol on stdin and stdout (for example ACP). */
    fun process(project: File, command: List<String>): Process =
        ProcessBuilder(arguments(project, command))
            .directory(project)
            .apply { environment().putAll(hostEnvironment()) }
            .start()

    /** Where a project appears inside Linux. Folders on the Orion drive keep their real path under /root. */
    fun workspacePath(project: File) = drivePath(project) ?: "/workspaces/${project.name}"

    /** The Orion drive on Android: Ubuntu's home folder, /root inside Linux. */
    val drive: File get() = File(guest, "root")

    private fun drivePath(project: File): String? {
        val home = drive.canonicalPath
        val path = project.canonicalPath
        return when {
            path == home -> "/root"
            path.startsWith("$home/") -> "/root/" + path.removePrefix("$home/")
            else -> null
        }
    }

    private fun commandBuilder(project: File, command: List<String>) =
        ProcessBuilder(arguments(project, command))
            .directory(project)
            .redirectErrorStream(true)
            .apply { environment().putAll(hostEnvironment()) }

    fun run(project: File, command: List<String>): ShellResult {
        val process = commandBuilder(project, command).start()
        return try {
            process.readCommandResult()
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    internal fun commandSession(project: File, command: List<String>, record: (ByteArray) -> Unit) =
        TerminalSession.command(arguments(project, command), System.getenv() + hostEnvironment(), project, record)

    private fun arguments(project: File, command: List<String>, killOnExit: Boolean = true): List<String> {
        val onDrive = drivePath(project)
        val workspace = onDrive ?: "/workspaces/${project.name}"
        File(guest, workspace.removePrefix("/")).mkdirs()
        // Folders on the Orion drive are already inside Linux; only older projects need bind mounts.
        val binds = if (onDrive != null) emptyList() else listOf(
            "-b", "${project.absolutePath}:$workspace", "-b", "${project.absolutePath}:/workspace")
        val proot = listOfNotNull(File(runtime, "proot").absolutePath, "--kill-on-exit".takeIf { killOnExit })
        return proot + listOf(
            "--link2symlink", "-0", "-r", guest.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
        ) + binds + listOf(
            "-w", workspace,
            "/usr/bin/env", "-i",
            "HOME=/root", "USER=root", "TERM=xterm-256color", "COLORTERM=truecolor", "LANG=C.UTF-8",
            "TZ=${linuxTimeZone(java.util.TimeZone.getDefault()) { File(guest, "usr/share/zoneinfo/$it").isFile }}",
            "PATH=$guestPath",
            "TMPDIR=/tmp", "ORION_WORKSPACE=$workspace", "PS1=\\w \\$ ", "BROWSER=/usr/local/bin/orion-open",
        ) + bridgeEnvironment(project) + command
    }

    private fun hostEnvironment() = System.getenv() + mapOf(
        "LD_LIBRARY_PATH" to File(runtime, "lib").absolutePath,
        "PROOT_LOADER" to File(runtime, "loader").absolutePath,
        "PROOT_LOADER_32" to File(runtime, "loader32").absolutePath,
        "PROOT_TMP_DIR" to File(runtime, "tmp").absolutePath,
    )

    /** A terminal can outlive the Wi-Fi, VPN or mobile network it was launched on. */
    suspend fun watchDns(onNetworkReady: () -> Unit = {}) = withContext(Dispatchers.IO) {
        callbackFlow {
            val callback = object : ConnectivityManager.NetworkCallback() {
                override fun onLinkPropertiesChanged(network: Network, properties: LinkProperties) {
                    trySend(network to properties)
                }
            }
            try {
                connectivity.registerDefaultNetworkCallback(callback)
            } catch (error: RuntimeException) {
                Log.w("OrionLinux", "Network change notifications unavailable", error)
                close()
                return@callbackFlow
            }
            awaitClose { connectivity.unregisterNetworkCallback(callback) }
        }.conflate().collect { (network, properties) ->
            if (network != connectivity.activeNetwork) return@collect
            mutex.withLock {
                if (network == connectivity.activeNetwork && File(runtime, ".ready").isFile) {
                    try {
                        updateDns(properties)
                    } catch (error: IOException) {
                        Log.w("OrionLinux", "Could not update the guest resolver", error)
                    }
                }
            }
            onNetworkReady()
        }
    }

    private fun updateDns(properties: LinkProperties) {
        updateGuestResolver(File(guest, "etc/resolv.conf"), properties.dnsServers.mapNotNull { it.hostAddress })
    }
}

data class ShellResult(val exitCode: Int, val output: String)
