// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import com.mocharealm.bell.data.playback.DesktopStemInference
import com.mocharealm.bell.data.playback.HttpAudioSource
import com.mocharealm.bell.data.playback.NativePlaybackTransitions
import com.mocharealm.bell.data.playback.SEPARATED_GRAPH_LATENCY_MS
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.playback.toFoundationSettings
import com.mocharealm.bell.domain.model.Equalizer
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.playback.AudioOutputInfo
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.HeadphoneSpatialStatus
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.AutoMixHints
import com.mocharealm.bell.domain.playback.OutputLayout
import com.mocharealm.bell.domain.playback.PresentedOverlap
import com.mocharealm.bell.domain.time.monotonicMillis
import com.mocharealm.bell.domain.playback.SingingApplyResult
import com.mocharealm.bell.domain.playback.SongTransition
import com.sun.jna.Callback
import com.sun.jna.CallbackThreadInitializer
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.NativeLibrary
import com.sun.jna.Pointer
import com.sun.jna.Structure
import io.ktor.client.HttpClient
import java.io.File
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

private interface FoundationAudio : Library {
    fun fa_abi_version(): Int

    fun fa_engine_create(headless: Byte): Pointer?

    fun fa_engine_destroy(engine: Pointer)

    fun fa_engine_output_info(engine: Pointer, output: Pointer): Byte
    // Optional diagnostic ABI; older libraries still play normally.
    fun fa_engine_error(engine: Pointer): String?

    fun fa_engine_set_output_layout(engine: Pointer, layout: Int, rate: Int): Byte
    fun fa_engine_desktop_headphones_v1(engine: Pointer, enabled: Byte): Byte
    fun fa_engine_desktop_headphone_status_v1(engine: Pointer): Int
    fun fa_engine_set_room_tail_strength(engine: Pointer, strength: Float)

    fun fa_engine_play_path(engine: Pointer, path: String, paused: Byte): Byte

    fun fa_engine_play_source(
        engine: Pointer,
        source: NativeAudioSource,
        seekable: Byte,
        startMs: Long,
        seekMs: Long,
        durationMs: Long,
        paused: Byte,
    ): Byte

    fun fa_engine_play_source_v2(
        engine: Pointer,
        source: NativeAudioSource,
        seekable: Byte,
        startMs: Long,
        seekMs: Long,
        durationMs: Long,
        paused: Byte,
    ): Byte

    fun fa_engine_state(engine: Pointer): Int

    fun fa_engine_source_failed(engine: Pointer): Byte

    fun fa_engine_prepare_transition_path(engine: Pointer, path: String, id: Long, hints: IntArray?): Byte

    fun fa_engine_prepare_transition_source(
        engine: Pointer,
        source: NativeAudioSource,
        seekable: Byte,
        durationMs: Long,
        id: Long,
        hints: IntArray?,
    ): Byte

    fun fa_engine_prepare_transition_source_v2(
        engine: Pointer,
        source: NativeAudioSource,
        seekable: Byte,
        durationMs: Long,
        id: Long,
        hints: IntArray?,
    ): Byte

    fun fa_engine_cancel_prepared_transition(engine: Pointer, id: Long): Byte
    fun fa_engine_presented_transition(engine: Pointer): Long
    fun fa_engine_presented_overlap_v1(engine: Pointer, output: Pointer): Byte
    fun fa_engine_sing_pitch(engine: Pointer, semitones: Int): Byte
    fun fa_engine_stem_gain(engine: Pointer, stem: Int, gain: Float): Byte
    fun fa_engine_processing_latency_ms(engine: Pointer): Int
    fun fa_engine_automix_separator(engine: Pointer, lane: Int, model: DesktopStemInference?): Byte

    fun fa_engine_queue_index(engine: Pointer): Int

    fun fa_engine_crossfade(engine: Pointer, ms: Int, soundstage: Byte): Byte

    fun fa_engine_equalizer(engine: Pointer, settings: Int)

    fun fa_engine_album_replay_gain(engine: Pointer, album: Byte): Byte

    fun fa_engine_replay_gain(engine: Pointer, enabled: Byte): Byte

    fun fa_engine_set_output_gain(engine: Pointer, gain: Float): Byte

    fun fa_engine_pause(engine: Pointer, paused: Byte)

