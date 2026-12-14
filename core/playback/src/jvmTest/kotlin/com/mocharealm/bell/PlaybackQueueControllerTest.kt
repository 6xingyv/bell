// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.playback.ListeningCommand
import com.mocharealm.bell.domain.playback.PlaybackQueueCommandPort
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackQueueState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.Job

class PlaybackQueueControllerTest {
    @Test
    fun ownsDuplicateOccurrencesAndMovesByStableKey() {
        val repeated = Item("same")
        val controller =
            PlaybackQueueController(
                PlaybackQueueState(listOf(repeated, repeated), listOf(11, 12), 0, 0)
            )

        controller.enqueue(listOf(Item("later")), listOf(13), next = false)
        controller.move(12, 13)

        assertEquals(listOf(11L, 12L, 13L), controller.state.value.keys)
        assertEquals(listOf("same", "same", "later"), controller.state.value.items.map { it.id })
        assertEquals(0, controller.state.value.currentIndex)
    }

    @Test
    fun removalUpdatesTheCurrentIndexAndManualQueueCount() {
        val controller =
            PlaybackQueueController(
                PlaybackQueueState(
                    listOf(Item("one"), Item("two"), Item("three")),
                    listOf(1, 2, 3),
                    currentIndex = 0,
                    manualCount = 2,
                )
            )

        controller.remove(1)

        assertEquals(listOf("one", "three"), controller.state.value.items.map { it.id })
        assertEquals(1, controller.state.value.manualCount)
        assertEquals(0, controller.state.value.currentIndex)
    }

    @Test
    fun shuffleRestoresOriginalUpcomingOrderAndInvalidatesCheckpointPlan() {
        val controller =
            PlaybackQueueController(
                PlaybackQueueState(
                    listOf(Item("current"), Item("manual"), Item("a"), Item("b")),
                    listOf(1, 2, 3, 4),
                    currentIndex = 0,
                    manualCount = 1,
                )
            )
        val port = QueueCommandPortFake(controller)
        controller.bindCommands(port)

        controller.shuffle()
        assertEquals(setOf(3L, 4L), controller.state.value.keys.drop(2).toSet())
        assertTrue(port.shuffle)
        controller.shuffle()

        assertEquals(listOf(1L, 2L, 3L, 4L), controller.state.value.keys)
        assertFalse(port.shuffle)
        assertEquals(2, port.invalidations)
        assertEquals(2, port.persistCount)
    }

    @Test
    fun syncPlayRoutingPreventsLocalShuffleAndQueueEdits() {
        val controller = PlaybackQueueController()
        val port = QueueCommandPortFake(controller).apply { routeRemotely = true }
        controller.bindCommands(port)

        controller.shuffle()
        controller.enqueue(listOf(Item("song")))

        assertEquals(emptyList(), controller.state.value.items)
        assertEquals(2, port.routedCommands.size)
        assertEquals(0, port.invalidations)
        assertEquals(0, port.persistCount)
    }

    @Test
    fun playHistoryPreservesManualCountAndRemovingCurrentStartsNextItem() {
        val historyItem = Item("history")
        val controller =
            PlaybackQueueController(
                PlaybackQueueState(
                    listOf(Item("current"), Item("manual"), Item("tail")),
                    listOf(1, 2, 3),
                    currentIndex = 1,
                    manualCount = 1,
                )
            )
        val port =
            QueueCommandPortFake(controller).apply {
                history = listOf(PlaybackHistoryEntry(90, historyItem))
            }
        controller.bindCommands(port)

        controller.playHistory(90)
        assertEquals(listOf("history", "tail"), controller.state.value.items.map { it.id })
        assertEquals(1, controller.state.value.manualCount)

        controller.removeQueueItem(0)
        assertEquals(listOf("tail"), controller.state.value.items.map { it.id })
        assertEquals(listOf("tail"), port.played.last().first.map { it.id })
        assertEquals(0, port.stops)
        assertEquals(1, port.invalidations)
        assertEquals(1, port.persistCount)
    }

    @Test
    fun removingOnlyTrackStopsPlaybackBeforeClearingTheQueue() {
        val track = Item("current")
        val controller = PlaybackQueueController(PlaybackQueueState(listOf(track), listOf(1), 0, 0))
        val port = QueueCommandPortFake(controller)
        controller.bindCommands(port)

        controller.removeQueueItem(0)

        assertEquals(track, port.stoppedTrack)
        assertEquals(1, port.stops)
        assertEquals(emptyList(), controller.state.value.items)
    }

    private class QueueCommandPortFake(private val queue: PlaybackQueueController) :
        PlaybackQueueCommandPort {
        var routeRemotely = false
        val routedCommands = mutableListOf<ListeningCommand>()
        var shuffle = false
        var repeat = false
        var repeatOne = false
        var history = emptyList<PlaybackHistoryEntry>()
        var invalidations = 0
        var persistCount = 0
        var stops = 0
        var stoppedTrack: Item? = null
        val played = mutableListOf<Pair<List<Item>, Int>>()

        override fun routeListeningCommand(command: ListeningCommand): Boolean {
            routedCommands += command
            return routeRemotely
        }

        override fun play(items: List<Item>, index: Int) {
            played += items to index
            queue.replace(
                PlaybackQueueState(items, items.indices.map { 100L + it }, index, manualCount = 0)
            )
        }

        override fun history() = history

        override fun shuffleEnabled() = shuffle

        override fun repeatEnabled() = repeat

        override fun repeatOneEnabled() = repeatOne

        override fun setPlaybackModes(shuffle: Boolean, repeat: Boolean, repeatOne: Boolean) {
            this.shuffle = shuffle
            this.repeat = repeat
            this.repeatOne = repeatOne
        }

        override fun invalidatePlan() {
            invalidations++
        }

        override fun persistPlayback(): Job {
            persistCount++
            return Job()
        }

        override fun stopPlayback() {
            stops++
            val snapshot = queue.state.value
            stoppedTrack = snapshot.items.getOrNull(snapshot.currentIndex)
            queue.replace(PlaybackQueueState(emptyList(), emptyList(), -1, 0))
        }
    }
}
