// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import com.mocharealm.bell.domain.playback.PlaybackCheckpointCoordinator
import com.mocharealm.bell.domain.playback.PlaybackCheckpointState
import com.mocharealm.bell.domain.playback.PlaybackCheckpointStore
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.NoLocalMediaLibrary
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.runBlocking
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackCheckpointCoordinatorTest {
    private class Sessions(initial: Session?) : ActiveSessionRepository {
        private val mutable = MutableStateFlow(initial)

        override val current = mutable.asStateFlow()

        override fun setCurrent(session: Session?) {
            mutable.value = session
        }
    }

    private class MemoryCheckpointStore : PlaybackCheckpointStore {
        var saved: Pair<Session, PlaybackCheckpoint>? = null

        override suspend fun loadPlayback(session: Session) = saved?.second

        override suspend fun savePlayback(session: Session, checkpoint: PlaybackCheckpoint) {
            saved = session to checkpoint
        }
    }

    @Test
    fun restoreGateBlocksWritesUntilRecoveryApplicationFinishes() = runBlocking {
        val session = Session("https://music.example", "token", User("user"), "device")
        val item = Item("track")
        val state =
            PlaybackCheckpointState(
                queue = listOf(item),
                index = 0,
                positionMs = 1250,
                shuffle = true,
                repeat = false,
                repeatOne = false,
                queueKeys = listOf(7L),
                history = listOf(PlaybackHistoryEntry(6L, Item("previous"))),
                manualQueueCount = 0,
                context = "album",
                autoPlay = true,
                autoMix = false,
                unshuffledKeys = listOf(7L),
            )
        val sessions = Sessions(session)
        val storage = MemoryCheckpointStore()
        val coordinator =
            PlaybackCheckpointCoordinator(
                CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                sessions,
                storage,
                NoLocalMediaLibrary,
                checkpointState = { state },
            )

        coordinator.loadRecovery(session)
        coordinator.persist()
        assertEquals(null, storage.saved)

        coordinator.finishRestore(session)
        coordinator.persist()
        assertEquals(session, storage.saved?.first)
        assertEquals(listOf(item), storage.saved?.second?.queue)
        assertEquals(1250, storage.saved?.second?.positionMs)
        assertEquals(listOf(6L), storage.saved?.second?.history?.map { it.key })
        assertEquals("album", storage.saved?.second?.context)
    }
}
