// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.utils

import androidx.compose.runtime.staticCompositionLocalOf
import com.mocharealm.bell.domain.repository.SavedLibrary
import com.mocharealm.bell.ui.screen.downloaded.DownloadState
import com.mocharealm.bell.ui.screen.library.LibraryFeatureState
import com.mocharealm.bell.ui.screen.library.LibraryPreferencesUiState

val LocalMusicOffline = staticCompositionLocalOf { false }

fun downloadedCatalog(state: DownloadState, catalog: LibraryFeatureState): SavedLibrary {
    state.library?.let {
        return it
    }
    val songs = catalog.songs.filter { it.id in state.downloaded }
    val albums = catalog.albums.filter { album -> songs.any { it.albumId == album.id } }
    return SavedLibrary(
        albums = albums,
        songs = songs,
        playlists = catalog.playlists.filter { it.id in state.downloaded },
        artists =
            catalog.artists.filter { artist ->
                songs.any { song ->
                    artist.name in song.artists || song.artistItems.any { it.id == artist.id }
                }
            },
        pins = emptyList(),
        latest = albums.sortedByDescending { it.created },
    )
}

internal fun downloadedLibraryPreferences(
    preferences: LibraryPreferencesUiState,
    downloads: DownloadState,
    catalogState: LibraryFeatureState,
): LibraryPreferencesUiState {
    val catalog = downloadedCatalog(downloads, catalogState)
    val songs = catalog.songs.map { it.id }.toSet()
    val albums = catalog.albums.map { it.id }.toSet()
    val playlists = catalog.playlists.map { it.id }.toSet()
    val artists = catalog.artists.map { it.id }.toSet()
    return preferences.copy(
        pins =
            preferences.pins.filter {
                it.id in songs || it.id in albums || it.id in playlists || it.id in artists
            }
    )
}
