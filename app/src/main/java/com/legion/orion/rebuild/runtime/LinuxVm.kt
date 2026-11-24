package com.legion.orion.rebuild.runtime

import android.app.ActivityManager
import android.content.Context
import android.net.LocalSocket
import android.net.LocalSocketAddress
import android.net.Uri
import android.system.Os
import com.legion.orion.terminal.TerminalSession
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.io.InputStream
import java.net.URL
import java.security.MessageDigest
import java.util.zip.GZIPInputStream
import javax.net.ssl.HttpsURLConnection

class LinuxVm(private val context: Context) {
    private val runtime = File(context.filesDir, "vm")
    private val disk = File(runtime, "debian.qcow2")
    private val socket = File(runtime, "control.sock")

    suspend fun boot(image: Uri?, progress: (String) -> Unit): TerminalSession = withContext(Dispatchers.IO) {
        provision(progress)
        if (!disk.isFile) {
            progress("Preparing Debian 13 ARM64 · 432 MB")
            if (image != null) {
                context.contentResolver.openInputStream(image)?.use { copyDisk(it, progress) }
                    ?: error("Could not open the selected disk image.")
            } else {
                val connection = URL(IMAGE_URL).openConnection() as HttpsURLConnection
                try {
                    connection.connectTimeout = 15_000
                    connection.readTimeout = 30_000
                    check(connection.responseCode == 200) { "Debian image download failed (HTTP ${connection.responseCode})." }
                    connection.inputStream.use { copyDisk(it, progress) }
                } finally {
                    connection.disconnect()
                }
            }
        }

        val ram = ActivityManager.MemoryInfo().also { context.getSystemService(ActivityManager::class.java).getMemoryInfo(it) }
        val bytesPerMib = 1024L * 1024
        val mib = ram.totalMem / bytesPerMib
        val androidReserve = maxOf(ram.threshold / bytesPerMib, 512)
        val availableForGuest = ram.availMem / bytesPerMib - androidReserve
        check(availableForGuest >= 1280) { "Available memory is too low to start the VM." }
        val memory = (mib / 3).coerceIn(1280, 4096)
            .coerceAtMost(availableForGuest)
        val cpus = Runtime.getRuntime().availableProcessors().coerceIn(1, if (mib >= 8192) 8 else 4)
        val common = File(runtime, "qemu")
        val shared = File(context.filesDir, "projects")
        socket.delete()

        progress("Starting Debian · $cpus vCPUs · $memory MiB")
        val arguments = listOf(
            File(common, "bin/qemu-system-aarch64").path,
            "-L", File(common, "share/qemu").path,
            "-name", "orion-linux",
            "-machine", "virt",
            "-accel", "tcg,thread=multi,split-wx=on",
            "-cpu", "max",
            "-smp", cpus.toString(),
            "-m", memory.toString(),
            "-display", "none",
            "-chardev", "stdio,id=console,signal=off",
            "-serial", "chardev:console",
            "-monitor", "none",
            "-qmp", "unix:${socket.path},server=on,wait=off",
            "-kernel", File(runtime, "vmlinuz").path,
            "-initrd", File(runtime, "initrd").path,
            "-append", BOOT_ARGUMENTS,
            "-drive", "if=none,id=rootfs,file=work.qcow2,format=qcow2",
            "-device", "virtio-blk-pci,drive=rootfs",
            "-drive", "if=none,id=seed,file=seed.iso,format=raw,readonly=on",
            "-device", "virtio-blk-pci,drive=seed",
            "-netdev", "user,id=network",
            "-device", "virtio-net-pci,netdev=network",
            "-fsdev", "local,id=projects,path=${shared.path},security_model=none,multidevs=remap",
            "-device", "virtio-9p-pci,fsdev=projects,mount_tag=$PROJECT_SHARE",
        )
        TerminalSession(
            arguments,
            System.getenv() + mapOf(
                "LD_LIBRARY_PATH" to File(common, "lib").path,
                "TMPDIR" to File(runtime, "tmp").path,
                "HOME" to runtime.path,
                "TERM" to "xterm-256color",
            ),
            runtime,
        )
    }

