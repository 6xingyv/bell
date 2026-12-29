// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.library

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LibraryPreferenceKey
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.MusicMix
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.UserPolicy
import com.mocharealm.bell.domain.repository.LibraryPreferencesRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.SavedLibrary
import com.mocharealm.bell.domain.time.monotonicMillis
import com.mocharealm.bell.domain.usecase.LoadMusicLibrary
import com.mocharealm.bell.domain.usecase.MusicLibrarySnapshot
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import com.mocharealm.bell.ui.screen.home.HomeDiscoverySnapshot
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class LibraryFeatureState(
    val albums: List<Item> = emptyList(),
    val songs: List<Item> = emptyList(),
    val playlists: List<Item> = emptyList(),
    val artists: List<Item> = emptyList(),
    val artistDescending: Boolean = false,
    val recommendations: List<Item> = emptyList(),
    val recentlyPlayed: List<Item> = emptyList(),
    val mixes: List<MusicMix> = emptyList(),
    val latest: List<Item> = emptyList(),
    val genres: List<Item> = emptyList(),
    val policy: UserPolicy = UserPolicy(),
    val userImageTag: String? = null,
    val loading: Boolean = false,
    val error: MusicError? = null,
    val refreshingHome: Boolean = false,
    val homeDiscovery: HomeDiscoverySnapshot? = null,
)

