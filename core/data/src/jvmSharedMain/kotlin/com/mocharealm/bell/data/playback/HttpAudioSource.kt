// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.playback

import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import java.nio.ByteBuffer
import java.util.concurrent.atomic.AtomicBoolean
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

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
    // A rejected native admission has not called readAt/getSize and
    // should not start a download. Both callbacks share one decoder thread.
    private val transfer by lazy(LazyThreadSafetyMode.NONE) { entry.start() }
    private var bytes = ByteArray(32 * 1024)

    init {
        entry.acquire()
    }

    fun readAt(offset: Long, buffer: ByteBuffer): Int {
        if (offset < 0 || !reads.isActive) return -1
        val count = buffer.remaining()
        if (count == 0) return 0
        if (bytes.size < count) bytes = ByteArray(count)
        return try {
            val read = runBlocking(reads) { withTimeout(CALLBACK_TIMEOUT_MS) { entry.read(transfer, offset, count, bytes) } }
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
            runBlocking(reads) { withTimeout(CALLBACK_TIMEOUT_MS) { entry.length(transfer) } }
        } catch (_: Exception) {
            -1
        }

    fun cancel() {
        reads.cancel()
    }

    fun close() {
        if (!closed.compareAndSet(false, true)) return
        try {
            cancel()
        } finally {
            entry.release()
        }
    }

    // No native callback started. Release the pin now, but keep foreign
    // cancellation/file cleanup out of the playback control lock.
    fun closeRejected() {
        if (!closed.compareAndSet(false, true)) return
        try {
            cancel()
        } finally {
            entry.release(deferCancel = true)
        }
    }
    private companion object {
        // Bound decoder waits separately from a resumable, overall download.
        const val CALLBACK_TIMEOUT_MS = 20_000L
    }

}
