// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Owns SyncPlay command routing, request serialization and listening-session lifecycle. */
class SyncPlayPlaybackCoordinator(
    repository: SyncPlayRepository,
    scope: CoroutineScope,
    private val snapshot: () -> ListeningCommandState,
    applyQueue: suspend (List<ListeningEntry>, Int, Long, Boolean) -> Unit,
    applyCommand: suspend (SyncPlayAction, Long?) -> Unit,
    audioSnapshot: () -> AudioSnapshot,
    private val moveQueueLocally: (Long, Long) -> Unit,
    private val moveEntriesLocally: (Int, Int) -> Unit,
    private val onError: (Exception) -> Unit,
    onLibraryChanged: (Boolean) -> Unit = {},
    diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    onRemotePlayback: suspend (Session, RemotePlaybackCommand) -> Unit = { _, _ -> },
) {
    private val scope = scope
    private val requestMutex = Mutex()
    private var applyingServerQueue = false
    private val session =
        ListeningSession(
            repository = repository,
            scope = scope,
            queue = { entries, index, position, changed ->
                applyingServerQueue = true
                try {
                    applyQueue(entries, index, position, changed)
                } finally {
                    applyingServerQueue = false
                }
            },
            command = applyCommand,
            snapshot = audioSnapshot,
            error = onError,
            libraryChanged = onLibraryChanged,
            diagnostics = diagnostics,
            remotePlayback = onRemotePlayback,
        )

    val state: StateFlow<ListeningState> = session.state

    fun connect(value: Session?) = session.connect(value)

    fun moveEntriesLocally(from: Int, to: Int) = session.moveEntriesLocally(from, to)

    fun route(command: ListeningCommand): Boolean {
        if (applyingServerQueue) return false
        val route = ListeningCommandRouter.route(command, snapshot()) ?: return false
        route.request?.let { request ->
            scope.launch {
                try {
                    requestMutex.withLock { session.request(request) }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    onError(e)
                }
            }
        }
        route.moveQueue?.let { (from, to) -> moveQueueLocally(from, to) }
        route.moveEntries?.let { (from, to) -> moveEntriesLocally(from, to) }
        return true
    }

    suspend fun refreshGroups() = session.refreshGroups()

    suspend fun create(name: String) = session.create(name)

    suspend fun join(id: String) = session.join(id)

    suspend fun leave(preservePlayback: Boolean = false) = session.leave(preservePlayback)

    suspend fun request(request: SyncPlayRequest) = session.request(request)

    suspend fun ready() = session.ready()

    suspend fun buffering() = session.buffering()
}
