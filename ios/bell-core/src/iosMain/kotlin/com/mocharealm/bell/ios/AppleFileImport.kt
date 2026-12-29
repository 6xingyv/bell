// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.mocharealm.bell.ios

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.convert
import kotlinx.cinterop.usePinned
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import platform.Foundation.NSURL
import platform.posix.fclose
import platform.posix.ferror
import platform.posix.fflush
import platform.posix.fileno
import platform.posix.fopen
import platform.posix.fread
import platform.posix.fsync
import platform.posix.fwrite

internal val appleImportableExtensions =
    setOf("aac", "aif", "aiff", "alac", "caf", "flac", "m4a", "mka", "mp3", "oga", "ogg", "opus", "wav")

internal suspend fun copyAppleSelectedAudio(url: NSURL, destination: String, onProgress: (Long, Long) -> Unit): Long {
    require(url.scheme?.equals("file", true) == true)
    val accessed = url.startAccessingSecurityScopedResource()
    try {
        val path = url.path ?: throw CoreError("InvalidMedia")
        val expected = appleManagedFile(path)?.size?.takeIf { it > 0 } ?: throw CoreError("InvalidMedia")
        val reader = fopen(path, "rb") ?: throw CoreError("Storage")
        try {
            val writer = fopen(destination, "wb") ?: throw CoreError("Storage")
            try {
                var written = 0L
                var lastReported = 0L
                val buffer = ByteArray(128 * 1024)
                while (true) {
                    currentCoroutineContext().ensureActive()
                    val count = buffer.usePinned { fread(it.addressOf(0), 1.convert(), buffer.size.convert(), reader) }.toInt()
                    if (count == 0) break
                    if (written > expected - count) throw CoreError("InvalidMedia")
                    val n = buffer.usePinned { fwrite(it.addressOf(0), 1.convert(), count.convert(), writer) }.toInt()
                    if (n != count) throw CoreError("Storage")
                    written += n
                    if (written - lastReported >= 512 * 1024L) {
                        onProgress(written, expected)
                        lastReported = written
                    }
                }
                check(ferror(reader) == 0 && written == expected) { "Selected audio could not be read completely" }
                check(fflush(writer) == 0 && fsync(fileno(writer)) == 0) { "Could not commit selected audio" }
                onProgress(written, expected)
                return written
            } finally {
                fclose(writer)
            }
        } finally {
            fclose(reader)
        }
    } finally {
        if (accessed) url.stopAccessingSecurityScopedResource()
    }
}
