// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.mocharealm.bell.ios

import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Item
import io.ktor.client.HttpClient
import io.ktor.client.plugins.expectSuccess
import io.ktor.client.plugins.timeout
import io.ktor.client.request.header
import io.ktor.client.request.prepareGet
import io.ktor.client.statement.bodyAsChannel
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Url
import io.ktor.utils.io.readAvailable
import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.Serializable
import platform.posix.SEEK_SET
import platform.posix.fclose
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fseeko
import platform.posix.fsync
import platform.posix.ftruncate
import platform.posix.fwrite

@Serializable
internal data class AppleDownloadJournal(
    val item: Item,
    val leaf: String,
    val committed: Long = 0,
    val expected: Long = -1,
    val resourceKey: String? = null,
    val etag: String? = null,
    val sealed: Boolean = false,
    val claims: Set<AppleDownloadClaim> = setOf(AppleDownloadClaim.Manual),
)

private const val CHECKPOINT_BYTES: Long = 1024L * 1024
internal val appleJournalName = Regex("[0-9a-f]{64}[.]resume")
private val suffixRange = Regex("bytes ([0-9]+)-([0-9]+)/([0-9]+)")
private class IncompleteDownload : Exception()
private class RejectRange : Exception()

private fun String?.strongValidator(): String? =
    this?.takeIf { it.length in 2..2048 && it.first() == '"' && it.last() == '"' &&
        it.drop(1).dropLast(1).none { ch -> ch <= ' ' || ch == '"' || ch.code == 0x7f } }

private val mediaRepresentationQuery = setOf(
    "static", "format", "container", "audiocodec", "audiobitrate", "audiostreamindex",
    "maxstreamingbitrate", "maxbitrate", "transcode", "directplay", "mediasourceid", "offset",
    "starttimeticks",
)

internal fun appleResourceKey(request: ApplePlaybackRequest, quality: AudioQuality): String {
    val endpoint = Url(request.url)
    // Keep only representation selectors. Query and header credentials (e.g.
    // Subsonic u/s/t or api_key) and the request URL itself are never persisted.
    val publicPath = endpoint.toString().substringBefore('?').substringBefore('#')
    val selections = endpoint.parameters.entries()
        .filter { it.key.lowercase() in mediaRepresentationQuery }
        .sortedBy { it.key.lowercase() }
        .map { sequence -> listOf(sequence.key.lowercase()) + sequence.value }
    return documentKey(appleJson.encodeToString(listOf(listOf(publicPath, quality.name)) + selections))
}

internal fun AppleDownloadJournal.isValidJournal(): Boolean =
    appleMediaLeaf.matches(leaf) && item.id.isNotBlank() && item.type == "Audio" && committed >= 0 &&
        if (sealed) committed > 0 && expected == committed
        else committed == 0L || (expected > committed && etag.strongValidator() != null &&
            resourceKey?.let { it.length == 64 && it.all { c -> c in "0123456789abcdef" } } == true)

