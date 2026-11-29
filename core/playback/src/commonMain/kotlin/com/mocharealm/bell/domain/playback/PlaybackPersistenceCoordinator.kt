// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class PlaybackPersistenceSnapshot(
    val session: Session,
    val checkpoint: PlaybackCheckpoint,
)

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
    private var nextSequence = 0L
    private var savedSequence = 0L

    private fun capture(): VersionedSnapshot? =
        snapshot()?.let { VersionedSnapshot(++nextSequence, it) }

    suspend fun persist() {
        val pending = capture() ?: return
        save(pending)
    }

    fun persistNow(): Job {
        val pending = capture()
        return scope.launch(dispatcher) {
            if (pending != null) save(pending)
        }
    }

    private suspend fun save(value: VersionedSnapshot) {
        mutex.withLock {
            if (value.sequence <= savedSequence) return
            try {
                checkpointStore.savePlayback(value.value.session, value.value.checkpoint)
                savedSequence = value.sequence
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
