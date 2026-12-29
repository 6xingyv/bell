// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.library

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.MusicErrorMapper
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.musicRequire
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Loads a radio mix and starts it only if the account that requested it is still active. */
class StationPlaybackViewModel
internal constructor(
    private val catalog: CatalogRepository,
    private val activeSession: StateFlow<Session?>,
    private val preparePlayback: (Item) -> (List<Item>) -> Unit,
    private val onError: (Exception) -> Unit,
    private val errorMapper: MusicErrorMapper,
) : FeatureViewModel<Nothing>() {
    private var stationJob: Job? = null

    private fun identity(session: Session?): Pair<String, String>? = session?.let {
        it.server to it.token
    }

    init {
        scope.launch {
            var previousIdentity: Pair<String, String>? = null
            activeSession.collect { session ->
                val currentIdentity = identity(session)
                if (currentIdentity != previousIdentity) stationJob?.cancel()
                previousIdentity = currentIdentity
            }
        }
    }

    override fun accept(intent: Nothing) = when (intent) {}

    fun start(item: Item) = start(item) { session -> catalog.mix(session, item.id) }

    internal fun startDiscoveryArtist(artist: Item, catalogFallback: () -> List<Item>) = start(artist) { session ->
        // Subsonic's existing generic path begins by resolving a song ID;
        // Plex's generic mix is based on genres, not this actual billed artist group.
        val native = when (session.protocol) {
            ServerProtocol.Jellyfin, ServerProtocol.Emby -> try {
                catalog.mix(session, artist.id).filter { it.type == "Audio" && it.id.isNotBlank() }
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (errorMapper.map(error).status !in listOf(404, 405, 501)) throw error
                emptyList()
            }
            ServerProtocol.Plex, ServerProtocol.Subsonic -> emptyList()
        }
        native.ifEmpty { withContext(Dispatchers.Default) { catalogFallback() } }
    }

    private fun start(item: Item, resolve: suspend (Session) -> List<Item>) {
        val session = activeSession.value ?: return
        val expectedIdentity = identity(session)
        val play = preparePlayback(item)
        stationJob?.cancel()
        stationJob = scope.launch {
            try {
                val tracks = resolve(session)
                musicRequire(tracks.isNotEmpty(), MusicErrorKind.EmptyStation)
                if (identity(activeSession.value) == expectedIdentity) play(tracks.distinctBy { it.id })
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (identity(activeSession.value) == expectedIdentity) onError(error)
            }
        }
    }
}
