// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.data.playback.HttpAudioSource
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.storage.decodeStoredSessions
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SessionStore
import com.mocharealm.bell.domain.model.StoredSessions
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.repository.ClientPreferencesStorage
import com.sun.jna.Callback
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.jna.Structure
import com.sun.jna.platform.win32.Crypt32Util
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.io.File
import java.util.Base64
import java.util.UUID
import java.util.prefs.Preferences
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

fun desktopClient() = HttpClient(CIO) { configureClient(this) }

class DesktopSessionStore : SessionStore, ClientPreferencesStorage {
    private val prefs = Preferences.userRoot().node("com/mocharealm/jellify")
    private val windows = System.getProperty("os.name").startsWith("Windows")
    override val deviceId =
        prefs.get("device", null) ?: UUID.randomUUID().toString().also { prefs.put("device", it) }

    override fun load(): Session? = loadSessions().active

    override fun loadSessions(): StoredSessions = runCatching {
        val stored = prefs.get("session", null) ?: return StoredSessions(null)
        val encoded =
            if (stored.startsWith("parts:")) {
                val (_, generation, count) = stored.split(':')
                (0 until count.toInt()).joinToString("") {
                    requireNotNull(prefs.get("session.$generation.$it", null))
                }
            } else stored
        val data = Base64.getDecoder().decode(encoded)
        decodeStoredSessions(
            (if (windows) Crypt32Util.cryptUnprotectData(data) else data).decodeToString()
        )
    }
        .getOrElse { StoredSessions(null) }

    override fun save(session: Session?) = saveSessions(StoredSessions(session))

    override fun saveSessions(sessions: StoredSessions) {
        val previous = prefs.get("session", "").split(':')
        if (sessions.active == null && sessions.inactive.isEmpty()) {
            prefs.remove("session")
        } else {
            // Only Windows currently has an encrypted credential backend.
            if (!windows) return
            val bytes = wireJson.encodeToString(sessions).encodeToByteArray()
            val encoded = Base64.getEncoder().encodeToString(Crypt32Util.cryptProtectData(bytes))
            val parts = encoded.chunked(Preferences.MAX_VALUE_LENGTH)
            if (parts.size == 1) {
                prefs.put("session", parts.single())
            } else {
                val generation = UUID.randomUUID().toString()
                parts.forEachIndexed { index, part ->
                    prefs.put("session.$generation.$index", part)
                }
                prefs.put("session", "parts:$generation:${parts.size}")
            }
        }
        if (previous.size == 3 && previous[0] == "parts") {
            val (_, generation, count) = previous
            repeat(count.toIntOrNull() ?: 0) { prefs.remove("session.$generation.$it") }
        }
    }

    override fun loadPreferences(): Map<String, String> =
        prefs
            .keys()
            .filter { it.startsWith("client.") }
            .associate {
                it.removePrefix("client.") to prefs.get(it, "")
            }

    override fun savePreference(key: String, value: String) {
        prefs.put("client.$key", value)
    }

    override fun removePreference(key: String) {
        prefs.remove("client.$key")
    }
}

private interface FoundationAudio : Library {
    fun fa_abi_version(): Int

    fun fa_engine_create(headless: Byte): Pointer?

    fun fa_engine_destroy(engine: Pointer)

    fun fa_engine_play(engine: Pointer, path: String): Byte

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

    fun fa_engine_add_path(engine: Pointer, path: String): Byte

    fun fa_engine_clear_queue(engine: Pointer): Byte

    fun fa_engine_queue_index(engine: Pointer): Int

    fun fa_engine_crossfade(engine: Pointer, ms: Int, soundstage: Byte): Byte

    fun fa_engine_equalizer(engine: Pointer, settings: Int)

    fun fa_engine_album_replay_gain(engine: Pointer, album: Byte): Byte

    fun fa_engine_replay_gain(engine: Pointer, enabled: Byte): Byte

    fun fa_engine_pause(engine: Pointer, paused: Byte)

    fun fa_engine_stop(engine: Pointer): Byte

    fun fa_engine_seek(engine: Pointer, ms: Long): Byte

    fun fa_engine_spectrum(engine: Pointer, output: Pointer): Byte

    fun fa_engine_status(engine: Pointer, output: Pointer)
}

@Structure.FieldOrder("context", "readAt", "getSize", "cancel", "close")
internal class NativeAudioSource(input: HttpAudioSource) : Structure() {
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
    @JvmField var close = Lifecycle { input.close() }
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
    private var activeRemote: NativeAudioSource? = null
    private var explicitlyPaused = true
    private var autoMixEnabled = false
    private var soundCheckEnabled = false
    private var albumReplayGain = false
    private var equalizerSettings = 0
    private var pendingKey: Long? = null
    private var pendingDuration = 0L
    private var pendingSource: PlaybackSource? = null
    private var transitionCount = 0L
    private var nativeEntryKey: Long? = null
    private var generation = 0L
    private var duration = 0L

