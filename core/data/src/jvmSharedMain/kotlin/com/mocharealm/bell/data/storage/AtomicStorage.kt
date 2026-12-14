// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import java.io.File

internal fun atomicMediaText(file: File, text: String) {
    val parent = requireNotNull(file.parentFile)
    parent.mkdirs()
    val pending = File(parent, file.name + ".new")
    pending.writeText(text)
    try {
        java.nio.file.Files.move(
            pending.toPath(),
            file.toPath(),
            java.nio.file.StandardCopyOption.ATOMIC_MOVE,
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
    } catch (_: java.nio.file.AtomicMoveNotSupportedException) {
        java.nio.file.Files.move(
            pending.toPath(),
            file.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING,
        )
    }
}
