// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Equalizer
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.time.monotonicMillis

data class MixWindow(
    val targetKey: Long,
    val startMs: Long,
    val endMs: Long,
    val handoffMs: Long? = null,
) {
    fun progress(positionMs: Long): Float {
        val span = (endMs - startMs).coerceAtLeast(1)
        val elapsed = if (handoffMs == null) (positionMs - startMs).coerceIn(0, span)
            else span + (positionMs - handoffMs).coerceAtLeast(0)
        return (elapsed.toFloat() / (span + SETTLE_MS)).coerceIn(0f, 1f)
    }

    companion object {
        const val SETTLE_MS = 2400L
    }
}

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
    val mix: MixWindow? = null,
)

/** Playback engine port shared by the UI, system controls and platform adapters. */
interface AudioPlayer {
    suspend fun play(url: String, durationMs: Long)

    suspend fun play(source: PlaybackSource, durationMs: Long) = play(source.url, durationMs)

    suspend fun play(source: PlaybackSource, durationMs: Long, positionMs: Long) {
        play(source, durationMs)
        if (positionMs > 0) seekTo(positionMs)
    }

    suspend fun play(source: PlaybackSource, durationMs: Long, positionMs: Long, paused: Boolean) {
        play(source, durationMs, positionMs)
        if (paused) pause(true)
    }

    /** Null restores the original mix. Gain applies to the vocal stem on both playback lanes. */
    suspend fun setSinging(gain: Float?, semitones: Int): Boolean = false

    fun setAutoMix(enabled: Boolean) {}

    fun setSongTransition(style: SongTransition, crossfadeSeconds: Int) {
        setAutoMix(style == SongTransition.AutoMix)
    }

    fun setSoundCheck(enabled: Boolean) {}

    fun setEqualizer(settings: Equalizer?) {}

    fun setAlbumReplayGain(album: Boolean) {}

    suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long) {}

    suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long, hints: AutoMixHints?) =
        prepareTransition(source, key, durationMs)

    fun cancelTransition() {}

    fun pause(paused: Boolean)

    fun seek(positionMs: Long)

    suspend fun seekTo(positionMs: Long) = seek(positionMs)

    /** Writes three normalized levels and the presentation window sequence in slot 3. */
    fun readVisualSpectrum(output: FloatArray): Boolean {
        output.fill(0f)
        return false
    }

    fun snapshot(): AudioSnapshot

    fun stop()

    fun close()
}
