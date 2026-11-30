// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import android.content.Context
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import com.mocharealm.bell.data.network.configureClient
import com.mocharealm.bell.data.network.wireJson
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.storage.decodeStoredSessions
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SessionStore
import com.mocharealm.bell.domain.model.StoredSessions
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.repository.ClientPreferencesStorage
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import com.mocharealm.bell.domain.time.monotonicMillis
import com.mocharealm.foundation.audio.AudioEngine
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import java.io.File
import java.net.URI
import java.nio.ByteBuffer
import java.security.KeyStore
import java.util.UUID
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

fun androidClient() = HttpClient(OkHttp) { configureClient(this) }

class AndroidSessionStore(context: Context) : SessionStore, ClientPreferencesStorage {
    private val prefs = context.getSharedPreferences("jellify-session", Context.MODE_PRIVATE)
    override val deviceId: String =
        prefs.getString("device", null)
            ?: UUID.randomUUID().toString().also { prefs.edit().putString("device", it).apply() }

    private fun key(): SecretKey {
        val keys = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return (keys.getKey("jellify-session", null) as? SecretKey)
            ?: KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
                .apply {
                    init(
                        KeyGenParameterSpec.Builder(
                                "jellify-session",
                                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
                            )
                            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                            .build()
                    )
                }
                .generateKey()
    }

    override fun load(): Session? = loadSessions().active

    override fun loadSessions(): StoredSessions = runCatching {
        val stored = prefs.getString("session", null) ?: return StoredSessions(null)
        val bytes = Base64.decode(stored, Base64.NO_WRAP)
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, bytes.copyOfRange(0, 12)))
            }
        decodeStoredSessions(cipher.doFinal(bytes.copyOfRange(12, bytes.size)).decodeToString())
    }
        .getOrElse { StoredSessions(null) }

    override fun save(session: Session?) = saveSessions(StoredSessions(session))

    override fun saveSessions(sessions: StoredSessions) {
        if (sessions.active == null && sessions.inactive.isEmpty()) {
            prefs.edit().remove("session").apply()
            return
        }
        val cipher =
            Cipher.getInstance("AES/GCM/NoPadding").apply { init(Cipher.ENCRYPT_MODE, key()) }
        val data = cipher.doFinal(wireJson.encodeToString(sessions).encodeToByteArray())
        prefs
            .edit()
            .putString("session", Base64.encodeToString(cipher.iv + data, Base64.NO_WRAP))
            .apply()
    }

    override fun loadPreferences(): Map<String, String> =
        prefs.all
            .filterKeys { it.startsWith("client.") }
            .mapKeys { it.key.removePrefix("client.") }
            .mapValues { it.value?.toString().orEmpty() }

    override fun savePreference(key: String, value: String) {
        prefs.edit().putString("client.$key", value).apply()
    }

    override fun removePreference(key: String) {
        prefs.edit().remove("client.$key").apply()
    }
}

