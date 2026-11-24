package com.legion.orion.rebuild.runtime

import android.system.Os
import org.apache.commons.compress.archivers.tar.TarArchiveInputStream
import java.io.File
import java.io.InputStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path

internal fun unpack(input: InputStream, destination: File, onProgress: (Int) -> Unit) {
    val base = destination.toPath()
    val hardLinks = mutableListOf<Pair<Path, Path>>()
    val symlinks = mutableListOf<Pair<Path, String>>()
    TarArchiveInputStream(input).use { tar ->
        var count = 0
        while (true) {
            val entry = tar.nextEntry ?: break
            val path = base.resolve(entry.name).normalize()
            require(path.startsWith(base)) { "Invalid Linux archive path: ${entry.name}" }
            if (path == base) continue
            when {
                entry.isDirectory -> Files.createDirectories(path)
                entry.isSymbolicLink -> symlinks.add(path to entry.linkName)
                entry.isLink -> {
                    val target = base.resolve(entry.linkName).normalize()
                    require(target.startsWith(base))
                    hardLinks.add(path to target)
                }
                entry.isFile -> {
                    Files.createDirectories(path.parent)
                    path.toFile().outputStream().use { tar.copyTo(it, 64 * 1024) }
                    if (entry.mode and 0b001001001 != 0) path.toFile().setExecutable(true, false)
                }
            }
            if (++count % 2000 == 0) onProgress(count)
        }
    }
    val pending = hardLinks.toMutableList()
    while (pending.isNotEmpty()) {
        val previousSize = pending.size
        val iterator = pending.iterator()
        while (iterator.hasNext()) {
            val (path, link) = iterator.next()
            if (Files.isRegularFile(link, NOFOLLOW_LINKS)) {
                Files.createDirectories(path.parent)
                Os.link(link.toString(), path.toString())
                iterator.remove()
            }
        }
        check(previousSize != pending.size) { "A Linux archive hard link has no target." }
    }
    symlinks.forEach { (path, target) ->
        Files.createDirectories(path.parent)
        val resolved = if (target.startsWith('/')) base.resolve(target.trimStart('/')) else path.parent.resolve(target)
        val normalized = resolved.normalize()
        require(normalized.startsWith(base)) { "Linux archive link escapes the image: $path" }
        Os.symlink(path.parent.relativize(normalized).toString().ifEmpty { "." }, path.toString())
    }
}

internal fun File.deleteRecursivelySafely() {
    if (!Files.exists(toPath(), NOFOLLOW_LINKS)) return
    Files.walk(toPath()).use { paths ->
        paths.sorted(Comparator.reverseOrder()).forEach { Files.deleteIfExists(it) }
    }
}
