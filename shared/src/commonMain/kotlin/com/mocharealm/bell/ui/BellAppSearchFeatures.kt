// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.ui.mvi.rememberFeatureViewModel
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.FavoriteViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import com.mocharealm.bell.ui.screen.search.SearchActions
import com.mocharealm.bell.ui.screen.search.SearchLibraryState
import com.mocharealm.bell.ui.screen.search.SearchViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

@Composable
internal fun rememberBellAppSearchFeature(
    scope: CoroutineScope,
    repositories: BellRepositories,
    sessions: ActiveSessionRepository,
    library: LibraryViewModel,
    downloads: DownloadViewModel,
    favorite: FavoriteViewModel,
    queue: PlaybackQueueController,
    openItem: (Item, Boolean) -> Unit,
    loadArtwork: (Item, Int, Boolean) -> String?,
): SearchViewModel {
    val history = remember {
        library.preferencesState
            .map { it.searchHistory }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, library.preferencesState.value.searchHistory)
    }
    val genres = remember {
        library.state
            .map { it.genres }
            .distinctUntilChanged()
            .stateIn(scope, SharingStarted.Eagerly, library.state.value.genres)
    }
    val searchLibrary = remember {
        combine(library.state, downloads.state) { catalog, download ->
                SearchLibraryState(
                    albums = catalog.albums,
                    songs = catalog.songs,
                    mixes = catalog.mixes,
                    downloaded = download.downloaded,
                    mediaRevision = download.mediaRevision,
                )
            }
            .distinctUntilChanged()
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                SearchLibraryState(
                    albums = library.state.value.albums,
                    songs = library.state.value.songs,
                    mixes = library.state.value.mixes,
                    downloaded = downloads.state.value.downloaded,
                    mediaRevision = downloads.state.value.mediaRevision,
                ),
            )
    }
    val actions = remember {
        SearchActions(
            clearHistory = library::clearSearchHistory,
            openItem = openItem,
            favorite = favorite::favorite,
            enqueue = { queue.enqueue(listOf(it)) },
            reportError = library::reportError,
            refreshHome = { library.requestReload(force = false) },
            loadArtwork = loadArtwork,
            loadAlbumTracks = { session, albumId ->
                repositories.catalog.items(session, "Audio", parent = albumId)
            },
        )
    }
    return rememberFeatureViewModel(sessions) {
        SearchViewModel(
            repositories.search,
            sessions.current,
            history,
            genres,
            searchLibrary,
            actions,
        )
    }
}
