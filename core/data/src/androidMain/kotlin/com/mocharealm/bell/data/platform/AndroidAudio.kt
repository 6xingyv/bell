// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import android.content.Context
import com.mocharealm.bell.data.playback.AndroidStemInference
import com.mocharealm.bell.data.playback.HttpAudioSource
import com.mocharealm.bell.data.playback.NativePlaybackTransitions
import com.mocharealm.bell.data.playback.SEPARATED_GRAPH_LATENCY_MS
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.playback.toFoundationSettings
import com.mocharealm.bell.domain.model.Equalizer
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.playback.AudioOutputInfo
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.AutoMixHints
import com.mocharealm.bell.domain.playback.OutputLayout
import com.mocharealm.bell.domain.playback.PresentedOverlap
import com.mocharealm.bell.domain.playback.SongTransition
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import com.mocharealm.bell.domain.time.monotonicMillis
import com.mocharealm.foundation.audio.AudioEngine
import io.ktor.client.HttpClient
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

class AndroidAudio(
    private val context: Context,
    private val client: HttpClient,
    private val cache: StreamingAudioCache =
        StreamingAudioCache(java.io.File(context.cacheDir, "audio-stream"), client),
    private val diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    private val onStart: () -> Unit,
) : AudioPlayer {
    private val lock = Mutex()
    private val controlScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val spatial = AndroidSpatialOutput(context, ::onSpatialRouteChanged)
    private val spatialRefreshLock = Any()
    private var spatialRefresh: Job? = null
    @Volatile private var spatialPlaying = false
    private val playGeneration = java.util.concurrent.atomic.AtomicLong(0)
    private var activeSource: PlaybackSource? = null
    @Volatile private var desiredTransition = 0 to false
    private var appliedTransition = 0 to false
    @Volatile private var separatorsReady = false
    private var singing = false
    @Volatile private var desiredSoundCheck = false
    private var desiredAlbumGain = false
    private var desiredEqualizer = 0
    private var desiredRoomStrength: Float? = null
    @Volatile private var nativeInitialized = false
    private val transitionLock = Any()
    @Volatile private var generation = 0L
    private val transitions = NativePlaybackTransitions()
    private val overlapBytes by lazy { ByteBuffer.allocateDirect(72).order(ByteOrder.LITTLE_ENDIAN) }
    private var overlapAbiAvailable = true
    private var transitionCount = 0L
    private var nativeEntryKey: Long? = null
    private var lastAdvanceAt = 0L
    private var nativePosition = -1L
    private var wasBuffering = false
    private var failureLogged = false
    private var duration = 0L
    @Volatile private var started = false
    @Volatile private var explicitlyPaused = true
    @Volatile private var lastSample = AudioSnapshot()

    // Mixer settings can be collected for a remote-only session or a
    // maintenance wake. Open native output only for real local demand.
    // Called with lock held.
    private fun ensureLocalEngine() {
        if (nativeInitialized) return
        AudioEngine.init(context)
        nativeInitialized = true
        AudioEngine.setAlbumReplayGain(desiredAlbumGain)
        AudioEngine.setEbuR128Enabled(desiredSoundCheck)
        AudioEngine.setEqualizer(desiredEqualizer)
        desiredRoomStrength?.let(AudioEngine::setRoomTailStrength)
        applySongTransition()
    }

    override suspend fun outputInfo(): AudioOutputInfo? =
        withContext(Dispatchers.IO) {
            lock.withLock {
                ensureLocalEngine()
                androidOutputInfo(context)
            }
        }

    override suspend fun setOutputLayout(layout: OutputLayout): Boolean =
        withContext(Dispatchers.IO) {
            lock.withLock {
                ensureLocalEngine()
                val accepted = AudioEngine.setOutputLayout(layout.androidLayout())
                // Even a failed device start can invalidate the old headset authorization.
                onSpatialRouteChanged()
                accepted
            }
        }

    private fun onSpatialRouteChanged() {
        synchronized(spatialRefreshLock) {
            spatialRefresh?.cancel()
            spatialRefresh = controlScope.launch {
                lock.withLock {
                    spatial.setPlaying(spatialPlaying)
                    if (spatialPlaying) spatial.refresh()
                }
                if (!spatialPlaying) return@launch
                // AAudio may not know the output ID before its first start.
                // Coalesce device notifications into one bounded retry chain.
                for (waitMs in listOf(150L, 350L)) {
                    delay(waitMs)
                    lock.withLock { if (spatialPlaying) spatial.refresh() }
                }
            }
        }
    }

    private fun setSpatialPlaying(playing: Boolean) {
        if (spatialPlaying == playing) return
        spatialPlaying = playing
        onSpatialRouteChanged()
    }

    override suspend fun setSpatialAudio(enabled: Boolean, headTracking: Boolean) =
        withContext(Dispatchers.IO) { lock.withLock { spatial.setPreference(enabled, headTracking) } }

    override suspend fun setRoomTailStrength(strength: Float) {
        withContext(Dispatchers.IO) {
            lock.withLock {
                desiredRoomStrength = strength
                if (nativeInitialized) AudioEngine.setRoomTailStrength(strength)
            }
        }
    }

    override suspend fun play(url: String, durationMs: Long) =
        play(PlaybackSource(url, url.substringBefore('?')), durationMs)

    override suspend fun play(source: PlaybackSource, durationMs: Long) =
        play(source, durationMs, 0)

    override suspend fun play(source: PlaybackSource, durationMs: Long, positionMs: Long) =
        play(source, durationMs, positionMs, paused = false)

    override suspend fun play(
        source: PlaybackSource,
        durationMs: Long,
        positionMs: Long,
        paused: Boolean,
    ) =
        withContext(Dispatchers.IO) {
            val expected = playGeneration.incrementAndGet()
            synchronized(transitionLock) {
                generation++
                transitions.reset()
            }
            lock.withLock {
                ensureActive()
                if (expected != playGeneration.get()) return@withLock
                ensureLocalEngine()
                started = false
                explicitlyPaused = true
                setSpatialPlaying(false)
                lastSample = AudioSnapshot()
                nativePosition = -1
                lastAdvanceAt = monotonicMillis()
                wasBuffering = false
                failureLogged = false
                AudioEngine.stop()
                runCatching { spatial.prepareTrack() }.onFailure { runCatching { spatial.stop() } }
                // Separator topology changes the graph's presentation latency.
                // Install/remove it at a fresh play boundary, not a mode toggle
                // or SyncPlay's in-place seek/reopen.
                applySongTransition()
                configureSeparators(appliedTransition.second || singing)
                cache.prioritize(source)
                duration = durationMs
                activeSource = null
                try {
                    if (!paused) onStart()
                    val accepted =
                        if (source.url.startsWith("file:"))
                            AudioEngine.playPath(File(URI(source.url)).absolutePath, paused)
                        else playRemote(source, boundedPosition(positionMs), paused)
                    check(accepted) { "foundation.audio could not open audio" }
                    if (positionMs > 0 && source.url.startsWith("file:"))
                        AudioEngine.seekTo(boundedPosition(positionMs))
                    ensureActive()
                    if (expected != playGeneration.get()) return@withLock
                    transitionCount = 0
                    nativeEntryKey = null
                    activeSource = source
                    explicitlyPaused = paused
                    started = true
                    setSpatialPlaying(!paused)
                } catch (e: Exception) {
                    AudioEngine.stop()
                    runCatching { spatial.stop() }
                    cache.stopPlayback()
                    throw e
                }
            }
        }

    private fun playRemote(source: PlaybackSource, positionMs: Long, paused: Boolean): Boolean {
        val input = cache.open(source, positionMs)
        var accepted = false
        try {
            accepted =
                AudioEngine.playRetainedSource(
                    input.asNativeSource(),
                    input.seekable,
                    input.positionMs,
                    input.seekMs,
                    duration,
                    paused,
                )
            return accepted
        } finally {
            if (!accepted) input.closeRejected()
        }
    }

    private fun HttpAudioSource.asNativeSource(): AudioEngine.Source =
        object : AudioEngine.Source {
            override fun readAt(offset: Long, buffer: ByteBuffer) =
                this@asNativeSource.readAt(offset, buffer)

            override fun getSize() = this@asNativeSource.getSize()

            override fun cancel() = this@asNativeSource.cancel()

            override fun close() = this@asNativeSource.close()
        }

    private fun acceptNativeTransition() {
        if (!started) return
        val target = transitions.acceptPresented(AudioEngine.getPresentedTransition()) ?: return
        target.plan?.let(diagnostics::recordPresentedMix)
        nativeEntryKey = target.key
        transitionCount++
        duration = target.durationMs
        activeSource = target.source
        cache.prioritize(target.source)
    }

    override suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long) =
        prepareTransition(source, key, durationMs, null)

    override suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long, hints: AutoMixHints?) =
        withContext(Dispatchers.IO) {
            val expected = generation
            lock.withLock {
                ensureActive()
                if (expected != generation || !started) return@withLock
                synchronized(transitionLock) {
                    acceptNativeTransition()
                    if (transitions.queued?.key == key) return@synchronized
                    transitions.detachQueued()?.let { cancelPrepared(it.id) }
                    val target = transitions.newTarget(key, durationMs, source, hints)
                    val wire = hints?.wire()
                    val accepted =
                        if (source.url.startsWith("file:")) {
                            AudioEngine.prepareTransitionPath(File(URI(source.url)).absolutePath, target.id, wire)
                        } else {
                            val input = cache.open(source, 0)
                            var prepared = false
                            try {
                                prepared =
                                    AudioEngine.prepareRetainedTransitionSource(
                                        input.asNativeSource(),
                                        input.seekable,
                                        durationMs,
                                        target.id,
                                        wire,
                                    )
                                prepared
                            } finally {
                                if (!prepared) input.closeRejected()
                            }
                        }
                    if (accepted) transitions.prepared(target)
                }
            }
        }

    override fun cancelTransition() {
        val target = synchronized(transitionLock) {
            generation++
            acceptNativeTransition()
            transitions.detachQueued()
        } ?: return
        controlScope.launch {
            lock.withLock {
                synchronized(transitionLock) { cancelPrepared(target.id) }
            }
        }
    }

    override suspend fun withdrawTransitionForQueueEdit(): Boolean = withContext(Dispatchers.IO) {
        lock.withLock {
            synchronized(transitionLock) {
                generation++
                acceptNativeTransition()
                transitions.detachQueued()
                var withdrawn = true
                for (id in transitions.pendingIds()) if (!cancelPrepared(id)) withdrawn = false
                acceptNativeTransition()
                withdrawn
            }
        }
    }

    private fun cancelPrepared(id: Long): Boolean {
        if (!AudioEngine.cancelPreparedTransition(id)) return false
        transitions.cancelled(id)
        return true
    }

    override fun setSongTransition(style: SongTransition, crossfadeSeconds: Int) {
        desiredTransition = style.durationMs(crossfadeSeconds) to (style == SongTransition.AutoMix)
        controlScope.launch {
            lock.withLock { if (nativeInitialized) applySongTransition() }
        }
    }

    private fun applySongTransition() {
        val requested = desiredTransition
        if (requested == appliedTransition) return
        val (duration, autoMix) = requested
        if (!AudioEngine.setCrossfadeDuration(duration)) return
        if (autoMix != appliedTransition.second) AudioEngine.setSoundstageCrossfade(autoMix)
        appliedTransition = requested
    }

    private fun configureSeparators(enabled: Boolean) {
        if (enabled == separatorsReady) return
        if (enabled) {
            separatorsReady = try {
                (0..1).all { lane ->
                    val inference = AndroidStemInference.open(context.assets)
                    var accepted = false
                    try {
                        accepted = AudioEngine.setAutoMixSeparator(lane, inference)
                        accepted
                    } finally {
                        if (!accepted) inference.close()
                    }
                }
            } catch (_: RuntimeException) {
                false
            } catch (_: java.io.IOException) {
                false
            }
            if (separatorsReady) return
        }
        AudioEngine.setAutoMixSeparator(1, null)
        AudioEngine.setAutoMixSeparator(0, null)
        separatorsReady = false
    }

    override suspend fun setSinging(gain: Float?, semitones: Int): Boolean =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (!nativeInitialized && gain == null) return@withLock true
                ensureLocalEngine()
                val needsVoice = gain != null && gain != 1f
                if (needsVoice) {
                    configureSeparators(true)
                    if (!separatorsReady) return@withLock false
                }
                val accepted =
                    AudioEngine.setSingPitch(if (gain == null) 0 else semitones) &&
                        AudioEngine.setStemGain(0, gain ?: 1f)
                if (accepted) singing = needsVoice
                // The live graph still owns delayed dry PCM. Retire its
                // model only at a stopped/fresh program boundary.
                accepted
            }
        }

    override fun setAlbumReplayGain(album: Boolean) {
        controlScope.launch {
            lock.withLock {
                desiredAlbumGain = album
                if (nativeInitialized) AudioEngine.setAlbumReplayGain(album)
            }
        }
    }

    override fun setEqualizer(settings: Equalizer?) {
        val packed = settings.toFoundationSettings()
        controlScope.launch {
            lock.withLock {
                desiredEqualizer = packed
                if (nativeInitialized) AudioEngine.setEqualizer(packed)
            }
        }
    }

    suspend fun setStemSeparator(model: File?): Boolean =
        withContext(Dispatchers.IO) {
            lock.withLock {
                if (!nativeInitialized && model == null) return@withLock true
                ensureLocalEngine()
                val inference = model?.let(AndroidStemInference::open)
                var accepted = false
                try {
                    accepted = AudioEngine.setStemSeparator(inference)
                    accepted
                } finally {
                    if (!accepted) inference?.close()
                }
            }
        }

    fun setStemGain(stem: Int, gain: Float): Boolean =
        nativeInitialized && AudioEngine.setStemGain(stem, gain)

    override fun setSoundCheck(enabled: Boolean) {
        desiredSoundCheck = enabled
        controlScope.launch {
            lock.withLock {
                if (nativeInitialized) AudioEngine.setEbuR128Enabled(desiredSoundCheck)
            }
        }
    }

    override fun pause(paused: Boolean) {
        synchronized(transitionLock) {
            if (!started) return
            // The service may no longer be foreground after a long soft pause.
            // If Android denies promotion, keep the same source parked.
            if (explicitlyPaused && !paused) {
                try {
                    onStart()
                } catch (error: IllegalStateException) {
                    diagnostics.record(DiagnosticCode.PlaybackStartFailure, error::class.simpleName)
                    return
                } catch (error: SecurityException) {
                    diagnostics.record(DiagnosticCode.PlaybackStartFailure, error::class.simpleName)
                    return
                }
            }
            explicitlyPaused = paused
            if (paused) AudioEngine.pause() else AudioEngine.resume()
            setSpatialPlaying(!paused)
        }
    }

    override fun seek(positionMs: Long) = runBlocking { seekTo(positionMs) }

    override suspend fun seekTo(positionMs: Long) {
        val expected = playGeneration.get()
        lock.withLock {
            if (expected != playGeneration.get() || !started) return@withLock
            synchronized(transitionLock) {
                acceptNativeTransition()
                val source = activeSource
                val target = boundedPosition(positionMs)
                if (source != null && !source.url.startsWith("file:")) {
                    check(playRemote(source, target, explicitlyPaused)) {
                        "foundation.audio could not seek audio"
                    }
                    lastSample = lastSample.copy(positionMs = target, durationMs = duration)
                    nativePosition = -1
                    lastAdvanceAt = monotonicMillis()
                } else {
                    AudioEngine.seekTo(target)
                }
            }
        }
    }

    private fun boundedPosition(positionMs: Long): Long =
        if (duration > 0) positionMs.coerceIn(0, duration) else positionMs.coerceAtLeast(0)

    override fun readVisualSpectrum(output: FloatArray): Boolean {
        if (!started || explicitlyPaused) {
            output.fill(0f)
            return false
        }
        return AudioEngine.readVisualSpectrum(output)
    }

    private fun readPresentedOverlap(): PresentedOverlap? {
        val target = transitions.queued ?: return null
        if (!overlapAbiAvailable) return null
        val out = overlapBytes
        val before = monotonicMillis()
        try {
            if (!AudioEngine.getPresentedOverlapV1(out)) return null
        } catch (_: UnsatisfiedLinkError) {
            overlapAbiAvailable = false
            return null
        }
        val after = monotonicMillis()
        if (out.getInt(64) != 1 || out.getLong(48) != target.id || after - before > 20) return null
        val deltaNs = out.getLong(24) - out.getLong(32)
        if (deltaNs !in -200_000_000L..250_000_000L) return null
        val mode = when (out.getInt(60)) {
            1 -> SongTransition.Crossfade
            2 -> SongTransition.AutoMix
            else -> return null
        }
        val progress = out.getFloat(56)
        if (progress <= 0f || progress > 1f || !progress.isFinite()) return null
        return PresentedOverlap(
            target.key, out.getLong(40), mode, out.getLong(0) / 1000, out.getLong(8) / 1000,
            progress, before + (after - before) / 2 + deltaNs / 1_000_000L,
        )
    }

    override fun snapshot(): AudioSnapshot =
        synchronized(transitionLock) {
            acceptNativeTransition()
            if (!started) return@synchronized lastSample
            val status = AudioEngine.getPlaybackStatus()
            if (status != null) {
                setSpatialPlaying(!status.isPaused && !explicitlyPaused)
                val now = monotonicMillis()
                if (status.currentMs != nativePosition || status.isPaused) {
                    nativePosition = status.currentMs
                    lastAdvanceAt = now
                }
                val stalled = !status.isPaused && now - lastAdvanceAt >= 200
                if (stalled != wasBuffering) {
                    wasBuffering = stalled
                    if (stalled) diagnostics.record(DiagnosticCode.AudioEngineBuffering)
                }
                return@synchronized AudioSnapshot(
                        status.currentMs,
                        status.durationMs.takeIf { it > 0 } ?: duration,
                        status.isPaused,
                        transitionCount = transitionCount,
                        nativeEntryKey = nativeEntryKey,
                        buffering = stalled,
                        processingLatencyMs = if (separatorsReady) SEPARATED_GRAPH_LATENCY_MS else 0,
                        mix = transitions.mixingAt(status.currentMs, duration),
                        presentedOverlap = if (!status.isPaused && !stalled) readPresentedOverlap() else null,
                    )
                    .also { lastSample = it }
            }
            // foundation.audio's JNI returns null for State.stopped, including a fully drained EOF.
            // Only an explicit app stop clears ownership; a natural EOF is a completion event.
            setSpatialPlaying(false)
            val total = lastSample.durationMs.takeIf { it > 0 } ?: duration
            if (
                started &&
                    (AudioEngine.sourceFailed() ||
                        (total > 0 && lastSample.positionMs < total - 1500))
            ) {
                if (!explicitlyPaused && !failureLogged) {
                    failureLogged = true
                    diagnostics.record(DiagnosticCode.AudioEngineStoppedEarly)
                }
                return@synchronized lastSample.copy(
                    paused = explicitlyPaused,
                    buffering = !explicitlyPaused,
                    failed = true,
                    ended = false,
                    presentedOverlap = null,
                    sampledAt = monotonicMillis(),
                    transitionCount = transitionCount,
                    nativeEntryKey = nativeEntryKey,
                )
            }
            if (started)
                lastSample.copy(
                    positionMs = total,
                    durationMs = total,
                    paused = true,
                    sampledAt = monotonicMillis(),
                    ended = !explicitlyPaused,
                    buffering = false,
                    presentedOverlap = null,
                    transitionCount = transitionCount,
                    nativeEntryKey = nativeEntryKey,
                )
            else AudioSnapshot()
        }

    override fun stop() {
        val expected = playGeneration.incrementAndGet()
        synchronized(transitionLock) {
            generation++
            transitions.reset()
            started = false
            explicitlyPaused = true
            setSpatialPlaying(false)
            lastSample = AudioSnapshot()
        }
        controlScope.launch {
            lock.withLock {
                if (expected == playGeneration.get()) {
                    if (nativeInitialized) {
                        AudioEngine.stop()
                        configureSeparators(false)
                    }
                    spatial.stop()
                    activeSource = null
                    cache.stopPlayback()
                }
            }
        }
    }

    override fun close() {
        stop()
        controlScope
            .launch {
                lock.withLock {
                    if (nativeInitialized) {
                        AudioEngine.stop()
                        AudioEngine.setSingPitch(0)
                        AudioEngine.setStemGain(0, 1f)
                        configureSeparators(false)
                    }
                    spatial.stop()
                    activeSource = null
                    cache.stopPlayback()
                }
            }
            .invokeOnCompletion { controlScope.cancel() }
    }
}
