// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.mediabrowser

import com.mocharealm.bell.domain.model.DeviceAppearanceV1
import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.ListeningGroup
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemotePlaybackPosition
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive

@Serializable
internal data class ListeningGroupDto(
    @SerialName("GroupId") val id: String,
    @SerialName("GroupName") val name: String = "",
    @SerialName("Participants") val participants: List<String> = emptyList(),
) {
    fun toDomain(): ListeningGroup =
        ListeningGroup(
            id = id,
            name = name,
            participants = participants,
        )
}

@Serializable
internal data class ListeningEntryDto(
    @SerialName("ItemId") val itemId: String,
    @SerialName("PlaylistItemId") val id: String,
    @SerialName("AddedByUserId") val userId: String? = null,
    @SerialName("AddedByUserName") val userName: String? = null,
) {
    fun toDomain(): ListeningEntry =
        ListeningEntry(
            itemId = itemId,
            id = id,
            userId = userId,
            userName = userName,
        )
}

@Serializable
internal data class RemotePlaybackDeviceDto(
    @SerialName("Id") val id: String,
    @SerialName("DeviceId") val deviceId: String = "",
    @SerialName("DeviceName") val name: String = "",
    @SerialName("Client") val client: String = "",
    @SerialName("IsActive") val active: Boolean = true,
    @SerialName("SupportsMediaControl") val controllable: Boolean? = null,
    @SerialName("SupportsRemoteControl") val reachable: Boolean? = null,
    @SerialName("PlayableMediaTypes") val mediaTypes: List<String> = emptyList(),
    @SerialName("NowPlayingItem") val item: ItemDto? = null,
    @SerialName("PlayState") val playback: RemotePlaybackPositionDto? = null,
    @SerialName("NowPlayingQueue") val queue: List<PlaybackQueueEntryDto> = emptyList(),
    @SerialName("PlaylistItemId") val playingEntryId: String? = null,
    @SerialName("SupportedCommands") val commands: List<String> = emptyList(),
    @SerialName("LastActivityDate") val activityTime: String? = null,
    @SerialName("UserId") val ownerUserId: String? = null,
    @SerialName("IconUrl") val iconUrl: JsonElement? = null,
    @SerialName("Capabilities") val capabilities: JsonElement? = null,
) {
    fun toDomain(controllable: Boolean, jellyfinAppearance: Boolean): RemotePlaybackDevice =
        RemotePlaybackDevice(
            id = id,
            deviceId = deviceId,
            name = name,
            client = client,
            active = active,
            controllable = controllable,
            reachable = reachable != false,
            mediaTypes = mediaTypes,
            item = item?.toDomain(),
            playback = playback?.toDomain(),
            queue = queue.map { it.toDomain() },
            playingEntryId = playingEntryId,
            commands = commands,
            activityTime = activityTime,
            ownerUserId = ownerUserId,
            appearance = if (jellyfinAppearance) DeviceAppearanceV1.fromIconUrl(reportedIconUrl()) else null,
        )

    private fun reportedIconUrl(): String? {
        // Capabilities/Full takes a flat body; /Sessions puts it inside Capabilities.
        // Older compatible feeds may flatten it. A valid nested string stays authoritative,
        // including an ordinary image URL or an unknown Bell format (neither is rendered).
        val nested = (capabilities as? JsonObject)?.get("IconUrl")
        return nested.stringValue() ?: iconUrl.stringValue()
    }

    private fun JsonElement?.stringValue(): String? =
        (this as? JsonPrimitive)?.takeIf { it.isString }?.content
}

@Serializable
internal data class RemotePlaybackPositionDto(
    @SerialName("PositionTicks") val ticks: Long? = null,
    @SerialName("IsPaused") val paused: Boolean = false,
    @SerialName("CanSeek") val canSeek: Boolean = false,
    @SerialName("VolumeLevel") val volume: Int? = null,
) {
    fun toDomain(): RemotePlaybackPosition =
        RemotePlaybackPosition(
            ticks = ticks,
            paused = paused,
            canSeek = canSeek,
            volume = volume,
        )
}

@Serializable
internal data class PlaybackQueueEntryDto(
    @SerialName("Id") val id: String,
    @SerialName("PlaylistItemId") val entryId: String? = null,
) {
    fun toDomain(): PlaybackQueueEntry =
        PlaybackQueueEntry(
            id = id,
            entryId = entryId,
        )
}