/** Owns catalog and home-feed output produced by LoadMusicLibrary. */
class LibraryViewModel
internal constructor(
    private val loadMusicLibrary: LoadMusicLibrary,
    private val media: LocalMediaLibrary,
    private val activeSession: StateFlow<Session?>,
    private val preferencesRepository: LibraryPreferencesRepository,
    private val mapError: (Exception) -> MusicError,
    private val catalogStarted: StateFlow<Boolean> = MutableStateFlow(true),
) : FeatureViewModel<Nothing>(), FavoriteLibraryPort {
    private val mutableState = MutableStateFlow(LibraryFeatureState())
    val state = mutableState.asStateFlow()
    private val preferencesMutable = MutableStateFlow(LibraryPreferencesUiState())
    internal val preferencesState: StateFlow<LibraryPreferencesUiState> =
        preferencesMutable.asStateFlow()
    private val preferencesMutex = Mutex()
    private val libraryLoadMutex = Mutex()
    private var lastLibraryLoad = 0L
    private var hasLoadedRecommendations = false
    private var reloadJob: Job? = null
    private var reloadDirty = false
    private var serverDirty = false
    private var catalogVisible = false
    private var refreshJob: Job? = null

    init {
        scope.launch {
            catalogStarted.collect { if (it && catalogVisible && serverDirty) scheduleReload() }
        }
    }

    override fun accept(intent: Nothing) = when (intent) {}

    suspend fun load(
        session: Session,
        refreshRecommendations: Boolean = false,
    ): MusicLibrarySnapshot = libraryLoadMutex.withLock {
        mutableState.update { it.copy(loading = true, error = null) }
        try {
            val refreshHomeFeed = refreshRecommendations || !hasLoadedRecommendations
            val library =
                loadMusicLibrary.load(
                    session,
                    previousRecommendations = mutableState.value.recommendations,
                    refreshRecommendations = refreshHomeFeed,
                )
            if (activeSession.value != session) return library
            hasLoadedRecommendations = true
            mutableState.update {
                it.copy(
                    albums = library.albums,
                    songs = library.songs,
                    playlists = library.playlists,
                    artists = library.artists,
                    policy = library.profile.policy,
                    userImageTag = library.profile.imageTag,
                    latest = library.latest,
                    recentlyPlayed = library.recentlyPlayed,
                    recommendations =
                        if (refreshHomeFeed) library.recommendations else it.recommendations,
                    genres = library.genres,
                    // Playback updates the recent shelf independently. Keep the recommendation
                    // inputs from the same load as the ordered recommendation row.
                    homeDiscovery = if (refreshHomeFeed) {
                        HomeDiscoverySnapshot(
                            albums = library.albums,
                            artists = library.artists,
                            songs = library.songs,
                            genres = library.genres,
                            recentlyPlayed = library.recentlyPlayed,
                        )
                    } else it.homeDiscovery,
                )
            }
            preferencesMutable.update {
                if (activeSession.value == session)
                    it.copy(
                        pins = library.pins,
                        pinSession = session,
                        sections = library.librarySections ?: it.sections,
                        searchHistory = library.searchHistory,
                    )
                else it
            }
            if (refreshHomeFeed) {
                val mixes = loadMusicLibrary.mixes(session, library.mixSeeds)
                if (activeSession.value == session) mutableState.update { it.copy(mixes = mixes) }
            }
            lastLibraryLoad = monotonicMillis()
            library
        } catch (error: Exception) {
            if (error is CancellationException) throw error
            if (activeSession.value == session)
                mutableState.update { it.copy(error = mapError(error)) }
            throw error
        } finally {
            mutableState.update { it.copy(loading = false) }
        }
    }

    fun setHomeVisible(visible: Boolean) = setCatalogVisible(visible)

    fun setCatalogVisible(visible: Boolean) {
        if (catalogVisible == visible) return
        catalogVisible = visible
        if (visible) {
            if (serverDirty) scheduleReload()
            else requestReload(force = false)
        }
    }

    fun requestReload(force: Boolean = false) {
        if (
            activeSession.value == null ||
                (!force && lastLibraryLoad > 0 && monotonicMillis() - lastLibraryLoad < 15_000)
        )
            return
        reloadDirty = true
        scheduleReload()
    }

    private fun scheduleReload() {
        if (reloadJob?.isActive == true) return
        reloadJob = scope.launch {
            while (reloadDirty || (catalogStarted.value && catalogVisible && serverDirty)) {
                val window = if (reloadDirty) 15_000L else 60_000L
                val wait = if (lastLibraryLoad == 0L) 750L
                    else (lastLibraryLoad + window - monotonicMillis()).coerceAtLeast(750)
                delay(wait)
                if (!reloadDirty && (!catalogStarted.value || !catalogVisible)) break
                val session = activeSession.value ?: break
                reloadDirty = false
                serverDirty = false
                try {
                    load(session)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // The next event or an explicit refresh can retry without a network loop.
                }
            }
        }
    }

    fun onLibraryChanged(libraryWide: Boolean) {
        // Keep broad invalidation until a catalog surface comes into view.
        if (libraryWide || catalogVisible) serverDirty = true
        if (serverDirty && catalogStarted.value && catalogVisible) scheduleReload()
    }

    fun refreshHomeNow() {
        val session = activeSession.value ?: return
        if (state.value.refreshingHome) return
        setHomeRefreshing(true)
        clearError()
        scope.launch {
            try {
                load(session, refreshRecommendations = true)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // load() has already published the mapped error to this feature state.
            } finally {
                if (activeSession.value == session) setHomeRefreshing(false)
            }
        }
    }

    fun refresh(forceMetadata: Boolean = true) {
        val session = activeSession.value ?: return
        refreshJob?.cancel()
        refreshJob = scope.launch {
            try {
                load(session)
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // load() has already published the mapped error to this feature state.
            }
            if (activeSession.value == session) {
                try {
                    if (!forceMetadata && media.schedulesMetadataInBackground)
                        media.resumeDownloads(session)
                    else
                        media.refresh(session, forceMetadata)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // Metadata refresh is best effort; catalog state remains available.
                }
            }
        }
    }

    fun setHomeRefreshing(refreshing: Boolean) = mutableState.update {
        it.copy(refreshingHome = refreshing)
    }

    fun clearError() = mutableState.update { it.copy(error = null) }

    fun reportError(error: Exception) = setError(mapError(error))

    fun clearForAccountChange() {
        reloadJob?.cancel()
        reloadJob = null
        refreshJob?.cancel()
        refreshJob = null
        reloadDirty = false
        serverDirty = false
        lastLibraryLoad = 0L
        hasLoadedRecommendations = false
        mutableState.value = LibraryFeatureState()
        preferencesMutable.value = LibraryPreferencesUiState()
    }

    fun restorePreferences(session: Session, library: MusicLibrarySnapshot) {
        preferencesMutable.update {
            if (activeSession.value == session)
                it.copy(
                    pins = library.pins,
                    pinSession = session,
                    sections = library.librarySections ?: it.sections,
                    searchHistory = library.searchHistory,
                )
            else it
        }
    }

    fun restorePins(session: Session, library: SavedLibrary) {
        preferencesMutable.update {
            if (activeSession.value == session) it.copy(pins = library.pins, pinSession = session)
            else it
        }
    }

    fun applyRecovery(session: Session, library: SavedLibrary?) {
        if (activeSession.value != session || library == null) return
        restore(library)
        restorePins(session, library)
    }

    fun setLibrarySections(sections: List<String>) = launchPreferenceOperation {
        updateLibrarySections(sections)
    }

    private suspend fun updateLibrarySections(sections: List<String>) = preferencesMutex.withLock {
        val before = preferencesState.value
        val session = activeSession.value ?: return@withLock
        if (sections == before.sections) return@withLock
        preferencesMutable.update {
            if (activeSession.value == session) it.copy(sections = sections) else it
        }
        try {
            preferencesRepository.savePreferences(
                session,
                LibraryPreferenceKey.LibrarySections,
                sections,
            )
        } catch (error: Exception) {
            preferencesMutable.update {
                if (activeSession.value == session && it.sections == sections)
                    it.copy(sections = before.sections)
                else it
            }
            throw error
        }
    }

    fun editPins(order: List<String>, removed: Set<String>) = launchPreferenceOperation {
        updatePins(order, removed)
    }

    private suspend fun updatePins(order: List<String>, removed: Set<String>) =
        preferencesMutex.withLock {
            val before = preferencesState.value
            val session = activeSession.value ?: return@withLock
            val byId = before.pins.filterNot { it.id in removed }.associateBy { it.id }
            val pins = (order + byId.keys).distinct().mapNotNull(byId::get)
            if (pins == before.pins) return@withLock
            preferencesMutable.update {
                if (activeSession.value == session) it.copy(pins = pins, pinSession = session)
                else it
            }
            try {
                saveItems(session, LibraryPreferenceKey.Pins, pins)
            } catch (error: Exception) {
                preferencesMutable.update {
                    if (activeSession.value == session && it.pins == pins)
                        it.copy(pins = before.pins)
                    else it
                }
                throw error
            }
        }

    fun pin(item: Item) = launchPreferenceOperation { togglePin(item) }

    private suspend fun togglePin(item: Item) = preferencesMutex.withLock {
        val session = activeSession.value ?: return@withLock
        val current = preferencesState.value.pins
        val pins =
            if (current.any { it.id == item.id }) current.filterNot { it.id == item.id }
            else current + item
        saveItems(session, LibraryPreferenceKey.Pins, pins)
        preferencesMutable.update {
            if (activeSession.value == session) it.copy(pins = pins, pinSession = session) else it
        }
    }

    override fun updatePreferenceItems(item: Item, favorite: Boolean) =
        preferencesMutable.update { current ->
            fun List<Item>.updated() = map {
                if (it.id == item.id) it.copy(userData = it.userData.copy(favorite = favorite))
                else it
            }
            current.copy(
                pins = current.pins.updated(),
                searchHistory = current.searchHistory.updated(),
            )
        }

    fun rememberSearch(item: Item) = launchPreferenceOperation { recordSearch(item) }

    private suspend fun recordSearch(item: Item) = preferencesMutex.withLock {
        val session = activeSession.value ?: return@withLock
        val history =
            (listOf(item) + preferencesState.value.searchHistory.filterNot { it.id == item.id })
                .take(20)
        saveItems(session, LibraryPreferenceKey.SearchHistory, history)
        preferencesMutable.update {
            if (activeSession.value == session) it.copy(searchHistory = history) else it
        }
    }

    fun clearSearchHistory() = launchPreferenceOperation { clearSearchHistoryNow() }

    fun suggestLess(item: Item) = launchPreferenceOperation {
        activeSession.value?.let { session ->
            preferencesRepository.suggestLess(session, item.id)
            if (activeSession.value == session) removeRecommendation(item.id)
        }
    }

    private suspend fun clearSearchHistoryNow() = preferencesMutex.withLock {
        val session = activeSession.value ?: return@withLock
        saveItems(session, LibraryPreferenceKey.SearchHistory, emptyList())
        preferencesMutable.update {
            if (activeSession.value == session) it.copy(searchHistory = emptyList()) else it
        }
    }

    fun removePin(id: String) = launchPreferenceOperation { removePinNow(id) }

    private suspend fun removePinNow(id: String) = preferencesMutex.withLock {
        val session = activeSession.value ?: return@withLock
        val pins = preferencesState.value.pins.filterNot { it.id == id }
        saveItems(session, LibraryPreferenceKey.Pins, pins)
        preferencesMutable.update {
            if (activeSession.value == session) it.copy(pins = pins, pinSession = session) else it
        }
    }

    internal suspend fun removePinAwait(id: String) = removePinNow(id)

    private suspend fun saveItems(session: Session, key: LibraryPreferenceKey, items: List<Item>) =
        preferencesRepository.savePreferences(session, key, items.map { it.id })

    private fun launchPreferenceOperation(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                setError(mapError(error))
            }
        }
    }

    override fun setError(error: MusicError?) = mutableState.update { it.copy(error = error) }

    fun setLoading(loading: Boolean) = mutableState.update { it.copy(loading = loading) }

    fun setMixes(mixes: List<MusicMix>) = mutableState.update { it.copy(mixes = mixes) }

    fun setArtistSort(descending: Boolean) = mutableState.update {
        it.copy(artistDescending = descending)
    }

    override fun updateCatalogFavorite(id: String, favorite: Boolean) =
        mutableState.update { state ->
            fun List<Item>.updated() = map { item ->
                if (item.id == id) item.copy(userData = item.userData.copy(favorite = favorite))
                else item
            }
            state.copy(
                albums = state.albums.updated(),
                songs = state.songs.updated(),
                playlists = state.playlists.updated(),
                artists = state.artists.updated(),
            )
        }

    fun removeRecommendation(id: String) = mutableState.update {
        it.copy(recommendations = it.recommendations.filterNot { item -> item.id == id })
    }

    internal fun tracksForPin(item: Item): List<Item> =
        when {
            item.id.startsWith("jellify-album:") ->
                state.value.songs.filter { it.album == item.name }
            item.id.startsWith("jellify-mix:") ->
                state.value.mixes
                    .firstOrNull { it.seed.id == item.id.removePrefix("jellify-mix:") }
                    ?.tracks
                    .orEmpty()
            else -> emptyList()
        }

    fun recordRecentlyPlayed(item: Item) = mutableState.update {
        it.copy(
            recentlyPlayed =
                (listOf(item) + it.recentlyPlayed.filterNot { old -> old.id == item.id }).take(20)
        )
    }

    override fun updateHomeItems(id: String, favorite: Boolean) = mutableState.update { state ->
        fun List<Item>.updated() = map { item ->
            if (item.id == id) item.copy(userData = item.userData.copy(favorite = favorite))
            else item
        }
        state.copy(
            latest = state.latest.updated(),
            recentlyPlayed = state.recentlyPlayed.updated(),
            recommendations = state.recommendations.updated(),
        )
    }

    fun restore(library: SavedLibrary) = mutableState.update {
        it.copy(
            albums = library.albums,
            songs = library.songs,
            playlists = library.playlists,
            artists = library.artists,
            latest = library.latest,
        )
    }
}
