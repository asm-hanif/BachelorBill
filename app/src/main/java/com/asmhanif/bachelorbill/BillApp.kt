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
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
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
        // Notices, join requests and approvals -> a notification, also while the app is closed.
        scope.launch { repo.events.collect { Notifier.show(this@BillApp, it) } }
        // The background service runs whenever background sync is on and there is at least one group.
        scope.launch {
            repo.ready.first { it }
            repo.meta.map { it.background && it.groups.isNotEmpty() }.distinctUntilChanged().collect { want ->
                if (want) startService() else stopService(Intent(this@BillApp, SyncService::class.java))
            }
        }
    }

    /** Starts syncing (and the foreground service when background sync is on). Safe to call repeatedly. */
    fun startSync() {
        sync.start()
        val m = repo.meta.value
        if (m.background && m.groups.isNotEmpty()) startService()
    }

    fun stopSync() {
        stopService(Intent(this, SyncService::class.java))
        sync.stop()
    }

    private fun startService() {
        // Android refuses to start a foreground service from the background; the app is then simply synced while open.
        runCatching { ContextCompat.startForegroundService(this, Intent(this, SyncService::class.java)) }
    }
}
