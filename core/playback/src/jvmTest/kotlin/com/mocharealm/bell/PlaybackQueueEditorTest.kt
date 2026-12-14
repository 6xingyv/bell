// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.playback.PlaybackQueueEditor
import com.mocharealm.bell.domain.playback.PlaybackQueueState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class PlaybackQueueEditorTest {
    private val songs = (0..5).map { Item("song$it", "Song $it") }
    private val initial = PlaybackQueueState(songs, (10L..15L).toList(), 1, 2)

    @Test
    fun listRepeatAppendsPlayedOccurrencesAfterRemainingQueue() {
        val queue = PlaybackQueueState(songs.take(3), listOf(10, 11, 12), 1, 1)
        val rotated = PlaybackQueueEditor.rotateForRepeat(queue)
        assertEquals(listOf(11L, 12L, 10L), rotated.keys)
        assertEquals(2, rotated.manualCount)
        assertEquals(0, rotated.currentIndex)
        assertEquals(songs[1], rotated.items.first())
    }

    @Test
    fun movePreservesCurrentOccurrenceAndTracksManualQueueBoundary() {
        val moved = PlaybackQueueEditor.move(initial, fromKey = 12, toKey = 15)

        assertEquals(
            listOf("song0", "song1", "song3", "song4", "song5", "song2"),
            moved.items.map(Item::id),
        )
        assertEquals(initial.keys[1], moved.keys[moved.currentIndex])
        assertEquals(1, moved.manualCount)
    }

    @Test
    fun duplicateItemsRemainDistinctAndMovableByOccurrenceKey() {
        val duplicate =
            PlaybackQueueEditor.enqueue(
                initial,
                items = listOf(songs[3], songs[3]),
                keys = listOf(20L, 21L),
                next = false,
            )

        assertEquals(listOf(20L, 21L), duplicate.keys.slice(4..5))
        val moved = PlaybackQueueEditor.move(duplicate, fromKey = 20, toKey = 21)
        assertEquals(listOf(21L, 20L), moved.keys.slice(4..5))
        assertEquals(4, moved.manualCount)
    }

    @Test
    fun clearManualQueueRetainsNaturalContinuation() {
        val cleared = PlaybackQueueEditor.clearManual(initial)

        assertEquals(songs.take(2) + songs.drop(4), cleared.items)
        assertEquals(initial.keys.take(2) + initial.keys.drop(4), cleared.keys)
        assertEquals(0, cleared.manualCount)
        assertEquals(initial.currentIndex, cleared.currentIndex)
    }

    @Test
    fun removingEntriesUpdatesIndexAndManualCountWithoutChangingOtherKeys() {
        val beforeCurrent = PlaybackQueueEditor.remove(initial, 0)
        val manualEntry = PlaybackQueueEditor.remove(initial, 2)

        assertFalse(beforeCurrent.removedCurrent)
        assertEquals(0, beforeCurrent.state.currentIndex)
        assertEquals(initial.keys.drop(1), beforeCurrent.state.keys)
        assertEquals(1, manualEntry.state.manualCount)
        assertEquals(initial.keys.filterIndexed { index, _ -> index != 2 }, manualEntry.state.keys)
    }

    @Test
    fun removingCurrentConsumesOnlyTheNextQueuedOccurrence() {
        val removal = PlaybackQueueEditor.remove(initial, initial.currentIndex)

        assertTrue(removal.removedCurrent)
        assertEquals(songs.filterIndexed { index, _ -> index != 1 }, removal.state.items)
        assertEquals(1, removal.state.currentIndex)
        assertEquals(1, removal.state.manualCount)
    }

    @Test
    fun upcomingReorderDoesNotMoveCurrentOrEarlierEntries() {
        val reordered = PlaybackQueueEditor.reorderUpcoming(initial, 2, listOf(15, 14, 13, 12))

        assertEquals(initial.items.take(2) + initial.items.drop(2).reversed(), reordered.items)
        assertEquals(initial.keys.take(2) + listOf(15, 14, 13, 12), reordered.keys)
        assertEquals(initial.currentIndex, reordered.currentIndex)
        assertEquals(initial.manualCount, reordered.manualCount)
    }

    @Test
    fun nextIndexHonorsRepeatOneOnlyForAutomaticAdvance() {
        assertEquals(
            1,
            PlaybackQueueEditor.nextIndex(1, 6, repeat = false, repeatOne = true, automatic = true),
        )
        assertEquals(
            2,
            PlaybackQueueEditor.nextIndex(
                1,
                6,
                repeat = false,
                repeatOne = true,
                automatic = false,
            ),
        )
        assertEquals(
            0,
            PlaybackQueueEditor.nextIndex(
                5,
                6,
                repeat = true,
                repeatOne = false,
                automatic = false,
            ),
        )
        assertNull(
            PlaybackQueueEditor.nextIndex(
                5,
                6,
                repeat = false,
                repeatOne = false,
                automatic = false,
            )
        )
    }
}