    fun fa_engine_stop(engine: Pointer): Byte

    fun fa_engine_seek(engine: Pointer, ms: Long): Byte

    fun fa_engine_visual_spectrum(engine: Pointer, output: Pointer): Byte

    fun fa_engine_status(engine: Pointer, output: Pointer)
}

@Structure.FieldOrder("context", "readAt", "getSize", "cancel", "close")
internal class NativeAudioSource(private val input: HttpAudioSource) : Structure() {
    fun interface ReadAt : Callback {
        fun invoke(context: Pointer?, offset: Long, buffer: Pointer, count: Int): Int
    }

    fun interface GetSize : Callback {
        fun invoke(context: Pointer?): Long
    }

    fun interface Lifecycle : Callback {
        fun invoke(context: Pointer?)
    }

    @JvmField var context: Pointer? = null
    @JvmField
    var readAt = ReadAt { _, offset, buffer, count ->
        val result = input.readAt(offset, buffer.getByteBuffer(0, count.toLong()))
        if (result <= 0) Native.detach(true)
        result
    }
    @JvmField var getSize = GetSize { input.getSize() }
    @JvmField var cancel = Lifecycle { input.cancel() }
    @JvmField var close = Lifecycle { release() }

    init {
        Native.setCallbackThreadInitializer(readAt, sourceThreadInitializer)
        Native.setCallbackThreadInitializer(getSize, sourceThreadInitializer)
    }

    fun retain() {
        liveSources.add(this)
    }

    fun release() {
        try {
            input.close()
        } finally {
            liveSources.remove(this)
        }
    }

    fun reject() {
        try {
            input.closeRejected()
        } finally {
            liveSources.remove(this)
        }
    }

    private companion object {
        // Keep foundation_audio's native stream worker attached across sequential
        // readAt calls instead of Attach/DetachCurrentThread per 32 KiB chunk.
        val sourceThreadInitializer = CallbackThreadInitializer(true, false, "foundation-audio-source")
        // JNA callbacks must stay reachable until the native worker calls close.
        val liveSources =
            java.util.Collections.synchronizedSet(
                java.util.Collections.newSetFromMap(
                    java.util.IdentityHashMap<NativeAudioSource, Boolean>()
                )
            )
    }
}

