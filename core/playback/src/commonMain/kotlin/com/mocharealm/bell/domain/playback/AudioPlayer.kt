// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.time.monotonicMillis

data class AudioSnapshot(
    val positionMs: Long = 0,
    val durationMs: Long = 0,
    val paused: Boolean = true,
    val sampledAt: Long = monotonicMillis(),
    val revision: Long = 0,
    val ended: Boolean = false,
    val transitionCount: Long = 0,
    val nativeEntryKey: Long? = null,
    val buffering: Boolean = false,
    val failed: Boolean = false,
)

/** Playback engine port shared by the UI, system controls and platform adapters. */
interface AudioPlayer {
    suspend fun play(url: String, durationMs: Long)

    suspend fun play(source: PlaybackSource, durationMs: Long) = play(source.url, durationMs)

    fun setAutoMix(enabled: Boolean) {}

    fun setSoundCheck(enabled: Boolean) {}

    fun setEqualizer(settings: Int) {}

    fun setAlbumReplayGain(album: Boolean) {}

    suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long) {}

    fun cancelTransition() {}

    fun pause(paused: Boolean)

    fun seek(positionMs: Long)

    fun readSpectrumPower(output: FloatArray): Boolean {
        output.fill(0f)
        return false
    }

    fun snapshot(): AudioSnapshot

    fun stop()

    fun close()
}
