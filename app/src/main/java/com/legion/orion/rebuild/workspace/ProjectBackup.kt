package com.legion.orion.rebuild.workspace

import com.google.crypto.tink.subtle.AesGcmHkdfStreaming
import java.io.*
import java.nio.file.*
import java.nio.file.attribute.BasicFileAttributes
import java.security.SecureRandom
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Private, versioned project transfer. Never import into a populated folder. */
internal object ProjectBackup {
    private val magic = "ORIONPB1".toByteArray()
    private const val FILE = 1
    private const val DIRECTORY = 2
    private const val LINK = 3
    private const val END = 4
    private const val ENTRY_LIMIT = 500_000
    private const val SIZE_LIMIT = 128L * 1024 * 1024 * 1024

    private fun cipher(password: CharArray, salt: ByteArray): AesGcmHkdfStreaming {
        require(password.size >= 12) { "Use at least 12 characters." }
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        val key = try { SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded }
        finally { spec.clearPassword() }
        return try { AesGcmHkdfStreaming(key, "HmacSha256", 32, 1024 * 1024, 0) }
        finally { key.fill(0) }
    }

    // Portable names use '/' even on the JVM test host. No absolute, reserved or ambiguous components.
    private fun child(root: Path, relative: String): Path {
        require(relative.length in 1..4096 && '\\' !in relative && ':' !in relative &&
            relative.split('/').none { it.isEmpty() || it == "." || it == ".." })
        return root.resolve(relative).also { require(it.startsWith(root) && it != root) }
    }

    private fun checkedLink(root: Path, path: Path, target: String): Path {
        val relative = path.fileSystem.getPath(target)
        require(!relative.isAbsolute && target.isNotBlank() && target.length <= 4096)
        val destination = path.parent.resolve(relative).normalize()
        require(destination.startsWith(root)) { "A link points outside this project." }
        // Permit leading .. components only. Traversing a link then .. could escape the root.
        require(relative.dropWhile { it.toString() == ".." }.none { it.toString() == ".." })
        return relative
    }

    private suspend fun transfer(input: InputStream, output: OutputStream, size: Long, buffer: ByteArray) {
        var left = size
        while (left > 0) {
            currentCoroutineContext().ensureActive()
            val n = input.read(buffer, 0, minOf(left, buffer.size.toLong()).toInt())
            check(n > 0) { "Backup or source file ended early." }
            output.write(buffer, 0, n)
            left -= n
        }
    }

    suspend fun save(project: Project, commands: ProjectCommands, password: CharArray, output: OutputStream) {
        val root = project.root.toPath().toAbsolutePath().normalize()
        require(project.id != DRIVE_ID && Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS))
        val salt = ByteArray(16).also { SecureRandom().nextBytes(it) }
        val header = magic + salt
        val aead = cipher(password, salt)
        output.write(header)
        DataOutputStream(aead.newEncryptingStream(output, header).buffered()).use { data ->
            data.writeUTF(commands.build)
            data.writeUTF(commands.run)
            val buffer = ByteArray(64 * 1024)
            var remaining = SIZE_LIMIT
            var count = 0
            Files.walk(root).use { paths ->
                for (path in paths.iterator()) {
                    if (path == root) continue
                    currentCoroutineContext().ensureActive()
                    require(++count <= ENTRY_LIMIT)
                    val name = root.relativize(path).joinToString("/")
                    check(child(root, name) == path)
                    val a = Files.readAttributes(path, BasicFileAttributes::class.java, LinkOption.NOFOLLOW_LINKS)
                    when {
                        a.isDirectory -> { data.writeByte(DIRECTORY); data.writeUTF(name) }
                        a.isSymbolicLink -> {
                            val target = Files.readSymbolicLink(path).toString()
                            checkedLink(root, path, target)
                            data.writeByte(LINK)
                            data.writeUTF(name)
                            data.writeUTF(target)
                        }
                        a.isRegularFile -> {
                            require(a.size() in 0..remaining)
                            remaining -= a.size()
                            data.writeByte(FILE)
                            data.writeUTF(name)
                            data.writeBoolean(Files.isExecutable(path))
                            data.writeLong(a.size())
                            Files.newInputStream(path, LinkOption.NOFOLLOW_LINKS).use { input ->
                                transfer(input, data, a.size(), buffer)
                                check(input.read() == -1 && Files.getLastModifiedTime(path) == a.lastModifiedTime()) {
                                    "Project changed during backup. Stop writers and retry."
                                }
                            }
                        }
                        else -> error("Special files cannot be backed up. Stop live services first.")
                    }
                }
            }
            data.writeByte(END)
        }
    }

    /** Caller stages into a new, private project and discards that project on any failure. */
    suspend fun restore(folder: File, password: CharArray, source: InputStream): ProjectCommands {
        val root = folder.toPath().toAbsolutePath().normalize()
        require(Files.isDirectory(root, LinkOption.NOFOLLOW_LINKS) && folder.list()?.isEmpty() == true)
        val header = ByteArray(magic.size + 16)
        DataInputStream(source).readFully(header)
        require(header.copyOf(magic.size).contentEquals(magic)) { "Unsupported Orion backup." }
        val aead = cipher(password, header.copyOfRange(magic.size, header.size))
        DataInputStream(aead.newDecryptingStream(source, header).buffered()).use { data ->
            val commands = ProjectCommands(data.readUTF(), data.readUTF())
            val buffer = ByteArray(64 * 1024)
            val links = mutableListOf<Pair<Path, Path>>()
            var remaining = minOf(SIZE_LIMIT, folder.usableSpace - 64L * 1024 * 1024)
            var count = 0
            while (true) {
                currentCoroutineContext().ensureActive()
                val tag = data.readUnsignedByte()
                if (tag == END) break
                require(++count <= ENTRY_LIMIT)
                val path = child(root, data.readUTF())
                when (tag) {
                    DIRECTORY -> Files.createDirectory(path)
                    LINK -> links.add(path to checkedLink(root, path, data.readUTF()))
                    FILE -> {
                        val executable = data.readBoolean()
                        val size = data.readLong()
                        require(size in 0..remaining) { "Insufficient space or invalid entry." }
                        remaining -= size
                        Files.newOutputStream(path, StandardOpenOption.CREATE_NEW).use {
                            transfer(data, it, size, buffer)
                        }
                        if (executable && File.separatorChar == '/') check(path.toFile().setExecutable(true, true))
                    }
                    else -> error("Unknown backup entry.")
                }
            }
            check(data.read() == -1) { "Unexpected trailing data." }
            // No extracted file or directory can be written through an archived symlink.
            links.forEach { (path, target) -> Files.createSymbolicLink(path, target) }
            return commands
        }
    }
}
