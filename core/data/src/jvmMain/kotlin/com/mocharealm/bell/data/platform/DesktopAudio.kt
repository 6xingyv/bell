// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import com.mocharealm.bell.data.playback.DesktopStemInference
import com.mocharealm.bell.data.playback.HttpAudioSource
import com.mocharealm.bell.data.playback.NativePlaybackTransitions
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.playback.toFoundationSettings
import com.mocharealm.bell.domain.model.Equalizer
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.AutoMixHints
import com.mocharealm.bell.domain.playback.SongTransition
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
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

    fun fa_engine_cancel_prepared_transition(engine: Pointer, id: Long): Byte
    fun fa_engine_presented_transition(engine: Pointer): Long
    fun fa_engine_sing_pitch(engine: Pointer, semitones: Int): Byte
    fun fa_engine_stem_gain(engine: Pointer, stem: Int, gain: Float): Byte
    fun fa_engine_automix_separator(engine: Pointer, lane: Int, model: DesktopStemInference?): Byte

    fun fa_engine_queue_index(engine: Pointer): Int

    fun fa_engine_crossfade(engine: Pointer, ms: Int, soundstage: Byte): Byte

    fun fa_engine_equalizer(engine: Pointer, settings: Int)

    fun fa_engine_album_replay_gain(engine: Pointer, album: Byte): Byte

    fun fa_engine_replay_gain(engine: Pointer, enabled: Byte): Byte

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
        input.readAt(offset, buffer.getByteBuffer(0, count.toLong()))
    }
    @JvmField var getSize = GetSize { input.getSize() }
    @JvmField var cancel = Lifecycle { input.cancel() }
    @JvmField var close = Lifecycle { release() }

    fun retain() {
        liveSources.add(this)
    }

    fun release() {
        input.close()
        liveSources.remove(this)
    }

    private companion object {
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
    private val native by lazy { Native.load("foundation_audio", FoundationAudio::class.java) }
    private val nativeLock = Any()
    private var closed = false
    private var engine: Pointer? = null
    private var current: PlaybackSource? = null
    private var explicitlyPaused = true
    private var transitionDurationMs = 0
    private var soundstageTransition = false
    private var singing = false
    private val separators = arrayOfNulls<DesktopStemInference>(2)
    private var soundCheckEnabled = false
    private var albumReplayGain = false
    private var equalizerSettings = 0
    private val transitions = NativePlaybackTransitions()
    private var transitionCount = 0L
    private var nativeEntryKey: Long? = null
    private var generation = 0L
    private var duration = 0L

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
                val handle =
                    engine
                        ?: (native.fa_engine_create(0) ?: error("Audio device unavailable")).also {
                            engine = it
                            if (equalizerSettings != 0)
                                native.fa_engine_equalizer(it, equalizerSettings)
                            if (albumReplayGain) native.fa_engine_album_replay_gain(it, 1)
                            native.fa_engine_replay_gain(it, if (soundCheckEnabled) 1 else 0)
                        }
                native.fa_engine_stop(handle)
                generation++
                transitions.reset()
                current = null
                cache.prioritize(source)
                transitionCount = 0
                nativeEntryKey = null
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
            accepted =
                native
                    .fa_engine_play_source(
                        handle,
                        binding,
                        if (input.seekable) 1 else 0,
                        input.positionMs,
                        input.seekMs,
                        duration,
                        if (paused) 1 else 0,
                    )
                    .toInt() != 0
            return accepted
        } finally {
            if (!accepted) binding.release()
        }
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
                val target = transitions.newTarget(key, durationMs, source)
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
                            prepared =
                                native
                                    .fa_engine_prepare_transition_source(
                                        handle,
                                        binding,
                                        if (input.seekable) 1 else 0,
                                        durationMs,
                                        target.id,
                                        wire,
                                    )
                                    .toInt() != 0
                            prepared
                        } finally {
                            if (!prepared) binding.release()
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

    private fun cancelPrepared(handle: Pointer, id: Long) {
        if (native.fa_engine_cancel_prepared_transition(handle, id) != 0.toByte()) transitions.cancelled(id)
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
                native.fa_engine_crossfade(handle, duration, if (soundstage) 1 else 0)
                configureSeparators(handle, soundstage || singing)
            }
            Unit
        }

    override suspend fun setSinging(gain: Float?, semitones: Int): Boolean =
        withContext(Dispatchers.IO) {
            synchronized(nativeLock) {
                val handle = engine ?: return@synchronized false
                if (gain != null) {
                    configureSeparators(handle, true)
                    if (separators.any { it == null }) return@synchronized false
                }
                val accepted =
                    native.fa_engine_sing_pitch(handle, if (gain == null) 0 else semitones) != 0.toByte() &&
                        native.fa_engine_stem_gain(handle, 0, gain ?: 1f) != 0.toByte()
                singing = accepted && gain != null
                if (!singing && !soundstageTransition) configureSeparators(handle, false)
                accepted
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
        if (enabled) {
            val accepted = separators.indices.all { lane ->
                val model = DesktopStemInference.open() ?: return@all false
                model.retain()
                if (native.fa_engine_automix_separator(handle, lane, model) == 0.toByte()) {
                    model.release()
                    return@all false
                }
                separators[lane] = model
                true
            }
            if (accepted) return
        }
        for (lane in separators.indices) {
            if (separators[lane] == null) continue
            native.fa_engine_automix_separator(handle, lane, null)
            separators[lane] = null
        }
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
            acceptNativeTransition(handle)
            return Memory(32).use { bytes ->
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
                    mix = transitions.mixingAt(position, total),
                    transitionCount = transitionCount,
                    nativeEntryKey = nativeEntryKey,
                )
            }
        }

    fun diagnosticSummary(): String =
        synchronized(nativeLock) {
            val handle = engine ?: return "backend=foundation-audio\nstate=uninitialized\n"
            return Memory(32).use { bytes ->
                native.fa_engine_status(handle, bytes)
                buildString {
                    appendLine("backend=foundation-audio")
                    appendLine("state=active")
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
}
