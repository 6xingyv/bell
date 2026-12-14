// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.Item
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

@Serializable
data class RemotePlaybackDevice(
    @SerialName("Id") val id: String,
    @SerialName("DeviceId") val deviceId: String = "",
    @SerialName("DeviceName") val name: String = "",
    @SerialName("Client") val client: String = "",
    @SerialName("IsActive") val active: Boolean = true,
    @SerialName("SupportsMediaControl") val controllable: Boolean = false,
    @SerialName("SupportsRemoteControl") val reachable: Boolean = true,
    @SerialName("PlayableMediaTypes") val mediaTypes: List<String> = emptyList(),
    @SerialName("NowPlayingItem") val item: Item? = null,
    @SerialName("PlayState") val playback: RemotePlaybackPosition? = null,
    @SerialName("NowPlayingQueue") val queue: List<PlaybackQueueEntry> = emptyList(),
    @SerialName("PlaylistItemId") val playingEntryId: String? = null,
    @SerialName("SupportedCommands") val commands: List<String> = emptyList(),
    @SerialName("LastActivityDate") val activityTime: String? = null,
) {
    val label
        get() = name.ifBlank { client.ifBlank { deviceId.ifBlank { id } } }

    val supportsHandoff
        get() = client == "Bell" && "PlayMediaSource" in commands
}

@Serializable
data class PlaybackQueueEntry(
    @SerialName("Id") val id: String,
    @SerialName("PlaylistItemId") val entryId: String? = null,
)

@Serializable
data class RemotePlaybackPosition(
    @SerialName("PositionTicks") val ticks: Long? = null,
    @SerialName("IsPaused") val paused: Boolean = false,
    @SerialName("CanSeek") val canSeek: Boolean = false,
    @SerialName("VolumeLevel") val volume: Int? = null,
)

enum class RemoteTransport {
    Pause,
    Unpause,
    PlayPause,
    Stop,
    NextTrack,
    PreviousTrack,
    Seek,
}

enum class RemoteQueueMode {
    PlayNow,
    PlayNext,
    PlayLast,
}

data class RemoteHandoffOptions(val autoPlay: Boolean, val repeat: Boolean, val repeatOne: Boolean)

sealed interface RemotePlaybackCommand {
    data class Handoff(
        val id: String,
        val restore: Boolean,
        val play: Play? = null,
        val options: RemoteHandoffOptions? = null,
    ) : RemotePlaybackCommand

    @Serializable data class SetVolume(val percent: Int) : RemotePlaybackCommand

    @Serializable data object SelectOutput : RemotePlaybackCommand

    @Serializable data class JumpToQueueEntry(val entryId: String) : RemotePlaybackCommand

    data class Play(
        val ids: List<String>,
        val mode: RemoteQueueMode,
        val index: Int,
        val positionMs: Long,
    ) : RemotePlaybackCommand

    data class Transport(val action: RemoteTransport, val positionMs: Long? = null) :
        RemotePlaybackCommand
}
