package com.legion.orion.rebuild.shell

import android.app.Application
import android.content.Context
import android.content.Intent
import android.util.Log
import com.legion.orion.rebuild.ui.theme.OrionJobState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import java.util.concurrent.ExecutionException
import java.util.concurrent.ScheduledFuture
import java.util.concurrent.ScheduledThreadPoolExecutor
import java.util.concurrent.TimeUnit

/** Process-scoped owner shared by activities, work callbacks and the foreground service. */
class ShellStore private constructor(private val app: Application) {
    private val disk = ShellPersistence(app)
    private val snapshots = ShellSnapshotWriter(disk::save) { error ->
        Log.e("OrionShell", "Could not persist workspace state", error)
    }
    internal val alerts = WorkNotifications(app)
    private val mutableState: MutableStateFlow<ShellState>
    val windows = WindowManager(this)
    val jobs = JobRegistry(this)
    private var notificationsAllowed = alerts.enabled

    init {
        val saved = disk.load()
        val interrupted = saved.jobs.any { it.active }
        val restored = saved.afterProcessRestart(System.currentTimeMillis())
        if (interrupted || restored.jobs !== saved.jobs) {
            snapshots.enqueue(restored)
            for (job in saved.jobs.filter { it.active }) alerts.cancel(job.id)
        }
        mutableState = MutableStateFlow(restored)
    }

    val state = mutableState.asStateFlow()

    // Browser sign-in is short lived. Never put its URL, code or terminal in a job snapshot.
    private val signIn = MutableStateFlow<Any?>(null)
    internal val signingIn = signIn.asStateFlow()

    @Synchronized internal fun beginSignIn(token: Any) {
        if (signIn.value == null && snapshot().jobs.none { it.active }) {
            app.startForegroundService(Intent(app, WorkspaceService::class.java))
        }
        signIn.value = token
    }

    internal fun endSignIn(token: Any) {
        signIn.compareAndSet(token, null)
    }

    private val call = MutableStateFlow<OngoingCall?>(null)
    internal val liveCall = call.asStateFlow()

    /** Call this while Orion is in front. Android gives a service the microphone only from there. */
    internal fun showCall(next: OngoingCall) {
        val first = call.value == null
        call.value = next
        if (first) app.startForegroundService(Intent(app, WorkspaceService::class.java))
    }

    internal fun endCall() { call.value = null }

    @Synchronized internal fun snapshot(): ShellState = mutableState.value

    /** Job creation is durable before execution. Other changes are written in order off the UI thread. */
    @Synchronized internal fun change(
        viewOnly: Boolean = false,
        durability: CompletableDeferred<Unit>? = null,
        transform: (ShellState) -> ShellState,
    ) {
        val old = mutableState.value
        val next = transform(old)
        if (next == old) return
        val startingJob = next.jobs.size > old.jobs.size
        check(durability == null || startingJob)
        when {
            durability != null -> snapshots.checkpointAsync(next, durability)
            startingJob -> snapshots.checkpoint(next)
            else -> snapshots.enqueue(next, viewOnly)
        }
        if (startingJob && old.jobs.none { it.active }) {
            try {
                app.startForegroundService(Intent(app, WorkspaceService::class.java))
            } catch (error: RuntimeException) {
                try { snapshots.checkpoint(old) }
                catch (rollback: IllegalStateException) { error.addSuppressed(rollback) }
                throw error
            }
        }
        mutableState.value = next
    }

    /** A saved draft is only recoverable if its owning window is durable too. */
    internal suspend fun checkpointWindow(id: String) {
        val saved = CompletableDeferred<Unit>()
        synchronized(this) {
            val snapshot = mutableState.value
            check(snapshot.windows.any { it.open && it.id == id })
            snapshots.checkpointAsync(snapshot, saved)
        }
        saved.await()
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
            WorkNotifications.OPEN_JOB -> intent.jobAlert()?.let { alert ->
                // Hold the store lock through navigation so replacement cannot race the check.
                synchronized(this) {
                    snapshot().alertTarget(alert)?.let { windows.openJob(it.id) }
                }
            }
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

/** A full-state write supersedes earlier queued snapshots. In-flight writes always finish first. */
internal class ShellSnapshotWriter(
    private val save: (ShellState) -> Unit,
    private val onError: (Exception) -> Unit,
) {
    private val worker = ScheduledThreadPoolExecutor(1) { run ->
        Thread(run, "Orion workspace save").apply { isDaemon = true }
    }.apply { removeOnCancelPolicy = true }
    private var queued: ScheduledFuture<*>? = null

    @Synchronized fun enqueue(state: ShellState, viewOnly: Boolean = false) {
        val pending = queued
        val delayMs = if (viewOnly && (pending == null || pending.isDone || pending.getDelay(TimeUnit.MILLISECONDS) > 0)) 200L else 0L
        pending?.cancel(false)
        queued = worker.schedule({
            try { save(state) }
            catch (error: Exception) { onError(error) }
        }, delayMs, TimeUnit.MILLISECONDS)
    }

    /** A later view update cannot cancel this barrier. The caller must await it before starting work. */
    @Synchronized fun checkpointAsync(state: ShellState, saved: CompletableDeferred<Unit>) {
        queued?.cancel(false)
        queued = null
        worker.execute {
            try {
                save(state)
                saved.complete(Unit)
            } catch (error: Exception) {
                saved.completeExceptionally(IllegalStateException("Could not save the Orion workspace", error))
            }
        }
    }

    @Synchronized fun checkpoint(state: ShellState) {
        queued?.cancel(false)
        queued = null
        try {
            worker.submit { save(state) }.get()
        } catch (error: ExecutionException) {
            throw IllegalStateException("Could not save the Orion workspace", error.cause ?: error)
        } catch (error: InterruptedException) {
            Thread.currentThread().interrupt()
            throw IllegalStateException("Workspace save was interrupted", error)
        }
    }
}

/** A live voice call as the notification and the floating button see it. */
internal class OngoingCall(val muted: Boolean, val mute: () -> Unit, val end: () -> Unit)
