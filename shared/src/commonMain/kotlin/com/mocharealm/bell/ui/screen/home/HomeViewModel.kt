// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicMix
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.flow.StateFlow

data class HomeState(
    val recommendations: List<Item>,
    val recentlyPlayed: List<Item>,
    val mixes: List<MusicMix>,
    val latest: List<Item>,
    val genres: List<Item>,
    val albums: List<Item>,
    val loading: Boolean,
    val refreshing: Boolean,
    val artwork: MusicArtworkState = MusicArtworkState(sessionAvailable = false),
    val artists: List<Item> = emptyList(),
    val songs: List<Item> = emptyList(),
    val discoverySnapshot: HomeDiscoverySnapshot? = null,
)

sealed interface HomeIntent {
    data class OpenItem(val item: Item, val rememberSearch: Boolean = false) : HomeIntent

    data class OpenMix(val mix: MusicMix) : HomeIntent

    data object Refresh : HomeIntent

    data class SetVisible(val visible: Boolean) : HomeIntent
}

internal data class HomeActions(
    val openItem: (Item, Boolean) -> Unit,
    val openMix: (MusicMix) -> Unit,
    val startArtistStation: (Item, () -> List<Item>) -> Unit,
    val refresh: () -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
    val setVisible: (Boolean) -> Unit = {},
)

class HomeViewModel
internal constructor(
    val state: StateFlow<HomeState>,
    private val actions: HomeActions,
) : FeatureViewModel<HomeIntent>() {

    override fun accept(intent: HomeIntent) {
        when (intent) {
            is HomeIntent.OpenItem -> actions.openItem(intent.item, intent.rememberSearch)
            is HomeIntent.OpenMix -> actions.openMix(intent.mix)
            HomeIntent.Refresh -> actions.refresh()
            is HomeIntent.SetVisible -> actions.setVisible(intent.visible)
        }
    }

    internal fun startArtistStation(cluster: HomeArtistDiscovery) {
        val catalog = state.value
        actions.startArtistStation(cluster.artist) {
            artistDiscoveryStation(cluster, catalog.artists, catalog.songs + catalog.recentlyPlayed)
        }
    }

    fun loadArtwork(item: Item, width: Int, offlineOnly: Boolean) =
        actions.loadArtwork(item, width, offlineOnly)

}
