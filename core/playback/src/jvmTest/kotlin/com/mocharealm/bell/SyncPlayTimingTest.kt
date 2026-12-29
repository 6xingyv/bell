// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.ListeningGroup
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayCommandEvent
import com.mocharealm.bell.domain.model.SyncPlayEvent
import com.mocharealm.bell.domain.model.SyncPlayGroupEvent
import com.mocharealm.bell.domain.model.SyncPlayQueue
import com.mocharealm.bell.domain.model.SyncPlayQueueReason
import com.mocharealm.bell.domain.model.SyncPlayRepeatMode
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.model.SyncPlayResponse
import com.mocharealm.bell.domain.model.SyncPlayShuffleMode
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.ListeningSession
import com.mocharealm.bell.domain.playback.syncPlayBuffering
import com.mocharealm.bell.domain.repository.NoopSyncPlayRepository
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class SyncPlayTimingTest {
    private val audio = MutableStateFlow(AudioSnapshot())
    private val events = MutableSharedFlow<SyncPlayEvent>()
    private val commands = mutableListOf<Pair<SyncPlayAction, Long?>>()
    private val requests = mutableListOf<SyncPlayAction>()

    @Test
    fun enablingSingMidTrackDoesNotPauseGroupOrRepeatTheSameCorrection() = runTest {
        connect()
        schedule(SyncPlayAction.Unpause, 0, 0)
        audio.value = AudioSnapshot(paused = false)
        advanceTimeBy(1000)
        audio.value = AudioSnapshot(1000, paused = false, processingLatencyMs = 422)
        advanceTimeBy(200)
        // Android infers a stall while foundation.audio fills its separator and stem lanes.
        audio.value = audio.value.copy(buffering = true)
        advanceTimeBy(300)
        audio.value = audio.value.copy(positionMs = 1078, buffering = false)
        advanceTimeBy(500)
        audio.value = audio.value.copy(positionMs = 1578)
        runCurrent()
        assertEquals(listOf(SyncPlayAction.Ready), requests)
        assertEquals(2, commands.size)
        assertEquals(SyncPlayAction.Correct, commands.last().first)
        assertEquals(2422L, commands.last().second)

        // The corrected seek also costs 422 ms; the presented position now matches the group.
        audio.value = audio.value.copy(positionMs = 2422, buffering = true)
        advanceTimeBy(400)
        audio.value = audio.value.copy(buffering = false)
        advanceTimeBy(1600)
        audio.value = audio.value.copy(positionMs = 4000)
        runCurrent()
        assertEquals(2, commands.size)
        assertEquals(listOf(SyncPlayAction.Ready), requests)

        // Turning Sing off restores ordinary drift correction.
        advanceTimeBy(2000)
        audio.value = AudioSnapshot(5500, paused = false)
        runCurrent()
        assertEquals(6000L, commands.last().second)
    }

    @Test
    fun scheduledRestartPrimesBeforeTheDeadlineWithoutMovingTheGroupAnchor() = runTest {
        audio.value = AudioSnapshot(processingLatencyMs = 422)
        connect()
        schedule(SyncPlayAction.Unpause, 1000, 2000)
        advanceTimeBy(578)
        assertTrue(commands.isEmpty())
        runCurrent()
        assertEquals(2000L, commands.single().second)
        advanceTimeBy(2000)
        audio.value = audio.value.copy(positionMs = 3578, paused = false)
        runCurrent()
        assertEquals(1, commands.size)

        schedule(SyncPlayAction.Pause, 3000, 4000)
        advanceTimeBy(422)
        assertEquals(1, commands.size)
        runCurrent()
        assertEquals(4000L, commands.last().second)
        audio.value = audio.value.copy(positionMs = 4000, paused = true)
        schedule(SyncPlayAction.Unpause, 3100, 4000)
        // Only 100 ms of the 422 ms cost can be hidden before this deadline.
        assertEquals(4322L, commands.last().second)
    }

    @Test
    fun realBufferingIsReportedOnceEvenWithContinuousSamples() = runTest {
        connect()
        audio.value = AudioSnapshot(paused = false, buffering = true, processingLatencyMs = 422)
        repeat(4) {
            advanceTimeBy(100)
            audio.value = audio.value.copy(sampledAt = currentTime)
        }
        assertEquals(listOf(SyncPlayAction.Ready), requests)
        advanceTimeBy(22)
        runCurrent()
        assertEquals(SyncPlayAction.Buffering, requests.last())
        audio.value = audio.value.copy(buffering = false)
        runCurrent()
        assertEquals(
            listOf(SyncPlayAction.Ready, SyncPlayAction.Buffering, SyncPlayAction.Ready),
            requests,
        )

        audio.value = AudioSnapshot(paused = false, buffering = true)
        runCurrent()
        assertEquals(SyncPlayAction.Buffering, requests.last())
    }

    private suspend fun TestScope.connect() {
        val repository =
            object : SyncPlayRepository by NoopSyncPlayRepository {
                override fun events(session: Session) = events

                override suspend fun request(
                    session: Session,
                    request: SyncPlayRequest,
                ): SyncPlayResponse {
                    requests += request.action
                    return SyncPlayResponse()
                }
            }
        val listening =
            ListeningSession(
                repository,
                backgroundScope,
                { _, _, _, _ -> },
                { action, position -> commands += action to position },
                { audio.value },
                { throw it },
                clock =
                    object : Clock {
                        override fun now() = Instant.fromEpochMilliseconds(currentTime)
                    },
            )
        listening.connect(Session("https://server", "token", User("user"), "device"))
        backgroundScope.launch {
            audio.syncPlayBuffering().drop(1).collect {
                if (it) listening.buffering() else listening.ready()
            }
        }
        runCurrent()
        events.emit(SyncPlayEvent.GroupChanged(SyncPlayGroupEvent.Joined(ListeningGroup("group"))))
        val queue =
            SyncPlayQueue(
                "group",
                entries = listOf(ListeningEntry("song", "entry")),
                playingIndex = 0,
                positionMs = 0,
                isPlaying = false,
                shuffleMode = SyncPlayShuffleMode.Sorted,
                repeatMode = SyncPlayRepeatMode.RepeatNone,
                reason = SyncPlayQueueReason.NewPlaylist,
            )
        events.emit(SyncPlayEvent.GroupChanged(SyncPlayGroupEvent.QueueChanged(queue)))
        runCurrent()
    }

    private suspend fun TestScope.schedule(action: SyncPlayAction, at: Long, position: Long) {
        events.emit(
            SyncPlayEvent.CommandScheduled(
                SyncPlayCommandEvent("group", "entry", currentTime, at, action, position)
            )
        )
        runCurrent()
    }
}
