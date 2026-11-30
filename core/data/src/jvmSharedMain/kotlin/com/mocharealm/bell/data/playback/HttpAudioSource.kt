// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.playback

import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking

/** A decoder's lease on the current cache generation. */
internal class HttpAudioSource(
    private val entry: StreamingAudioCache.Entry,
    val positionMs: Long,
    serverTimeSeek: Boolean,
    val seekable: Boolean,
    private val diagnostics: DiagnosticReporter,
) {
    val seekMs = if (serverTimeSeek) 0 else positionMs
    private val reads = Job()
    private val closed = AtomicBoolean(false)
    private val transfer = entry.acquire().let { entry.start() }
    private var bytes = ByteArray(32 * 1024)

    fun readAt(offset: Long, buffer: ByteBuffer): Int {
        if (offset < 0 || !reads.isActive) return -1
        val count = buffer.remaining()
        if (count == 0) return 0
        if (bytes.size < count) bytes = ByteArray(count)
        return try {
            val read = runBlocking(reads) { entry.read(transfer, offset, count, bytes) }
            buffer.put(bytes, 0, read)
            read
        } catch (e: Exception) {
            if (reads.isActive)
                diagnostics.record(DiagnosticCode.AudioRangeReadFailure, e::class.simpleName)
            -1
        }
    }

    fun getSize(): Long =
        try {
            runBlocking(reads) { entry.length(transfer) }
        } catch (_: Exception) {
            -1
        }

    fun cancel() {
        reads.cancel()
    }

    fun close() {
        cancel()
        if (closed.compareAndSet(false, true)) entry.release()
    }
}
