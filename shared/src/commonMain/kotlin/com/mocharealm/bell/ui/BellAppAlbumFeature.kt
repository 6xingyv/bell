// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.ui.mvi.rememberFeatureViewModel
import com.mocharealm.bell.ui.screen.album.AlbumActions
import com.mocharealm.bell.ui.screen.album.AlbumState
import com.mocharealm.bell.ui.screen.album.AlbumViewModel
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.LibraryDialogStateHolder
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import com.mocharealm.bell.ui.screen.player.PlaybackUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

@Composable
internal fun rememberBellAppAlbumFeature(
    scope: CoroutineScope,
    sessions: ActiveSessionRepository,
    repositories: BellRepositories,
    library: LibraryViewModel,
    downloads: DownloadViewModel,
    playbackState: StateFlow<PlaybackUiState>,
    artworkSessionRevision: StateFlow<Long>,
    playback: PlaybackSessionController,
    queue: PlaybackQueueController,
    dialogs: LibraryDialogStateHolder,
    details: DetailRouteDispatcher,
    openArtistByName: (Item, Boolean) -> Unit,
    loadArtwork: (Item, Int, Boolean) -> String?,
    loadLyrics: suspend (Session, Item, Boolean) -> LyricDocument,
): AlbumViewModel {
    val state = remember {
        combine(library.state, downloads.state, playbackState, artworkSessionRevision) {
                catalog,
                download,
                currentPlayback,
                sessionRevision ->
                AlbumState(
                    null,
                    emptyList(),
                    catalog.songs,
                    download.downloading,
                    download.downloaded,
                    download.collections,
                    currentPlayback.manualQueueCount,
                    catalog.policy.delete,
                    emptyList(),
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
                AlbumState(
                    null,
                    emptyList(),
                    library.state.value.songs,
                    downloads.state.value.downloading,
                    downloads.state.value.downloaded,
                    downloads.state.value.collections,
                    playbackState.value.manualQueueCount,
                    library.state.value.policy.delete,
                    emptyList(),
                    library.state.value.musicArtworkState(
                        artworkSessionRevision.value,
                        sessions.current.value,
                    ),
                ),
            )
    }
    val actions = remember {
        AlbumActions(
            close = {},
            play = { items, index, position -> playback.play(items, index, position) },
            download = downloads::download,
            cancelDownload = downloads::cancelDownload,
            removeDownload = downloads::removeDownload,
            openArtist = { choice, offline ->
                if (choice.id.isNotBlank())
                    details.open(Item(choice.id, choice.name, "MusicArtist"), offline)
                else
                    openArtistByName(
                        Item("artist-name:${choice.name}", artists = listOf(choice.name)),
                        offline,
                    )
            },
            playNext = { queue.enqueue(listOf(it), next = true) },
            playLast = { queue.enqueue(listOf(it)) },
            delete = { dialogs.show(LibraryDialog.Delete(it)) },
            loadArtwork = loadArtwork,
            loadArtworkPixels = { repositories.artwork.load(it) },
            loadLyrics = loadLyrics,
        )
    }
    return rememberFeatureViewModel(sessions) { AlbumViewModel(state, actions) }
}
