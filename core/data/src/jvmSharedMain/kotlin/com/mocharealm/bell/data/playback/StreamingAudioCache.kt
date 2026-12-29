// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.playback

import com.mocharealm.bell.data.storage.atomicMediaText
import com.mocharealm.bell.data.storage.storageJson
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.MusicException
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentLength
import io.ktor.utils.io.readAvailable
import io.ktor.utils.io.readFully
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.Serializable

internal fun mediaHash(value: String) =
    MessageDigest.getInstance("SHA-256").digest(value.toByteArray()).joinToString("") {
        "%02x".format(it)
    }

internal fun mediaScope(session: Session): String {
    val account = session.storageServer.trimEnd('/').lowercase() + "/" + session.user.id
    return mediaHash(
        when (session.protocol) {
            ServerProtocol.Subsonic,
            ServerProtocol.Plex -> "${session.protocol.name}/$account"
            ServerProtocol.Jellyfin,
            ServerProtocol.Emby -> account
        }
    )
}

private class RetryableAudioCacheException(message: String) : IOException(message)

private class AudioVersionChanged : IOException("Audio resource changed during playback")
private class AudioEntryRetired : IOException("Audio cache entry has retired")

private const val PROBE_SIZE = 256 * 1024L
// One validated request + durable commit instead of four small range commits.
private const val RANGE_SIZE = 1024 * 1024L
private const val PLAYBACK_AHEAD = 256 * 1024L

private fun Long.plusBounded(bytes: Long): Long =
    this + minOf(Long.MAX_VALUE - this, bytes)

private fun String?.strongETag(): String? =
    this?.takeIf { it.length >= 2 && it.first() == '"' && it.last() == '"' }

private data class ResponseRange(val start: Long, val end: Long, val total: Long)

private fun String?.responseRange(): ResponseRange? {
    val parts = this?.let { CONTENT_RANGE.matchEntire(it)?.groupValues } ?: return null
    val start = parts[1].toLongOrNull() ?: return null
    val last = parts[2].toLongOrNull() ?: return null
    val total = parts[3].toLongOrNull() ?: return null
    if (start > last || last >= total) return null
    return ResponseRange(start, last + 1, total)
}

private val CONTENT_RANGE = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")

private enum class TransferResult {
    Accepted,
    NeedFull,
}

private fun HttpRequestBuilder.audioTimeout() {
    expectSuccess = false
    timeout {
        requestTimeoutMillis = Long.MAX_VALUE
        connectTimeoutMillis = 5_000
        socketTimeoutMillis = 15_000
    }
}

private fun checkAudioStatus(status: HttpStatusCode) {
    if (status.value == 408 || status.value == 429 || status.value >= 500)
        throw RetryableAudioCacheException("Audio transfer temporarily failed (${status.value})")
    check(status == HttpStatusCode.OK || status == HttpStatusCode.PartialContent) {
        "Audio transfer failed (${status.value})"
    }
}

private fun Throwable.isRetryableAudioTransfer(): Boolean {
    var cause: Throwable? = this
    while (cause != null) {
        if (cause is IOException || cause::class.simpleName?.contains("Timeout") == true)
            return true
        cause = cause.cause
    }
    return false
}

