package com.asmhanif.bachelorbill.sync

import android.content.Context
import com.asmhanif.bachelorbill.data.Repository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class SyncStatus(
    val running: Boolean = false,
    val internet: Boolean = false,
    val lastSync: Long = 0L,
    val error: String? = null,
)

/**
 * Online Real-Time Cloud Sync Engine powered by Google Firebase Firestore (Project: bachelorbill-18257).
 */
class SyncEngine(private val ctx: Context, private val repo: Repository) : TransportHandler {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val firebase = FirebaseTransport(ctx, repo, this)
    private var started = false
    private var watch: Job? = null

    init {
        repo.opSink = { groupId, ops ->
            scope.launch {
                firebase.uploadOps(groupId, ops)
                _status.update { it.copy(lastSync = System.currentTimeMillis()) }
            }
        }
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        _status.update { it.copy(running = true, error = null) }
        firebase.start()
        watch = scope.launch {
            repo.meta.map { m -> m.groups.map { it.code } }.distinctUntilChanged().collect {
                firebase.refresh()
                refreshStatus()
            }
        }
    }

    @Synchronized
    fun stop() {
        if (!started) return
        started = false
        watch?.cancel()
        firebase.stop()
        _status.update { SyncStatus(lastSync = it.lastSync) }
    }

    fun syncNow() {
        scope.launch {
            firebase.refresh()
            refreshStatus()
        }
    }

    fun isStarted() = started

    override fun onPeerUp(t: Transport, peerId: String) = refreshStatus()
    override fun onPeerDown(t: Transport, peerId: String) = refreshStatus()
    override fun onLine(t: Transport, peerId: String, line: String) = refreshStatus()

    private fun refreshStatus() {
        _status.update { it.copy(internet = firebase.peerCount() > 0) }
    }
}
