// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver

internal actual fun defaultOfflineMediaRoom(path: String): OfflineMediaRoom =
    // Keep a direct reference so Compose Desktop's ProGuard can see the generated
    // class; its JVM shrink step does not use Room's Android consumer rules.
    Room.databaseBuilder<OfflineMediaRoom>(
        name = path,
        factory = OfflineMediaRoomConstructor::initialize,
    )
        .setDriver(BundledSQLiteDriver())
        .build()
