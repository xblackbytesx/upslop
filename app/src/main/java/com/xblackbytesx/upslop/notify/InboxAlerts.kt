// SPDX-License-Identifier: AGPL-3.0-or-later
// Copyright (C) 2026 xblackbytesx

package com.xblackbytesx.upslop.notify

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.job.JobInfo
import android.app.job.JobParameters
import android.app.job.JobScheduler
import android.app.job.JobService
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import com.xblackbytesx.upslop.MainActivity
import com.xblackbytesx.upslop.R
import com.xblackbytesx.upslop.data.InboxNotifier
import com.xblackbytesx.upslop.graph
import com.xblackbytesx.upslop.reddit.InboxItem
import com.xblackbytesx.upslop.reddit.InboxKind
import com.xblackbytesx.upslop.ui.common.Format
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/**
 * New replies, mentions and messages as one system notification
 * (decision 33), updated in place: one entry says who and what, several
 * are listed. Tapping it opens the inbox.
 */
class SystemInboxNotifier(private val context: Context) : InboxNotifier {
    private val manager = context.getSystemService(NotificationManager::class.java)

    override fun show(fresh: List<InboxItem>, unread: Int) {
        if (!canNotify(context)) return
        ensureChannel()
        val first = fresh.first()
        val builder = Notification.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_launcher_monochrome)
            .setContentIntent(openInbox())
            .setAutoCancel(true)
            .setNumber(unread)
            .setCategory(if (first.kind == InboxKind.MESSAGE) Notification.CATEGORY_MESSAGE else Notification.CATEGORY_SOCIAL)
        if (fresh.size == 1) {
            builder.setContentTitle(headline(first))
                .setContentText(Format.preview(first.body))
                .setStyle(Notification.BigTextStyle().bigText(Format.preview(first.body)))
        } else {
            val style = Notification.InboxStyle()
            fresh.take(6).forEach { style.addLine(headline(it) + ": " + Format.preview(it.body)) }
            if (fresh.size > 6) style.setSummaryText("+${fresh.size - 6} more")
            builder.setContentTitle("${fresh.size} new in your inbox")
                .setContentText(fresh.joinToString(", ") { it.author ?: "Reddit" })
                .setStyle(style)
        }
        manager.notify(ID, builder.build())
    }

    override fun clear() = manager.cancel(ID)

    private fun ensureChannel() {
        if (manager.getNotificationChannel(CHANNEL) != null) return
        manager.createNotificationChannel(
            NotificationChannel(CHANNEL, "Replies and messages", NotificationManager.IMPORTANCE_DEFAULT).apply {
                description = "Replies to your posts and comments, mentions and private messages."
            },
        )
    }

    private fun openInbox(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java).setAction(ACTION_OPEN_INBOX).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
        PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
    )

    companion object {
        const val CHANNEL = "inbox"
        const val ID = 33
        const val ACTION_OPEN_INBOX = "com.xblackbytesx.upslop.OPEN_INBOX"

        fun canNotify(context: Context): Boolean =
            context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED &&
                context.getSystemService(NotificationManager::class.java).areNotificationsEnabled()

        /** "carol replied to your comment": who, and what kind of entry. */
        fun headline(item: InboxItem): String {
            val who = item.author?.let { "u/$it" } ?: item.subreddit?.let { "r/$it" } ?: "Reddit"
            return when (item.kind) {
                InboxKind.COMMENT_REPLY -> "$who replied to your comment"
                InboxKind.POST_REPLY -> "$who replied to your post"
                InboxKind.MENTION -> "$who mentioned you"
                InboxKind.MESSAGE -> "$who: ${item.subject}"
            }
        }
    }
}

/**
 * The background inbox check (decision 33): a periodic platform job, no
 * Google services and no extra library. Android runs it about every
 * [PERIOD_MS] when there is a network, batched with other apps' work.
 */
class InboxJob : JobService() {
    private var job: Job? = null

    override fun onStartJob(params: JobParameters): Boolean {
        val graph = applicationContext.graph
        // The account's own scope: signing out ends its check.
        val session = graph.session
        job = session.scope.launch {
            try {
                if (graph.auth.username != null && graph.settings.current.inboxAlerts) session.inbox.check(notify = true)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                // Reddit unreachable or the limit used up: the next run tries again.
            }
        }.also { it.invokeOnCompletion { jobFinished(params, false) } }
        return true
    }

    override fun onStopJob(params: JobParameters): Boolean {
        job?.cancel()
        return true
    }

    companion object {
        private const val JOB_ID = 33
        const val PERIOD_MS = 30 * 60_000L

        /** Schedules the check while [on] (signed in, alerts on), cancels it otherwise. Idempotent. */
        fun sync(context: Context, on: Boolean) {
            val scheduler = context.getSystemService(JobScheduler::class.java) ?: return
            if (!on) {
                scheduler.cancel(JOB_ID)
                return
            }
            if (scheduler.getPendingJob(JOB_ID) != null) return
            scheduler.schedule(
                JobInfo.Builder(JOB_ID, ComponentName(context, InboxJob::class.java))
                    .setPeriodic(PERIOD_MS, 10 * 60_000L)
                    .setRequiredNetworkType(JobInfo.NETWORK_TYPE_ANY)
                    .setPersisted(true)
                    .build(),
            )
        }
    }
}
