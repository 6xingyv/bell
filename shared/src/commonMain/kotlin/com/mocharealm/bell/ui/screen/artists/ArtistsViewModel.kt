// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.artists

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.flow.StateFlow

data class ArtistsState(
    val artists: List<Item>,
    val artistDescending: Boolean,
    val loading: Boolean = false,
    val artwork: MusicArtworkState = MusicArtworkState(sessionAvailable = false),
)

sealed interface ArtistsIntent {
    data class OpenAlbum(val item: Item, val offlineOnly: Boolean = false) : ArtistsIntent

    data class SetSort(val descending: Boolean) : ArtistsIntent
}

internal data class ArtistsActions(
    val openAlbum: (Item, Boolean) -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
    val setSort: (Boolean) -> Unit = {},
)

class ArtistsViewModel
internal constructor(
    val state: StateFlow<ArtistsState>,
    private val actions: ArtistsActions,
) : FeatureViewModel<ArtistsIntent>() {

    override fun accept(intent: ArtistsIntent) {
        when (intent) {
            is ArtistsIntent.OpenAlbum -> actions.openAlbum(intent.item, intent.offlineOnly)
            is ArtistsIntent.SetSort -> actions.setSort(intent.descending)
        }
    }

    fun loadArtwork(item: Item, width: Int, offlineOnly: Boolean) =
        actions.loadArtwork(item, width, offlineOnly)
}
