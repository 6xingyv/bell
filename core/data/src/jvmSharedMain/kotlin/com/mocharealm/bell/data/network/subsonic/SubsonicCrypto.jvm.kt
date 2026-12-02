// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network.subsonic

import java.security.MessageDigest
import java.security.SecureRandom

private val secureRandom = SecureRandom()

internal actual fun newSubsonicSalt(): String =
    ByteArray(12).also(secureRandom::nextBytes).joinToString("") { byte ->
        (byte.toInt() and 0xff).toString(16).padStart(2, '0')
    }

internal actual fun subsonicMd5Hex(value: String): String =
    MessageDigest.getInstance("MD5").digest(value.toByteArray(Charsets.UTF_8)).joinToString("") {
        byte ->
        (byte.toInt() and 0xff).toString(16).padStart(2, '0')
    }
