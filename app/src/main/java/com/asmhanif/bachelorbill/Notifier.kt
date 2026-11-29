package com.asmhanif.bachelorbill

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import com.asmhanif.bachelorbill.data.NoticeEvent

object Notifier {
    const val CHANNEL_NOTICE = "notices"
    const val CHANNEL_SYNC = "sync"

    fun ensureChannels(ctx: Context) {
        if (Build.VERSION.SDK_INT < 26) return
        val nm = ctx.getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_NOTICE, "Notice board", NotificationManager.IMPORTANCE_HIGH)
                .apply { description = "New notices posted by your group admins" }
        )
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL_SYNC, "Background sync", NotificationManager.IMPORTANCE_LOW)
                .apply { description = "Shown while the app keeps your group in sync" }
        )
    }

    fun notice(ctx: Context, e: NoticeEvent) {
        val nm = NotificationManagerCompat.from(ctx)
        if (!nm.areNotificationsEnabled()) return
        val open = PendingIntent.getActivity(
            ctx, e.id.hashCode(), Intent(ctx, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n = NotificationCompat.Builder(ctx, CHANNEL_NOTICE)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle("${e.groupName}: ${e.notice.title}")
            .setContentText(e.notice.body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(e.notice.body))
            .setContentIntent(open)
            .setAutoCancel(true)
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .build()
        runCatching { nm.notify(e.id.hashCode(), n) } // SecurityException if permission was revoked meanwhile
    }
}
