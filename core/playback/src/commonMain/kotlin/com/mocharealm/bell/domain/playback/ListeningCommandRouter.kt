// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayRepeatMode
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.model.SyncPlayShuffleMode

sealed interface ListeningCommand {
    data class Play(val items: List<Item>, val index: Int, val positionMs: Long) : ListeningCommand

    data class SetPaused(val paused: Boolean) : ListeningCommand

    data object Toggle : ListeningCommand

    data class Seek(val positionMs: Long) : ListeningCommand

    data class Next(val automatic: Boolean) : ListeningCommand

    data object Previous : ListeningCommand

    data class PlayHistory(val key: Long) : ListeningCommand

    data class Enqueue(val items: List<Item>, val next: Boolean) : ListeningCommand

    data class Remove(val index: Int) : ListeningCommand

    data object ClearQueue : ListeningCommand

    data class MoveQueue(val fromKey: Long, val toKey: Long) : ListeningCommand

    data object Shuffle : ListeningCommand

    data object Repeat : ListeningCommand

    data object AutoPlay : ListeningCommand

    data object AutoMix : ListeningCommand
}

data class ListeningCommandState(
    val active: Boolean,
    val entries: List<ListeningEntry>,
    val queue: List<Item>,
    val queueKeys: List<Long>,
    val queueIndex: Int,
    val history: List<PlaybackHistoryEntry>,
    val paused: Boolean,
    val shuffle: Boolean,
    val repeat: Boolean,
    val repeatOne: Boolean,
)

data class ListeningCommandRoute(
    val request: SyncPlayRequest? = null,
    val moveQueue: Pair<Long, Long>? = null,
    val moveEntries: Pair<Int, Int>? = null,
)

/** Maps local playback intents to server-authoritative SyncPlay requests. */
object ListeningCommandRouter {
    fun route(command: ListeningCommand, state: ListeningCommandState): ListeningCommandRoute? {
        if (!state.active) return null
        val entry = state.entries.getOrNull(state.queueIndex)
        return when (command) {
            is ListeningCommand.Play -> {
                if (command.index !in command.items.indices) return ListeningCommandRoute()
                val request =
                    if (command.items == state.queue)
                        SyncPlayRequest(
                            SyncPlayAction.SetPlaylistItem,
                            playlistItemId = state.entries.getOrNull(command.index)?.id,
                        )
                    else
                        SyncPlayRequest(
                            action = SyncPlayAction.SetNewQueue,
                            queueItemIds = command.items.map { it.id },
                            index = command.index,
                            positionMs = command.positionMs,
                        )
                ListeningCommandRoute(request = request)
            }
            ListeningCommand.Toggle ->
                ListeningCommandRoute(
                    SyncPlayRequest(
                        if (state.paused) SyncPlayAction.Unpause else SyncPlayAction.Pause
                    )
                )
            is ListeningCommand.SetPaused ->
                ListeningCommandRoute(
                    SyncPlayRequest(
                        if (command.paused) SyncPlayAction.Pause else SyncPlayAction.Unpause
                    )
                )
            is ListeningCommand.Seek ->
                ListeningCommandRoute(
                    SyncPlayRequest(SyncPlayAction.Seek, positionMs = command.positionMs)
                )
            is ListeningCommand.Next ->
                ListeningCommandRoute(
                    SyncPlayRequest(SyncPlayAction.NextItem, playlistItemId = entry?.id)
                )
            ListeningCommand.Previous ->
                ListeningCommandRoute(
                    SyncPlayRequest(SyncPlayAction.PreviousItem, playlistItemId = entry?.id)
                )
            is ListeningCommand.PlayHistory -> {
                val item = state.history.firstOrNull { it.key == command.key }?.item
                if (item == null) ListeningCommandRoute()
                else
                    route(
                        ListeningCommand.Play(
                            listOf(item) + state.queue.drop(state.queueIndex + 1),
                            0,
                            0,
                        ),
                        state,
                    )
            }
            is ListeningCommand.Enqueue ->
                ListeningCommandRoute(
                    SyncPlayRequest(
                        SyncPlayAction.Queue,
                        itemIds = command.items.map { it.id },
                        queueNext = command.next,
                    )
                )
            is ListeningCommand.Remove ->
                ListeningCommandRoute(
                    request =
                        state.entries.getOrNull(command.index)?.let {
                            SyncPlayRequest(
                                SyncPlayAction.RemoveFromPlaylist,
                                playlistItemIds = listOf(it.id),
                            )
                        }
                )
            ListeningCommand.ClearQueue ->
                ListeningCommandRoute(
                    SyncPlayRequest(
                        SyncPlayAction.RemoveFromPlaylist,
                        clearPlaylist = true,
                        clearPlayingItem = false,
                    )
                )
            is ListeningCommand.MoveQueue -> {
                val from = state.queueKeys.indexOf(command.fromKey)
                val to = state.queueKeys.indexOf(command.toKey)
                if (from < 0 || to < 0) ListeningCommandRoute()
                else
                    ListeningCommandRoute(
                        request =
                            state.entries.getOrNull(from)?.let {
                                SyncPlayRequest(
                                    SyncPlayAction.MovePlaylistItem,
                                    playlistItemId = it.id,
                                    index = to,
                                )
                            },
                        moveQueue = command.fromKey to command.toKey,
                        moveEntries = from to to,
                    )
            }
            ListeningCommand.Shuffle ->
                ListeningCommandRoute(
                    SyncPlayRequest(
                        SyncPlayAction.SetShuffleMode,
                        shuffleMode =
                            if (state.shuffle) SyncPlayShuffleMode.Sorted
                            else SyncPlayShuffleMode.Shuffle,
                    )
                )
            ListeningCommand.Repeat ->
                ListeningCommandRoute(
                    SyncPlayRequest(
                        SyncPlayAction.SetRepeatMode,
                        repeatMode =
                            if (!state.repeat) SyncPlayRepeatMode.RepeatAll
                            else if (!state.repeatOne) SyncPlayRepeatMode.RepeatOne
                            else SyncPlayRepeatMode.RepeatNone,
                    )
                )
            ListeningCommand.AutoPlay,
            ListeningCommand.AutoMix -> ListeningCommandRoute()
        }
    }
}
