// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import com.mocharealm.bell.domain.playback.PlaybackCheckpointStore
import com.mocharealm.bell.domain.playback.PlaybackPersistenceCoordinator
import com.mocharealm.bell.domain.playback.PlaybackPersistenceSnapshot
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.test.runTest

class PlaybackPersistenceCoordinatorTest {
    @Test
    fun olderAsyncSnapshotCannotOverwriteNewerWhenWritesStartInReverseOrder() = runTest {
        val dispatcher = QueuedDispatcher()
        val scope = CoroutineScope(SupervisorJob() + dispatcher)
        val saved = mutableListOf<PlaybackCheckpoint>()
        val session = Session("http://localhost", "token", User("user"), "device")
        val store =
            object : PlaybackCheckpointStore {
                override suspend fun loadPlayback(session: Session): PlaybackCheckpoint? = null

                override suspend fun savePlayback(
                    session: Session,
                    checkpoint: PlaybackCheckpoint,
                ) {
                    saved += checkpoint
                }
            }
        var position = 10L
        val coordinator =
            PlaybackPersistenceCoordinator(
                scope,
                store,
                snapshot = {
                    PlaybackPersistenceSnapshot(
                        session,
                        PlaybackCheckpoint(emptyList(), 0, position),
                    )
                },
                dispatcher = dispatcher,
            )

        try {
            val older = coordinator.persistNow()
            position = 20L
            val newer = coordinator.persistNow()

            dispatcher.runLast()
            dispatcher.runLast()
            older.join()
            newer.join()

            assertEquals(listOf(20L), saved.map { it.positionMs })
        } finally {
            scope.cancel()
        }
    }

    private class QueuedDispatcher : CoroutineDispatcher() {
        private val tasks = mutableListOf<Runnable>()

        override fun dispatch(context: CoroutineContext, block: Runnable) {
            tasks += block
        }

        fun runLast() {
            tasks.removeAt(tasks.lastIndex).run()
        }
    }
}
