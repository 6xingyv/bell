// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.ui.mvi.rememberFeatureViewModel
import com.mocharealm.bell.ui.screen.home.HomeActions
import com.mocharealm.bell.ui.screen.home.HomeState
import com.mocharealm.bell.ui.screen.home.HomeViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

@Composable
internal fun rememberBellAppHomeFeature(
    scope: CoroutineScope,
    sessions: ActiveSessionRepository,
    library: LibraryViewModel,
    artworkSessionRevision: StateFlow<Long>,
    openItem: (Item, Boolean) -> Unit,
    openMix: (com.mocharealm.bell.domain.model.MusicMix) -> Unit,
    startArtistStation: (Item, () -> List<Item>) -> Unit,
    loadArtwork: (Item, Int, Boolean) -> String?,
): HomeViewModel {
    val state = remember {
        combine(library.state, artworkSessionRevision) { home, sessionRevision ->
                HomeState(
                    recommendations = home.recommendations,
                    recentlyPlayed = home.recentlyPlayed,
                    mixes = home.mixes,
                    latest = home.latest,
                    genres = home.genres,
                    albums = home.albums,
                    artists = home.artists,
                    songs = home.songs,
                    discoverySnapshot = home.homeDiscovery,
                    loading = home.loading,
                    refreshing = library.state.value.refreshingHome,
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
                HomeState(
                    recommendations = library.state.value.recommendations,
                    recentlyPlayed = library.state.value.recentlyPlayed,
                    mixes = library.state.value.mixes,
                    latest = library.state.value.latest,
                    genres = library.state.value.genres,
                    albums = library.state.value.albums,
                    artists = library.state.value.artists,
                    songs = library.state.value.songs,
                    discoverySnapshot = library.state.value.homeDiscovery,
                    loading = library.state.value.loading,
                    refreshing = library.state.value.refreshingHome,
                    artwork =
                        library.state.value.musicArtworkState(
                            artworkSessionRevision.value,
                            sessions.current.value,
                        ),
                ),
            )
    }
    val actions = remember {
        HomeActions(
            openItem = { item, rememberSearch -> openItem(item, rememberSearch) },
            openMix = openMix,
            startArtistStation = startArtistStation,
            refresh = library::refreshHomeNow,
            loadArtwork = loadArtwork,
        )
    }
    return rememberFeatureViewModel(sessions) { HomeViewModel(state, actions) }
}
