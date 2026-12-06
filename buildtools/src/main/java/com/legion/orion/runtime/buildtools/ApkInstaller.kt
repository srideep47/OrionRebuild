package com.legion.orion.runtime.buildtools

import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.os.Build
import java.io.File
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/** Installs a locally built APK through a PackageInstaller session (sideload; user confirms). */
class ApkInstaller(private val context: Context) {

    suspend fun install(apk: File): Result<Unit> = withContext(Dispatchers.IO) {
        runCatching {
            submit(apk)
        }.map { Unit }
    }

    suspend fun installAndWait(apk: File, pending: () -> Unit) = withContext(Dispatchers.IO) {
        val result = CompletableDeferred<Unit>()
        val sessionId = submit(apk) { id ->
            ApkInstallReceiver.results[id] = { status, message ->
                when (status) {
                    PackageInstaller.STATUS_PENDING_USER_ACTION -> pending()
                    PackageInstaller.STATUS_SUCCESS -> result.complete(Unit)
                    else -> result.completeExceptionally(IllegalStateException(message ?: "Android installation failed."))
                }
            }
        }
        try {
            check(withTimeoutOrNull(10 * 60_000L) { result.await() } != null) { "Android install confirmation expired." }
        } finally {
            ApkInstallReceiver.results.remove(sessionId)
            if (!result.isCompleted) runCatching { context.packageManager.packageInstaller.abandonSession(sessionId) }
        }
    }

    private fun submit(apk: File, observe: (Int) -> Unit = {}): Int {
        require(apk.isFile) { "APK not found: $apk" }
        val installer = context.packageManager.packageInstaller
        val params = PackageInstaller.SessionParams(PackageInstaller.SessionParams.MODE_FULL_INSTALL)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            params.setRequireUserAction(PackageInstaller.SessionParams.USER_ACTION_REQUIRED)
        }
        val sessionId = installer.createSession(params)
        try {
            installer.openSession(sessionId).use { session ->
                apk.inputStream().use { input ->
                    session.openWrite("base.apk", 0, apk.length()).use { out ->
                        input.copyTo(out)
                        session.fsync(out)
                    }
                }
                val intent = Intent(context, ApkInstallReceiver::class.java).setAction(ApkInstallReceiver.ACTION)
                val flags = PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_MUTABLE
                val pending = PendingIntent.getBroadcast(context, sessionId, intent, flags)
                observe(sessionId)
                session.commit(pending.intentSender)
            }
        } catch (error: Exception) {
            ApkInstallReceiver.results.remove(sessionId)
            runCatching { installer.abandonSession(sessionId) }
            throw error
        }
        return sessionId
    }
}
