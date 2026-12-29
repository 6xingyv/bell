// SPDX-License-Identifier: LicenseRef-Mocha-1.0
@file:OptIn(kotlinx.cinterop.ExperimentalForeignApi::class)

package com.mocharealm.bell.data.network

import kotlinx.cinterop.addressOf
import kotlinx.cinterop.usePinned
import platform.Foundation.NSData
import platform.posix.memcpy

internal fun NSData.bellBytes(): ByteArray {
    require(length <= Int.MAX_VALUE.toULong())
    return ByteArray(length.toInt()).apply {
        if (isNotEmpty()) usePinned { memcpy(it.addressOf(0), bytes, length) }
    }
}
