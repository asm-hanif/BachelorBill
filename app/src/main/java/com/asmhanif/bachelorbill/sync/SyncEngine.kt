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
    /** What the cloud holds per group (groupId -> info), for diagnostics on the join / pending screens. */
    val groups: Map<String, GroupCloudInfo> = emptyMap(),
)

/** Real-time cloud sync engine powered by Firebase Firestore. */
class SyncEngine(ctx: Context, private val repo: Repository) : SyncListener {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val _status = MutableStateFlow(SyncStatus())
    val status: StateFlow<SyncStatus> = _status.asStateFlow()

    private val firebase = FirebaseTransport(ctx, repo, this)
    private var started = false
    private var watch: Job? = null

    init {
        // Local changes are uploaded at once (Firestore queues them on disk if the phone is offline).
        repo.opSink = { groupId, ops -> firebase.upload(groupId, ops) }
        repo.groupRemovedSink = { groupId ->
            firebase.forgetGroup(groupId)
            _status.update { it.copy(groups = it.groups - groupId) }
        }
    }

    @Synchronized
    fun start() {
        if (started) return
        started = true
        _status.update { it.copy(running = true, error = null) }
        firebase.start()
        // The group list changes only after a group's data store exists, so listeners are never attached too early.
        watch = scope.launch {
            launch { repo.states.map { it.keys }.distinctUntilChanged().collect { firebase.refresh() } }
            // After a log-in the phone's data is handed to the account; only then can the account's groups be restored.
            launch { repo.meta.map { it.ownerUid }.distinctUntilChanged().collect { firebase.refresh() } }
        }
    }

    @Synchronized
    fun stop() {
        if (!started) return
        started = false
        watch?.cancel()
        firebase.stop()
        _status.update { SyncStatus(lastSync = it.lastSync, groups = it.groups) }
    }

    /** Manual "retry connection". */
    fun syncNow() {
        if (started) firebase.reconnect()
    }

    fun isStarted() = started

    override fun onState(connected: Boolean, error: String?) {
        _status.update { if (!started) it else it.copy(internet = connected, error = error) }
    }

    override fun onGroupInfo(groupId: String, info: GroupCloudInfo) {
        _status.update { if (it.groups[groupId] == info) it else it.copy(groups = it.groups + (groupId to info)) }
    }

    override fun onActivity() {
        _status.update { it.copy(lastSync = System.currentTimeMillis()) }
    }
}
