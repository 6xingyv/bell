// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.SearchScope
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.repository.SearchRepository
import com.mocharealm.bell.ui.screen.search.SearchActions
import com.mocharealm.bell.ui.screen.search.SearchLibraryState
import com.mocharealm.bell.ui.screen.search.SearchViewModel
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain

@OptIn(ExperimentalCoroutinesApi::class)
class SearchViewModelTest {
    @Test
    fun newerQueryAndSessionInvalidateOlderSearchResults() = runTest {
        Dispatchers.setMain(StandardTestDispatcher(testScheduler))
        val initialSession = session("first")
        val sessions = MutableStateFlow<Session?>(initialSession)
        val oldSearchStarted = CompletableDeferred<Unit>()
        val oldSearchCancelled = CompletableDeferred<Unit>()
        val repository =
            object : SearchRepository {
                override suspend fun search(
                    session: Session,
                    term: String,
                    favorites: Boolean,
                ): List<Item> {
                    if (term == "old") {
                        oldSearchStarted.complete(Unit)
                        try {
                            awaitCancellation()
                        } catch (e: CancellationException) {
                            oldSearchCancelled.complete(Unit)
                            throw e
                        }
                    }
                    return listOf(Item("$term:${session.token}"))
                }
            }
        val viewModel =
            SearchViewModel(
                repository,
                sessions,
                MutableStateFlow(emptyList()),
                MutableStateFlow(emptyList()),
                MutableStateFlow(SearchLibraryState()),
                SearchActions(
                    clearHistory = {},
                    openItem = { _, _ -> },
                    favorite = { Job() },
                    enqueue = {},
                    reportError = { throw it },
                    refreshHome = {},
                    loadArtwork = { _, _, _ -> null },
                ),
            )

        try {
            viewModel.search("old")
            advanceTimeBy(300)
            runCurrent()
            oldSearchStarted.await()

            viewModel.search("new")
            advanceTimeBy(300)
            runCurrent()
            assertEquals(listOf(Item("new:first")), viewModel.state.value.results)
            oldSearchCancelled.await()

            sessions.value = session("second")
            runCurrent()
            advanceTimeBy(300)
            runCurrent()
            assertEquals(listOf(Item("new:second")), viewModel.state.value.results)
            assertEquals(SearchScope.Library, viewModel.state.value.searchScope)
        } finally {
            viewModel.close()
            Dispatchers.resetMain()
        }
    }

    private fun session(token: String) =
        Session(
            server = "https://example.invalid",
            token = token,
            user = User(id = "user"),
            deviceId = "test",
        )
}
