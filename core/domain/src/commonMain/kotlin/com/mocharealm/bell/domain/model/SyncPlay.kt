// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class ListeningGroup(
    @SerialName("GroupId") val id: String,
    @SerialName("GroupName") val name: String = "",
    @SerialName("Participants") val participants: List<String> = emptyList(),
)

@Serializable
data class ListeningEntry(
    @SerialName("ItemId") val itemId: String,
    @SerialName("PlaylistItemId") val id: String,
    @SerialName("AddedByUserId") val userId: String? = null,
    @SerialName("AddedByUserName") val userName: String? = null,
)

data class ListeningState(
    val group: ListeningGroup? = null,
    val groups: List<ListeningGroup> = emptyList(),
    val members: List<User> = emptyList(),
    val entries: List<ListeningEntry> = emptyList(),
    val connected: Boolean = false,
    val busy: Boolean = false,
    val shuffle: Boolean = false,
    val repeatMode: SyncPlayRepeatMode = SyncPlayRepeatMode.RepeatNone,
    // Zero until this socket has confirmed membership. Every subsequent Joined has a distinct value.
    val confirmationEpoch: Long = 0L,
    val hasConfirmedQueue: Boolean = false,
) {
    val active
        get() = group != null
}

enum class SyncPlayAction {
    Ping,
    New,
    Join,
    Leave,
    SetNewQueue,
    SetPlaylistItem,
    Pause,
    Unpause,
    Seek,
    Correct,
    Stop,
    NextItem,
    PreviousItem,
    Queue,
    RemoveFromPlaylist,
    MovePlaylistItem,
    SetShuffleMode,
    SetRepeatMode,
    Ready,
    Buffering,
}

enum class SyncPlayShuffleMode {
    Sorted,
    Shuffle,
}

enum class SyncPlayRepeatMode {
    RepeatNone,
    RepeatAll,
    RepeatOne,
}

enum class SyncPlayQueueReason {
    NewPlaylist,
    SetCurrentItem,
    Other,
}

data class SyncPlayRequest(
    val action: SyncPlayAction,
    val groupName: String? = null,
    val groupId: String? = null,
    val queueItemIds: List<String> = emptyList(),
    val playlistItemIds: List<String> = emptyList(),
    val playlistItemId: String? = null,
    val itemIds: List<String> = emptyList(),
    val queueNext: Boolean = false,
    val index: Int? = null,
    val positionMs: Long? = null,
    val whenEpochMs: Long? = null,
    val isPlaying: Boolean? = null,
    val pingMs: Long? = null,
    val clearPlaylist: Boolean = false,
    val clearPlayingItem: Boolean = false,
    val shuffleMode: SyncPlayShuffleMode? = null,
    val repeatMode: SyncPlayRepeatMode? = null,
)

data class SyncPlayResponse(val group: ListeningGroup? = null)

data class SyncPlayServerTime(
    val requestReceptionEpochMs: Long,
    val responseTransmissionEpochMs: Long,
)

data class SyncPlayQueue(
    val groupId: String,
    val lastUpdateEpochMs: Long? = null,
    val entries: List<ListeningEntry>,
    val playingIndex: Int,
    val positionMs: Long,
    val isPlaying: Boolean,
    val shuffleMode: SyncPlayShuffleMode,
    val repeatMode: SyncPlayRepeatMode,
    val reason: SyncPlayQueueReason,
)

sealed interface SyncPlayGroupEvent {
    data class Joined(val group: ListeningGroup) : SyncPlayGroupEvent

    data object MembershipChanged : SyncPlayGroupEvent

    data object Left : SyncPlayGroupEvent

    data object GroupUnavailable : SyncPlayGroupEvent

    data object AccessDenied : SyncPlayGroupEvent

    data class QueueChanged(val queue: SyncPlayQueue) : SyncPlayGroupEvent
}

data class SyncPlayCommandEvent(
    val groupId: String,
    val playlistItemId: String,
    val emittedAtEpochMs: Long? = null,
    val whenEpochMs: Long,
    val action: SyncPlayAction,
    val positionMs: Long? = null,
)

sealed interface SyncPlayEvent {
    data object Connected : SyncPlayEvent

    data object PlaybackDevicesChanged : SyncPlayEvent

    data object LibraryChanged : SyncPlayEvent

    data object UserDataChanged : SyncPlayEvent

    data class GroupChanged(val event: SyncPlayGroupEvent) : SyncPlayEvent

    data class CommandScheduled(val command: SyncPlayCommandEvent) : SyncPlayEvent

    data class RemotePlayback(
        val command: com.mocharealm.bell.domain.repository.RemotePlaybackCommand
    ) : SyncPlayEvent
}
