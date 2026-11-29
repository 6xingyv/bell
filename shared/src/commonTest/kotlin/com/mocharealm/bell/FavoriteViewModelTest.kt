// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.repository.UserDataRepository
import com.mocharealm.bell.ui.screen.library.FavoriteDetailPort
import com.mocharealm.bell.ui.screen.library.FavoriteLibraryPort
import com.mocharealm.bell.ui.screen.library.FavoriteViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

class FavoriteViewModelTest {
    @Test
    fun successfulFavoriteWritePublishesNewValueToAllFeatureProjections() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = Session("server", "token", User("user"), "device")
        val activeSession = MutableStateFlow<Session?>(session)
        val repository = RecordingUserDataRepository()
        val library = RecordingFavoriteLibrary()
        val details = RecordingFavoriteDetails()
        var playbackFavorite: Boolean? = null
        val viewModel =
            FavoriteViewModel(
                repository,
                activeSession,
                library,
                details,
                { _, favorite -> playbackFavorite = favorite },
                { _ -> MusicError(MusicErrorKind.Connection) },
            )
        try {
            viewModel.favorite(
                Item(id = "song", userData = com.mocharealm.bell.domain.model.UserData())
            )
            advanceUntilIdle()

            assertEquals(true, repository.favoriteValue)
            assertEquals(true, library.catalogFavorite)
            assertEquals(true, library.homeFavorite)
            assertEquals(true, library.preferenceFavorite)
            assertEquals(true, playbackFavorite)
        } finally {
            viewModel.close()
            Dispatchers.resetMain()
        }
    }

    private class RecordingUserDataRepository : UserDataRepository {
        var favoriteValue: Boolean? = null

        override suspend fun favorite(session: Session, item: Item, value: Boolean) {
            favoriteValue = value
        }
    }

    private class RecordingFavoriteLibrary : FavoriteLibraryPort {
        var catalogFavorite: Boolean? = null
        var homeFavorite: Boolean? = null
        var preferenceFavorite: Boolean? = null

        override fun updateCatalogFavorite(id: String, favorite: Boolean) {
            catalogFavorite = favorite
        }

        override fun updateHomeItems(id: String, favorite: Boolean) {
            homeFavorite = favorite
        }

        override fun updatePreferenceItems(item: Item, favorite: Boolean) {
            preferenceFavorite = favorite
        }

        override fun setError(error: MusicError?) = Unit
    }

    private class RecordingFavoriteDetails : FavoriteDetailPort {
        override val activeAlbum: Item? = null

        override fun invalidateCache() = Unit

        override fun updateTracks(id: String, favorite: Boolean) = Unit

        override fun updateAlbum(album: Item) = Unit
    }
}
