// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.LibraryActions
import com.mocharealm.bell.ui.screen.library.LibraryDialogState
import com.mocharealm.bell.ui.screen.library.LibraryDialogStateHolder
import com.mocharealm.bell.ui.screen.library.LibraryScreenState
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

internal data class BellAppLibraryFeatures(
    val screen: StateFlow<LibraryScreenState>,
    val actions: LibraryActions,
    val dialog: StateFlow<LibraryDialogState>,
)

@Composable
internal fun rememberBellAppLibraryFeatures(
    scope: CoroutineScope,
    sessions: ActiveSessionRepository,
    library: LibraryViewModel,
    downloads: DownloadViewModel,
    dialogHolder: LibraryDialogStateHolder,
    artworkSessionRevision: StateFlow<Long>,
    openItem: (Item, Boolean) -> Unit,
    loadArtwork: (Item, Int, Boolean) -> String?,
): BellAppLibraryFeatures {
    val libraryState = remember {
        combine(library.state, library.preferencesState, artworkSessionRevision) {
                home,
                preferences,
                sessionRevision ->
                LibraryScreenState(
                    pins = preferences.pins,
                    latest = home.latest,
                    error = home.error,
                    librarySections = preferences.sections,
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
                LibraryScreenState(
                    pins = library.preferencesState.value.pins,
                    latest = library.state.value.latest,
                    error = library.state.value.error,
                    librarySections = library.preferencesState.value.sections,
                    artwork =
                        library.state.value.musicArtworkState(
                            artworkSessionRevision.value,
                            sessions.current.value,
                        ),
                ),
            )
    }
    val actions = remember {
        LibraryActions(
            editPins = library::editPins,
            setSections = library::setLibrarySections,
            openItem = openItem,
            loadArtwork = loadArtwork,
            refresh = { offline ->
                if (offline) downloads.refreshOffline() else library.refresh()
            },
            clearError = library::clearError,
        )
    }
    val dialogState = remember {
        combine(library.state, dialogHolder.state, artworkSessionRevision) {
                libraryState,
                dialog,
                sessionRevision ->
                LibraryDialogState(
                    dialog = dialog,
                    loading = libraryState.loading,
                    songs = libraryState.songs,
                    playlists = libraryState.playlists,
                    admin = libraryState.policy.admin,
                    error = libraryState.error,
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
                LibraryDialogState(
                    dialog = dialogHolder.state.value,
                    loading = library.state.value.loading,
                    songs = library.state.value.songs,
                    playlists = library.state.value.playlists,
                    admin = library.state.value.policy.admin,
                    error = library.state.value.error,
                    artwork =
                        library.state.value.musicArtworkState(
                            artworkSessionRevision.value,
                            sessions.current.value,
                        ),
                ),
            )
    }
    return BellAppLibraryFeatures(libraryState, actions, dialogState)
}
