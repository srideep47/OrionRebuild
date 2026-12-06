package com.legion.orion.runtime.buildtools

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.pm.PackageInstaller
import android.util.Log
import java.util.concurrent.ConcurrentHashMap

/**
 * Receives PackageInstaller session status. A sideloaded APK requires explicit user confirmation, so
 * on STATUS_PENDING_USER_ACTION we launch the system confirm activity the installer hands us.
 */
class ApkInstallReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val id = intent.getIntExtra(PackageInstaller.EXTRA_SESSION_ID, -1)
        val message = intent.getStringExtra(PackageInstaller.EXTRA_STATUS_MESSAGE)
        when (val status = intent.getIntExtra(PackageInstaller.EXTRA_STATUS, -1)) {
            PackageInstaller.STATUS_PENDING_USER_ACTION -> {
                runCatching {
                    val confirm = requireNotNull(intent.getParcelableExtra<Intent>(Intent.EXTRA_INTENT))
                    context.startActivity(confirm.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
                }.onSuccess { results[id]?.invoke(status, null) }
                    .onFailure {
                        results.remove(id)?.invoke(PackageInstaller.STATUS_FAILURE, "Couldn't open Android's install confirmation.")
                        Log.w(TAG, "could not launch install confirm", it)
                    }
            }
            else -> {
                results.remove(id)?.invoke(status, message)
                if (status == PackageInstaller.STATUS_SUCCESS) Log.i(TAG, "install succeeded")
                else Log.w(TAG, "install status=$status: $message")
            }
        }
    }

    companion object {
        private const val TAG = "ApkInstallReceiver"
        const val ACTION = "com.legion.orion.runtime.buildtools.INSTALL_STATUS"
        internal val results = ConcurrentHashMap<Int, (Int, String?) -> Unit>()
    }
}
