// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.data.playback.mediaHash
import com.mocharealm.bell.data.playback.mediaScope
import com.mocharealm.bell.domain.model.Session
import java.io.File
import java.nio.file.Files
import java.nio.file.StandardCopyOption
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

class FilePlaylistArtworkStorage(private val root: File) : PlaylistArtworkStorage {
    private fun file(session: Session, id: String): File =
        root.resolve(mediaScope(session)).resolve(mediaHash(id) + ".jpg")

    override fun url(session: Session, id: String): String? =
        file(session, id).takeIf(File::isFile)?.let {
            it.toURI().toString() + "#${it.lastModified()}"
        }

    override suspend fun save(session: Session, id: String, jpeg: ByteArray) {
        withContext(Dispatchers.IO) {
            val target = file(session, id)
            target.parentFile.mkdirs()
            val pending = File.createTempFile("cover-", ".jpg", target.parentFile)
            try {
                pending.writeBytes(jpeg)
                Files.move(pending.toPath(), target.toPath(), StandardCopyOption.REPLACE_EXISTING)
            } finally {
                pending.delete()
            }
        }
    }

    override suspend fun remove(session: Session, id: String) {
        withContext(Dispatchers.IO) { Files.deleteIfExists(file(session, id).toPath()) }
    }
}
