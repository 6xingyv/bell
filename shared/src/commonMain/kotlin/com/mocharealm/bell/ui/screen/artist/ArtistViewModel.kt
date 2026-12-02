// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.artist

import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.flow.StateFlow

data class ArtistState(
    val artist: Item?,
    val albums: List<Item>,
    val songs: List<Item>,
    val loading: Boolean,
    val downloaded: Set<String>,
    val artwork: MusicArtworkState,
)

sealed interface ArtistIntent {
    data class Play(val items: List<Item>, val index: Int = 0) : ArtistIntent

    data class OpenAlbum(val item: Item, val offlineOnly: Boolean) : ArtistIntent

    data class Favorite(val item: Item) : ArtistIntent
}

internal data class ArtistActions(
    val play: (List<Item>, Int) -> Unit,
    val openAlbum: (Item, Boolean) -> Unit,
    val favorite: (Item) -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
    val loadArtistImage: (Item, ArtworkImageType, Int, Boolean) -> String?,
)

class ArtistViewModel
internal constructor(
    val state: StateFlow<ArtistState>,
    private val actions: ArtistActions,
) : FeatureViewModel<ArtistIntent>() {

    override fun accept(intent: ArtistIntent) {
        when (intent) {
            is ArtistIntent.Play -> actions.play(intent.items, intent.index)
            is ArtistIntent.OpenAlbum -> actions.openAlbum(intent.item, intent.offlineOnly)
            is ArtistIntent.Favorite -> actions.favorite(intent.item)
        }
    }

    internal fun loadArtistImage(
        item: Item,
        type: ArtworkImageType,
        width: Int,
        offlineOnly: Boolean,
    ): String? = actions.loadArtistImage(item, type, width, offlineOnly)

    fun loadArtwork(item: Item, width: Int, offlineOnly: Boolean): String? =
        actions.loadArtwork(item, width, offlineOnly)
}
