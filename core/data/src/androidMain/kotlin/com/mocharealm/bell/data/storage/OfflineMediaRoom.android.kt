// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import android.content.Context
import androidx.room.Room
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import com.mocharealm.bell.data.playback.mediaHash
import java.io.File

internal fun offlineMediaRoom(context: Context, mediaRoot: File): OfflineMediaRoom {
    // A missing/remounted external volume is not ownership evidence. Keep its
    // migration receipts separate from the internal fallback's physical paths.
    val partition = mediaHash(mediaRoot.canonicalPath)
    val file = context.getDatabasePath("bell-offline-media-" + partition + ".db")
    return Room.databaseBuilder<OfflineMediaRoom>(
        context = context.applicationContext,
        name = file.absolutePath,
        factory = OfflineMediaRoomConstructor::initialize,
    ).setDriver(BundledSQLiteDriver()).build()
}

internal actual fun defaultOfflineMediaRoom(path: String): OfflineMediaRoom =
    error("Use androidMediaLibrary to give Bell's Android Room database its application context")
