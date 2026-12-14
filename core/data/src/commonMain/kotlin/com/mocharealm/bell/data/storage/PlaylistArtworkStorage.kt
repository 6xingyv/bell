// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.storage

import com.mocharealm.bell.domain.model.Session

interface PlaylistArtworkStorage {
    fun url(session: Session, id: String): String?

    suspend fun save(session: Session, id: String, jpeg: ByteArray)

    suspend fun remove(session: Session, id: String)
}
