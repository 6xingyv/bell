// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.search

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicMix
import com.mocharealm.bell.domain.model.SearchScope
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.SearchRepository
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

data class SearchState(
    val query: String = "",
    val results: List<Item> = emptyList(),
    val searchHistory: List<Item> = emptyList(),
    val genres: List<Item> = emptyList(),
    val searchScope: SearchScope = SearchScope.Library,
    val searching: Boolean = false,
    val sessionAvailable: Boolean = false,
    val sessionRevision: Long = 0,
    val library: SearchLibraryState = SearchLibraryState(),
)

data class SearchLibraryState(
    val albums: List<Item> = emptyList(),
    val songs: List<Item> = emptyList(),
    val mixes: List<MusicMix> = emptyList(),
    val downloaded: Set<String> = emptySet(),
    val mediaRevision: Int = 0,
)

sealed interface SearchIntent {
    data class Search(val query: String) : SearchIntent

    data class SetScope(val scope: SearchScope) : SearchIntent

    data object ClearSearchHistory : SearchIntent

    data object RefreshHome : SearchIntent

    data class OpenItem(val item: Item, val rememberSearch: Boolean = false) : SearchIntent

    data class Favorite(val item: Item) : SearchIntent

    data class Enqueue(val item: Item) : SearchIntent
}

internal data class SearchActions(
    val clearHistory: () -> Unit,
    val openItem: (Item, Boolean) -> Unit,
    val favorite: (Item) -> Job,
    val enqueue: (Item) -> Unit,
    val reportError: (Exception) -> Unit,
    val refreshHome: () -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
    val loadAlbumTracks: suspend (Session, String) -> List<Item> = { _, _ -> emptyList() },
)

class SearchViewModel
internal constructor(
    private val searchRepository: SearchRepository,
    private val session: StateFlow<Session?>,
    searchHistory: StateFlow<List<Item>>,
    genres: StateFlow<List<Item>>,
    library: StateFlow<SearchLibraryState>,
    private val actions: SearchActions,
) : FeatureViewModel<SearchIntent>() {
    private val mutable = MutableStateFlow(SearchState())
    private var searchJob: Job? = null
    private var requestId = 0L

    val state: StateFlow<SearchState> =
        combine(mutable, searchHistory, genres, library) { search, history, genres, library ->
                search.copy(searchHistory = history, genres = genres, library = library)
            }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                mutable.value.copy(
                    searchHistory = searchHistory.value,
                    genres = genres.value,
                    library = library.value,
                ),
            )

    init {
        var sessionRevision = 0L
        scope.launch {
            session.collect { value ->
                mutable.value =
                    mutable.value.copy(
                        sessionAvailable = value != null,
                        sessionRevision = ++sessionRevision,
                    )
                runSearch(mutable.value.query, value)
            }
        }
    }

    override fun accept(intent: SearchIntent) {
        when (intent) {
            is SearchIntent.Search -> search(intent.query)
            is SearchIntent.SetScope -> setSearchScope(intent.scope)
            SearchIntent.ClearSearchHistory -> actions.clearHistory()
            SearchIntent.RefreshHome -> actions.refreshHome()
            is SearchIntent.OpenItem -> actions.openItem(intent.item, intent.rememberSearch)
            is SearchIntent.Favorite ->
                actions.favorite(intent.item).invokeOnCompletion {
                    mutable.value.query.takeIf(String::isNotBlank)?.let(::search)
                }
            is SearchIntent.Enqueue -> actions.enqueue(intent.item)
        }
    }

    fun search(query: String) = runSearch(query, session.value)

    fun loadArtwork(item: Item, width: Int, offlineOnly: Boolean) =
        actions.loadArtwork(item, width, offlineOnly)

    internal suspend fun loadAlbumTracks(albumId: String): List<Item> {
        val activeSession = session.value ?: return emptyList()
        return try {
            actions.loadAlbumTracks(activeSession, albumId).takeIf { session.value == activeSession }
                .orEmpty()
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            emptyList()
        }
    }

    fun setSearchScope(value: SearchScope) {
        mutable.value = mutable.value.copy(searchScope = value)
        runSearch(mutable.value.query, session.value)
    }

    private fun runSearch(query: String, activeSession: Session?) {
        val generation = ++requestId
        val searchScope = mutable.value.searchScope
        mutable.value =
            mutable.value.copy(
                query = query,
                results = emptyList(),
                searching = query.isNotBlank() && activeSession != null,
            )
        searchJob?.cancel()
        if (query.isBlank() || activeSession == null) return

        searchJob = scope.launch {
            delay(300)
            try {
                val results =
                    searchRepository.search(
                        activeSession,
                        query,
                        searchScope == SearchScope.Favorites,
                    )
                if (
                    generation == requestId &&
                        session.value == activeSession &&
                        mutable.value.query == query &&
                        mutable.value.searchScope == searchScope
                )
                    mutable.value = mutable.value.copy(results = results, searching = false)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (generation == requestId && session.value == activeSession) {
                    mutable.value = mutable.value.copy(searching = false)
                    actions.reportError(e)
                }
            }
        }
    }
}
