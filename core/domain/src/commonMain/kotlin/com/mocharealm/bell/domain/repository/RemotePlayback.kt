// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.DeviceAppearance
import com.mocharealm.bell.domain.model.Item
import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Strict primary account equality. Jellyfin may encode UUIDs as N or D; other IDs are opaque. */
private val remoteAccountUuid = Regex("[a-fA-F0-9]{32}|[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")

fun sameRemotePlaybackOwner(expected: String, actual: String?): Boolean {
    if (expected.isBlank() || actual.isNullOrBlank()) return false
    if (remoteAccountUuid.matches(expected) || remoteAccountUuid.matches(actual)) {
        if (!remoteAccountUuid.matches(expected) || !remoteAccountUuid.matches(actual)) return false
        val id = expected.replace("-", "")
        return id.any { it != '0' } && id.equals(actual.replace("-", ""), ignoreCase = true)
    }
    return expected != "0" && expected == actual
}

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
    @SerialName("UserId") val ownerUserId: String? = null,
    @kotlinx.serialization.Transient val appearance: DeviceAppearance? = null,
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

/** v1 same-account Bell relay. A playback request never doubles as a clock packet. */
@Serializable
data class RemoteOverlapMessage(
    val kind: Kind,
    val source: String,
    val receiver: String,
    val watch: String,
    val proof: String? = null,
    val sequence: Long = 0,
    val sample: RemoteOverlapSample? = null,
) {
    @Serializable enum class Kind { Request, Challenge, Accept, Leave, Sample, Clear }

    fun isWellFormed(): Boolean =
        source.isRelaySession() && receiver.isRelaySession() && source != receiver &&
            watch.isRelayNonce() &&
            when (kind) {
                Kind.Request -> proof == null && sequence == 0L && sample == null
                Kind.Challenge, Kind.Accept, Kind.Leave ->
                    proof?.isRelayNonce() == true && sequence == 0L && sample == null
                Kind.Clear -> proof?.isRelayNonce() == true && sequence > 0 && sample == null
                Kind.Sample -> proof?.isRelayNonce() == true && sequence > 0 && sample?.isWellFormed() == true
            }
}

@Serializable
data class RemoteOverlapSample(
    val epoch: Long,
    val mode: String,
    val outgoing: PlaybackQueueEntry,
    val incoming: PlaybackQueueEntry,
    val outgoingMs: Long,
    val incomingMs: Long,
    val progress: Float,
    val serverPresentationMs: Long,
) {
    fun isWellFormed(): Boolean =
        epoch > 0 && (mode == "automix" || mode == "crossfade") &&
            outgoing.isRelayEntry() && incoming.isRelayEntry() && outgoing.entryId != incoming.entryId &&
            outgoingMs in 0L..604_800_000L && incomingMs in 0L..604_800_000L &&
            progress.isFinite() && progress > 0f && progress <= 1f &&
            serverPresentationMs in 1_000_000_000_000L..9_000_000_000_000L
}

private fun String.isRelaySession() = length in 1..80 && all { it.isLetterOrDigit() || it == '-' || it == '_' }
private fun String.isRelayNonce() = length == 36 && all { it in 'a'..'f' || it in '0'..'9' || it == '-' }
private fun PlaybackQueueEntry.isRelayEntry() =
    id.isRelaySession() && entryId?.let { it.length in 1..100 && it.all { c -> c.isLetterOrDigit() || c in "-_/" } } == true

/** Explicit, account-scoped output move, separate from normal session/queue reporting. */
@Serializable
data class RemoteOutputFollow(
    val from: String,
    val to: String,
    val controller: String,
    val proof: String,
    val itemId: String,
    val fromEntry: String,
) {
    fun isWellFormed(): Boolean =
        from.isRelaySession() && to.isRelaySession() && controller.isRelaySession() &&
            from != to && from != controller && proof.isRelayNonce() &&
            PlaybackQueueEntry(itemId, fromEntry).isRelayEntry()
}

@Serializable
data class RemoteFollowSignal(
    val phase: Phase,
    val body: RemoteOutputFollow,
    val challenge: String? = null,
) {
    @Serializable enum class Phase { Probe, ProbeAck, SourceProbe, SourceAck, Ready, Commit, Challenge, Answer, Committed }

    val recipient: String
        get() = when (phase) {
            Phase.Probe, Phase.Challenge -> body.to
            Phase.ProbeAck, Phase.SourceAck, Phase.Ready, Phase.Committed -> body.controller
            Phase.SourceProbe, Phase.Commit, Phase.Answer -> body.from
        }

    fun isWellFormed() = body.isWellFormed() && when (phase) {
        Phase.Challenge, Phase.Answer -> challenge?.isRelayNonce() == true
        else -> challenge == null
    }
}

sealed interface RemotePlaybackCommand {
    data class FollowHandoff(val controllingUserId: String, val signal: RemoteFollowSignal) : RemotePlaybackCommand

    /** The sender's user comes from the server's outer envelope, never Arguments. */
    data class Overlap(val controllingUserId: String, val body: RemoteOverlapMessage) : RemotePlaybackCommand
    data class Handoff(
        val id: String,
        val restore: Boolean,
        val play: Play? = null,
        val options: RemoteHandoffOptions? = null,
        val follow: RemoteOutputFollow? = null,
        /** Set only from the server envelope on receive; it is not a caller-supplied command argument. */
        val controllingUserId: String? = null,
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
