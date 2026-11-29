// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.CreditDocument
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.NoLocalMediaLibrary
import com.mocharealm.bell.domain.usecase.LoadCredits
import com.mocharealm.bell.ui.screen.credits.CreditsActions
import com.mocharealm.bell.ui.screen.credits.CreditsViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class CreditsViewModelTest {
    private class Sessions(initial: Session?) : ActiveSessionRepository {
        private val mutable = MutableStateFlow(initial)

        override val current = mutable.asStateFlow()

        override fun setCurrent(session: Session?) {
            mutable.value = session
        }
    }

    private class Catalog(
        private val item: Item,
        private val document: CreditDocument,
    ) : CatalogRepository {
        override suspend fun credits(session: Session, id: String) = document

        override suspend fun items(
            session: Session,
            type: String,
            parent: String?,
            search: String?,
            favorites: Boolean,
        ) = emptyList<Item>()

        override suspend fun query(
            session: Session,
            type: String,
            sort: String,
            descending: Boolean,
            limit: Int,
            extra: Map<String, String>,
        ) = emptyList<Item>()

        override suspend fun recommendations(session: Session) = emptyList<Item>()

        override suspend fun genres(session: Session) = emptyList<Item>()

        override suspend fun mix(session: Session, seed: String) = emptyList<Item>()

        override suspend fun byIds(session: Session, ids: List<String>) = emptyList<Item>()

        override suspend fun item(session: Session, id: String) = item

        override suspend fun artists(session: Session) = emptyList<Item>()

        override fun image(session: Session, item: Item, width: Int) = ""
    }

    @Test
    fun creditsViewModelLoadsItsOwnStateAndClearsItWhenTheAccountChanges() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val session = Session("https://music.example", "token", User("user"), "device")
        val replacement = Session("https://music.example", "next", User("next"), "device")
        val item = Item("track", "Track")
        val document = CreditDocument(songId = item.id)
        val sessions = Sessions(session)
        val viewModel =
            CreditsViewModel(
                sessions,
                LoadCredits(Catalog(item, document), NoLocalMediaLibrary),
                CreditsActions(play = {}, toggle = {}, loadArtwork = { _, _, _ -> null }),
            )
        try {
            viewModel.open(item)
            advanceUntilIdle()

            assertEquals(item, viewModel.content.value.item)
            assertEquals(document, viewModel.content.value.document)
            assertEquals(false, viewModel.content.value.loading)

            sessions.setCurrent(replacement)
            advanceUntilIdle()
            assertNull(viewModel.content.value.item)
        } finally {
            viewModel.close()
            Dispatchers.resetMain()
        }
    }
}