/**
 * A seekable, bounded-memory HTTP range reader. Native pread calls execute on a dedicated handler.
 */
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
    private val playGeneration = java.util.concurrent.atomic.AtomicLong(0)
    private var activeSource: PlaybackSource? = null
    @Volatile private var desiredAutoMix = false
    private var appliedAutoMix = false
    @Volatile private var desiredSoundCheck = false
    private val transitionLock = Any()
    @Volatile private var generation = 0L
    private var pendingKey: Long? = null
    private var pendingSource: PlaybackSource? = null
    private var pendingDuration = 0L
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

    init {
        AudioEngine.init(context)
    }

    override suspend fun play(url: String, durationMs: Long) =
        play(PlaybackSource(url, url.substringBefore('?')), durationMs)

    override suspend fun play(source: PlaybackSource, durationMs: Long) =
        play(source, durationMs, 0)

    override suspend fun play(source: PlaybackSource, durationMs: Long, positionMs: Long) =
        withContext(Dispatchers.IO) {
            val expected = playGeneration.incrementAndGet()
            synchronized(transitionLock) {
                generation++
                pendingKey = null
                pendingSource = null
            }
            lock.withLock {
                ensureActive()
                if (expected != playGeneration.get()) return@withLock
                started = false
                explicitlyPaused = true
                lastSample = AudioSnapshot()
                nativePosition = -1
                lastAdvanceAt = monotonicMillis()
                wasBuffering = false
                failureLogged = false
                AudioEngine.stop()
                cache.prioritize(source)
                duration = durationMs
                activeSource = null
                try {
                    val accepted =
                        if (source.url.startsWith("file:"))
                            AudioEngine.play(File(URI(source.url)).absolutePath)
                        else playRemote(source, boundedPosition(positionMs), paused = false)
                    check(accepted) { "foundation.audio could not open audio" }
                    if (positionMs > 0 && source.url.startsWith("file:"))
                        AudioEngine.seekTo(boundedPosition(positionMs))
                    ensureActive()
                    if (expected != playGeneration.get()) return@withLock
                    transitionCount = 0
                    nativeEntryKey = null
                    activeSource = source
                    explicitlyPaused = false
                    started = true
                    onStart()
                } catch (e: Exception) {
                    AudioEngine.stop()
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
                AudioEngine.playSource(
                    object : AudioEngine.Source {
                        override fun readAt(offset: Long, buffer: ByteBuffer) =
                            input.readAt(offset, buffer)

                        override fun getSize() = input.getSize()

                        override fun cancel() = input.cancel()

                        override fun close() = input.close()
                    },
                    input.seekable,
                    input.positionMs,
                    input.seekMs,
                    duration,
                    paused,
                )
            return accepted
        } finally {
            if (!accepted) input.close()
        }
    }

    private fun acceptNativeTransition() {
        if (pendingKey != null && AudioEngine.getQueueIndex() >= 0) {
            nativeEntryKey = pendingKey
            pendingKey = null
            transitionCount++
            duration = pendingDuration
            activeSource = pendingSource
            pendingSource?.let { cache.prioritize(it) }
            pendingSource = null
        }
    }

    override suspend fun prepareTransition(source: PlaybackSource, key: Long, durationMs: Long) =
        withContext(Dispatchers.IO) {
            val expected = generation
            val file =
                if (source.url.startsWith("file:")) File(URI(source.url))
                else cache.entry(source).awaitComplete()
            lock.withLock {
                ensureActive()
                if (expected != generation || !started) return@withLock
                synchronized(transitionLock) { acceptNativeTransition() }
                if (pendingKey == key) return@withLock
                AudioEngine.clearQueue()
                ensureActive()
                if (expected != generation) return@withLock
                if (AudioEngine.addToQueue(file.absolutePath))
                    synchronized(transitionLock) {
                        if (expected == generation) {
                            pendingKey = key
                            pendingDuration = durationMs
                            pendingSource = PlaybackSource(file.toURI().toString(), source.cacheKey)
                        }
                    }
            }
        }

    override fun cancelTransition() {
        val expected: Long
        val clear: Boolean
        synchronized(transitionLock) {
            generation++
            expected = generation
            acceptNativeTransition()
            clear = pendingKey != null
            pendingKey = null
            pendingSource = null
        }
        if (clear)
            controlScope.launch {
                lock.withLock { if (expected == generation) AudioEngine.clearQueue() }
            }
    }

    override fun setAutoMix(enabled: Boolean) {
        desiredAutoMix = enabled
        controlScope.launch {
            lock.withLock {
                val requested = desiredAutoMix
                if (requested == appliedAutoMix) return@withLock
                if (!AudioEngine.setCrossfadeDuration(if (requested) 4000 else 0)) return@withLock
                AudioEngine.setSoundstageCrossfade(requested)
                appliedAutoMix = requested
                synchronized(transitionLock) {
                    acceptNativeTransition()
                    val source = activeSource ?: return@synchronized
                    if (!started || source.url.startsWith("file:")) return@synchronized
                    val position = AudioEngine.getPlaybackStatus()?.currentMs ?: return@synchronized
                    playRemote(source, boundedPosition(position), explicitlyPaused)
                }
            }
        }
    }

    override fun setAlbumReplayGain(album: Boolean) {
        controlScope.launch { lock.withLock { AudioEngine.setAlbumReplayGain(album) } }
    }

    override fun setEqualizer(settings: Int) {
        controlScope.launch { lock.withLock { AudioEngine.setEqualizer(settings) } }
    }

    override fun setSoundCheck(enabled: Boolean) {
        desiredSoundCheck = enabled
        controlScope.launch {
            lock.withLock { AudioEngine.setEbuR128Enabled(desiredSoundCheck) }
        }
    }

    override fun pause(paused: Boolean) =
        synchronized(transitionLock) {
            explicitlyPaused = paused
            if (paused) AudioEngine.pause() else AudioEngine.resume()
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

    override fun readSpectrumPower(output: FloatArray): Boolean {
        if (!started || explicitlyPaused) {
            output.fill(0f)
            return false
        }
        return AudioEngine.readSpectrumPower(output)
    }

    override fun snapshot(): AudioSnapshot =
        synchronized(transitionLock) {
            acceptNativeTransition()
            val status = AudioEngine.getPlaybackStatus()
            if (status != null) {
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
                    )
                    .also { lastSample = it }
            }
            // foundation.audio's JNI returns null for State.stopped, including a fully drained EOF.
            // Only an explicit app stop clears ownership; a natural EOF is a completion event.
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
                    transitionCount = transitionCount,
                    nativeEntryKey = nativeEntryKey,
                )
            else AudioSnapshot()
        }

    override fun stop() {
        val expected = playGeneration.incrementAndGet()
        synchronized(transitionLock) {
            generation++
            pendingKey = null
            pendingSource = null
            started = false
            explicitlyPaused = true
            lastSample = AudioSnapshot()
        }
        controlScope.launch {
            lock.withLock {
                if (expected == playGeneration.get()) {
                    AudioEngine.stop()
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
                    AudioEngine.stop()
                    activeSource = null
                    cache.stopPlayback()
                }
            }
            .invokeOnCompletion { controlScope.cancel() }
    }
}
