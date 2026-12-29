// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Equalizer
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.domain.repository.NoopClientPreferencesRepository
import com.mocharealm.bell.domain.repository.TrackAnalysisRepository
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
    analysis: TrackAnalysisRepository? = null,
    preferences: ClientPreferencesRepository = NoopClientPreferencesRepository,
    private val parkLocalAction: () -> Unit = { setPausedAction(true) },
) : PlaybackServiceController {
    val output = AudioOutputController(scope, engine, preferences)
    val singing = SingingController(scope, engine) { id ->
        session.value?.let { analysis?.trackAnalysis(it, id)?.features?.key?.global?.key }
    }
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
                    localEntryKey = currentQueue.keys.getOrNull(currentQueue.currentIndex),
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
                    localEntryKey = queue.value.keys.getOrNull(queue.value.currentIndex),
                    sessionAvailable = session.value != null,
                    buffering = buffering.value || playback.value.buffering,
                    audio = playback.value,
                ),
            )

    fun snapshot(): AudioSnapshot = engine.snapshot()

    fun publish(snapshot: AudioSnapshot) {
        mutableAudio.value = snapshot
    }

    suspend fun play(source: PlaybackSource, durationMs: Long, positionMs: Long = 0) {
        output.awaitSelection()
        engine.play(source, durationMs, positionMs)
    }

    suspend fun play(source: PlaybackSource, durationMs: Long, positionMs: Long, paused: Boolean) {
        output.awaitSelection()
        engine.play(source, durationMs, positionMs, paused)
    }

    suspend fun play(url: String, durationMs: Long) {
        output.awaitSelection()
        engine.play(url, durationMs)
    }

    private var configuredTransition = SongTransition.Off
    private var crossfadeSeconds = DEFAULT_TRANSITION_SECONDS

    fun setSongTransition(style: SongTransition, crossfadeSeconds: Int) {
        configuredTransition = style
        this.crossfadeSeconds = crossfadeSeconds
        engine.setSongTransition(style, crossfadeSeconds)
    }

    fun setAutoMix(enabled: Boolean) {
        val style =
            when {
                enabled -> SongTransition.AutoMix
                configuredTransition == SongTransition.Crossfade -> SongTransition.Crossfade
                else -> SongTransition.Off
            }
        engine.setSongTransition(style, crossfadeSeconds)
    }

    fun suspendSongTransition() = engine.setSongTransition(SongTransition.Off, crossfadeSeconds)

    fun setSoundCheck(enabled: Boolean) = engine.setSoundCheck(enabled)

    suspend fun setSpatialAudio(enabled: Boolean, headTracking: Boolean) =
        engine.setSpatialAudio(enabled, enabled && headTracking)

    suspend fun setRoomTailStrength(strength: Float) = engine.setRoomTailStrength(strength)

    fun setEqualizer(settings: Equalizer?) = engine.setEqualizer(settings)

    fun setAlbumReplayGain(album: Boolean) = engine.setAlbumReplayGain(album)

    suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long, hints: AutoMixHints? = null) =
        engine.prepareTransition(source, key, durationMs, hints)

    fun cancelTransition() = engine.cancelTransition()

    suspend fun withdrawTransitionForQueueEdit(): Boolean = engine.withdrawTransitionForQueueEdit()

    fun pauseEngine(paused: Boolean) = engine.pause(paused)

    suspend fun seekEngine(positionMs: Long) = engine.seekTo(positionMs)

    fun stopEngine() = engine.stop()

    fun closeEngine() {
        output.close()
        engine.close()
    }

    fun readVisualSpectrum(output: FloatArray): Boolean = engine.readVisualSpectrum(output)

    override fun setPaused(paused: Boolean) = setPausedAction(paused)

    override fun pauseLocalOutput() = parkLocalAction()

    override fun togglePlayback() = toggleAction()

    override fun nextTrack() = nextAction()

    override fun previousTrack() = previousAction()

    override fun seekPlayback(positionMs: Long) = seekAction(positionMs)

    override fun persistPlaybackNow(): Job = persistAction()

    override fun artwork(item: Item, width: Int, offlineOnly: Boolean): String? =
        artworkAction(item, width, offlineOnly)
}
