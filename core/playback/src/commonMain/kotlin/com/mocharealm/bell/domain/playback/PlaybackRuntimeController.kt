// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/** Owns the audio-engine boundary and publishes playback state to foreground media controls. */
class PlaybackRuntimeController(
    scope: CoroutineScope,
    private val engine: AudioPlayer,
    queue: StateFlow<PlaybackQueueState>,
    session: StateFlow<Session?>,
    buffering: StateFlow<Boolean>,
    private val setPausedAction: (Boolean) -> Unit,
    private val toggleAction: () -> Unit,
    private val nextAction: () -> Unit,
    private val previousAction: () -> Unit,
    private val seekAction: (Long) -> Unit,
    private val persistAction: () -> Job,
    private val artworkAction: (Item, Int, Boolean) -> String?,
) : PlaybackServiceController {
    private val mutableAudio = MutableStateFlow(AudioSnapshot())

    override val playback: StateFlow<AudioSnapshot> = mutableAudio.asStateFlow()

    override val playbackServiceState: StateFlow<PlaybackServiceState> =
        combine(queue, session, buffering, playback) {
                currentQueue,
                activeSession,
                isBuffering,
                audio ->
                PlaybackServiceState(
                    current = currentQueue.items.getOrNull(currentQueue.currentIndex),
                    sessionAvailable = activeSession != null,
                    buffering = isBuffering || audio.buffering,
                    audio = audio,
                )
            }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                PlaybackServiceState(
                    current = queue.value.items.getOrNull(queue.value.currentIndex),
                    sessionAvailable = session.value != null,
                    buffering = buffering.value || playback.value.buffering,
                    audio = playback.value,
                ),
            )

    fun snapshot(): AudioSnapshot = engine.snapshot()

    fun publish(snapshot: AudioSnapshot) {
        mutableAudio.value = snapshot
    }

    suspend fun play(source: PlaybackSource, durationMs: Long, positionMs: Long = 0) =
        engine.play(source, durationMs, positionMs)

    suspend fun play(url: String, durationMs: Long) = engine.play(url, durationMs)

    fun setAutoMix(enabled: Boolean) = engine.setAutoMix(enabled)

    fun setSoundCheck(enabled: Boolean) = engine.setSoundCheck(enabled)

    fun setEqualizer(settings: Int) = engine.setEqualizer(settings)

    fun setAlbumReplayGain(album: Boolean) = engine.setAlbumReplayGain(album)

    suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long) =
        engine.prepareTransition(source, key, durationMs)

    fun cancelTransition() = engine.cancelTransition()

    fun pauseEngine(paused: Boolean) = engine.pause(paused)

    suspend fun seekEngine(positionMs: Long) = engine.seekTo(positionMs)

    fun stopEngine() = engine.stop()

    fun closeEngine() = engine.close()

    fun readSpectrumPower(output: FloatArray): Boolean = engine.readSpectrumPower(output)

    override fun setPaused(paused: Boolean) = setPausedAction(paused)

    override fun togglePlayback() = toggleAction()

    override fun nextTrack() = nextAction()

    override fun previousTrack() = previousAction()

    override fun seekPlayback(positionMs: Long) = seekAction(positionMs)

    override fun persistPlaybackNow(): Job = persistAction()

    override fun artwork(item: Item, width: Int, offlineOnly: Boolean): String? =
        artworkAction(item, width, offlineOnly)
}
