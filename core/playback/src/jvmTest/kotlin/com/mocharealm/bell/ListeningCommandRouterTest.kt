// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayRepeatMode
import com.mocharealm.bell.domain.model.SyncPlayShuffleMode
import com.mocharealm.bell.domain.playback.ListeningCommand
import com.mocharealm.bell.domain.playback.ListeningCommandRouter
import com.mocharealm.bell.domain.playback.ListeningCommandState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class ListeningCommandRouterTest {
    private val first = Item("first")
    private val second = Item("second")
    private val state =
        ListeningCommandState(
            active = true,
            entries =
                listOf(ListeningEntry(first.id, "entry-1"), ListeningEntry(second.id, "entry-2")),
            queue = listOf(first, second),
            queueKeys = listOf(10, 20),
            queueIndex = 0,
            history = listOf(PlaybackHistoryEntry(7, Item("old"))),
            paused = true,
            shuffle = false,
            repeat = false,
            repeatOne = false,
        )

    @Test
    fun inactiveSessionLeavesTheLocalPlaybackCommandUnconsumed() {
        assertNull(
            ListeningCommandRouter.route(
                ListeningCommand.Next(automatic = false),
                state.copy(active = false),
            )
        )
    }

    @Test
    fun playingAnExistingQueueItemUsesItsServerEntryId() {
        val route = ListeningCommandRouter.route(ListeningCommand.Play(state.queue, 1, 250), state)

        assertEquals(SyncPlayAction.SetPlaylistItem, route?.request?.action)
        assertEquals("entry-2", route?.request?.playlistItemId)
    }

    @Test
    fun replacingTheQueueSendsItemIdsAndPlaybackPosition() {
        val route =
            ListeningCommandRouter.route(
                ListeningCommand.Play(listOf(Item("new")), 0, 450),
                state,
            )

        assertEquals(SyncPlayAction.SetNewQueue, route?.request?.action)
        assertEquals(listOf("new"), route?.request?.queueItemIds)
        assertEquals(0, route?.request?.index)
        assertEquals(450, route?.request?.positionMs)
    }

    @Test
    fun movingAnOccurrenceUpdatesTheServerAndLocalQueueByStableKey() {
        val route = ListeningCommandRouter.route(ListeningCommand.MoveQueue(20, 10), state)

        assertEquals(SyncPlayAction.MovePlaylistItem, route?.request?.action)
        assertEquals("entry-2", route?.request?.playlistItemId)
        assertEquals(0, route?.request?.index)
        assertEquals(20L to 10L, route?.moveQueue)
        assertEquals(1 to 0, route?.moveEntries)
    }

    @Test
    fun repeatCyclesThroughAllModesAndAutoplayDoesNotReachTheServer() {
        val all = ListeningCommandRouter.route(ListeningCommand.Repeat, state)
        val one =
            ListeningCommandRouter.route(
                ListeningCommand.Repeat,
                state.copy(repeat = true),
            )
        val none =
            ListeningCommandRouter.route(
                ListeningCommand.Repeat,
                state.copy(repeat = true, repeatOne = true),
            )
        val autoplay = ListeningCommandRouter.route(ListeningCommand.AutoPlay, state)

        assertEquals(SyncPlayRepeatMode.RepeatAll, all?.request?.repeatMode)
        assertEquals(SyncPlayRepeatMode.RepeatOne, one?.request?.repeatMode)
        assertEquals(SyncPlayRepeatMode.RepeatNone, none?.request?.repeatMode)
        assertEquals(null, autoplay?.request)
    }

    @Test
    fun shuffleTogglesTheServerMode() {
        val route = ListeningCommandRouter.route(ListeningCommand.Shuffle, state)

        assertEquals(SyncPlayShuffleMode.Shuffle, route?.request?.shuffleMode)
    }
}
