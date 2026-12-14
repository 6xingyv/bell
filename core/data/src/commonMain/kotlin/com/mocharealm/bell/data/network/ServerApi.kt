// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.network

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.AccountRepository
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.LibraryPreferencesRepository
import com.mocharealm.bell.domain.repository.LyricsRepository
import com.mocharealm.bell.domain.repository.PlaybackRepository
import com.mocharealm.bell.domain.repository.PlaylistRepository
import com.mocharealm.bell.domain.repository.SearchRepository
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.repository.UserDataRepository

/** The ports that a server adapter exposes to the app and its media cache. */
interface ServerApi :
    AccountRepository,
    CatalogRepository,
    SearchRepository,
    LyricsRepository,
    PlaylistRepository,
    LibraryPreferencesRepository,
    UserDataRepository,
    PlaybackRepository,
    OfflineMediaSource,
    SyncPlayRepository {
    override suspend fun offlineItems(
        session: Session,
        type: String,
        parent: String?,
        search: String?,
        favorites: Boolean,
    ) = items(session, type, parent, search, favorites)

    override suspend fun offlinePlaylistTracks(session: Session, id: String) =
        playlistTracks(session, id)

    override fun artworkUrl(session: Session, item: Item, width: Int) = image(session, item, width)
}