/** Playback and offline downloads share disk entries, including sparse HTTP ranges. */
class StreamingAudioCache
internal constructor(
    private val root: File,
    private val client: HttpClient,
    @Volatile private var maximumBytes: Long = 2L * 1024 * 1024 * 1024,
    private val diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    private val availableSpace: () -> Long,
) {
    constructor(
        root: File,
        client: HttpClient,
        maximumBytes: Long = 2L * 1024 * 1024 * 1024,
        diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    ) : this(root, client, maximumBytes, diagnostics, { root.usableSpace })

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val slots = Semaphore(2)
    private val warmupSlots = Semaphore(2)
    private val warmups = ConcurrentHashMap<String, Job>()
    private val entries = ConcurrentHashMap<String, Entry>()
    @Volatile private var currentKey: String? = null
    private val speculationRequested = AtomicBoolean(false)
    private val speculationRunning = AtomicBoolean(false)

    @Serializable
    private data class Info(
        val length: Long = 0,
        val etag: String? = null,
        val prefix: Long? = null,
        val ranges: List<Interval> = emptyList(),
        val rangeSupported: Boolean = false,
    )

    @Serializable private data class Interval(val start: Long, val end: Long)

    private class RangeGate(val mutex: Mutex = Mutex(), var readers: Int = 0)

    init {
        root.mkdirs()
        val orphanedBefore = System.currentTimeMillis() - 24 * 60 * 60 * 1000
        root
            .listFiles()
            ?.filter { it.name.startsWith("offset-") && it.lastModified() < orphanedBefore }
            ?.forEach { it.delete() }
    }

    fun entry(source: PlaybackSource): Entry =
        entries
            .computeIfAbsent(mediaHash(source.cacheKey)) {
                Entry(it, source.url, source.seekUrl == null)
            }
            .also { it.url = source.url }

    fun completed(source: PlaybackSource): File? =
        File(root, mediaHash(source.cacheKey) + ".audio")
            .takeIf { it.isFile && it.length() > 0 }
            ?.also { it.setLastModified(System.currentTimeMillis()) }

    fun prioritize(source: PlaybackSource) {
        val keep = mediaHash(source.cacheKey)
        currentKey = keep
        updateSpeculations()
    }

    fun prefetch(source: PlaybackSource) {
        val key = mediaHash(source.cacheKey)
        val job = scope.launch(start = CoroutineStart.LAZY) {
            warmupSlots.withPermit {
                val item = entry(source)
                try {
                    item.acquire()
                } catch (_: AudioEntryRetired) {
                    return@withPermit
                }
                try {
                    // A successor decoder owns any demand after the first
                    // playable bytes. Cancellation releases only this pin.
                    item.read(item.start(), 0, 1, ByteArray(1))
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    // A failed warm-up must not fail the current track.
                } finally {
                    item.release()
                }
            }
        }
        if (warmups.putIfAbsent(key, job) != null) {
            job.cancel()
            return
        }
        job.invokeOnCompletion { warmups.remove(key, job) }
        job.start()
    }

    /** Stop speculative transfers. Explicit downloads and other decoder leases keep their pins. */
    fun stopPlayback() {
        currentKey = null
        updateSpeculations()
    }

    // Job.cancel may run completion handlers synchronously. One coalescing
    // cache task owns that work, never the playback control thread.
    private fun updateSpeculations() {
        speculationRequested.set(true)
        if (!speculationRunning.compareAndSet(false, true)) return
        scope.launch {
            try {
                while (speculationRequested.getAndSet(false)) {
                    warmups.forEach { (key, job) -> if (key != currentKey) job.cancel() }
                    entries.values.forEach { it.cancelSpeculation() }
                    if (currentKey == null) trim("")
                }
            } finally {
                speculationRunning.set(false)
                if (speculationRequested.get()) updateSpeculations()
            }
        }
    }

    internal fun open(source: PlaybackSource, positionMs: Long): HttpAudioSource {
        val seekUrl = source.seekUrl
        val offsetStream = positionMs > 0 && seekUrl != null
        val input =
            if (offsetStream) {
                val key = "offset-" + mediaHash(source.cacheKey + "/" + java.util.UUID.randomUUID())
                Entry(key, requireNotNull(seekUrl).invoke(positionMs), false, temporary = true)
                    .also { entries[key] = it }
            } else entry(source)
        return try {
            HttpAudioSource(input, positionMs, offsetStream, seekUrl == null, diagnostics)
        } catch (retired: AudioEntryRetired) {
            if (offsetStream) throw retired
            HttpAudioSource(entry(source), positionMs, false, seekUrl == null, diagnostics)
        }
    }

    fun close() {
        scope.cancel()
    }

    fun storageBytes(): Long = root.walkTopDown().filter { it.isFile }.sumOf { it.length() }

    inner class Entry
    internal constructor(
        private val key: String,
        @Volatile internal var url: String,
        private val allowRanges: Boolean,
        private val temporary: Boolean = false,
    ) {
        private val complete = File(root, "$key.audio")
        private val partial = File(root, "$key.part")
        private val metadata = File(root, "$key.json")
        @Volatile
        private var info = recoverInfo()
        @Volatile
        private var prefix = info.prefix ?: 0L
        private var partialReader: RandomAccessFile? = null // owned under files, only while writer lives
        private val demandEnd = MutableStateFlow(PROBE_SIZE)
        private val fullDownloads = MutableStateFlow(0)

        private fun recoverInfo(): Info {
            val saved = runCatching { storageJson.decodeFromString<Info>(metadata.readText()) }
                .getOrDefault(Info())
            val fileSize = partial.length()
            val committed = saved.prefix ?: 0L
            if (saved.etag.strongETag() == null || committed < 0 ||
                committed > fileSize || (saved.length > 0 && committed > saved.length)
            ) return Info()
            val ranges = if (saved.rangeSupported) saved.ranges.filter {
                it.start >= committed && it.end > it.start && it.end <= fileSize &&
                    it.end <= saved.length
            } else emptyList()
            // Old sidecars without a committed offset cannot certify the
            // length of the physical file after a crash.
            return saved.copy(prefix = committed, ranges = ranges,
                rangeSupported = saved.rangeSupported && saved.length > 0)
        }

        private fun demand(offset: Long, count: Int) {
            val through = offset.plusBounded(count.toLong() + PLAYBACK_AHEAD)
            if (through <= demandEnd.value) return
            demandEnd.update { maxOf(it, through) }
            signalReaders()
        }
        @Volatile private var worker: Deferred<File>? = null
        // Protected by this Entry's monitor. A lease starting after a
        // cancellation reservation must not reuse the doomed transfer.
        private var retiringTransfer: Deferred<File>? = null
        private var retired = false
        @Volatile private var pins = 0
        @Volatile private var headersSeen = false
        @Volatile private var invalidated = false
        private val files = Any()
        // Protect actual writer lifetime, not the latest Deferred. A
        // cancelled waiter must not become a false completion barrier.
        private val writer = Mutex()
        private val rangeGates = mutableMapOf<Long, RangeGate>()
        private val changes = MutableStateFlow(0L)

        @Synchronized
        fun start(): Deferred<File> {
            if (retired) throw AudioEntryRetired()
            if (complete.isFile && complete.length() > 0) return CompletableDeferred(complete)
            val preceding = worker
            // A generated offset entry has one lease and one transfer.
            // Its single completion is the writer's terminal acknowledgment.
            if (temporary && preceding != null) return preceding
            if (preceding?.isActive == true && preceding !== retiringTransfer) return preceding
            return scope
                .async {
                    writer.withLock {
                        currentCoroutineContext().ensureActive()
                        if (invalidated) throw AudioVersionChanged()
                        headersSeen = false
                        transfer()
                    }
                }
                .also {
                    worker = it
                    retiringTransfer = null
                    it.invokeOnCompletion {
                        synchronized(files) { closeReader() }
                        signalReaders()
                        removeInvalidIfIdle()
                    }
                }
        }

        internal suspend fun length(download: Deferred<File>): Long {
            while (true) {
                val observed = changes.value
                if (download.isCompleted) return download.await().length()
                if (headersSeen) return info.length.takeIf { it > 0 } ?: -1
                changes.first { it != observed }
            }
        }

        internal suspend fun read(
            download: Deferred<File>,
            offset: Long,
            count: Int,
            data: ByteArray,
        ): Int {
            demand(offset, count)
            while (true) {
                val observed = changes.value
                currentCoroutineContext().ensureActive()
                if (invalidated) throw AudioVersionChanged()
                prefixRead(offset, count, data)
                    .takeIf { it > 0 }
                    ?.let {
                        return it
                    }
                if (download.isCompleted) {
                    download.await()
                    return prefixRead(offset, count, data)
                }
                val version = info
                if (headersSeen && version.length > 0 && offset >= version.length) return 0
                if (headersSeen && version.rangeSupported) {
                    fetchRange(offset, version, foreground = true)
                } else changes.first { it != observed }
            }
        }

        private fun signalReaders() = changes.update { it + 1 }

        suspend fun awaitComplete(): File {
            acquire()
            return try {
                slots.withPermit {
                    fullDownloads.update { it + 1 }
                    signalReaders()
                    try {
                        start().await()
                    } finally {
                        fullDownloads.update { it - 1 }
                        signalReaders()
                    }
                }
            } finally {
                release()
            }
        }

        fun downloadFraction(): Float =
            if (complete.isFile) 1f
            else if (info.length > 0) (prefix.toDouble() / info.length).toFloat().coerceIn(0f, 1f)
            else 0f

        fun prefixRead(offset: Long, count: Int, data: ByteArray, dataOffset: Int = 0): Int =
            synchronized(files) {
                if (invalidated) throw AudioVersionChanged()
                val file = if (complete.isFile) complete else partial
                val end =
                    if (file == complete) file.length()
                    else if (!headersSeen && worker?.isCompleted != true) 0
                    else if (offset < prefix) prefix
                    else info.ranges.firstOrNull { offset >= it.start && offset < it.end }?.end ?: 0
                val take = minOf(count.toLong(), (end - offset).coerceAtLeast(0)).toInt()
                if (take == 0) return@synchronized 0
                if (file == partial && worker?.isCompleted == false) {
                    val input = partialReader ?: RandomAccessFile(file, "r").also { partialReader = it }
                    input.seek(offset)
                    input.readFully(data, dataOffset, take)
                } else {
                    RandomAccessFile(file, "r").use { input ->
                        input.seek(offset)
                        input.readFully(data, dataOffset, take)
                    }
                }
                take
            }

        private fun closeReader() {
            val input = partialReader
            partialReader = null
            try {
                input?.close()
            } catch (_: IOException) {
                // Closing a read-only descriptor must not invalidate committed bytes.
            }
        }

        private suspend fun transfer(): File {
            diagnostics.record(DiagnosticCode.AudioCacheTransferStarted)
            var attempt = 0
            var retryReported = false
            while (true) {
                try {
                    return transferOnce().also {
                        diagnostics.record(DiagnosticCode.AudioCacheTransferCompleted)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    val retryable = e !is AudioVersionChanged && e.isRetryableAudioTransfer()
                    if (retryable && waitForDemandAfterIdleFailure()) {
                        attempt = 0
                        retryReported = false
                        continue
                    }
                    if (!retryable || attempt >= 3) {
                        diagnostics.record(
                            DiagnosticCode.AudioCacheTransferFailure,
                            e::class.simpleName,
                        )
                        throw e
                    }
                    if (attempt >= 1 && !retryReported) {
                        diagnostics.record(
                            DiagnosticCode.AudioCacheTransferRetrying,
                            e::class.simpleName,
                        )
                        retryReported = true
                    }
                    delay(250L shl attempt)
                    attempt++
                }
            }
        }

        private suspend fun waitForDemandAfterIdleFailure(): Boolean {
            var waited = false
            while (true) {
                val observed = changes.value
                if (invalidated) throw AudioVersionChanged()
                // A disconnected non-Range response has nothing to do until
                // the decoder consumes this window or a download requests all
                // bytes. Don't replay the prefix or spend retry budget idle.
                if (info.rangeSupported || prefix == 0L ||
                    (info.length > 0 && prefix >= info.length) ||
                    fullDownloads.value > 0 || prefix < demandEnd.value
                ) return waited
                waited = true
                changes.first { it != observed }
            }
        }

        private suspend fun transferOnce(): File {
            if (complete.isFile) return complete
            if (info.length > 0 && prefix == info.length && info.prefix == info.length)
                return promote()
            if (info.rangeSupported && info.etag.strongETag() != null) {
                fetchRange(prefix, info)
            } else {
                val resume = allowRanges && prefix > 0 && info.etag.strongETag() != null
                val probe = allowRanges && prefix == 0L && !headersSeen
                if (transferResponse(if (resume) prefix else 0, probe) == TransferResult.NeedFull) {
                    transferResponse(0, false)
                }
            }
            while (info.rangeSupported && prefix < info.length) {
                val observed = changes.value
                if (invalidated) throw AudioVersionChanged()
                // Decoder misses request their own sparse ranges. Only an
                // explicit offline materialization fills unrequested holes.
                if (fullDownloads.value > 0) fetchRange(prefix, info)
                else if (prefix < info.length) changes.first { it != observed }
            }
            return promote()
        }

        private suspend fun transferResponse(offset: Long, probe: Boolean): TransferResult {
            val requestedEnd = when {
                probe -> PROBE_SIZE
                offset > 0 -> offset.plusBounded(RANGE_SIZE)
                else -> null
            }
            return client
                .prepareGet(url) {
                    audioTimeout()
                    header(HttpHeaders.AcceptEncoding, "identity")
                    if (requestedEnd != null) {
                        header(HttpHeaders.Range, "bytes=$offset-${requestedEnd - 1}")
                        if (offset > 0) info.etag?.let { header(HttpHeaders.IfRange, it) }
                    }
                }
                .execute { response ->
                    val status = response.status
                    if (
                        (probe || offset > 0) &&
                            status == HttpStatusCode.RequestedRangeNotSatisfiable
                    ) {
                        // Fall back to an identity stream. Its existing
                        // prefix is verified before appending below.
                        return@execute TransferResult.NeedFull
                    }
                    checkAudioStatus(status)
                    val encoding = response.headers[HttpHeaders.ContentEncoding]
                    check(encoding == null || encoding.equals("identity", ignoreCase = true)) {
                        "Unexpected encoding for audio response"
                    }
                    val etag = response.headers[HttpHeaders.ETag].strongETag()
                    val range = response.headers[HttpHeaders.ContentRange].responseRange()
                    val length = response.contentLength()
                    if (status == HttpStatusCode.PartialContent) {
                        if (
                            range == null ||
                                range.start != offset ||
                                etag == null ||
                                range.end != (requestedEnd?.let { minOf(it, range.total) } ?: range.total) ||
                                (length != null && length != range.end - range.start)
                        ) {
                            if (headersSeen) invalidate()
                            if (probe || offset > 0) return@execute TransferResult.NeedFull
                            error("Invalid Content-Range for audio")
                        }
                        if (offset > 0 && (info.etag != etag || info.length != range.total)) {
                            if (headersSeen) invalidate()
                            return@execute TransferResult.NeedFull
                        }
                        synchronized(files) {
                            if (offset == 0L) reset(Info(range.total, etag, prefix = 0))
                            headersSeen = true
                        }
                        signalReaders()
                        writeResponse(response.bodyAsChannel(), range.end, followDemand = false)
                        signalReaders()
                    } else {
                        val body = response.bodyAsChannel()
                        val existing = synchronized(files) {
                            if (headersSeen && prefix > 0) {
                                if (length != null && length < prefix) invalidate()
                                prefix
                            } else {
                                reset(Info(length ?: 0, etag))
                                headersSeen = true
                                0L
                            }
                        }
                        if (existing > 0) {
                            // A server without Range can time out while we
                            // apply backpressure. Consume and compare the old
                            // prefix before appending; no ETag/length guess.
                            matchExistingPrefix(body, existing)
                            synchronized(files) {
                                // Retain a committed prefix only when its
                                // existing on-disk validator still describes it.
                                val previous = info
                                val sameVersion = etag != null && etag == previous.etag &&
                                    (length == null || previous.length == 0L || length == previous.length)
                                if (!sameVersion && !temporary) {
                                    info = Info(prefix = 0)
                                    saveInfo()
                                }
                                info = Info(length ?: 0, etag, prefix = if (sameVersion) previous.prefix else 0)
                            }
                        }
                        signalReaders()
                        writeResponse(body, length, followDemand = true)
                    }
                    TransferResult.Accepted
                }
        }

        private suspend fun matchExistingPrefix(input: io.ktor.utils.io.ByteReadChannel, until: Long) {
            val network = ByteArray(64 * 1024)
            val disk = ByteArray(network.size)
            var cursor = 0L
            RandomAccessFile(partial, "r").use { stored ->
                while (cursor < until) {
                    currentCoroutineContext().ensureActive()
                    val count = minOf(network.size.toLong(), until - cursor).toInt()
                    val read = input.readAvailable(network, 0, count)
                    if (read == 0) continue
                    if (read < 0) throw RetryableAudioCacheException("Incomplete audio replay")
                    stored.readFully(disk, 0, read)
                    for (i in 0 until read) if (network[i] != disk[i]) invalidate()
                    cursor += read
                }
            }
        }

        private suspend fun writableEnd(end: Long?): Long {
            while (true) {
                val observed = changes.value
                if (invalidated) throw AudioVersionChanged()
                if (fullDownloads.value > 0 || (end != null && prefix >= end))
                    return end ?: Long.MAX_VALUE
                val through = minOf(demandEnd.value, end ?: Long.MAX_VALUE)
                if (prefix < through) return through
                changes.first { it != observed }
            }
        }

        private suspend fun writeResponse(
            input: io.ktor.utils.io.ByteReadChannel,
            end: Long?,
            followDemand: Boolean,
        ) {
            val bytes = ByteArray(64 * 1024)
            RandomAccessFile(partial, "rw").use { output ->
                output.seek(prefix)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val limit = if (followDemand) writableEnd(end) else end ?: Long.MAX_VALUE
                    // Read one byte past the declared end only to verify EOF.
                    val count = if (end != null && prefix == end) 1
                        else minOf(bytes.size.toLong(), limit - prefix).toInt()
                    if (count <= 0) throw IOException("Invalid sequential audio position")
                    val size = input.readAvailable(bytes, 0, count)
                    if (size < 0) break
                    if (size == 0) continue
                    synchronized(files) {
                        if (end != null && size > end - prefix) invalidate()
                        ensureSpace()
                        output.write(bytes, 0, size)
                        prefix += size
                        if (!temporary && info.etag != null && followDemand &&
                            prefix - (info.prefix ?: 0L) >= RANGE_SIZE && prefix != end
                        ) {
                            output.fd.sync()
                            info = info.copy(prefix = prefix)
                            saveInfo()
                        }
                    }
                    signalReaders()
                }
                if (end != null && prefix != end)
                    throw RetryableAudioCacheException("Incomplete audio response")
                // Publish final validity only after EOF was checked. The
                // physical file can have an uncommitted tail after a crash.
                synchronized(files) {
                    output.fd.sync()
                    if (!temporary) {
                        info = info.copy(prefix = prefix, rangeSupported = !followDemand)
                        saveInfo()
                    }
                }
            }
        }

        private fun hasRange(offset: Long) =
            offset < prefix || info.ranges.any { offset >= it.start && offset < it.end }

        private suspend fun fetchRange(offset: Long, version: Info, foreground: Boolean = false) {
            val start =
                synchronized(files) {
                    if (invalidated) throw AudioVersionChanged()
                    if (offset >= version.length || hasRange(offset)) return
                    maxOf(prefix, (offset / RANGE_SIZE) * RANGE_SIZE)
                }
            // Different ranges can proceed independently. Contending readers of a single
            // range reuse its bytes, and cancellation hands ownership to the next waiter.
            val gate =
                synchronized(rangeGates) {
                    rangeGates.getOrPut(start) { RangeGate() }.also { it.readers++ }
                }
            try {
                gate.mutex.withLock {
                    if (invalidated) throw AudioVersionChanged()
                    if (!hasRange(offset)) requestRangeWithRetry(start, version, foreground)
                }
            } finally {
                synchronized(rangeGates) {
                    if (--gate.readers == 0) rangeGates.remove(start)
                }
            }
        }

        private suspend fun requestRangeWithRetry(start: Long, version: Info, foreground: Boolean) {
            // The main transfer has its own retry schedule. A seek miss may have no other reader.
            var attempt = 0
            while (true) {
                try {
                    requestRange(start, version)
                    return
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (!foreground || invalidated || attempt >= 2 || !e.isRetryableAudioTransfer())
                        throw e
                    delay(250L shl attempt++)
                }
            }
        }

        private suspend fun requestRange(start: Long, version: Info) {
            val end = start + minOf(version.length - start, RANGE_SIZE)
            client
                .prepareGet(url) {
                    audioTimeout()
                    header(HttpHeaders.AcceptEncoding, "identity")
                    header(HttpHeaders.Range, "bytes=$start-${end - 1}")
                    header(HttpHeaders.IfRange, requireNotNull(version.etag))
                }
                .execute { response ->
                    if (response.status == HttpStatusCode.RequestedRangeNotSatisfiable) invalidate()
                    checkAudioStatus(response.status)
                    val length = response.contentLength()
                    val encoding = response.headers[HttpHeaders.ContentEncoding]
                    if (
                        response.status != HttpStatusCode.PartialContent ||
                            (encoding != null && !encoding.equals("identity", ignoreCase = true)) ||
                            response.headers[HttpHeaders.ETag].strongETag() != version.etag ||
                            response.headers[HttpHeaders.ContentRange].responseRange() !=
                                ResponseRange(start, end, version.length) ||
                            (length != null && length != end - start)
                    )
                        invalidate()
                    headersSeen = true
                    signalReaders()
                    val bytes = ByteArray((end - start).toInt())
                    val body = response.bodyAsChannel()
                    body.readFully(bytes)
                    val trailing = ByteArray(1)
                    var read: Int
                    do {
                        read = body.readAvailable(trailing)
                    } while (read == 0)
                    if (read != -1) invalidate()
                    synchronized(files) {
                        if (invalidated) throw AudioVersionChanged()
                        // Another range can finish and promote during this
                        // HTTP request. Never recreate the moved .part file.
                        if (complete.isFile || end <= prefix ||
                            info.ranges.any { start >= it.start && end <= it.end }
                        ) return@synchronized
                        ensureSpace()
                        RandomAccessFile(partial, "rw").use { output ->
                            output.seek(start)
                            output.write(bytes)
                            output.fd.sync()
                        }
                        val ranges = (info.ranges + Interval(start, end)).sortedBy { it.start }
                        val remaining = ranges.dropWhile {
                            if (it.start <= prefix) {
                                prefix = maxOf(prefix, it.end)
                                true
                            } else false
                        }
                        info = info.copy(prefix = prefix, ranges = remaining)
                        saveInfo()
                    }
                    signalReaders()
                }
        }

        private fun invalidate(): Nothing {
            synchronized(files) {
                invalidated = true
                closeReader()
                complete.delete()
                partial.delete()
                metadata.delete()
            }
            signalReaders()
            throw AudioVersionChanged()
        }

        private fun saveInfo() = atomicMediaText(metadata, storageJson.encodeToString(info))

        private fun reset(newInfo: Info) {
            // Invalidate the previous extent before replacing any bytes.
            closeReader()
            if (!temporary && ((info.prefix ?: 0L) > 0 || info.ranges.isNotEmpty())) {
                info = Info(prefix = 0)
                saveInfo()
            }
            RandomAccessFile(partial, "rw").use { it.setLength(0) }
            prefix = 0
            info = newInfo.copy(prefix = 0)
        }

        private fun ensureSpace() {
            if (availableSpace() <= 32L * 1024 * 1024) {
                throw MusicException(MusicError(MusicErrorKind.InsufficientStorage))
            }
        }

        private fun promote(): File {
            synchronized(files) {
                if (invalidated) throw AudioVersionChanged()
                check(prefix > 0) { "Empty audio" }
                closeReader()
                RandomAccessFile(partial, "rw").use {
                    val size = it.length()
                    if (size < prefix) throw IOException("Incomplete audio file")
                    if (size > prefix) {
                        it.setLength(prefix)
                        it.fd.sync()
                    }
                }
                java.nio.file.Files.move(
                    partial.toPath(),
                    complete.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING,
                )
                complete.setLastModified(System.currentTimeMillis())
            }
            if (!temporary) trim(key)
            return complete
        }

        @Synchronized
        fun acquire() {
            if (retired) throw AudioEntryRetired()
            pins++
        }

        // Caller holds the Entry monitor; Job.cancel never runs under it.
        private fun reserveCancellation(): Deferred<File>? {
            val transfer = worker ?: return null
            if (retiringTransfer === transfer) return null
            retiringTransfer = transfer
            return transfer
        }

        fun release(deferCancel: Boolean = false) {
            val (transfer, cancel) = synchronized(this) {
                pins--
                if (pins != 0) return
                demandEnd.value = PROBE_SIZE
                // Offset entries have their own generated key and cannot
                // be reopened. Keep it indexed through writer completion.
                if (temporary) retired = true
                worker to reserveCancellation()
            }
            if (temporary) {
                if (transfer == null) {
                    // No read/open ever started for the unique offset key.
                    entries.remove(key, this)
                } else {
                    // Job completion outlives cancellation of the cache's
                    // CoroutineScope. The sole writer has released its gate
                    // and this terminal entry cannot be reacquired.
                    transfer.invokeOnCompletion {
                        try {
                            deleteTemporaryFiles()
                        } finally {
                            entries.remove(key, this@Entry)
                        }
                    }
                }
            } else removeInvalidIfIdle()
            if (cancel != null) {
                if (deferCancel) scope.launch { cancel.cancel() }
                else cancel.cancel()
            }
        }

        @Synchronized
        private fun removeInvalidIfIdle() {
            if (!temporary && invalidated && pins == 0 && worker?.isCompleted != false && !writer.isLocked) {
                retired = true
                entries.remove(key, this)
            }
        }

        private fun deleteTemporaryFiles() {
            synchronized(files) {
                closeReader()
                complete.delete()
                partial.delete()
                metadata.delete()
            }
        }

        internal fun cancelSpeculation() {
            val cancel = synchronized(this) {
                if (pins == 0 && key != currentKey) reserveCancellation() else null
            }
            cancel?.cancel()
        }

        internal fun tryEvict(file: File): Long? {
            if (!writer.tryLock()) return null
            try {
                return synchronized(this) {
                    // No foreground range owns a pin and no old/pending
                    // writer can touch the file. Retire captured references
                    // before letting the index admit a new path owner.
                    if (temporary || retired || pins != 0 || key == currentKey ||
                        worker?.isCompleted == false || entries[key] !== this
                    ) return@synchronized null
                    val bytes = file.length()
                    if (!file.delete()) return@synchronized null
                    metadata.delete()
                    retired = true
                    entries.remove(key, this)
                    bytes
                }
            } finally {
                writer.unlock()
            }
        }
    }

    fun setMaximumBytes(bytes: Long) {
        maximumBytes = bytes
        trim("")
    }

    @Synchronized
    private fun trim(keep: String) {
        val files =
            root
                .listFiles()
                ?.filter { it.extension in setOf("audio", "part") }
                ?.sortedBy { it.lastModified() }
                .orEmpty()
        var size = files.sumOf { it.length() }
        for (file in files) {
            if (size <= maximumBytes) break
            val key = file.nameWithoutExtension
            if (key == keep || key == currentKey) continue
            val entry = entries[key]
            if (entry != null) {
                entry.tryEvict(file)?.let { size -= it }
            } else {
                // Hold index ownership while deleting an orphan; a
                // concurrent computeIfAbsent cannot start on its path.
                entries.compute(key) { _, newer ->
                    if (newer == null && key != currentKey) {
                        val bytes = file.length()
                        if (file.delete()) {
                            size -= bytes
                            File(root, "$key.json").delete()
                        }
                    }
                    newer
                }
            }
        }
    }
}
