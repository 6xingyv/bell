// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.library

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.UserDataRepository
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

interface FavoriteLibraryPort {
    fun updateCatalogFavorite(id: String, favorite: Boolean)

    fun updateHomeItems(id: String, favorite: Boolean)

    fun updatePreferenceItems(item: Item, favorite: Boolean)

    fun setError(error: MusicError?)
}

interface FavoriteDetailPort {
    val activeAlbum: Item?

    fun invalidateCache()

    fun updateTracks(id: String, favorite: Boolean)

    fun updateAlbum(album: Item)
}

/** Applies one favorite write to the repository and its feature-owned projections. */
class FavoriteViewModel
internal constructor(
    private val repository: UserDataRepository,
    private val activeSession: StateFlow<Session?>,
    private val library: FavoriteLibraryPort,
    private val details: FavoriteDetailPort,
    private val updatePlaybackQueue: (String, Boolean) -> Unit,
    private val mapError: (Exception) -> MusicError,
) : FeatureViewModel<Nothing>() {
    override fun accept(intent: Nothing) = when (intent) {}

    fun favorite(item: Item): Job = scope.launch {
        details.invalidateCache()
        val session = activeSession.value ?: return@launch
        val favorite = !item.userData.favorite
        try {
            repository.favorite(session, item, favorite)
            if (activeSession.value != session) return@launch
            updatePlaybackQueue(item.id, favorite)
            library.updateCatalogFavorite(item.id, favorite)
            details.updateTracks(item.id, favorite)
            details.activeAlbum
                ?.takeIf { it.id == item.id }
                ?.let {
                    details.updateAlbum(it.copy(userData = it.userData.copy(favorite = favorite)))
                }
            library.updateHomeItems(item.id, favorite)
            library.updatePreferenceItems(item, favorite)
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            library.setError(mapError(error))
        }
    }
}
