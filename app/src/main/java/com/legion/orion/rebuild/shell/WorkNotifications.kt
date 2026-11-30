package com.legion.orion.rebuild.shell

import android.app.Application
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.RemoteInput
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.graphics.drawable.Icon
import android.net.Uri
import android.os.Build
import com.legion.orion.rebuild.MainActivity
import com.legion.orion.rebuild.R
import com.legion.orion.rebuild.ui.theme.OrionJobState

internal class WorkNotifications(private val context: Application) {
    private val manager = context.getSystemService(NotificationManager::class.java)
    val enabled get() = manager.areNotificationsEnabled()
    init {
        manager.createNotificationChannels(listOf(
            NotificationChannel(WORK, "Background jobs", NotificationManager.IMPORTANCE_LOW),
            NotificationChannel(ALERTS, "Job activity", NotificationManager.IMPORTANCE_DEFAULT),
            NotificationChannel(FINISHED, "Finished jobs", NotificationManager.IMPORTANCE_LOW),
        ))
    }

    fun ongoing(jobs: List<ShellJob>): Notification {
        val count = jobs.size
        val projects = jobs.mapNotNull { it.projectId }.distinct().size
        val title = if (count == 1) "1 active job" else "$count active jobs"
        val scope = when (projects) { 0 -> ""; 1 -> " in 1 project"; else -> " in $projects projects" }
        val open = openApp(Intent.ACTION_MAIN)
        return base(WORK).setOngoing(true).setOnlyAlertOnce(true).setShowWhen(false)
            .setContentTitle(title + scope).setContentText(jobs.take(3).joinToString(" · ") { it.title })
            .setContentIntent(open).addAction(action("Open Orion", open)).addAction(action("Overview", openApp(OVERVIEW)))
            .setCategory(Notification.CATEGORY_SERVICE)
            .apply { if (Build.VERSION.SDK_INT >= 31) setForegroundServiceBehavior(Notification.FOREGROUND_SERVICE_IMMEDIATE) }
            .build()
    }

    fun update(job: ShellJob) {
        if (!manager.areNotificationsEnabled()) return
        if (job.state != OrionJobState.Failed && job.state != OrionJobState.NeedsYou) {
            cancel(job.id)
            return
        }
        val open = openApp(OPEN_JOB, job.id)
        val failed = job.state == OrionJobState.Failed
        val notification = base(ALERTS)
            .setContentTitle(job.title + if (failed) " failed" else " needs you")
            .setContentText(job.summary).setStyle(Notification.BigTextStyle().bigText(job.summary))
            .setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(false)
        when (job.input) {
            JobInput.Approval -> notification.addAction(action("Allow once", answer(job, "allow")))
                .addAction(action("Deny", answer(job, "deny")))
            JobInput.Reply -> {
                val reply = RemoteInput.Builder(REPLY).setLabel("Reply").build()
                notification.addAction(Notification.Action.Builder(null as Icon?, "Reply", answer(job, REPLY))
                    .addRemoteInput(reply).build())
            }
            null -> Unit
        }
        notification.addAction(action(if (failed) "Open log" else "Open", open))
        manager.notify(job.id, JOB_NOTIFICATION, notification.build())
    }

    fun finished(state: ShellState) {
        val unseen = state.jobs.filter { it.state == OrionJobState.Finished && !it.seen }
        if (unseen.isEmpty()) {
            manager.cancel(FINISHED_NOTIFICATION)
        } else if (manager.areNotificationsEnabled()) {
            val open = openApp(OVERVIEW)
            val title = if (unseen.size == 1) "1 job finished" else unseen.size.toString() + " jobs finished"
            manager.notify(FINISHED_NOTIFICATION, base(FINISHED).setOnlyAlertOnce(true).setAutoCancel(true)
                .setContentTitle(title).setContentText(unseen.take(3).joinToString(", ") { it.title })
                .setContentIntent(open).build())
        }
    }

    fun cancel(jobId: String) = manager.cancel(jobId, JOB_NOTIFICATION)

    private fun base(channel: String) = Notification.Builder(context, channel)
        .setSmallIcon(R.drawable.ic_terminal).setVisibility(Notification.VISIBILITY_PRIVATE)

    private fun action(title: String, pending: PendingIntent) =
        Notification.Action.Builder(null as Icon?, title, pending).build()

    private fun openApp(action: String, id: String? = null): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).setAction(action)
            .setData(Uri.Builder().scheme("orion").authority("workspace").appendPath(action).apply {
                if (id != null) appendPath(id)
            }.build())
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra(JOB, id)
        return PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
    }

    private fun answer(job: ShellJob, value: String): PendingIntent {
        val intent = Intent(context, JobResponseReceiver::class.java).setAction(value)
            .setData(Uri.Builder().scheme("orion").authority("response").appendPath(job.id).appendPath(job.requestId)
                .appendPath(value).build())
            .putExtra(JOB, job.id).putExtra(REQUEST, job.requestId)
        // Only RemoteInput requires System UI to fill in extras. Each action is bound to one request.
        val mutableFlag = if (value == REPLY) {
            if (Build.VERSION.SDK_INT >= 31) PendingIntent.FLAG_MUTABLE else 0
        } else PendingIntent.FLAG_IMMUTABLE
        return PendingIntent.getBroadcast(context, 0, intent, PendingIntent.FLAG_UPDATE_CURRENT or mutableFlag)
    }

    companion object {
        const val ONGOING_ID = 4811
        const val OPEN_JOB = "com.legion.orion.rebuild.OPEN_JOB"
        const val OVERVIEW = "com.legion.orion.rebuild.OVERVIEW"
        const val JOB = "job"
        const val REPLY = "reply"
        const val REQUEST = "request"
        private const val JOB_NOTIFICATION = 4812
        private const val FINISHED_NOTIFICATION = 4813
        private const val WORK = "orion.workspace"
        private const val ALERTS = "orion.jobs"
        private const val FINISHED = "orion.finished"
    }
}

class JobResponseReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val job = intent.getStringExtra(WorkNotifications.JOB) ?: return
        val request = intent.getStringExtra(WorkNotifications.REQUEST) ?: return
        val value = when (intent.action) {
            "allow", "deny" -> intent.action
            WorkNotifications.REPLY -> RemoteInput.getResultsFromIntent(intent)?.getCharSequence(WorkNotifications.REPLY)?.toString()
            else -> null
        } ?: return
        ShellStore.get(context).jobs.respond(job, value, request)
    }
}
