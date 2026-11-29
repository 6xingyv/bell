// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.ListeningGroup
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayEvent
import com.mocharealm.bell.domain.model.SyncPlayGroupEvent
import com.mocharealm.bell.domain.model.SyncPlayQueue
import com.mocharealm.bell.domain.model.SyncPlayQueueReason
import com.mocharealm.bell.domain.model.SyncPlayRepeatMode
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.model.SyncPlayResponse
import com.mocharealm.bell.domain.model.SyncPlayServerTime
import com.mocharealm.bell.domain.model.SyncPlayShuffleMode
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.ListeningSession
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
class ListeningRegressionTest {
    private val session = Session("http://server", "fixture-token", User("user"), "device")

    @Test
    fun queueLookupFailureDoesNotDisconnectOrLeaveGroup() = runTest {
        val events = MutableSharedFlow<SyncPlayEvent>()
        val requests = mutableListOf<SyncPlayAction>()
        val errors = mutableListOf<Exception>()
        var attempts = 0
        val repository =
            object : SyncPlayRepository {
                override suspend fun users(session: Session) = listOf(User("user", "Listener"))

                override suspend fun groups(session: Session) = listOf(group)

                override suspend fun serverTime(session: Session) =
                    SyncPlayServerTime(
                        Clock.System.now().toEpochMilliseconds(),
                        Clock.System.now().toEpochMilliseconds(),
                    )

                override suspend fun request(
                    session: Session,
                    request: SyncPlayRequest,
                ): SyncPlayResponse {
                    requests += request.action
                    return SyncPlayResponse()
                }

                override fun events(session: Session) = events
            }
        val listening =
            ListeningSession(
                repository,
                backgroundScope,
                { _, _, _, _ ->
                    attempts++
                    if (attempts == 1) error("metadata request failed")
                },
                { _, _ -> },
                { AudioSnapshot() },
                errors::add,
            )

        try {
            listening.connect(session)
            runCurrent()
            events.emit(SyncPlayEvent.Connected)
            runCurrent()
            events.emit(SyncPlayEvent.GroupChanged(SyncPlayGroupEvent.Joined(group)))
            runCurrent()
            events.emit(SyncPlayEvent.GroupChanged(SyncPlayGroupEvent.QueueChanged(queue)))
            runCurrent()
            assertEquals(1, errors.size)
            assertTrue(listening.state.value.connected)
            assertEquals("group", listening.state.value.group?.id)
            events.emit(SyncPlayEvent.GroupChanged(SyncPlayGroupEvent.QueueChanged(queue)))
            runCurrent()
            assertEquals(2, attempts)
            assertTrue(SyncPlayAction.Ready in requests)
            assertFalse(SyncPlayAction.Leave in requests)
            assertEquals("Listener", listening.state.value.entries.single().userName)
        } finally {
            listening.connect(null)
        }
    }

    private val group = ListeningGroup("group", "Test", listOf("Listener"))

    private val queue =
        SyncPlayQueue(
            groupId = "group",
            entries = listOf(ListeningEntry("song", "entry", "user", "Listener")),
            playingIndex = 0,
            positionMs = 0,
            isPlaying = false,
            shuffleMode = SyncPlayShuffleMode.Sorted,
            repeatMode = SyncPlayRepeatMode.RepeatNone,
            reason = SyncPlayQueueReason.NewPlaylist,
        )
}
