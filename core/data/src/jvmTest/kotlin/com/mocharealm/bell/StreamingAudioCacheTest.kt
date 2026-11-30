// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.playback.StreamingAudioCache
import com.mocharealm.bell.data.playback.mediaHash
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.MusicException
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.defaultMusicError
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import io.ktor.utils.io.ByteChannel
import io.ktor.utils.io.writeFully
import java.io.File
import java.nio.ByteBuffer
import java.nio.file.Files
import java.util.concurrent.ConcurrentHashMap
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class StreamingAudioCacheTest {
    private val data = ByteArray(32768) { (it % 251).toByte() }

    private fun directory() =
        Files.createTempDirectory(
                File(System.getProperty("jellify.cacheDir", "D:/BellBuildCache"))
                    .apply { mkdirs() }
                    .toPath(),
                "stream-test-",
            )
            .toFile()

    @Test
    fun completePrefetchIsReusableAfterProcessRestartWithoutNetwork() = runBlocking {
        var requests = 0
        val client =
            HttpClient(
                MockEngine {
                    requests++
                    respond(
                        data,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentLength, data.size.toString()),
                    )
                }
            )
        val root = directory()
        val cache = StreamingAudioCache(root, client)
        val source = PlaybackSource("http://cache.test/audio?api_key=fixture", "account/song")
        try {
            val file = cache.entry(source).awaitComplete()
            assertContentEquals(data, file.readBytes())
            assertEquals(1, requests)
            val restarted = StreamingAudioCache(root, client)
            try {
                assertContentEquals(
                    data,
                    restarted
                        .entry(source.copy(url = "http://cache.test/audio?api_key=renewed"))
                        .awaitComplete()
                        .readBytes(),
                )
                assertEquals(1, requests)
            } finally {
                restarted.close()
            }
            assertTrue(root.listFiles()!!.none { it.readText().contains("api_key") })
        } finally {
            cache.close()
            client.close()
        }
    }

    @Test
    fun interruptedStreamResumesAndItsPrefixIsReadableBeforeCompletion() = runBlocking {
        var calls = 0
        var resumed: String? = null
        val client =
            HttpClient(
                MockEngine { request ->
                    calls++
                    if (calls == 1) {
                        val channel = ByteChannel(autoFlush = true)
                        channel.writeFully(data, 0, 1024)
                        respond(
                            channel,
                            HttpStatusCode.OK,
                            headersOf(
                                HttpHeaders.ContentLength to listOf(data.size.toString()),
                                HttpHeaders.ETag to listOf("\"fixture-v1\""),
                            ),
                        )
                    } else {
                        resumed = request.headers[HttpHeaders.Range]
                        assertEquals("\"fixture-v1\"", request.headers[HttpHeaders.IfRange])
                        respond(
                            data.copyOfRange(1024, data.size),
                            HttpStatusCode.PartialContent,
                            headersOf(
                                HttpHeaders.ContentRange to
                                    listOf("bytes 1024-${data.lastIndex}/${data.size}"),
                                HttpHeaders.ETag to listOf("\"fixture-v1\""),
                            ),
                        )
                    }
                }
            )
        val root = directory()
        val source = PlaybackSource("http://cache.test/stream", "account/song")
        val first = StreamingAudioCache(root, client)
        try {
            val entry = first.entry(source)
            val worker = entry.start()
            val prefix = ByteArray(1024)
            withTimeout(3000) { while (entry.prefixRead(0, 1024, prefix) != 1024) delay(5) }
            assertContentEquals(data.copyOfRange(0, 1024), prefix)
            assertFalse(worker.isCompleted)
            first.close()
            runCatching { worker.await() }
            val second = StreamingAudioCache(root, client)
            try {
                assertContentEquals(data, second.entry(source).awaitComplete().readBytes())
                assertEquals("bytes=1024-", resumed)
            } finally {
                second.close()
            }
        } finally {
            first.close()
            client.close()
        }
    }

    @Test
    fun completePartialFileIsPromotedAfterACrashWithoutFetchingAgain() = runBlocking {
        val root = directory()
        val key = mediaHash("account/song")
        File(root, "$key.part").writeBytes(data)
        File(root, "$key.json").writeText("{\"length\":${data.size}}")
        val client =
            HttpClient(MockEngine { error("Complete prefix must not be downloaded again") })
        val cache = StreamingAudioCache(root, client)
        try {
            assertContentEquals(
                data,
                cache
                    .entry(PlaybackSource("http://cache.test/audio", "account/song"))
                    .awaitComplete()
                    .readBytes(),
            )
        } finally {
            cache.close()
            client.close()
        }
    }

    @Test
    fun cachedReadsAppendWithoutOverwritingEarlierBytes() = runBlocking {
        val root = directory()
        val client =
            HttpClient(
                MockEngine {
                    respond(
                        data,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentLength, data.size.toString()),
                    )
                }
            )
        val cache = StreamingAudioCache(root, client)
        try {
            val entry = cache.entry(PlaybackSource("http://cache.test/audio", "account/offset"))
            entry.awaitComplete()
            val output = ByteArray(110) { 99 }
            assertEquals(100, entry.prefixRead(23, 100, output, 10))
            assertContentEquals(ByteArray(10) { 99 }, output.copyOfRange(0, 10))
            assertContentEquals(data.copyOfRange(23, 123), output.copyOfRange(10, 110))
        } finally {
            cache.close()
            client.close()
        }
    }

    @Test
    fun insufficientStorageIsTypedAndSurfacesThroughTheExistingErrorMapper() = runBlocking {
        val client =
            HttpClient(
                MockEngine {
                    respond(
                        data,
                        HttpStatusCode.OK,
                        headersOf(HttpHeaders.ContentLength, data.size.toString()),
                    )
                }
            )
        val root = directory()
        val cache = StreamingAudioCache(root, client, availableSpace = { 0L })
        try {
            val failure =
                assertFailsWith<MusicException> {
                    cache
                        .entry(PlaybackSource("http://cache.test/audio", "account/full-disk"))
                        .awaitComplete()
                }

            assertEquals(MusicErrorKind.InsufficientStorage, failure.error.kind)
            assertEquals(MusicErrorKind.InsufficientStorage, defaultMusicError(failure).kind)
        } finally {
            cache.close()
            client.close()
            root.deleteRecursively()
        }
    }

    @Test
    fun unknownLengthTranscodeReadsBeforeEofAndSeekUsesAnIndependentTimeOffset() = runBlocking {
        val beginning = ByteChannel(autoFlush = true)
        val requestedPosition = CompletableDeferred<Long>()
        val requests = mutableListOf<String>()
        val client =
            HttpClient(
                MockEngine { request ->
                    assertEquals(null, request.headers[HttpHeaders.Range])
                    val ticks = request.url.parameters["startTimeTicks"]
                    requests += ticks ?: "0"
                    if (ticks == null) respond(beginning) else respond(byteArrayOf(99, 100))
                }
            )
        val root = directory()
        val cache = StreamingAudioCache(root, client)
        val track =
            PlaybackSource("http://cache.test/audio", "transcode") { position ->
                requestedPosition.complete(position)
                "http://cache.test/audio?startTimeTicks=${position * 10_000}"
            }
        val original = cache.open(track, 0)
        try {
            beginning.writeFully(data, 0, 1024)
            val buffer = ByteBuffer.allocate(1024)
            assertEquals(
                1024,
                withTimeout(3000) { async(Dispatchers.IO) { original.readAt(0, buffer) }.await() },
            )
            assertContentEquals(data.copyOf(1024), buffer.array())
            assertEquals(-1, original.getSize())
            assertFalse(original.seekable)

            val blocked = async(Dispatchers.IO) { original.readAt(1024, ByteBuffer.allocate(32)) }
            original.cancel()
            assertEquals(-1, withTimeout(1000) { blocked.await() })
            original.close()

            val seek = cache.open(track, 8900)
            try {
                assertEquals(8900L, requestedPosition.await())
                assertEquals(0, seek.seekMs)
                val target = ByteBuffer.allocate(2)
                assertEquals(2, seek.readAt(0, target))
                assertContentEquals(byteArrayOf(99, 100), target.array())
            } finally {
                seek.close()
            }
            assertEquals(listOf("0", "89000000"), requests)
        } finally {
            beginning.cancel(null)
            original.close()
            cache.close()
            client.close()
        }
    }

    @Test
    fun distantCachedRangesAreSharedByConcurrentReadersDespiteStalledPrefetch() = runBlocking {
        val block = 256 * 1024
        val total = block * 5
        val stalled = ByteChannel(autoFlush = true)
        val backgroundStarted = CompletableDeferred<Unit>()
        val calls = ConcurrentHashMap<Int, Int>()
        val client =
            HttpClient(
                MockEngine { request ->
                    val start =
                        request.headers[HttpHeaders.Range]!!
                            .substringAfter('=')
                            .substringBefore('-')
                            .toInt()
                    val end = minOf(start + block, total)
                    calls.merge(start, 1, Int::plus)
                    val headers =
                        headersOf(
                            HttpHeaders.ContentRange to listOf("bytes $start-${end - 1}/$total"),
                            HttpHeaders.ContentLength to listOf((end - start).toString()),
                            HttpHeaders.ETag to listOf("\"one\""),
                        )
                    if (start == block) {
                        backgroundStarted.complete(Unit)
                        respond(stalled, HttpStatusCode.PartialContent, headers)
                    } else {
                        respond(
                            ByteArray(end - start) { ((start + it) % 251).toByte() },
                            HttpStatusCode.PartialContent,
                            headers,
                        )
                    }
                }
            )
        val cache = StreamingAudioCache(directory(), client)
        val track = PlaybackSource("http://cache.test/audio", "sparse")
        val first = cache.open(track, 0)
        val second = cache.open(track, 0)
        try {
            withTimeout(3000) { backgroundStarted.await() }
            val offset = block * 3 + 19L
            suspend fun read(source: com.mocharealm.bell.data.playback.HttpAudioSource) =
                async(Dispatchers.IO) {
                    val buffer = ByteBuffer.allocate(32)
                    assertEquals(32, source.readAt(offset, buffer))
                    assertContentEquals(
                        ByteArray(32) { ((offset + it) % 251).toByte() },
                        buffer.array(),
                    )
                }
            withTimeout(2000) {
                val a = read(first)
                val b = read(second)
                a.await()
                b.await()
            }
            assertEquals(1, calls[block * 3])

            val waiting =
                async(Dispatchers.IO) { first.readAt(block.toLong(), ByteBuffer.allocate(1)) }
            first.cancel()
            assertEquals(-1, withTimeout(1000) { waiting.await() })
            first.close()
            assertEquals(1, second.readAt(offset, ByteBuffer.allocate(1)))
        } finally {
            first.close()
            second.close()
            cache.stopPlayback()
            stalled.cancel(null)
            cache.close()
            client.close()
        }
    }

    @Test
    fun aDifferentEntityTagInvalidatesAllReadersBeforeServingAnyNewBytes() =
        assertResourceInvalidated("\"two\"", 2, HttpStatusCode.PartialContent)

    @Test
    fun aDifferentLengthInvalidatesEvenWithTheSameEntityTag() =
        assertResourceInvalidated("\"one\"", 3, HttpStatusCode.PartialContent)

    @Test
    fun aRejectedPreviouslyValidRangeInvalidatesTheOldResource() =
        assertResourceInvalidated("\"one\"", 1, HttpStatusCode.RequestedRangeNotSatisfiable)

    private fun assertResourceInvalidated(etag: String, blocks: Int, status: HttpStatusCode) =
        runBlocking {
            val block = 256 * 1024
            val initialRead = CompletableDeferred<Unit>()
            val versionChanged = CompletableDeferred<Unit>()
            val client =
                HttpClient(
                    MockEngine { request ->
                        val start =
                            request.headers[HttpHeaders.Range]!!
                                .substringAfter('=')
                                .substringBefore('-')
                                .toInt()
                        if (start != 0) initialRead.await()
                        if (start != 0) {
                            assertEquals("\"one\"", request.headers[HttpHeaders.IfRange])
                            versionChanged.complete(Unit)
                        }
                        val rejected =
                            start != 0 && status == HttpStatusCode.RequestedRangeNotSatisfiable
                        val total = (if (start == 0) 2 else blocks) * block
                        respond(
                            ByteArray(if (rejected) 0 else block) { if (start == 0) 1 else 2 },
                            if (start == 0) HttpStatusCode.PartialContent else status,
                            headersOf(
                                HttpHeaders.ContentRange to
                                    listOf(
                                        if (rejected) "bytes */$total"
                                        else "bytes $start-${start + block - 1}/$total"
                                    ),
                                HttpHeaders.ETag to listOf(if (start == 0) "\"one\"" else etag),
                            ),
                        )
                    }
                )
            val cache = StreamingAudioCache(directory(), client)
            val track = PlaybackSource("http://cache.test/audio", "version")
            val first = cache.open(track, 0)
            val second = cache.open(track, 0)
            try {
                val prefix = ByteBuffer.allocate(16)
                assertEquals(16, first.readAt(0, prefix))
                assertContentEquals(ByteArray(16) { 1 }, prefix.array())
                initialRead.complete(Unit)
                withTimeout(3000) { versionChanged.await() }
                assertEquals(-1, second.readAt(block.toLong(), ByteBuffer.allocate(16)))
                assertEquals(-1, first.readAt(0, ByteBuffer.allocate(16)))
                assertEquals(null, cache.completed(track))
            } finally {
                initialRead.complete(Unit)
                first.close()
                second.close()
                cache.close()
                client.close()
            }
        }

    @Test
    fun stoppingCancelsSpeculativeDownloadsAndLeavesExplicitDownloadsPinned() = runBlocking {
        val prefetch = ByteChannel(autoFlush = true)
        val download = ByteChannel(autoFlush = true)
        val requests = kotlinx.coroutines.channels.Channel<String>(2)
        val client =
            HttpClient(
                MockEngine { request ->
                    val path = request.url.encodedPath
                    requests.send(path)
                    respond(if (path == "/download") download else prefetch)
                }
            )
        val cache = StreamingAudioCache(directory(), client)
        val speculative = cache.entry(PlaybackSource("http://cache.test/prefetch", "prefetch"))
        val offline = cache.entry(PlaybackSource("http://cache.test/download", "download"))
        val transfer = speculative.start()
        try {
            val pinned = async { offline.awaitComplete() }
            withTimeout(2000) {
                assertEquals(
                    setOf("/prefetch", "/download"),
                    setOf(requests.receive(), requests.receive()),
                )
            }
            cache.stopPlayback()
            withTimeout(2000) { transfer.join() }
            assertTrue(transfer.isCancelled)
            assertFalse(pinned.isCompleted)
            download.writeFully(data)
            download.flushAndClose()
            assertContentEquals(data, withTimeout(2000) { pinned.await() }.readBytes())
        } finally {
            cache.close()
            prefetch.cancel(null)
            download.cancel(null)
            client.close()
        }
    }
}
