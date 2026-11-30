// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.ListeningGroup
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayAction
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
import com.mocharealm.bell.domain.playback.PlaybackCheckpoint
import com.mocharealm.bell.domain.repository.NoopSyncPlayRepository
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemotePlaybackPosition
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.ui.playback.RemotePlaybackState
import com.mocharealm.bell.ui.playback.RemotePlayerTarget
import com.mocharealm.bell.ui.playback.RemoteSeek
import com.mocharealm.bell.ui.playback.RemoteTransfer
import com.mocharealm.bell.ui.playback.playerDevice
import com.mocharealm.bell.ui.playback.returnedQueue
import com.mocharealm.bell.ui.playback.withRemoteQueue
import com.mocharealm.bell.ui.screen.player.PlayerAudioUiState
import com.mocharealm.bell.ui.screen.player.PlayerState
import com.mocharealm.bell.ui.screen.player.displaying
import com.mocharealm.bell.ui.utils.RemotePlaybackCursor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class RemotePlaybackDiscoveryTest {
    @Test
    fun takingOverDeviceUsesItsQueueOrderAndCurrentOccurrence() {
        val repeated = Item("song", "Repeated")
        val middle = Item("middle", "Between repeats")
        val local = PlaybackCheckpoint(emptyList(), -1, 0L, autoPlay = true)
        val source =
            RemotePlaybackDevice(
                "device",
                item = repeated,
                queue =
                    listOf(
                        PlaybackQueueEntry(repeated.id, "entry-1"),
                        PlaybackQueueEntry(middle.id, "entry-2"),
                        PlaybackQueueEntry(repeated.id, "entry-3"),
                    ),
                playingEntryId = "entry-3",
            )
        val result = local.withRemoteQueue(source, mapOf(middle.id to middle), 12_345L)

        assertEquals(listOf(repeated, middle, repeated), result.queue)
        assertEquals(2, result.index)
        assertEquals(12_345L, result.positionMs)
        assertTrue(result.autoPlay)
    }

    @Test
    fun handoffShowsBufferingTrackAndKeepsDeviceAndQueueUntilServerPublishesThem() {
        val track = Item("song", "Source")
        val next = Item("next", "Next")
        val checkpoint = PlaybackCheckpoint(listOf(track, next), 0, 8000, autoPlay = true)
        val transfer = RemoteTransfer(idle, checkpoint)
        val switching =
            RemotePlaybackState(selectedId = idle.id, transfer = transfer)
                .withDevices(emptyList(), 1L)

        assertEquals(idle, switching.target)
        val pending = requireNotNull(switching.playerDevice())
        assertEquals(track, pending.item)
        assertTrue(pending.buffering)
        assertEquals(listOf("song", "next"), pending.entries.map { it.id })

        val active =
            switching
                .copy(transfer = transfer.copy(buffering = false))
                .withDevices(
                    listOf(idle.copy(item = next)),
                    2L,
                )
                .playerDevice()
        assertEquals("source:1", active?.playingEntryId)
        assertEquals(listOf("song", "next"), active?.entries?.map { it.id })
    }

    @Test
    fun returningUpdatedQueuePreservesInfiniteContinuationAndRepeatModes() {
        val track = Item("song", "Source")
        val next = Item("next", "Next")
        val checkpoint =
            PlaybackCheckpoint(
                listOf(track),
                0,
                8000,
                repeat = true,
                repeatOne = true,
                autoPlay = true,
                queueKeys = listOf(4L),
            )

        assertEquals(
            checkpoint.copy(
                queue = listOf(track, next),
                index = 1,
                positionMs = 9000,
                queueKeys = emptyList(),
            ),
            checkpoint.returnedQueue(listOf(track, next), 1, 9000),
        )
    }

    @Test
    fun remotePlaybackDoesNotReplaceLocalSyncPlayConnection() {
        val group = ListeningGroup("group", participants = listOf("Account", "Account"))
        val listening = ListeningState(groups = listOf(group), connected = true)
        val local =
            PlayerState(
                null,
                emptyList(),
                -1,
                PlayerAudioUiState(),
                LyricDocument(),
                false,
                false,
                false,
                false,
                emptyList(),
                listening = listening,
            )

        assertEquals(
            listening,
            local.displaying(RemotePlayerTarget("remote", "Remote", null, true, false)).listening,
        )
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    @Test
    fun devicesOfOneAccountJoinIndependentlyWhileRemoteCommandsAreWaiting() = runTest {
        val account = User("account", "Account")
        val group = ListeningGroup("group", participants = listOf(account.name, account.name))
        val events = listOf("A", "B").associateWith { Channel<SyncPlayEvent>(Channel.UNLIMITED) }
        val joined = mutableListOf<String>()
        val ready = mutableListOf<Pair<String, String?>>()
        val loaded = mutableListOf<Pair<String, String>>()
        val playingQueue =
            SyncPlayQueue(
                group.id,
                entries = listOf(ListeningEntry("song", "entry")),
                playingIndex = 0,
                positionMs = 12_345L,
                isPlaying = true,
                shuffleMode = SyncPlayShuffleMode.Sorted,
                repeatMode = SyncPlayRepeatMode.RepeatNone,
                reason = SyncPlayQueueReason.NewPlaylist,
            )
        val remoteStarted = CompletableDeferred<Unit>()
        val remoteDone = CompletableDeferred<Unit>()
        val repository =
            object : SyncPlayRepository by NoopSyncPlayRepository {
                override fun events(session: Session) =
                    events.getValue(session.deviceId).receiveAsFlow()

                override suspend fun request(
                    session: Session,
                    request: SyncPlayRequest,
                ): SyncPlayResponse {
                    if (request.action == SyncPlayAction.Join) {
                        joined += session.deviceId
                        events
                            .getValue(session.deviceId)
                            .send(
                                SyncPlayEvent.GroupChanged(
                                    SyncPlayGroupEvent.QueueChanged(playingQueue)
                                )
                            )
                        events
                            .getValue(session.deviceId)
                            .send(SyncPlayEvent.GroupChanged(SyncPlayGroupEvent.Joined(group)))
                    }
                    if (request.action == SyncPlayAction.Ready)
                        ready += session.deviceId to request.playlistItemId
                    return SyncPlayResponse()
                }
            }
        fun device(id: String) =
            ListeningSession(
                    repository,
                    backgroundScope,
                    { entries, index, _, _ -> loaded += id to entries[index].id },
                    { _, _ -> },
                    { AudioSnapshot() },
                    { throw it },
                    remotePlayback = { _, _ ->
                        remoteStarted.complete(Unit)
                        remoteDone.await()
                    },
                )
                .also { it.connect(Session("https://server", "token-$id", account, id)) }
        val first = device("A")
        val second = device("B")
        events.getValue("B").send(SyncPlayEvent.RemotePlayback(RemotePlaybackCommand.SelectOutput))
        runCurrent()
        remoteStarted.await()
        first.join(group.id)
        second.join(group.id)
        runCurrent()

        assertEquals(listOf("A", "B"), joined)
        assertEquals(group, first.state.value.group)
        assertEquals(group, second.state.value.group)
        assertEquals(listOf("A" to "entry", "B" to "entry"), loaded)
        assertEquals(listOf<Pair<String, String?>>("A" to "entry", "B" to "entry"), ready)
        remoteDone.complete(Unit)
    }

    private val idle = RemotePlaybackDevice("idle")
    private val playing =
        RemotePlaybackDevice(
            "playing",
            item = Item("song", "Track"),
            playback = RemotePlaybackPosition(),
        )

    @Test
    fun idlePlayerExposesAnActiveRemoteWhileLocalPlaybackTakesPriority() {
        val discovered =
            RemotePlaybackState(followRemote = true).withDevices(listOf(idle, playing), 1L)

        assertEquals(playing, discovered.target)
        assertNull(discovered.selectedId)
        assertNull(discovered.copy(followRemote = false).target)
    }

    @Test
    fun automaticRemoteObservationEndsWhenDevicePausesOrStops() {
        val discovered = RemotePlaybackState(followRemote = true).withDevices(listOf(playing), 1L)
        val paused = playing.copy(playback = RemotePlaybackPosition(paused = true))
        val noLongerPlaying = discovered.withDevices(listOf(idle, paused), 2L)

        assertNull(noLongerPlaying.target)
        assertNull(noLongerPlaying.observedId)
        assertNull(noLongerPlaying.withDevices(listOf(idle, paused.copy(item = null)), 3L).target)
    }

    @Test
    fun explicitOutputChoicesTakePriorityOverDiscovery() {
        val discovered =
            RemotePlaybackState(followRemote = true).withDevices(listOf(idle, playing), 1L)

        assertNull(discovered.copy(preferLocal = true).target)
        assertEquals(idle, discovered.copy(selectedId = idle.id).target)
    }

    @Test
    fun lyricClockDoesNotRewindOnRepeatedOrSlightlyOlderReports() {
        val clock = RemotePlaybackCursor()
        val start = clock.update(12_000, 1000, false, null, 1000)
        val frame = clock.update(12_000, 1000, false, null, 2350)
        val repeated = clock.update(12_000, 2500, false, null, 2500)
        val delayed = clock.update(11_800, 3000, false, null, 3000)

        assertTrue(start < frame)
        assertTrue(frame < repeated)
        assertTrue(repeated < delayed)
    }

    @Test
    fun localSeekTakesEffectBeforeJellyfinConfirmsIt() {
        val clock = RemotePlaybackCursor()
        clock.update(30_000, 1000, false, null, 1000)
        val seek = RemoteSeek("target", "track", 20_000, 1100)

        assertEquals(20_000L, clock.update(30_000, 1000, false, seek, 1100))
        assertTrue(clock.update(30_500, 1500, false, seek, 1500) in 20_300L..20_550L)
    }

    @Test
    fun lyricClockAccountsForSampleAgeAndCatchesUpWithoutSlowSlew() {
        val clock = RemotePlaybackCursor()
        assertEquals(12_500L, clock.update(12_000, 1000, false, null, 1500))
        assertEquals(14_800L, clock.update(14_500, 2500, false, null, 2800))
    }
}
