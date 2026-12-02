// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.ui.mvi.rememberFeatureViewModel
import com.mocharealm.bell.ui.screen.artist.ArtistActions
import com.mocharealm.bell.ui.screen.artist.ArtistState
import com.mocharealm.bell.ui.screen.artist.ArtistViewModel
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.FavoriteViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

@Composable
internal fun rememberBellAppArtistFeature(
    scope: CoroutineScope,
    sessions: ActiveSessionRepository,
    library: LibraryViewModel,
    downloads: DownloadViewModel,
    favorite: FavoriteViewModel,
    artworkSessionRevision: StateFlow<Long>,
    details: DetailRouteDispatcher,
    play: (List<Item>, Int) -> Unit,
    loadArtwork: (Item, Int, Boolean) -> String?,
    loadArtistImage: (Item, ArtworkImageType, Int, Boolean) -> String?,
): ArtistViewModel {
    val state = remember {
        combine(library.state, downloads.state, artworkSessionRevision) {
                catalog,
                download,
                sessionRevision ->
                ArtistState(
                    null,
                    emptyList(),
                    emptyList(),
                    catalog.loading,
                    download.downloaded,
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
                ArtistState(
                    null,
                    emptyList(),
                    emptyList(),
                    library.state.value.loading,
                    downloads.state.value.downloaded,
                    library.state.value.musicArtworkState(
                        artworkSessionRevision.value,
                        sessions.current.value,
                    ),
                ),
            )
    }
    val actions = remember {
        ArtistActions(
            play = play,
            openAlbum = { item, offline -> details.open(item, offline) },
            favorite = favorite::favorite,
            loadArtwork = loadArtwork,
            loadArtistImage = loadArtistImage,
        )
    }
    return rememberFeatureViewModel(sessions) { ArtistViewModel(state, actions) }
}
