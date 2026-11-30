package com.legion.orion.rebuild.runtime

import android.content.Context
import android.net.ConnectivityManager
import android.os.Build
import android.system.Os
import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.apache.commons.compress.compressors.xz.XZCompressorInputStream
import java.io.File
import java.util.zip.GZIPInputStream

class LinuxRuntime(private val context: Context) {
    private val runtime = File(context.filesDir, "linux-v1")
    private val guest = File(runtime, "ubuntu")
    private val mutex = Mutex()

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
            refreshDns()
        }
    }

    fun terminal(project: File, command: List<String> = listOf("/bin/bash", "-i"), record: (ByteArray) -> Unit = {}) =
        TerminalSession(arguments(project, command), hostEnvironment(), project, record)

    fun androidTerminal(project: File, record: (ByteArray) -> Unit) =
        TerminalSession(listOf("/system/bin/sh", "-i"), System.getenv() + mapOf(
            "HOME" to context.filesDir.path, "TMPDIR" to context.cacheDir.path, "TERM" to "xterm-256color",
        ), project, record)

    fun run(project: File, command: List<String>): ShellResult {
        val process = ProcessBuilder(arguments(project, command))
            .directory(project)
            .redirectErrorStream(true)
            .apply { environment().putAll(hostEnvironment()) }
            .start()
        return try {
            process.outputStream.close()
            val output = process.inputStream.bufferedReader().use { reader ->
                val result = StringBuilder()
                val buffer = CharArray(8192)
                while (true) {
                    val count = reader.read(buffer)
                    if (count < 0) break
                    val capacity = (240_000 - result.length).coerceAtLeast(0)
                    result.append(buffer, 0, minOf(capacity, count))
                }
                if (result.length == 240_000) result.append("\n[Output truncated]")
                result.toString()
            }
            ShellResult(process.waitFor(), output)
        } finally {
            if (process.isAlive) process.destroyForcibly()
        }
    }

    private fun arguments(project: File, command: List<String>): List<String> {
        val workspace = "/workspaces/${project.name}"
        File(guest, workspace.removePrefix("/")).mkdirs()
        return listOf(
            File(runtime, "proot").absolutePath,
            "--kill-on-exit", "--link2symlink", "-0", "-r", guest.absolutePath,
            "-b", "/dev",
            "-b", "/proc",
            "-b", "/sys",
            "-b", "${project.absolutePath}:$workspace",
            "-b", "${project.absolutePath}:/workspace",
            "-w", workspace,
            "/usr/bin/env", "-i",
            "HOME=/root", "USER=root", "TERM=xterm-256color", "COLORTERM=truecolor", "LANG=C.UTF-8",
            "PATH=/root/.local/bin:/root/.local/node/bin:/usr/local/sbin:/usr/local/bin:/usr/sbin:/usr/bin:/sbin:/bin",
            "TMPDIR=/tmp", "ORION_WORKSPACE=$workspace", "PS1=\\w \\$ ",
        ) + command
    }

    private fun hostEnvironment() = System.getenv() + mapOf(
        "LD_LIBRARY_PATH" to File(runtime, "lib").absolutePath,
        "PROOT_LOADER" to File(runtime, "loader").absolutePath,
        "PROOT_LOADER_32" to File(runtime, "loader32").absolutePath,
        "PROOT_TMP_DIR" to File(runtime, "tmp").absolutePath,
    )

    private fun refreshDns() {
        val connectivity = context.getSystemService(ConnectivityManager::class.java)
        val servers = connectivity.getLinkProperties(connectivity.activeNetwork)
            ?.dnsServers.orEmpty().mapNotNull { it.hostAddress?.substringBefore('%') }
            .ifEmpty { listOf("1.1.1.1", "8.8.8.8") }
        val etc = File(guest, "etc")
        val next = File.createTempFile("resolv-", ".conf", etc)
        try {
            next.writeText(servers.joinToString("\n", postfix = "\n") { "nameserver $it" })
            Os.rename(next.path, File(etc, "resolv.conf").path)
        } finally {
            next.delete()
        }
    }
}

data class ShellResult(val exitCode: Int, val output: String)
