// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.mocharealm.bell.data.network.subsonic

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.reinterpret
import kotlinx.cinterop.usePinned
import platform.CoreCrypto.CC_MD5
import platform.Foundation.NSUUID

internal actual fun newSubsonicSalt(): String =
    NSUUID().UUIDString.replace("-", "").lowercase()

// Required only for wire compatibility with the server's Subsonic v1 token protocol.
internal actual fun subsonicMd5Hex(value: String): String {
    val bytes = value.encodeToByteArray()
    val addressable = if (bytes.isEmpty()) byteArrayOf(0) else bytes
    return ByteArray(16).apply {
        usePinned { output ->
            addressable.usePinned { input ->
                CC_MD5(input.addressOf(0), bytes.size.toUInt(), output.addressOf(0).reinterpret())
            }
        }
    }.toHexString()
}
