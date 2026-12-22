package com.legion.orion.rebuild.runtime

import android.os.ParcelFileDescriptor
import android.system.Os
import android.system.OsConstants
import java.io.File
import java.util.UUID

/** The caller holds the descriptor until Git exits. The kernel releases it on process death. */
internal class GitCredentialLease(
    val path: String,
    val nonce: String,
    private val release: () -> Unit,
) : AutoCloseable {
    private var closed = false

    @Synchronized override fun close() {
        if (!closed) {
            closed = true
            release()
        }
    }
}

internal fun openGitCredential(cache: File, token: String): GitCredentialLease {
    require(token.isNotBlank() && token.none { it.isISOControl() }) { "Invalid Git credential." }
    // The Android shell can reopen an unlinked private cache inode. SELinux can deny reopening
    // a memfd via /proc even for a child of the same UID. Never create a named guest secret.
    val nonce = UUID.randomUUID().toString()
    val path = File(cache, "git-" + UUID.randomUUID()).absolutePath
    val fd = Os.open(path, OsConstants.O_RDWR or OsConstants.O_CREAT or OsConstants.O_EXCL or
        OsConstants.O_CLOEXEC, OsConstants.S_IRUSR or OsConstants.S_IWUSR)
    val descriptor = try {
        Os.remove(path) // Abort before the first write if the empty file cannot be unlinked.
        check(Os.fstat(fd).st_nlink == 0L) { "Cannot isolate Git credential." }
        val data = "$nonce\n$token\n".toByteArray()
        try {
            var offset = 0
            while (offset < data.size) {
                val count = Os.write(fd, data, offset, data.size - offset)
                check(count > 0) { "Cannot prepare Git credential." }
                offset += count
            }
            Os.lseek(fd, 0, OsConstants.SEEK_SET)
            ParcelFileDescriptor.dup(fd)
        } finally {
            data.fill(0)
        }
    } finally {
        Os.close(fd)
    }
    val handle = "/proc/" + android.os.Process.myPid() + "/fd/" + descriptor.fd
    return GitCredentialLease(handle, nonce) { descriptor.close() }
}
