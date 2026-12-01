package com.asmhanif.bachelorbill

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.asmhanif.bachelorbill.data.AppEvent

object Notifier {
    const val CHANNEL_NOTICE = "notices"
    const val CHANNEL_REQUESTS = "requests"
    const val CHANNEL_SYNC = "sync"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_NOTICE, "Notice board", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "New notices posted by your group admins" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_REQUESTS, "Join requests", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "People asking to join your group, and answers to your own requests" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SYNC, "Background sync", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Shown while the app keeps your group in sync" }
        )
    }

    fun show(ctx: Context, e: AppEvent) {
        when (e) {
            is AppEvent.NoticePosted -> post(ctx, "n:${e.groupId}:${e.id}", CHANNEL_NOTICE, "${e.groupName}: ${e.notice.title}", e.notice.body)
            is AppEvent.JoinRequest -> post(
                ctx, "j:${e.groupId}:${e.memberId}", CHANNEL_REQUESTS,
                "${e.groupName}: new join request", "${e.memberName} wants to join. Open Group → Pending Join Requests to approve.",
            )
            is AppEvent.Decision -> post(
                ctx, "d:${e.groupId}:${e.approved}", CHANNEL_REQUESTS,
                e.groupName, if (e.approved) "Your request was approved. Welcome!" else "Your join request was declined.",
            )
        }
    }

    private fun post(ctx: Context, key: String, channel: String, title: String, text: String) {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(
            ctx, key.hashCode(), Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, channel)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle(title)
            .setContentText(text)
            .setStyle(NotificationCompat.BigTextStyle().bigText(text))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(key.hashCode(), n) } // SecurityException if permission was revoked meanwhile
    }
}
