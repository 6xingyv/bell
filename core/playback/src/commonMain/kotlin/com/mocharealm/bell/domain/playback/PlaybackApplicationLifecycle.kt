// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.readEqualizer
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking

/** Starts application-scoped playback monitoring, persistence and SyncPlay engine signaling. */
class PlaybackApplicationLifecycle(
    private val scope: CoroutineScope,
    private val preferences: ClientPreferencesRepository,
    private val playback: PlaybackSessionController,
    private val runtime: PlaybackRuntimeController,
    private val queue: PlaybackQueueController,
    private val syncPlay: SyncPlayPlaybackCoordinator,
    private val checkpoints: PlaybackCheckpointCoordinator,
    private val reportError: (Exception) -> Unit,
) {
    private val jobs = mutableListOf<Job>()
    private var equalizerWasEnabled = false

    fun start(): PlaybackApplicationLifecycle {
        playback.startMonitoring()
        jobs += scope.launch {
            combine(
                    preferences.values.map { it.songTransition() to it.crossfadeSeconds() },
                    syncPlay.state.map { it.active }.distinctUntilChanged(),
                ) { (style, seconds), listening -> Triple(style, seconds, listening) }
                .distinctUntilChanged()
                .collect { (style, seconds, listening) ->
                    if (listening) {
                        runtime.suspendSongTransition()
                        return@collect
                    }
                    val effectiveStyle =
                        style
                            ?: if (playback.state.value.autoMix) SongTransition.AutoMix
                            else SongTransition.Off
                    runtime.setSongTransition(effectiveStyle, seconds)
                    playback.setAutoMix(effectiveStyle == SongTransition.AutoMix)
                    playback.invalidatePlan()
                }
        }
        jobs += scope.launch {
            combine(preferences.values, queue.state) { values, queued ->
                    val firstAlbum = queued.items.firstOrNull()?.albumId?.takeIf { it.isNotBlank() }
                    val sameAlbum =
                        firstAlbum != null &&
                            queued.items.size > 1 &&
                            queued.items.all { it.albumId == firstAlbum }
                    val album =
                        when (values["audio.soundCheckMode"]) {
                            "album" -> true
                            "track" -> false
                            else -> sameAlbum
                        }
                    (values["audio.soundCheck"] != "false") to album
                }
                .distinctUntilChanged()
                .collect { (enabled, album) ->
                    runtime.setAlbumReplayGain(album)
                    runtime.setSoundCheck(enabled)
                }
        }
        jobs += scope.launch {
            preferences.values.map(::readEqualizer).distinctUntilChanged().collect { settings ->
                if (settings != null || equalizerWasEnabled) runtime.setEqualizer(settings)
                equalizerWasEnabled = settings != null
            }
        }
        jobs += scope.launch {
            syncPlay.state.collect { value ->
                if (value.active)
                    playback.setPlaybackModes(
                        shuffle = value.shuffle,
                        repeat =
                            value.repeatMode !=
                                com.mocharealm.bell.domain.model.SyncPlayRepeatMode.RepeatNone,
                        repeatOne =
                            value.repeatMode ==
                                com.mocharealm.bell.domain.model.SyncPlayRepeatMode.RepeatOne,
                    )
            }
        }
        jobs += scope.launch {
            var buffering = false
            runtime.playback
                .map { it.buffering }
                .distinctUntilChanged()
                .collect { value ->
                    if (syncPlay.state.value.active) {
                        try {
                            if (value) syncPlay.buffering() else if (buffering) syncPlay.ready()
                        } catch (error: CancellationException) {
                            throw error
                        } catch (error: Exception) {
                            reportError(error)
                        }
                    }
                    buffering = value
                }
        }
        jobs += scope.launch {
            while (isActive) {
                delay(5000)
                checkpoints.persist()
            }
        }
        return this
    }

    fun close() {
        jobs.forEach(Job::cancel)
        playback.cancelContinuation()
        runBlocking(Dispatchers.IO) { checkpoints.persist() }
        runtime.closeEngine()
    }
}