    suspend fun powerDown() = withContext(Dispatchers.IO) {
        LocalSocket().use { connection ->
            connection.connect(LocalSocketAddress(socket.path, LocalSocketAddress.Namespace.FILESYSTEM))
            connection.soTimeout = 4_000
            val reader = connection.inputStream.bufferedReader()
            val writer = connection.outputStream.bufferedWriter()

            fun command(name: String) {
                writer.write(JSONObject().put("execute", name).toString())
                writer.newLine()
                writer.flush()
                while (true) {
                    val response = JSONObject(reader.readLine() ?: error("The VM control socket disconnected."))
                    if (response.has("error")) error(response.getJSONObject("error").getString("desc"))
                    if (response.has("return")) return
                }
            }
            command("qmp_capabilities")
            command("system_powerdown")
        }
    }

    fun openProject(session: TerminalSession, id: String) {
        require(java.util.UUID.fromString(id).toString() == id)
        session.send(
            "mkdir -p /projects && (mountpoint -q /projects || " +
                "mount -t 9p -o trans=virtio,version=9p2000.L,msize=262144 $PROJECT_SHARE /projects) " +
                "&& cd /projects/$id\r",
        )
    }

    private fun provision(progress: (String) -> Unit) {
        if (File(runtime, ".ready").isFile) return
        val staging = File(runtime.parentFile, "vm-install")
        staging.deleteRecursivelySafely()
        check(staging.mkdir())
        try {
            progress("Unpacking the ARM64 virtual machine")
            val emulator = File(staging, "qemu").apply { mkdir() }
            context.assets.open("vm/qemu-arm64.tgz").use {
                unpack(GZIPInputStream(it.buffered()), emulator) {}
            }
            context.assets.open("vm/debian-boot.tgz").use {
                unpack(GZIPInputStream(it.buffered()), staging) {}
            }
            context.assets.open("vm/seed.iso").use { input ->
                File(staging, "seed.iso").outputStream().use { output -> input.copyTo(output) }
            }
            File(staging, "tmp").mkdir()
            File(staging, ".ready").writeText("Debian 13 ARM64\n")
            check(!runtime.exists() && staging.renameTo(runtime)) { "Could not provision the VM." }
        } finally {
            staging.deleteRecursivelySafely()
        }
    }

    private suspend fun copyDisk(input: InputStream, progress: (String) -> Unit) {
        val temporary = File(runtime, "debian.partial")
        try {
            val digest = MessageDigest.getInstance("SHA-512")
            var total = 0L
            var reported = 0L
            FileOutputStream(temporary).use { out ->
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val size = input.read(buffer)
                    if (size < 0) break
                    total += size
                    check(total <= IMAGE_BYTES) { "The selected disk is larger than the pinned Debian image." }
                    digest.update(buffer, 0, size)
                    out.write(buffer, 0, size)
                    if (total - reported >= 8 * 1024 * 1024) {
                        progress("Checking the Debian image · ${total / 1_000_000} of ${IMAGE_BYTES / 1_000_000} MB")
                        reported = total
                    }
                }
                out.fd.sync()
            }
            val hash = digest.digest().joinToString("") { "%02x".format(it.toInt() and 0xff) }
            check(total == IMAGE_BYTES && hash == IMAGE_SHA512) { "The Debian image did not match its published checksum." }
            temporary.setReadOnly()
            Os.rename(temporary.path, disk.path)
        } finally {
            temporary.delete()
        }
    }

    companion object {
        private const val PROJECT_SHARE = "orion-projects"
        // The guest's administrative serial console is attached only to Orion's private PTY.
        private const val BOOT_ARGUMENTS = "root=/dev/vda1 rw console=ttyAMA0 fstab=no " +
            "systemd.debug_shell systemd.default_debug_tty=ttyAMA0 " +
            "systemd.mask=serial-getty@ttyAMA0.service systemd.mask=orion-console.service " +
            "systemd.mask=ssh.service systemd.mask=apparmor.service"
        private const val IMAGE_BYTES = 431_816_704L
        private const val IMAGE_URL = "https://cloud.debian.org/images/cloud/trixie/20261123-2671/debian-13-generic-arm64-20261123-2671.qcow2"
        private const val IMAGE_SHA512 = "bf83391b5a7b0c6bb33312befe7b092286b719544dd25d62f4acda627841ad192ab252c32d4e756419c276f8ec6e72dae53c917234475bcc687fc7d6fa919e99"
    }
}
