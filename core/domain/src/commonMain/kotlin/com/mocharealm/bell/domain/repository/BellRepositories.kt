// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

/** App composition groups narrow ports; each feature depends on only the ports it uses. */
data class BellRepositories(
    val account: AccountRepository,
    val catalog: CatalogRepository,
    val search: SearchRepository,
    val lyrics: LyricsRepository,
    val playlists: PlaylistRepository,
    val preferences: LibraryPreferencesRepository,
    val userData: UserDataRepository,
    val playback: PlaybackRepository,
    val streams: StreamRepository,
    val artwork: ArtworkRepository,
    val syncPlay: SyncPlayRepository,
)
