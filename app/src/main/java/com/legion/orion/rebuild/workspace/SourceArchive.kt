package com.legion.orion.rebuild.workspace

import java.io.OutputStream
import java.nio.file.FileVisitResult
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.SimpleFileVisitor
import java.nio.file.attribute.BasicFileAttributes
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive

/** Source sharing is intentionally separate from the user's explicit file copy and backup operations. */
internal object SourceArchive {
    private val privateNames = setOf(
        ".git", ".orion-trash", ".orion", ".ssh", ".gnupg", ".aws", ".kube", ".docker",
        ".git-credentials", ".netrc", ".npmrc", ".pypirc", ".config", ".codex", ".claude",
        ".grok", ".gemini", ".local", ".cache", "id_rsa", "id_dsa", "id_ecdsa", "id_ed25519",
        "local.properties", "key.properties", "keystore.properties", "credentials.json",
        "service-account.json", "secrets.json", ".envrc"
    )
    private val keyExtensions = setOf("key", "pem", "p12", "pfx", "jks", "keystore", "kdbx", "ppk")

    private fun excluded(path: Path): Boolean {
        val name = path.fileName.toString().lowercase()
        return name in privateNames || name == ".env" || name.startsWith(".env.") ||
            name.startsWith(".env-") || name.endsWith(".env") || name.substringAfterLast('.', "") in keyExtensions
    }

    suspend fun write(root: Path, output: OutputStream): Int {
        val context = currentCoroutineContext()
        val buffer = ByteArray(64 * 1024)
        var skipped = 0
        ZipOutputStream(output.buffered()).use { archive ->
            Files.walkFileTree(root, object : SimpleFileVisitor<Path>() {
                override fun preVisitDirectory(dir: Path, attrs: BasicFileAttributes): FileVisitResult {
                    context.ensureActive()
                    if (dir == root || !excluded(dir)) return FileVisitResult.CONTINUE
                    skipped++
                    return FileVisitResult.SKIP_SUBTREE
                }

                override fun visitFile(file: Path, attrs: BasicFileAttributes): FileVisitResult {
                    context.ensureActive()
                    if (!attrs.isRegularFile || excluded(file)) {
                        skipped++
                        return FileVisitResult.CONTINUE
                    }
                    val relative = root.relativize(file).joinToString("/") { it.toString() }
                    require('\\' !in relative) { "Source paths cannot contain backslashes." }
                    archive.putNextEntry(ZipEntry(relative))
                    Files.newInputStream(file, NOFOLLOW_LINKS).use { input ->
                        while (true) {
                            context.ensureActive()
                            val n = input.read(buffer)
                            if (n < 0) break
                            archive.write(buffer, 0, n)
                        }
                    }
                    archive.closeEntry()
                    return FileVisitResult.CONTINUE
                }
            })
        }
        return skipped
    }
}
