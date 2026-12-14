// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.CreditDocument
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.LibraryPreferences
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.domain.model.Session

interface CatalogRepository {
    suspend fun credits(session: Session, id: String): CreditDocument?

    suspend fun items(
        session: Session,
        type: String,
        parent: String? = null,
        search: String? = null,
        favorites: Boolean = false,
    ): List<Item>

    suspend fun query(
        session: Session,
        type: String,
        sort: String = "SortName",
        descending: Boolean = false,
        limit: Int = 24,
        extra: Map<String, String> = emptyMap(),
    ): List<Item>

    suspend fun recommendations(session: Session): List<Item>

    suspend fun genres(session: Session): List<Item>

    suspend fun mix(session: Session, seed: String): List<Item>

    suspend fun byIds(session: Session, ids: List<String>): List<Item>

    suspend fun item(session: Session, id: String): Item

    suspend fun artists(session: Session): List<Item>

    fun image(session: Session, item: Item, width: Int = 500): String

    fun image(session: Session, item: Item, type: ArtworkImageType, width: Int): String? = null
}

interface SearchRepository {
    suspend fun search(session: Session, term: String, favorites: Boolean): List<Item>
}

interface LyricsRepository {
    suspend fun lyrics(session: Session, id: String): LyricDocument
}

interface PlaylistRepository {
    suspend fun playlistTracks(session: Session, id: String): List<Item>

    suspend fun playlistInfo(session: Session, id: String): PlaylistInfo

    suspend fun addToPlaylist(session: Session, id: String, ids: List<String>)

    suspend fun createPlaylist(session: Session, name: String, ids: List<String>): String

    suspend fun setPlaylistCover(session: Session, id: String, jpeg: ByteArray)

    suspend fun renamePlaylist(session: Session, item: Item, name: String)

    suspend fun deleteItem(session: Session, id: String)
}

interface LibraryPreferencesRepository {
    suspend fun preferences(session: Session): LibraryPreferences

    suspend fun savePreferences(
        session: Session,
        key: LibraryPreferenceKey,
        values: List<String>,
    )

    suspend fun suggestLess(session: Session, id: String)
}

interface UserDataRepository {
    suspend fun favorite(session: Session, item: Item, value: Boolean)
}
