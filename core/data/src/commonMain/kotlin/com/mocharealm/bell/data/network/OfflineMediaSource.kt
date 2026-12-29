// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ArtworkRepository
import com.mocharealm.bell.domain.repository.StreamRepository
import com.mocharealm.bell.domain.repository.TrackAnalysis
import com.mocharealm.bell.domain.repository.TrackAnalysisRepository
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** Remote metadata and streams used by the local media adapter. */
interface OfflineMediaSource : StreamRepository, ArtworkRepository, TrackAnalysisRepository {
    /** Keep the full server document, including features unknown to this client. */
    suspend fun analysisDocument(session: Session, itemId: String): String? = null

    override suspend fun trackAnalysis(session: Session, itemId: String): TrackAnalysis? =
        analysisDocument(session, itemId)?.let(::decodeTrackAnalysis)

    suspend fun item(session: Session, id: String): Item

    suspend fun lyrics(session: Session, id: String): LyricDocument

    suspend fun itemDocument(session: Session, id: String): JsonObject =
        wireJson.encodeToJsonElement(Item.serializer(), item(session, id)).jsonObject

    /** Optional backend batch. Missing entries use the existing itemDocument path. */
    suspend fun itemDocuments(session: Session, ids: List<String>): Map<String, JsonObject> = emptyMap()

    suspend fun lyricDocument(session: Session, id: String): JsonObject =
        wireJson.encodeToJsonElement(LyricDocument.serializer(), lyrics(session, id)).jsonObject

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

internal fun decodeTrackAnalysis(document: String): TrackAnalysis? =
    wireJson.decodeFromString<TrackAnalysis>(document).takeIf { it.schemaVersion == 1 }
