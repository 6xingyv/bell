// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.network.JellyfinApi
import com.mocharealm.bell.data.platform.NativeAudioSource
import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.sun.jna.Library
import com.sun.jna.Memory
import com.sun.jna.Native
import com.sun.jna.Pointer
import com.sun.net.httpserver.HttpServer
import io.ktor.client.HttpClient
import io.ktor.client.engine.cio.CIO
import java.io.File
import java.net.InetSocketAddress
import java.nio.file.Files
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assume.assumeTrue

class DesktopNetworkAudioTest {
    internal interface NativeEngine : Library {
        fun fa_engine_create(headless: Byte): Pointer?

        fun fa_engine_destroy(engine: Pointer)

        fun fa_engine_play_source(
            engine: Pointer,
            source: NativeAudioSource,
            seekable: Byte,
            startMs: Long,
            seekMs: Long,
            durationMs: Long,
            paused: Byte,
        ): Byte

        fun fa_engine_render(engine: Pointer, samples: FloatArray, frames: Long)

        fun fa_engine_status(engine: Pointer, output: Pointer)
    }

    @Test
    fun nativeSourcePlaysSlowChunkedAacThenReopensAtJellyfinTimeSeek() = runBlocking {
        val library = System.getenv("BELL_TEST_AUDIO_LIBRARY")?.let(::File)
        val fixture = System.getenv("BELL_TEST_AUDIO_AAC")?.let(::File)
        assumeTrue(
            "Set BELL_TEST_AUDIO_LIBRARY and BELL_TEST_AUDIO_AAC for native HTTP tests",
            library?.isFile == true && fixture?.isFile == true,
        )
        val native = Native.load(requireNotNull(library).absolutePath, NativeEngine::class.java)
        val bytes = requireNotNull(fixture).readBytes()
        require(bytes.size > 32 * 1024)
        val requests = LinkedBlockingQueue<Pair<String?, String?>>()
        val server = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        server.createContext("/") { exchange ->
            exchange.use {
                val ticks =
                    it.requestURI.rawQuery
                        .split('&')
                        .firstOrNull { parameter -> parameter.startsWith("startTimeTicks=") }
                        ?.substringAfter('=')
                requests.add(ticks to it.requestHeaders.getFirst("Range"))
                it.sendResponseHeaders(200, 0)
                it.responseBody.use { output ->
                    for (offset in bytes.indices step 4096) {
                        output.write(bytes, offset, minOf(4096, bytes.size - offset))
                        output.flush()
                        Thread.sleep(30)
                    }
                }
            }
        }
        server.start()
        val root = Files.createTempDirectory("bell-http-audio").toFile()
        val client = HttpClient(CIO)
        val cache = StreamingAudioCache(root, client)
        val api = JellyfinApi(client)
        val session =
            Session("http://127.0.0.1:${server.address.port}", "fixture", User("user"), "device")
        val quality = AudioQuality.entries.first { it.bitrate != null }
        val source =
            PlaybackSource(
                api.stream(session, "track", quality),
                "test",
                api.timeSeekUrl(session, "track", quality),
            )
        val engine = requireNotNull(native.fa_engine_create(1))
        val bindings = mutableListOf<NativeAudioSource>()
        fun begin(position: Long) {
            val input = cache.open(source, position)
            val binding = NativeAudioSource(input)
            bindings += binding
            if (
                native.fa_engine_play_source(engine, binding, 0, position, input.seekMs, 8000, 0) ==
                    0.toByte()
            ) {
                input.close()
                error("Native engine rejected the source")
            }
        }
        suspend fun firstAudioAfter(start: Long) =
            withTimeout(5000) {
                val pcm = FloatArray(960)
                Memory(32).use { status ->
                    do {
                        delay(5)
                        native.fa_engine_render(engine, pcm, 480)
                        native.fa_engine_status(engine, status)
                    } while (status.getLong(0) <= start || pcm.none { kotlin.math.abs(it) > 0.01f })
                }
            }
        try {
            begin(0)
            firstAudioAfter(0)
            val initial = requireNotNull(requests.poll(1, TimeUnit.SECONDS))
            assertNull(initial.first)
            assertNull(initial.second)
            assertNull(cache.completed(source))
            begin(4500)
            firstAudioAfter(4500)
            val seek = requireNotNull(requests.poll(1, TimeUnit.SECONDS))
            assertEquals("45000000", seek.first)
            assertNull(seek.second)
        } finally {
            native.fa_engine_destroy(engine)
            bindings.clear()
            cache.close()
            client.close()
            server.stop(0)
            root.deleteRecursively()
        }
    }
}
