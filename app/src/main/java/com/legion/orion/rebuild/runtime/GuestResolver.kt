package com.legion.orion.rebuild.runtime

import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING

internal fun updateGuestResolver(file: File, servers: List<String>) {
    // Android can briefly report an empty list during a handover.
    if (servers.isEmpty()) return
    val contents = servers.distinct().joinToString("\n", postfix = "\n") { "nameserver $it" }
    if (file.isFile && file.length() == contents.toByteArray().size.toLong() && file.readText() == contents) return
    val next = File.createTempFile("resolv-", ".conf", file.parentFile)
    try {
        next.writeText(contents)
        Files.move(next.toPath(), file.toPath(), ATOMIC_MOVE, REPLACE_EXISTING)
    } finally {
        next.delete()
    }
}
