// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.ui.mvi.rememberFeatureViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import com.mocharealm.bell.ui.screen.playlists.PlaylistsActions
import com.mocharealm.bell.ui.screen.playlists.PlaylistsState
import com.mocharealm.bell.ui.screen.playlists.PlaylistsViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

@Composable
internal fun rememberBellAppPlaylistsFeature(
    scope: CoroutineScope,
    sessions: ActiveSessionRepository,
    library: LibraryViewModel,
    artworkSessionRevision: StateFlow<Long>,
    details: DetailRouteDispatcher,
    loadArtwork: (Item, Int, Boolean) -> String?,
): PlaylistsViewModel {
    val state = remember {
        combine(library.state, artworkSessionRevision) { catalog, sessionRevision ->
                PlaylistsState(
                    playlists = catalog.playlists,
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
                PlaylistsState(
                    playlists = library.state.value.playlists,
                    artwork =
                        library.state.value.musicArtworkState(
                            artworkSessionRevision.value,
                            sessions.current.value,
                        ),
                ),
            )
    }
    val actions = remember {
        PlaylistsActions(
            openAlbum = { item, offline -> details.open(item, offline) },
            loadArtwork = loadArtwork,
        )
    }
    return rememberFeatureViewModel(sessions) { PlaylistsViewModel(state, actions) }
}
