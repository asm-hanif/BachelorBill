package com.asmhanif.bachelorbill.sync

import android.app.Notification
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import com.asmhanif.bachelorbill.BillApp
import com.asmhanif.bachelorbill.MainActivity
import com.asmhanif.bachelorbill.Notifier
import com.asmhanif.bachelorbill.R
import android.app.PendingIntent

/** Keeps the process (and therefore Bluetooth sync + notice alerts) alive when the app is not on screen. */
class SyncService : Service() {
    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        Notifier.ensureChannels(this)
        val open = PendingIntent.getActivity(
            this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        val n: Notification = NotificationCompat.Builder(this, Notifier.CHANNEL_SYNC)
            .setSmallIcon(R.drawable.ic_stat_sync)
            .setContentTitle("BachelorBill is syncing")
            .setContentText("Keeping your group up to date online with Firebase Cloud")
            .setContentIntent(open)
            .setOngoing(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
        val type = if (Build.VERSION.SDK_INT >= 34) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        try {
            ServiceCompat.startForeground(this, 1, n, type)
        } catch (e: Exception) {
            stopSelf()
            return START_NOT_STICKY
        }
        (application as BillApp).sync.start()
        return START_STICKY
    }
}