class DesktopAudio(
    private val client: HttpClient,
    private val cache: StreamingAudioCache =
        StreamingAudioCache(
            File(
                System.getProperty("jellify.cacheDir", System.getProperty("java.io.tmpdir")),
                "audio-stream",
            ),
            client,
        ),
) : AudioPlayer {
    private var bootState = "uninitialized"
    private var nativeVolume = false
    private var nativeRetainedSources = false
    private var nativeProcessingLatency = false
    private var nativePresentedOverlap = false
    private var nativeHeadphoneSpatial = false
    private var softwareHeadphonesRequested = false
    private var headphoneRoomStrength = 0f
    private val platformHeadphoneSpatial = System.getProperty("os.name", "").let {
        it.startsWith("Windows", ignoreCase = true) || it.startsWith("Mac", ignoreCase = true)
    }
    private var appVolume = 1f
    private val native by lazy {
        try {
            val target = DesktopNativeLibraries.foundationTarget()
            val options = DesktopNativeLibraries.loadOptions(target)
            val library = NativeLibrary.getInstance(target, options)
            for (symbol in baseAudioSymbols) library.getFunction(symbol)
            nativeRetainedSources = try {
                library.getFunction("fa_engine_play_source_v2")
                library.getFunction("fa_engine_prepare_transition_source_v2")
                // A DesktopAudio instance can die before its decoder reaper.
                // Strongly pin the actual library, not just the per-player proxy.
                synchronized(retainedLibraries) { retainedLibraries.add(library) }
                true
            } catch (_: UnsatisfiedLinkError) {
                false
            }
            nativeVolume = try {
                library.getFunction("fa_engine_set_output_gain")
                true
            } catch (_: UnsatisfiedLinkError) {
                false
            }
            nativeProcessingLatency = try {
                library.getFunction("fa_engine_processing_latency_ms")
                true
            } catch (_: UnsatisfiedLinkError) {
                false
            }
            nativePresentedOverlap = try {
                library.getFunction("fa_engine_presented_overlap_v1")
                true
            } catch (_: UnsatisfiedLinkError) {
                false
            }
            nativeHeadphoneSpatial = platformHeadphoneSpatial && try {
                library.getFunction("fa_engine_desktop_headphones_v1")
                library.getFunction("fa_engine_desktop_headphone_status_v1")
                library.getFunction("fa_engine_set_room_tail_strength")
                true
            } catch (_: UnsatisfiedLinkError) {
                false
            }
            Native.load(target, FoundationAudio::class.java, options).also {
                check(it.fa_abi_version() == 1) { "Unsupported foundation.audio playback ABI" }
                bootState = "library_ready"
            }
        } catch (failure: LinkageError) {
            throw unavailable(failure)
        } catch (failure: IllegalStateException) {
            throw unavailable(failure)
        }
    }

    private fun unavailable(failure: Throwable): DesktopAudioUnavailable {
        bootState = "library_unavailable"
        // Console only. Exported diagnostic archives carry the state, not paths.
        System.err.println("Bell could not load foundation.audio: ${failure.message}")
        return DesktopAudioUnavailable(failure)
    }

    /** This probes the DLL but does not open the Windows audio device. */
    fun supportsAppVolume(): Boolean = synchronized(nativeLock) {
        if (closed) return@synchronized false
        try {
            native
            nativeVolume
        } catch (_: DesktopAudioUnavailable) {
            false
        }
    }

    /** Linear app-only attenuation: 0 = mute, 1 = original playback level. */
    fun setVolume(gain: Float): Boolean = synchronized(nativeLock) {
        if (!gain.isFinite() || gain !in 0f..1f || !supportsAppVolume())
            return@synchronized false
        val handle = engine
        if (handle != null && native.fa_engine_set_output_gain(handle, gain) == 0.toByte())
            return@synchronized false
        appVolume = gain
        true
    }

    private val nativeLock = Any()
    private var closed = false
    private var engine: Pointer? = null
    private var current: PlaybackSource? = null
    private var explicitlyPaused = true
    private var transitionDurationMs = 0
    private var soundstageTransition = false
    private var singing = false
    private val separators = arrayOfNulls<DesktopStemInference>(2)
    private var separatorStatus = "not_requested"
    private var lastPitchRejected = false
    private var lastStemRejection: String? = null
    private val reportedStemCallbackFailure = BooleanArray(2)
    private val stemLog = System.getLogger("BellDesktopStem")
    private var soundCheckEnabled = false
    private var albumReplayGain = false
    private var equalizerSettings = 0
    private val transitions = NativePlaybackTransitions()
    private var transitionCount = 0L
    private var nativeEntryKey: Long? = null
    private var generation = 0L
    private var duration = 0L

    // Caller holds nativeLock. A snapshot must not open an idle audio device.
    private fun openEngine(): Pointer =
        engine ?: (native.fa_engine_create(0) ?: error("Audio device unavailable")).also {
            engine = it
            if (equalizerSettings != 0) native.fa_engine_equalizer(it, equalizerSettings)
            if (albumReplayGain) native.fa_engine_album_replay_gain(it, 1)
            native.fa_engine_replay_gain(it, if (soundCheckEnabled) 1 else 0)
            if (nativeHeadphoneSpatial) {
                native.fa_engine_set_room_tail_strength(it, headphoneRoomStrength)
                if (softwareHeadphonesRequested) native.fa_engine_desktop_headphones_v1(it, 1)
            }
        }

    override suspend fun outputInfo(): AudioOutputInfo? =
        withContext(Dispatchers.IO) {
            synchronized(nativeLock) {
                val handle = engine ?: return@synchronized null
                desktopOutputInfo { native.fa_engine_output_info(handle, it) }
            }
        }

    override suspend fun setOutputLayout(layout: OutputLayout): Boolean =
        withContext(Dispatchers.IO) {
            synchronized(nativeLock) {
                !closed && native.fa_engine_set_output_layout(openEngine(), layout.desktopId(), 0).toInt() != 0
            }
        }

    override suspend fun setSpatialAudio(enabled: Boolean, headTracking: Boolean) {
        withContext(Dispatchers.IO) {
            synchronized(nativeLock) {
                if (!closed && platformHeadphoneSpatial) {
                    softwareHeadphonesRequested = enabled
                    val handle = engine
                    if (handle != null && nativeHeadphoneSpatial)
                        native.fa_engine_desktop_headphones_v1(handle, if (enabled) 1 else 0)
                }
            }
        }
    }

    override suspend fun setRoomTailStrength(strength: Float) {
        withContext(Dispatchers.IO) {
            synchronized(nativeLock) {
                if (!closed && platformHeadphoneSpatial && strength.isFinite()) {
                    headphoneRoomStrength = strength.coerceIn(0f, 1f)
                    val handle = engine
                    if (handle != null && nativeHeadphoneSpatial)
                        native.fa_engine_set_room_tail_strength(handle, headphoneRoomStrength)
                }
            }
        }
    }

    override suspend fun headphoneSpatialStatus(): HeadphoneSpatialStatus = withContext(Dispatchers.IO) {
        synchronized(nativeLock) {
            if (closed || !platformHeadphoneSpatial) return@synchronized HeadphoneSpatialStatus.Unsupported
            try { native } catch (_: DesktopAudioUnavailable) {
                return@synchronized HeadphoneSpatialStatus.Unsupported
            }
            if (!nativeHeadphoneSpatial) return@synchronized HeadphoneSpatialStatus.Unsupported
            val handle = engine ?: return@synchronized HeadphoneSpatialStatus.WaitingForOutput
            when (native.fa_engine_desktop_headphone_status_v1(handle)) {
                1 -> HeadphoneSpatialStatus.Ineligible
                2 -> HeadphoneSpatialStatus.Available
                3 -> HeadphoneSpatialStatus.Armed
                4 -> HeadphoneSpatialStatus.Active
                else -> HeadphoneSpatialStatus.WaitingForOutput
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
            synchronized(nativeLock) {
                ensureActive()
                check(!closed) { "Audio player is closed" }
                val handle = openEngine()
                native.fa_engine_stop(handle)
                generation++
                transitions.reset()
                current = null
                cache.prioritize(source)
                transitionCount = 0
                nativeEntryKey = null
                // The current program has stopped, so any saved mute is in place before
                // the first sample. This also works when Output Settings opened the device.
                if (nativeVolume && appVolume != 1f) native.fa_engine_set_output_gain(handle, appVolume)
                native.fa_engine_crossfade(
                    handle,
                    transitionDurationMs,
                    if (soundstageTransition) 1 else 0,
                )
                configureSeparators(handle, soundstageTransition || singing)
                duration = durationMs
                val accepted =
                    if (source.url.startsWith("file:")) {
                        native
                            .fa_engine_play_path(
                                handle,
                                File(java.net.URI(source.url)).absolutePath,
                                if (paused) 1 else 0,
                            )
                            .toInt() != 0
                    } else playRemote(handle, source, boundedPosition(positionMs), paused)
                if (!accepted) cache.stopPlayback()
                check(accepted) { "Audio decode failed" }
                if (positionMs > 0 && source.url.startsWith("file:"))
                    native.fa_engine_seek(handle, boundedPosition(positionMs))
                explicitlyPaused = paused
                current = source
            }
        }

    private fun playRemote(
        handle: Pointer,
        source: PlaybackSource,
        positionMs: Long,
        paused: Boolean,
    ): Boolean {
        val input = cache.open(source, positionMs)
        val binding = NativeAudioSource(input)
        binding.retain()
        var accepted = false
        try {
            val play = if (nativeRetainedSources) native::fa_engine_play_source_v2 else native::fa_engine_play_source
            accepted =
                play(
                    handle,
                    binding,
                    if (input.seekable) 1 else 0,
                    input.positionMs,
                    input.seekMs,
                    duration,
                    if (paused) 1 else 0,
                ).toInt() != 0
            return accepted
        } finally {
            if (!accepted) binding.reject()
        }
    }

    private fun readPresentedOverlap(handle: Pointer, out: Pointer): PresentedOverlap? {
        val target = transitions.queued ?: return null
        if (!nativePresentedOverlap) return null
        val before = monotonicMillis()
        if (native.fa_engine_presented_overlap_v1(handle, out) == 0.toByte()) return null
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

    private fun acceptNativeTransition(handle: Pointer) {
        val target = transitions.acceptPresented(native.fa_engine_presented_transition(handle)) ?: return
        nativeEntryKey = target.key
        transitionCount++
        duration = target.durationMs
        current = target.source
        cache.prioritize(target.source)
    }

    override suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long) =
        prepareTransition(source, key, durationMs, null)

    override suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long, hints: AutoMixHints?) =
        withContext(Dispatchers.IO) {
            val expected = synchronized(nativeLock) { generation }
            ensureActive()
            synchronized(nativeLock) {
                val handle = engine ?: return@synchronized
                if (expected != generation || closed) return@synchronized
                acceptNativeTransition(handle)
                if (transitions.queued?.key == key) return@synchronized
                transitions.detachQueued()?.let { cancelPrepared(handle, it.id) }
                val target = transitions.newTarget(key, durationMs, source, hints)
                val wire = hints?.wire()
                val accepted =
                    if (source.url.startsWith("file:")) {
                        native
                            .fa_engine_prepare_transition_path(handle, File(java.net.URI(source.url)).absolutePath, target.id, wire)
                            .toInt() != 0
                    } else {
                        val input = cache.open(source, 0)
                        val binding = NativeAudioSource(input)
                        binding.retain()
                        var prepared = false
                        try {
                            val prepare =
                                if (nativeRetainedSources) native::fa_engine_prepare_transition_source_v2
                                else native::fa_engine_prepare_transition_source
                            prepared =
                                prepare(
                                    handle,
                                    binding,
                                    if (input.seekable) 1 else 0,
                                    durationMs,
                                    target.id,
                                    wire,
                                ).toInt() != 0
                            prepared
                        } finally {
                            if (!prepared) binding.reject()
                        }
                    }
                if (accepted) transitions.prepared(target)
            }
        }

    override fun cancelTransition() =
        synchronized(nativeLock) {
            generation++
            engine?.let { handle ->
                acceptNativeTransition(handle)
                transitions.detachQueued()?.let { cancelPrepared(handle, it.id) }
            }
            Unit
        }

    override suspend fun withdrawTransitionForQueueEdit(): Boolean = withContext(Dispatchers.IO) {
        synchronized(nativeLock) {
            generation++
            val handle = engine ?: return@synchronized true
            acceptNativeTransition(handle)
            transitions.detachQueued()
            var withdrawn = true
            for (id in transitions.pendingIds()) if (!cancelPrepared(handle, id)) withdrawn = false
            acceptNativeTransition(handle)
            withdrawn
        }
    }

    private fun cancelPrepared(handle: Pointer, id: Long): Boolean {
        if (native.fa_engine_cancel_prepared_transition(handle, id) == 0.toByte()) return false
        transitions.cancelled(id)
        return true
    }

    override fun setSongTransition(style: SongTransition, crossfadeSeconds: Int) =
        synchronized(nativeLock) {
            val duration = style.durationMs(crossfadeSeconds)
            val soundstage = style == SongTransition.AutoMix
            if (transitionDurationMs == duration && soundstageTransition == soundstage)
                return@synchronized
            transitionDurationMs = duration
            soundstageTransition = soundstage
            engine?.let { handle ->
                acceptNativeTransition(handle)
                // The mode changes immediately; changing the separator graph
                // here would interrupt continuous playback and move its clock.
                // play() applies the requested topology after stopping.
                native.fa_engine_crossfade(handle, duration, if (soundstage) 1 else 0)
            }
            Unit
        }

    override suspend fun setSinging(gain: Float?, semitones: Int): Boolean =
        applyIndependentSinging(gain, if (gain == null) 0 else semitones)
            .let { it.vocalAccepted && it.pitchAccepted }

    override suspend fun applyIndependentSinging(gain: Float?, semitones: Int): SingingApplyResult =
        withContext(Dispatchers.IO) {
            synchronized(nativeLock) {
                val handle = engine ?: return@synchronized SingingApplyResult(false, false)
                val pitchAccepted = native.fa_engine_sing_pitch(handle, semitones) != 0.toByte()
                if (!pitchAccepted && !lastPitchRejected)
                    stemLog.log(System.Logger.Level.WARNING, "Pitch shift unavailable for current output or source")
                lastPitchRejected = !pitchAccepted
                val requestedGain = gain ?: 1f
                val needsVocal = requestedGain != 1f
                if (needsVocal) configureSeparators(handle, true)
                val configured = !needsVocal || separators.all { it != null }
                val vocalAccepted = configured &&
                    native.fa_engine_stem_gain(handle, 0, requestedGain) != 0.toByte()
                if (vocalAccepted) {
                    singing = needsVocal
                    lastStemRejection = null
                } else if (needsVocal) {
                    reportStemRejection(if (configured) "stem_gain_rejected" else separatorStatus)
                }
                if (!singing && !soundstageTransition && separators.any { it != null })
                    configureSeparators(handle, false)
                SingingApplyResult(vocalAccepted, pitchAccepted)
            }
        }

    override fun setAlbumReplayGain(album: Boolean) {
        synchronized(nativeLock) {
            if (albumReplayGain == album) return
            albumReplayGain = album
            engine?.let { native.fa_engine_album_replay_gain(it, if (album) 1 else 0) }
        }
    }

    private fun configureSeparators(handle: Pointer, enabled: Boolean) {
        if (enabled && separators.all { it != null }) return
        separatorStatus = if (enabled) "native_rejected" else "not_requested"
        if (enabled) {
            val accepted = separators.indices.all { lane ->
                val model = when (val result = DesktopStemInference.open()) {
                    is DesktopStemInference.OpenResult.Ready -> result.model
                    is DesktopStemInference.OpenResult.Unavailable -> {
                        separatorStatus = result.failure.name
                        return@all false
                    }
                }
                model.retain()
                val attached = try {
                    native.fa_engine_automix_separator(handle, lane, model) != 0.toByte()
                } catch (_: UnsatisfiedLinkError) {
                    false
                }
                if (!attached) {
                    val nativeStatus = runCatching { native.fa_engine_error(handle) }.getOrNull()
                    separatorStatus = if (nativeStatus == "StereoProcessingUnavailable")
                        "lane_${lane}_stereo_processing_unavailable" else "lane_${lane}_native_rejected"
                    model.release()
                    return@all false
                }
                reportedStemCallbackFailure[lane] = false
                separators[lane] = model
                true
            }
            if (accepted) {
                separatorStatus = "ready"
                return
            }
        }
        for (lane in separators.indices) {
            if (separators[lane] == null) continue
            native.fa_engine_automix_separator(handle, lane, null)
            separators[lane] = null
        }
    }

    private fun reportStemRejection(status: String) {
        if (lastStemRejection == status) return
        lastStemRejection = status
        stemLog.log(System.Logger.Level.WARNING, "Vocal separation unavailable: $status")
    }

    override fun setEqualizer(settings: Equalizer?) {
        val packed = settings.toFoundationSettings()
        synchronized(nativeLock) {
            if (equalizerSettings == packed) return
            equalizerSettings = packed
            engine?.let { native.fa_engine_equalizer(it, packed) }
        }
    }

    override fun setSoundCheck(enabled: Boolean) =
        synchronized(nativeLock) {
            soundCheckEnabled = enabled
            engine?.let { native.fa_engine_replay_gain(it, if (soundCheckEnabled) 1 else 0) }
            Unit
        }

    override fun pause(paused: Boolean) =
        synchronized(nativeLock) {
            explicitlyPaused = paused
            engine?.let { native.fa_engine_pause(it, if (paused) 1 else 0) }
            Unit
        }

    override fun seek(positionMs: Long) =
        synchronized(nativeLock) {
            val handle = engine ?: return@synchronized
            acceptNativeTransition(handle)
            val source = current ?: return@synchronized
            val target = boundedPosition(positionMs)
            if (source.url.startsWith("file:")) native.fa_engine_seek(handle, target)
            else check(playRemote(handle, source, target, explicitlyPaused)) { "Audio seek failed" }
        }

    private fun boundedPosition(positionMs: Long): Long =
        if (duration > 0) positionMs.coerceIn(0, duration) else positionMs.coerceAtLeast(0)

    override fun readVisualSpectrum(output: FloatArray): Boolean =
        synchronized(nativeLock) {
            val handle =
                engine
                    ?: run {
                        output.fill(0f)
                        return false
                    }
            return Memory(16).use { buffer ->
                if (native.fa_engine_visual_spectrum(handle, buffer).toInt() == 0) {
                    output.fill(0f)
                    false
                } else {
                    for (index in 0..2) output[index] = buffer.getFloat(index * 4L)
                    output[3] = Float.fromBits(buffer.getInt(12))
                    true
                }
            }
        }

    override fun snapshot(): AudioSnapshot =
        synchronized(nativeLock) {
            val handle = engine ?: return AudioSnapshot()
            if (current == null) return AudioSnapshot()
            if (singing) for (lane in separators.indices) {
                val failure = separators[lane]?.firstFailure
                if (failure != null && !reportedStemCallbackFailure[lane]) {
                    reportedStemCallbackFailure[lane] = true
                    stemLog.log(System.Logger.Level.WARNING, "Vocal separation inference failed: lane=$lane stage=$failure")
                }
            }
            acceptNativeTransition(handle)
            return Memory(72).use { bytes ->
                native.fa_engine_status(handle, bytes)
                val position = bytes.getLong(0)
                val total = bytes.getLong(8).takeIf { it > 0 } ?: duration
                val paused = bytes.getInt(16) != 0
                val state = native.fa_engine_state(handle)
                val stopped = state == 0 && !explicitlyPaused
                val failed =
                    stopped &&
                        (native.fa_engine_source_failed(handle).toInt() != 0 ||
                            (total > 0 && position + 1500 < total))
                AudioSnapshot(
                    if (stopped && !failed && total > 0) total else position,
                    total,
                    paused,
                    ended = stopped && !failed,
                    failed = failed,
                    buffering = state == 3 && !paused,
                    processingLatencyMs = if (nativeProcessingLatency)
                        native.fa_engine_processing_latency_ms(handle).toLong()
                    else if (separators.all { it != null }) SEPARATED_GRAPH_LATENCY_MS else 0,
                    mix = transitions.mixingAt(position, total),
                    presentedOverlap = if (!paused && state == 1) readPresentedOverlap(handle, bytes) else null,
                    transitionCount = transitionCount,
                    nativeEntryKey = nativeEntryKey,
                )
            }
        }

    fun diagnosticSummary(): String =
        synchronized(nativeLock) {
            val handle = engine ?: return "backend=foundation-audio\nstate=$bootState\n"
            return Memory(32).use { bytes ->
                native.fa_engine_status(handle, bytes)
                buildString {
                    appendLine("backend=foundation-audio")
                    appendLine("state=active")
                appendLine("app_volume_supported=$nativeVolume")
                appendLine("stem_separator=$separatorStatus")
                appendLine("stem_inference_lanes=${separators.count { it?.invokedSuccessfully == true }}")
                appendLine("stem_lane_0=${separators[0]?.diagnosticState() ?: "inactive"}")
                appendLine("stem_lane_1=${separators[1]?.diagnosticState() ?: "inactive"}")
                    appendLine("queue_index=${native.fa_engine_queue_index(handle)}")
                    appendLine("position_ms=${bytes.getLong(0)}")
                    appendLine("duration_ms=${bytes.getLong(8)}")
                    appendLine("is_paused=${bytes.getInt(16) != 0}")
                    appendLine("speed=${bytes.getFloat(20)}")
                    appendLine("playback_generation=${bytes.getLong(24)}")
                }
            }
        }

    override fun stop() =
        synchronized(nativeLock) {
            generation++
            transitions.reset()
            engine?.let { native.fa_engine_stop(it) }
            current = null
            explicitlyPaused = true
            cache.stopPlayback()
        }

    override fun close() =
        synchronized(nativeLock) {
            closed = true
            stop()
            engine?.let { native.fa_engine_destroy(it) }
            separators.fill(null)
            engine = null
        }
    private companion object {
        val retainedLibraries = mutableSetOf<NativeLibrary>()
        val baseAudioSymbols = listOf(
            "fa_abi_version", "fa_engine_create", "fa_engine_destroy", "fa_engine_stop",
            "fa_engine_replay_gain", "fa_engine_crossfade", "fa_engine_play_path",
            "fa_engine_play_source", "fa_engine_pause", "fa_engine_seek", "fa_engine_status",
            "fa_engine_state", "fa_engine_source_failed", "fa_engine_presented_transition",
            "fa_engine_queue_index",
        )
    }
}

internal class DesktopAudioUnavailable(cause: Throwable? = null) :
    IllegalStateException("Desktop audio backend unavailable", cause)
