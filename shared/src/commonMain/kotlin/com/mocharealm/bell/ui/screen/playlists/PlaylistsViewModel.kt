// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.playlists

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.flow.StateFlow

data class PlaylistsState(
    val playlists: List<Item>,
    val artwork: MusicArtworkState = MusicArtworkState(sessionAvailable = false),
)

sealed interface PlaylistsIntent {
    data class OpenAlbum(val item: Item, val offlineOnly: Boolean = false) : PlaylistsIntent
}

internal data class PlaylistsActions(
    val openAlbum: (Item, Boolean) -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
)

class PlaylistsViewModel
internal constructor(
    val state: StateFlow<PlaylistsState>,
    private val actions: PlaylistsActions,
) : FeatureViewModel<PlaylistsIntent>() {

    override fun accept(intent: PlaylistsIntent) {
        when (intent) {
            is PlaylistsIntent.OpenAlbum -> actions.openAlbum(intent.item, intent.offlineOnly)
        }
    }

    fun loadArtwork(item: Item, width: Int, offlineOnly: Boolean) =
        actions.loadArtwork(item, width, offlineOnly)
}
