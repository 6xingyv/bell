// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.ui.mvi.rememberFeatureViewModel
import com.mocharealm.bell.ui.screen.artists.ArtistsActions
import com.mocharealm.bell.ui.screen.artists.ArtistsState
import com.mocharealm.bell.ui.screen.artists.ArtistsViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

@Composable
internal fun rememberBellAppArtistsFeature(
    scope: CoroutineScope,
    sessions: ActiveSessionRepository,
    library: LibraryViewModel,
    artworkSessionRevision: StateFlow<Long>,
    details: DetailRouteDispatcher,
    loadArtwork: (Item, Int, Boolean) -> String?,
): ArtistsViewModel {
    val state = remember {
        combine(library.state, artworkSessionRevision) { catalog, sessionRevision ->
                ArtistsState(
                    artists = catalog.artists,
                    artistDescending = catalog.artistDescending,
                    loading = catalog.loading,
                    artwork =
                        library.state.value.musicArtworkState(
                            sessionRevision,
                            sessions.current.value,
                        ),
                )
            }
            .distinctUntilChanged()
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                ArtistsState(
                    artists = library.state.value.artists,
                    artistDescending = library.state.value.artistDescending,
                    loading = library.state.value.loading,
                    artwork =
                        library.state.value.musicArtworkState(
                            artworkSessionRevision.value,
                            sessions.current.value,
                        ),
                ),
            )
    }
    val actions = remember {
        ArtistsActions(
            openAlbum = { item, offline -> details.open(item, offline) },
            loadArtwork = loadArtwork,
            setSort = library::setArtistSort,
        )
    }
    return rememberFeatureViewModel(sessions) { ArtistsViewModel(state, actions) }
}