    override suspend fun play(url: String, durationMs: Long) =
        play(PlaybackSource(url, url.substringBefore('?')), durationMs)

    override suspend fun play(source: PlaybackSource, durationMs: Long) =
        play(source, durationMs, 0)

    override suspend fun play(source: PlaybackSource, durationMs: Long, positionMs: Long) =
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
                activeRemote = null
                generation++
                pendingSource = null
                current = null
                cache.prioritize(source)
                transitionCount = 0
                nativeEntryKey = null
                pendingKey = null
                native.fa_engine_crossfade(
                    handle,
                    if (autoMixEnabled) 4000 else 0,
                    if (autoMixEnabled) 1 else 0,
                )
                duration = durationMs
                val accepted =
                    if (source.url.startsWith("file:")) {
                        native
                            .fa_engine_play(handle, File(java.net.URI(source.url)).absolutePath)
                            .toInt() != 0
                    } else playRemote(handle, source, boundedPosition(positionMs), paused = false)
                if (!accepted) cache.stopPlayback()
                check(accepted) { "Audio decode failed" }
                if (positionMs > 0 && source.url.startsWith("file:"))
                    native.fa_engine_seek(handle, boundedPosition(positionMs))
                explicitlyPaused = false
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
            if (accepted) activeRemote = binding
            return accepted
        } finally {
            if (!accepted) input.close()
        }
    }

    private fun acceptNativeTransition(handle: Pointer) {
        if (pendingKey != null && native.fa_engine_queue_index(handle) >= 0) {
            nativeEntryKey = pendingKey
            pendingKey = null
            transitionCount++
            duration = pendingDuration
            current = pendingSource
            pendingSource?.let { cache.prioritize(it) }
            pendingSource = null
        }
    }

    override suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long) =
        withContext(Dispatchers.IO) {
            val expected = synchronized(nativeLock) { generation }
            val file =
                if (source.url.startsWith("file:")) File(java.net.URI(source.url))
                else cache.entry(source).awaitComplete()
            ensureActive()
            synchronized(nativeLock) {
                val handle = engine ?: return@synchronized
                if (expected != generation || closed) return@synchronized
                acceptNativeTransition(handle)
                if (pendingKey == key) return@synchronized
                native.fa_engine_clear_queue(handle)
                if (native.fa_engine_add_path(handle, file.absolutePath).toInt() != 0) {
                    pendingKey = key
                    pendingDuration = durationMs
                    pendingSource = PlaybackSource(file.toURI().toString(), source.cacheKey)
                }
            }
        }

    override fun cancelTransition() =
        synchronized(nativeLock) {
            generation++
            engine?.let { handle ->
                acceptNativeTransition(handle)
                if (pendingKey != null) {
                    native.fa_engine_clear_queue(handle)
                    pendingKey = null
                    pendingSource = null
                }
            }
            Unit
        }

    override fun setAutoMix(enabled: Boolean) =
        synchronized(nativeLock) {
            if (autoMixEnabled == enabled) return@synchronized
            autoMixEnabled = enabled
            engine?.let { handle ->
                acceptNativeTransition(handle)
                val changed =
                    native
                        .fa_engine_crossfade(
                            handle,
                            if (enabled) 4000 else 0,
                            if (enabled) 1 else 0,
                        )
                        .toInt() != 0
                val source = current ?: return@let
                if (
                    changed &&
                        !source.url.startsWith("file:") &&
                        native.fa_engine_state(handle) != 0
                ) {
                    Memory(32).use { data ->
                        native.fa_engine_status(handle, data)
                        playRemote(
                            handle,
                            source,
                            boundedPosition(data.getLong(0)),
                            explicitlyPaused,
                        )
                    }
                }
            }
            Unit
        }

    override fun setAlbumReplayGain(album: Boolean) {
        synchronized(nativeLock) {
            if (albumReplayGain == album) return
            albumReplayGain = album
            engine?.let { native.fa_engine_album_replay_gain(it, if (album) 1 else 0) }
        }
    }

    override fun setEqualizer(settings: Int) {
        synchronized(nativeLock) {
            if (equalizerSettings == settings) return
            equalizerSettings = settings
            engine?.let { native.fa_engine_equalizer(it, settings) }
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

    override fun readSpectrumPower(output: FloatArray): Boolean =
        synchronized(nativeLock) {
            val handle =
                engine
                    ?: run {
                        output.fill(0f)
                        return false
                    }
            return Memory(16).use { buffer ->
                if (native.fa_engine_spectrum(handle, buffer).toInt() == 0) {
                    output.fill(0f)
                    false
                } else {
                    for (index in 0..2) output[index] = buffer.getFloat(index * 4L)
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
            pendingKey = null
            pendingSource = null
            engine?.let { native.fa_engine_stop(it) }
            current = null
            activeRemote = null
            explicitlyPaused = true
            cache.stopPlayback()
        }

    override fun close() =
        synchronized(nativeLock) {
            closed = true
            stop()
            engine?.let { native.fa_engine_destroy(it) }
            engine = null
        }
}
