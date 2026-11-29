package com.asmhanif.bachelorbill

import android.app.Application
import android.content.Intent
import androidx.core.content.ContextCompat
import com.asmhanif.bachelorbill.data.Repository
import com.asmhanif.bachelorbill.sync.SyncEngine
import com.asmhanif.bachelorbill.sync.SyncService
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BillApp : Application() {
    lateinit var repo: Repository
        private set
    lateinit var sync: SyncEngine
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    override fun onCreate() {
        super.onCreate()
        Notifier.ensureChannels(this)
        repo = Repository(this)
        sync = SyncEngine(this, repo)
        // A notice posted by an admin on any device -> a notification on every other device.
        scope.launch { repo.events.collect { Notifier.notice(this@BillApp, it) } }
    }

    /** Starts syncing (and the foreground service when background sync is on). Safe to call repeatedly. */
    fun startSync() {
        sync.start()
        val m = repo.meta.value
        if (m.background && m.groups.isNotEmpty() && sync.isStarted()) {
            runCatching { ContextCompat.startForegroundService(this, Intent(this, SyncService::class.java)) }
        }
    }

    fun stopSync() {
        stopService(Intent(this, SyncService::class.java))
        sync.stop()
    }
}
