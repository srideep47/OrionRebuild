package com.legion.orion.rebuild.shell

import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import androidx.core.app.ServiceCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch

class WorkspaceService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var store: ShellStore
    private lateinit var wakeLock: PowerManager.WakeLock
    private var observer: Job? = null
    private var lastStart = 0
    private var keepAwake = false

    override fun onCreate() {
        super.onCreate()
        store = ShellStore.get(this)
        wakeLock = getSystemService(PowerManager::class.java).newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "OrionRebuild:WorkspaceJobs"
        ).apply { setReferenceCounted(false) }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        lastStart = startId
        // Complete Android's startForegroundService handshake even if a very short job has already exited.
        showForegroundJobs(store.snapshot().jobs.filter { it.active })
        observer?.cancel()
        observer = scope.launch {
            combine(store.state, store.signingIn, store.liveCall) { state, login, call ->
                Triple(state.jobs.filter { it.active }, state.requiresWakeLock || call != null, login to call)
            }.distinctUntilChanged().collect { (jobs, needsWakeLock, other) ->
                if (jobs.isEmpty() && other.first == null && other.second == null) {
                    setCpuAwake(false)
                    if (stopSelfResult(lastStart)) stopForeground(STOP_FOREGROUND_REMOVE)
                } else {
                    showForegroundJobs(jobs)
                    setCpuAwake(needsWakeLock)
                }
            }
        }
        // Android process death invalidates PTYs/handles. Recovery needs explicit user intent.
        return START_NOT_STICKY
    }

    private fun showForegroundJobs(jobs: List<ShellJob>) {
        val notification = store.alerts.ongoing(jobs, store.signingIn.value != null, store.liveCall.value)
        val base = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE else 0
        val microphone = store.liveCall.value != null && Build.VERSION.SDK_INT >= 30 &&
            checkSelfPermission(android.Manifest.permission.RECORD_AUDIO) == android.content.pm.PackageManager.PERMISSION_GRANTED
        val serviceType = if (microphone) base or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE else base
        ServiceCompat.startForeground(this, WorkNotifications.ONGOING_ID, notification, serviceType)
    }

    private val renew = object : Runnable {
        override fun run() {
            if (!keepAwake) return
            wakeLock.acquire(30 * 60_000L)
            handler.postDelayed(this, 20 * 60_000L)
        }
    }

    private fun setCpuAwake(enabled: Boolean) {
        if (enabled == keepAwake) return
        keepAwake = enabled
        if (enabled) renew.run() else {
            handler.removeCallbacks(renew)
            if (wakeLock.isHeld) wakeLock.release()
        }
    }

    override fun onDestroy() {
        scope.cancel()
        setCpuAwake(false)
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null
}
