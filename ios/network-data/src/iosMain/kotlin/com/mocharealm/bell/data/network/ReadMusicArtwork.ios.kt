// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.statement.bodyAsBytes
import platform.Foundation.NSFileManager

internal actual suspend fun readMusicArtwork(source: String, client: HttpClient): ByteArray =
    if (source.startsWith("file:")) {
        readLocalArtwork(source)
    } else {
        client.get(source).bodyAsBytes()
    }

@OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)
private fun readLocalArtwork(source: String): ByteArray {
    val path = platform.Foundation.NSURL.URLWithString(source)?.path ?: error("Invalid artwork path")
    val data = NSFileManager.defaultManager.contentsAtPath(path) ?: error("Artwork file unavailable")
    return data.bellBytes()
}
