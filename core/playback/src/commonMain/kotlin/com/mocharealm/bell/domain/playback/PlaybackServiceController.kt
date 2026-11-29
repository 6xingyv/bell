// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow

/** Small playback surface used by platform media controls and foreground services. */
data class PlaybackServiceState(
    val current: Item? = null,
    val sessionAvailable: Boolean = false,
    val buffering: Boolean = false,
    val audio: AudioSnapshot = AudioSnapshot(),
)

interface PlaybackServiceController {
    val playbackServiceState: StateFlow<PlaybackServiceState>
    val playback: StateFlow<AudioSnapshot>

    fun setPaused(paused: Boolean)

    fun togglePlayback()

    fun nextTrack()

    fun previousTrack()

    fun seekPlayback(positionMs: Long)

    fun persistPlaybackNow(): Job

    fun artwork(item: Item, width: Int = 500, offlineOnly: Boolean = false): String?
}
