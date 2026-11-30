// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.utils

import androidx.compose.runtime.staticCompositionLocalOf
import com.mocharealm.bell.domain.repository.SavedLibrary
import com.mocharealm.bell.ui.screen.downloaded.DownloadState
import com.mocharealm.bell.ui.screen.library.LibraryFeatureState
import com.mocharealm.bell.ui.screen.library.LibraryPreferencesUiState

val LocalMusicOffline = staticCompositionLocalOf { false }

internal class DownloadedLibrary(
    downloads: DownloadState,
    catalogState: LibraryFeatureState,
    libraryPreferences: LibraryPreferencesUiState,
) {
    val catalog by lazy { downloadedCatalog(downloads, catalogState) }
    val preferences by lazy { downloadedLibraryPreferences(libraryPreferences, catalog) }
}

fun downloadedCatalog(state: DownloadState, catalog: LibraryFeatureState): SavedLibrary {
    state.library?.let {
        return it
    }
    val songs = catalog.songs.filter { it.id in state.downloaded }
    val albumIds = songs.mapNotNullTo(hashSetOf()) { it.albumId }
    val artistIds = hashSetOf<String>()
    val artistNames = hashSetOf<String>()
    for (song in songs) {
        artistNames.addAll(song.artists)
        song.artistItems.mapTo(artistIds) { it.id }
    }
    val albums = catalog.albums.filter { it.id in albumIds }
    return SavedLibrary(
        albums = albums,
        songs = songs,
        playlists = catalog.playlists.filter { it.id in state.downloaded },
        artists =
            catalog.artists.filter { it.name in artistNames || it.id in artistIds },
        pins = emptyList(),
        latest = albums.sortedByDescending { it.created },
    )
}

private fun downloadedLibraryPreferences(
    preferences: LibraryPreferencesUiState,
    catalog: SavedLibrary,
): LibraryPreferencesUiState {
    if (preferences.pins.isEmpty()) return preferences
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
