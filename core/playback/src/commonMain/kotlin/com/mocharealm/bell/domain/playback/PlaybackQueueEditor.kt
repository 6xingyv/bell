// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item

/** Immutable queue data needed for local queue edits. Each occurrence has its own stable key. */
data class PlaybackQueueState(
    val items: List<Item>,
    val keys: List<Long>,
    val currentIndex: Int,
    /** Upcoming explicit tracks, including playback started from a collection. */
    val manualCount: Int,
    val stationSeed: Item? = null,
)

data class PlaybackQueueRemoval(
    val state: PlaybackQueueState,
    val removedCurrent: Boolean,
)

/** Pure queue transitions shared by playback controls and the application shell. */
object PlaybackQueueEditor {
    /** In list repeat the played prefix is the next lap, after the remaining songs. */
    fun rotateForRepeat(state: PlaybackQueueState): PlaybackQueueState {
        val index = state.currentIndex
        if (index !in state.items.indices || state.stationSeed != null) return state
        val end = (index + 1 + state.manualCount).coerceAtMost(state.items.size)
        if (index == 0 && end == state.items.size) return state
        return state.copy(
            items = state.items.subList(index, end) + state.items.take(index),
            keys = state.keys.subList(index, end) + state.keys.take(index),
            currentIndex = 0,
            manualCount = end - 1,
        )
    }

    fun enqueue(
        state: PlaybackQueueState,
        items: List<Item>,
        keys: List<Long>,
        next: Boolean,
    ): PlaybackQueueState {
        if (items.isEmpty()) return state
        require(keys.size == items.size) { "Every enqueued occurrence must have a queue key" }

        val position =
            (state.currentIndex + 1 + if (next) 0 else state.manualCount).coerceIn(
                0,
                state.items.size,
            )
        return state.copy(
            items = state.items.take(position) + items + state.items.drop(position),
            keys = state.keys.take(position) + keys + state.keys.drop(position),
            manualCount = state.manualCount + items.size,
        )
    }

    fun clearManual(state: PlaybackQueueState): PlaybackQueueState {
        val from = state.currentIndex + 1
        val to = (from + state.manualCount).coerceAtMost(state.items.size)
        if (from < 0 || from > to || state.keys.size != state.items.size) return state
        return state.copy(
            items = state.items.take(from) + state.items.drop(to),
            keys = state.keys.take(from) + state.keys.drop(to),
            manualCount = 0,
        )
    }

    fun move(state: PlaybackQueueState, fromKey: Long, toKey: Long): PlaybackQueueState {
        if (state.keys.size != state.items.size) return state
        val from = state.keys.indexOf(fromKey)
        val to = state.keys.indexOf(toKey)
        if (
            from <= state.currentIndex ||
                to <= state.currentIndex ||
                from < 0 ||
                to < 0 ||
                from == to
        )
            return state

        val fromManual = from <= state.currentIndex + state.manualCount
        val toManual = to <= state.currentIndex + state.manualCount
        val items = state.items.toMutableList().apply { add(to, removeAt(from)) }
        val keys = state.keys.toMutableList().apply { add(to, removeAt(from)) }
        val manualCount =
            state.manualCount +
                when {
                    !fromManual && toManual -> 1
                    fromManual && !toManual -> -1
                    else -> 0
                }
        return state.copy(items = items, keys = keys, manualCount = manualCount.coerceAtLeast(0))
    }

    fun remove(state: PlaybackQueueState, index: Int): PlaybackQueueRemoval {
        if (index !in state.items.indices || state.keys.size != state.items.size)
            return PlaybackQueueRemoval(state, removedCurrent = false)

        val items = state.items.toMutableList().apply { removeAt(index) }
        val keys = state.keys.toMutableList().apply { removeAt(index) }
        if (index == state.currentIndex) {
            return PlaybackQueueRemoval(
                PlaybackQueueState(
                    items = items,
                    keys = keys,
                    currentIndex = index.coerceAtMost(items.lastIndex),
                    manualCount = (state.manualCount - 1).coerceAtLeast(0),
                    stationSeed = state.stationSeed,
                ),
                removedCurrent = true,
            )
        }

        val removedManual =
            index > state.currentIndex && index <= state.currentIndex + state.manualCount
        return PlaybackQueueRemoval(
            state.copy(
                items = items,
                keys = keys,
                currentIndex =
                    if (index < state.currentIndex) state.currentIndex - 1 else state.currentIndex,
                manualCount = (state.manualCount - if (removedManual) 1 else 0).coerceAtLeast(0),
            ),
            removedCurrent = false,
        )
    }

    /** Reorders only upcoming entries while preserving the playing item and all earlier history. */
    fun reorderUpcoming(
        state: PlaybackQueueState,
        startIndex: Int,
        orderedKeys: List<Long>,
    ): PlaybackQueueState {
        if (state.keys.size != state.items.size) return state
        val start = startIndex.coerceIn(0, state.items.size)
        val upcomingKeys = state.keys.drop(start)
        if (
            orderedKeys.size != upcomingKeys.size ||
                orderedKeys.toSet().size != orderedKeys.size ||
                orderedKeys.toSet() != upcomingKeys.toSet()
        )
            return state

        val itemsByKey = state.items.zip(state.keys).associate { (item, key) -> key to item }
        return state.copy(
            items = state.items.take(start) + orderedKeys.mapNotNull(itemsByKey::get),
            keys = state.keys.take(start) + orderedKeys,
        )
    }

    /** Shuffle only upcoming occurrences, preserving the manual/autoplay partition. */
    fun applyShuffle(state: PlaybackQueueState, enabling: Boolean, priorOrder: List<Long>): Pair<PlaybackQueueState, List<Long>> {
        val start = (state.currentIndex + 1).coerceIn(0, state.items.size)
        val upcoming = state.keys.drop(start)
        val original = if (enabling) upcoming else priorOrder
        val order = original.withIndex().associate { it.value to it.index }
        fun reorder(keys: List<Long>): List<Long> {
            if (!enabling) return keys.sortedBy { order[it] ?: Int.MAX_VALUE }
            val result = keys.shuffled()
            return if (keys.size > 1 && result == keys) keys.drop(1) + keys.first() else result
        }
        return reorderUpcoming(state, start, reorder(upcoming.take(state.manualCount)) +
            reorder(upcoming.drop(state.manualCount))) to original
    }

    /** Repeat control cycles none -> all -> one -> none. */
    fun nextRepeatMode(repeat: Boolean, repeatOne: Boolean): Pair<Boolean, Boolean> =
        when {
            !repeat -> true to false
            !repeatOne -> true to true
            else -> false to false
        }

    fun nextIndex(
        currentIndex: Int,
        queueSize: Int,
        repeat: Boolean,
        repeatOne: Boolean,
        automatic: Boolean,
    ): Int? =
        when {
            automatic && repeatOne -> currentIndex.takeIf { it in 0 until queueSize }
            currentIndex + 1 < queueSize -> currentIndex + 1
            repeat && queueSize > 0 -> 0
            else -> null
        }
}
