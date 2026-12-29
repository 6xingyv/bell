// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.repository.RemoteTransport
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow

/** Small playback surface used by platform media controls and foreground services. */
data class PlaybackServiceState(
    val current: Item? = null,
    val sessionAvailable: Boolean = false,
    val buffering: Boolean = false,
    val audio: AudioSnapshot = AudioSnapshot(),
    val remoteTarget: SystemMediaRemoteTarget? = null,
    val canSeek: Boolean = true,
    val remoteEntryId: String? = null,
    val localEntryKey: Long? = null,
)

data class SystemMediaRemoteTarget internal constructor(
    internal val account: RemotePlaybackAccountScope,
    val deviceId: String,
)

interface PlaybackServiceController {
    /** Local engine state; never use this for remote transport presentation. */
    val localPlaybackServiceState: StateFlow<PlaybackServiceState>
        get() = playbackServiceState

    /** Apply a command only to the source/track represented by the published media item. */
    fun performMediaCommand(
        expected: PlaybackServiceState,
        command: RemoteTransport,
        positionMs: Long? = null,
    ): Boolean {
        val current = playbackServiceState.value
        if (!current.sessionAvailable || expected.current == null ||
            current.current?.id != expected.current.id || current.remoteTarget != expected.remoteTarget ||
            current.remoteEntryId != expected.remoteEntryId || current.localEntryKey != expected.localEntryKey
        ) return false
        when (command) {
            RemoteTransport.Pause, RemoteTransport.Stop -> setPaused(true)
            RemoteTransport.Unpause -> setPaused(false)
            RemoteTransport.PlayPause -> togglePlayback()
            RemoteTransport.NextTrack -> nextTrack()
            RemoteTransport.PreviousTrack -> previousTrack()
            RemoteTransport.Seek -> {
                if (!current.canSeek || positionMs == null) return false
                seekPlayback(positionMs)
            }
        }
        return true
    }

    val playbackServiceState: StateFlow<PlaybackServiceState>
    val playback: StateFlow<AudioSnapshot>

    fun setPaused(paused: Boolean)

    /** Last-resort local park when Android takes away the playback service. */
    fun pauseLocalOutput() = setPaused(true)

    fun togglePlayback()

    fun nextTrack()

    fun previousTrack()

    fun seekPlayback(positionMs: Long)

    fun persistPlaybackNow(): Job

    fun artwork(item: Item, width: Int = 500, offlineOnly: Boolean = false): String?
}
