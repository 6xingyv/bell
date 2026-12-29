// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
package com.mocharealm.bell.ios

import kotlinx.cinterop.alloc
import kotlinx.cinterop.memScoped
import kotlinx.cinterop.ptr
import platform.Foundation.NSCachesDirectory
import platform.Foundation.NSNumber
import platform.Foundation.NSSearchPathForDirectoriesInDomains
import platform.Foundation.NSURL
import platform.Foundation.NSURLIsExcludedFromBackupKey
import platform.Foundation.NSUserDomainMask
import platform.posix.S_IFMT
import platform.posix.S_IFREG
import platform.posix.lstat
import platform.posix.stat

class BellStorageUsage internal constructor(
    val downloadedBytes: Long,
    val artworkCacheBytes: Long,
    val streamingCacheBytes: Long,
    val temporaryDownloadBytes: Long,
)

internal data class AppleManagedFile(val size: Long, val modifiedAtSeconds: Long)

internal val appleMediaLeaf = Regex("[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}")
internal val appleCacheLeaf = Regex("[0-9a-f]{64}[.]art")

internal fun applePathExists(path: String): Boolean = memScoped {
    val attributes = alloc<stat>()
    lstat(path, attributes.ptr) == 0
}

internal fun appleManagedFile(path: String): AppleManagedFile? = memScoped {
    val attributes = alloc<stat>()
    if (lstat(path, attributes.ptr) != 0 ||
        (attributes.st_mode.toUInt() and S_IFMT.toUInt()) != S_IFREG.toUInt() ||
        attributes.st_nlink.toInt() != 1 || attributes.st_size < 0
    ) null
    else AppleManagedFile(attributes.st_size, attributes.st_mtimespec.tv_sec.toLong())
}

internal fun appleMediaNames(directory: String): List<String> =
    files.contentsOfDirectoryAtPath(directory, error = null)?.filterIsInstance<String>().orEmpty()

internal fun appleCacheDirectory(): String =
    (NSSearchPathForDirectoriesInDomains(NSCachesDirectory, NSUserDomainMask, true).first() as String) + "/Bell/v1"

internal fun privateMediaDirectory(path: String) {
    mkdir(path)
    // Keep offline media on the device; it is deliberately not uploaded in iCloud backups.
    val url = NSURL.fileURLWithPath(path)
    check(url.setResourceValue(NSNumber(bool = true), forKey = NSURLIsExcludedFromBackupKey, error = null)) {
        "Could not set backup policy for Bell offline media"
    }
}

internal fun storedDocument(path: String): String? =
    readDocument(path) ?: if (files.fileExistsAtPath(path)) throw CoreError("Storage") else null