internal suspend fun transferAppleMedia(
    client: HttpClient,
    request: ApplePlaybackRequest,
    partial: String,
    initial: AppleDownloadJournal,
    save: (AppleDownloadJournal) -> Unit,
    progress: (Long, Long) -> Unit,
    mayTransfer: () -> Boolean,
): AppleDownloadJournal {
    var state = initial
    var attempt = 0
    var restarted = false
    val buffer = ByteArray(128 * 1024)
    while (true) {
        currentCoroutineContext().ensureActive()
        if (!mayTransfer()) throw CoreError("DownloadNetworkPolicy")
        val previous = state
        val resume = previous.committed > 0 && previous.isValidJournal() && !previous.sealed &&
            (appleManagedFile(partial)?.size ?: 0L) >= previous.committed
        val offset = if (resume) previous.committed else 0
        if (applePathExists(partial) && appleManagedFile(partial) == null)
            throw CoreError("Storage")
        try {
            return client.prepareGet(request.url) {
                expectSuccess = false
                request.headerName?.let { header(it, request.headerValue) }
                header(HttpHeaders.AcceptEncoding, "identity")
                if (resume) {
                    header(HttpHeaders.Range, "bytes=$offset-")
                    header(HttpHeaders.IfRange, checkNotNull(previous.etag))
                }
                timeout { requestTimeoutMillis = Long.MAX_VALUE; socketTimeoutMillis = 30_000L }
            }.execute { response ->
                val status = response.status
                if (status.value == 408 || status.value == 429 || status.value >= 500) throw IncompleteDownload()
                if (resume && status == HttpStatusCode.RequestedRangeNotSatisfiable) throw RejectRange()
                val encoding = response.headers[HttpHeaders.ContentEncoding]
                check(encoding == null || encoding.equals("identity", true)) { "Invalid media encoding" }
                val mime = response.headers[HttpHeaders.ContentType].orEmpty()
                    .substringBefore(';').trim().lowercase()
                check(!mime.startsWith("text/") && !mime.contains("json") &&
                    mime != "application/xml" && mime != "application/rest+xml" && !mime.endsWith("+xml")
                ) { "Invalid media type" }
                val length = response.headers[HttpHeaders.ContentLength]?.let {
                    it.toLongOrNull()?.takeIf { count -> count > 0 } ?: throw CoreError("InvalidMedia")
                } ?: -1L
                val validator = response.headers[HttpHeaders.ETag].strongValidator()
                val from: Long
                val total: Long
                when (status) {
                    HttpStatusCode.PartialContent -> {
                        if (!resume || validator != previous.etag) throw RejectRange()
                        val range = suffixRange.matchEntire(response.headers[HttpHeaders.ContentRange].orEmpty())
                            ?.groupValues ?: throw RejectRange()
                        val first = range[1].toLongOrNull() ?: throw RejectRange()
                        val last = range[2].toLongOrNull() ?: throw RejectRange()
                        total = range[3].toLongOrNull() ?: throw RejectRange()
                        if (first != offset || total != previous.expected || last != total - 1 ||
                            (length >= 0 && length != total - first)
                        ) throw RejectRange()
                        from = offset
                    }
                    HttpStatusCode.OK -> {
                        if (response.headers[HttpHeaders.ContentRange] != null) throw CoreError("InvalidMedia")
                        total = length
                        from = 0
                    }
                    else -> throw CoreError("DownloadUnavailable")
                }
                state = previous.copy(committed = from, expected = total, etag = validator)
                // Clear any previous valid extent before truncating.
                if (from == 0L) save(state)
                val output = fopen(partial, if (from > 0L) "r+b" else "wb") ?: throw CoreError("Storage")
                var written = from
                var lastReported = from
                try {
                    if (from > 0L &&
                        (ftruncate(fileno(output), from) != 0 || fseeko(output, from, SEEK_SET) != 0)
                    ) throw CoreError("Storage")
                    val input = response.bodyAsChannel()
                    while (true) {
                        currentCoroutineContext().ensureActive()
                        if (!mayTransfer()) throw CoreError("DownloadNetworkPolicy")
                        val size = input.readAvailable(buffer)
                        if (size < 0) break
                        if (size == 0) continue
                        if (written > Long.MAX_VALUE - size || (total >= 0 && written + size > total))
                            throw CoreError("InvalidMedia")
                        val count = buffer.usePinned { fwrite(it.addressOf(0), 1.convert(), size.convert(), output) }.toLong()
                        if (count != size.toLong()) throw CoreError("Storage")
                        written += count
                        if (written - lastReported >= 512 * 1024L) {
                            progress(written, total)
                            lastReported = written
                        }
                        if (total > written && validator != null && written - state.committed >= CHECKPOINT_BYTES) {
                            if ((fflush(output) != 0 || fsync(fileno(output)) != 0)) throw CoreError("Storage")
                            val next = state.copy(committed = written)
                            save(next)
                            state = next
                        }
                    }
                    if (written == 0L || (total >= 0 && written != total)) throw IncompleteDownload()
                    if ((fflush(output) != 0 || fsync(fileno(output)) != 0)) throw CoreError("Storage")
                } finally {
                    fclose(output)
                }
                // The exact committed byte count is only equal to expected
                // after the HTTP body ended and all bytes reached the file.
                val sealed = state.copy(committed = written, expected = written, sealed = true)
                save(sealed)
                progress(written, written)
                sealed
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: RejectRange) {
            if (restarted || !resume) throw CoreError("InvalidMedia")
            restarted = true
            state = previous.copy(committed = 0, expected = -1, etag = null)
            save(state)
        } catch (e: Exception) {
            val transport = e is IncompleteDownload || generateSequence<Throwable>(e) { it.cause }
                .take(8).any { it::class.simpleName?.contains("Timeout") == true ||
                    it::class.simpleName == "DarwinHttpRequestException" }
            if (!transport || attempt >= 3) throw e
            delay(350L shl attempt++)
        }
    }
}
