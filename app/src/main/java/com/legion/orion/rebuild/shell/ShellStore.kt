package com.legion.orion.rebuild.shell

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import android.util.Log
import com.legion.orion.rebuild.ui.theme.OrionJobState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-scoped owner shared by activities, work callbacks and the foreground service. */
class ShellStore private constructor(private val app: Application) {
    private val disk = ShellPersistence(app)
    internal val alerts = WorkNotifications(app)
    private val mutableState: MutableStateFlow<ShellState>
    val windows = WindowManager(this)
    val jobs = JobRegistry(this)
    private val main = Handler(Looper.getMainLooper())
    private val flushUi = Runnable { synchronized(this) { persist(snapshot()) } }
    private var notificationsAllowed = alerts.enabled

    init {
        val saved = disk.load()
        val interrupted = saved.jobs.any { it.active }
        val restored = if (interrupted) saved.copy(
            jobs = saved.jobs.map {
                if (it.active) it.copy(state = OrionJobState.Interrupted, seen = false,
                    updatedAt = System.currentTimeMillis()) else it
            },
            recoveryPending = true,
        ) else saved.copy(activeId = null)
        if (interrupted) {
            persist(restored)
            for (job in saved.jobs.filter { it.active }) alerts.cancel(job.id)
        }
        mutableState = MutableStateFlow(restored)
    }

    val state = mutableState.asStateFlow()

    @Synchronized internal fun snapshot(): ShellState = mutableState.value

    /** Navigation/job transitions durably flush all pending view changes together. */
    @Synchronized internal fun change(viewOnly: Boolean = false, transform: (ShellState) -> ShellState) {
        val old = mutableState.value
        val next = transform(old)
        if (next == old) return
        main.removeCallbacks(flushUi)
        val startingJob = next.jobs.size > old.jobs.size
        if (viewOnly) main.postDelayed(flushUi, 200L) else if (startingJob) disk.save(next) else persist(next)
        if (startingJob && old.jobs.none { it.active }) {
            try {
                app.startForegroundService(Intent(app, WorkspaceService::class.java))
            } catch (error: RuntimeException) {
                persist(old)
                throw error
            }
        }
        mutableState.value = next
    }

    /** Keep live jobs controllable if storage fills; the next successful change flushes the whole state. */
    private fun persist(value: ShellState) {
        try {
            disk.save(value)
        } catch (error: IllegalStateException) {
            Log.e("OrionShell", "Could not persist workspace state", error)
        }
    }

    @Synchronized fun refreshNotificationPermission() {
        val allowed = alerts.enabled
        if (notificationsAllowed == allowed) return
        notificationsAllowed = allowed
        if (!allowed) return
        val s = snapshot()
        if (s.jobs.any { it.active }) app.startForegroundService(Intent(app, WorkspaceService::class.java))
        s.jobs.filter { it.state == OrionJobState.NeedsYou || (it.state == OrionJobState.Failed && !it.seen) }.forEach(alerts::update)
        alerts.finished(s)
    }

    fun setKeepCpuAwake(enabled: Boolean) = change { it.copy(keepCpuAwake = enabled) }
    fun setKeepSessionsAwake(enabled: Boolean) = change { it.copy(keepSessionsAwake = enabled) }

    fun handleIntent(intent: Intent?) {
        when (intent?.action) {
            WorkNotifications.OPEN_JOB -> intent.getStringExtra(WorkNotifications.JOB)?.let { windows.openJob(it) }
            WorkNotifications.OVERVIEW -> windows.requestOverview()
            else -> return
        }
        intent.action = null
    }

    companion object {
        // The store, foreground service and UI share only the application context.
        @Volatile private var instance: ShellStore? = null
        fun get(context: Context): ShellStore = instance ?: synchronized(this) {
            instance ?: ShellStore(context.applicationContext as Application).also { instance = it }
        }
    }
}
