// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

/** Owns the authoritative playback queue and its stable per-occurrence keys. */
class PlaybackQueueController(
    initial: PlaybackQueueState = PlaybackQueueState(emptyList(), emptyList(), -1, 0)
) {
    private val mutable = MutableStateFlow(initial.normalized())
    private var nextOccurrenceKey = initial.keys.maxOrNull() ?: 0L
    private var unshuffledKeys: List<Long> = emptyList()
    private var commands: PlaybackQueueCommandPort? = null
    private val nextNoticeMutable = MutableStateFlow(0)

    val state: StateFlow<PlaybackQueueState> = mutable.asStateFlow()
    val nextNotice: StateFlow<Int> = nextNoticeMutable.asStateFlow()
    val shuffleOrder: List<Long>
        get() = unshuffledKeys

    fun bindCommands(port: PlaybackQueueCommandPort) {
        commands = port
    }

    fun nextKey(): Long {
        nextOccurrenceKey = maxOf(nextOccurrenceKey, state.value.keys.maxOrNull() ?: 0L) + 1
        return nextOccurrenceKey
    }

    fun keys(count: Int): List<Long> {
        advanceKeyPast(state.value.keys.maxOrNull() ?: 0L)
        return List(count) { ++nextOccurrenceKey }
    }

    fun advanceKeyPast(key: Long) {
        nextOccurrenceKey = maxOf(nextOccurrenceKey, key)
    }

    fun setShuffleOrder(keys: List<Long>) {
        unshuffledKeys = keys
    }

    fun clearShuffleOrder() {
        unshuffledKeys = emptyList()
    }

    fun replace(value: PlaybackQueueState): PlaybackQueueState {
        val normalized = value.normalized()
        mutable.value = normalized
        nextOccurrenceKey = maxOf(nextOccurrenceKey, normalized.keys.maxOrNull() ?: 0L)
        return normalized
    }

    fun enqueue(items: List<Item>, keys: List<Long>, next: Boolean): PlaybackQueueState =
        mutable.updateAndGet {
            PlaybackQueueEditor.enqueue(it, items, keys, next)
        }

    fun clearManual(): PlaybackQueueState = mutable.updateAndGet(PlaybackQueueEditor::clearManual)

    fun move(fromKey: Long, toKey: Long): PlaybackQueueState = mutable.updateAndGet {
        PlaybackQueueEditor.move(it, fromKey, toKey)
    }

    fun remove(index: Int): PlaybackQueueRemoval {
        var result = PlaybackQueueRemoval(state.value, removedCurrent = false)
        mutable.update { current ->
            result = PlaybackQueueEditor.remove(current, index)
            result.state
        }
        return result
    }

    fun reorderUpcoming(startIndex: Int, orderedKeys: List<Long>): PlaybackQueueState =
        mutable.updateAndGet {
            PlaybackQueueEditor.reorderUpcoming(it, startIndex, orderedKeys)
        }

    fun shuffle(): Boolean {
        val port = commands()
        if (port.routeListeningCommand(ListeningCommand.Shuffle)) return true
        val current = state.value
        val start = (current.currentIndex + 1).coerceIn(0, current.items.size)
        val upcoming = current.keys.drop(start)
        val enabling = !port.shuffleEnabled()
        if (enabling) setShuffleOrder(upcoming)
        val order = shuffleOrder.withIndex().associate { it.value to it.index }
        fun reorder(keys: List<Long>): List<Long> {
            if (!enabling) return keys.sortedBy { order[it] ?: Int.MAX_VALUE }
            val result = keys.shuffled()
            return if (keys.size > 1 && result == keys) keys.drop(1) + keys.first() else result
        }
        reorderUpcoming(start, reorder(upcoming.take(current.manualCount)) +
            reorder(upcoming.drop(current.manualCount)))
        port.invalidatePlan()
        port.setPlaybackModes(!port.shuffleEnabled(), port.repeatEnabled(), port.repeatOneEnabled())
        port.persistPlayback()
        return true
    }

    fun repeat() {
        val port = commands()
        if (port.routeListeningCommand(ListeningCommand.Repeat)) return
        val currentRepeat = port.repeatEnabled()
        val currentRepeatOne = port.repeatOneEnabled()
        val (repeat, repeatOne) =
            when {
                !currentRepeat -> true to false
                !currentRepeatOne -> true to true
                else -> false to false
            }
        port.setPlaybackModes(port.shuffleEnabled(), repeat, repeatOne)
        port.invalidatePlan()
        port.persistPlayback()
    }

    fun enqueue(items: List<Item>, next: Boolean = false) {
        val port = commands()
        if (items.isEmpty()) return
        if (port.routeListeningCommand(ListeningCommand.Enqueue(items, next))) return
        if (port.routeRemoteEnqueue(items, next)) return
        enqueueLocally(items, next)
    }

    /** Apply a received command to this device, never to an observed output. */
    internal fun enqueueLocally(items: List<Item>, next: Boolean = false) {
        if (items.isEmpty()) return
        val port = commands()
        val current = state.value
        if (current.currentIndex !in current.items.indices) {
            port.play(items, 0)
            return
        }
        enqueue(items, keys(items.size), next)
        nextNoticeMutable.value =
            (kotlin.math.abs(nextNoticeMutable.value) + 1) * (if (next) 1 else -1)
        port.invalidatePlan()
        port.persistPlayback()
    }

    fun clearQueue() {
        val port = commands()
        if (port.routeListeningCommand(ListeningCommand.ClearQueue)) return
        val before = state.value
        val after = clearManual()
        if (after == before) return
        port.invalidatePlan()
        port.persistPlayback()
    }

    fun moveQueue(fromKey: Long, toKey: Long) {
        val port = commands()
        if (port.routeListeningCommand(ListeningCommand.MoveQueue(fromKey, toKey))) return
        moveLocally(fromKey, toKey)
    }

    fun moveLocally(fromKey: Long, toKey: Long) {
        val port = commands()
        val before = state.value
        val after = move(fromKey, toKey)
        if (after == before) return
        port.invalidatePlan()
        port.persistPlayback()
    }

    fun playHistory(key: Long) {
        val port = commands()
        if (port.routeListeningCommand(ListeningCommand.PlayHistory(key))) return
        val current = state.value
        val entry = port.history().firstOrNull { it.key == key } ?: return
        val remaining = current.items.drop(current.currentIndex + 1)
        port.play(listOf(entry.item) + remaining, 0)
        replace(state.value.copy(manualCount = current.manualCount, stationSeed = current.stationSeed))
    }

    fun removeQueueItem(index: Int) {
        val port = commands()
        if (port.routeListeningCommand(ListeningCommand.Remove(index))) return
        val before = state.value
        val removal = PlaybackQueueEditor.remove(before, index)
        if (removal.state == before) return
        if (removal.removedCurrent) {
            if (removal.state.items.isEmpty()) {
                port.stopPlayback()
                return
            } else {
                val remainingShuffleOrder = shuffleOrder - before.keys[index]
                port.play(removal.state.items, removal.state.currentIndex)
                replace(removal.state)
                setShuffleOrder(remainingShuffleOrder)
            }
        } else {
            remove(index)
        }
        port.invalidatePlan()
        port.persistPlayback()
    }

    fun updateFavorite(id: String, favorite: Boolean) {
        val current = state.value
        replace(
            current.copy(
                items =
                    current.items.map { item ->
                        if (item.id == id)
                            item.copy(userData = item.userData.copy(favorite = favorite))
                        else item
                    }
            )
        )
    }

    private fun commands(): PlaybackQueueCommandPort =
        checkNotNull(commands) { "Playback queue commands have not been bound" }

    private fun PlaybackQueueState.normalized(): PlaybackQueueState {
        require(items.size == keys.size) { "Every playback queue entry must have a stable key" }
        return copy(
            currentIndex = currentIndex.coerceIn(-1, items.lastIndex),
            manualCount = manualCount.coerceIn(0, (items.size - currentIndex - 1).coerceAtLeast(0)),
        )
    }

    private inline fun MutableStateFlow<PlaybackQueueState>.updateAndGet(
        crossinline transform: (PlaybackQueueState) -> PlaybackQueueState
    ): PlaybackQueueState {
        var result = value
        update {
            result = transform(it)
            result
        }
        return result
    }
}

/** Application ports used by queue-owned command policy. */
interface PlaybackQueueCommandPort {
    fun routeListeningCommand(command: ListeningCommand): Boolean

    fun routeRemoteEnqueue(items: List<Item>, next: Boolean): Boolean = false

    fun play(items: List<Item>, index: Int)

    fun history(): List<PlaybackHistoryEntry>

    fun shuffleEnabled(): Boolean

    fun repeatEnabled(): Boolean

    fun repeatOneEnabled(): Boolean

    fun setPlaybackModes(shuffle: Boolean, repeat: Boolean, repeatOne: Boolean)

    fun invalidatePlan()

    fun persistPlayback(): Job

    fun stopPlayback()
}
