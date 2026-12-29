// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PlaybackPersistenceSnapshot(
    val session: Session,
    val checkpoint: PlaybackCheckpoint,
)

internal data class PlaybackCheckpointOwner(
    val protocol: ServerProtocol, val server: String, val user: String,
)

internal fun Session.checkpointOwner() = PlaybackCheckpointOwner(protocol, storageServer, user.id)

/** Writes account-scoped snapshots in capture order, even when async saves start out of order. */
class PlaybackPersistenceCoordinator(
    private val scope: CoroutineScope,
    private val checkpointStore: PlaybackCheckpointStore,
    private val diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    private val snapshot: () -> PlaybackPersistenceSnapshot?,
    private val dispatcher: CoroutineDispatcher = Dispatchers.IO,
) {
    private data class VersionedSnapshot(
        val sequence: Long,
        val value: PlaybackPersistenceSnapshot,
    )

    private val mutex = Mutex()
    private val nextSequence = MutableStateFlow(0L)
    private data class Saved(val sequence: Long, val content: PlaybackCheckpoint, val durable: Boolean)
    private val savedByOwner = mutableMapOf<PlaybackCheckpointOwner, Saved>()

    internal suspend fun seed(session: Session, checkpoint: PlaybackCheckpoint?) {
        if (checkpoint == null) return
        mutex.withLock {
            val owner = session.checkpointOwner()
            if (savedByOwner[owner]?.durable != true)
                savedByOwner[owner] = Saved(nextSequence.value, checkpoint.copy(capturedAt = 0L), true)
        }
    }

    private fun capture(): VersionedSnapshot? =
        snapshot()?.let { VersionedSnapshot(nextSequence.updateAndGet { it + 1L }, it) }

    suspend fun persist() {
        val pending = capture() ?: return
        withContext(dispatcher) { save(pending) }
    }

    fun persistNow(): Job {
        val pending = capture()
        return scope.launch(dispatcher) {
            if (pending != null) save(pending)
        }
    }

    private suspend fun save(value: VersionedSnapshot) {
        mutex.withLock {
            val session = value.value.session
            val owner = session.checkpointOwner()
            val checkpoint = value.value.checkpoint
            val content = checkpoint.copy(capturedAt = 0L)
            val previous = savedByOwner[owner]
            if (previous != null && value.sequence <= previous.sequence) return
            if (previous?.content == content ||
                (previous?.durable != true && content.queue.isEmpty() && content.history.isNullOrEmpty())
            ) {
                // A deduplicated save still supersedes an older queued coroutine.
                savedByOwner[owner] = Saved(value.sequence, content, previous?.durable == true)
                return
            }
            try {
                checkpointStore.savePlayback(session, checkpoint)
                savedByOwner[owner] = Saved(value.sequence, content, true)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                diagnostics.record(
                    DiagnosticCode.PlaybackCheckpointWriteFailure,
                    e::class.simpleName,
                )
            }
        }
    }
}
