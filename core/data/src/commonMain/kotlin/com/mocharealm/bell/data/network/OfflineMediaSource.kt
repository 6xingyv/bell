// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ArtworkRepository
import com.mocharealm.bell.domain.repository.StreamRepository
import kotlinx.serialization.json.JsonObject

/** Data-layer-only wire access used by the durable media cache. */
interface OfflineMediaSource : StreamRepository, ArtworkRepository {
    suspend fun itemDocument(session: Session, id: String): JsonObject

    suspend fun lyricDocument(session: Session, id: String): JsonObject

    suspend fun offlineItems(
        session: Session,
        type: String,
        parent: String? = null,
        search: String? = null,
        favorites: Boolean = false,
    ): List<Item>

    suspend fun offlinePlaylistTracks(session: Session, id: String): List<Item>

    fun artworkUrl(session: Session, item: Item, width: Int): String
}
