// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.library

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.musicRequire
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

/** Loads a radio mix and starts it only if the account that requested it is still active. */
class StationPlaybackViewModel
internal constructor(
    private val catalog: CatalogRepository,
    private val activeSession: StateFlow<Session?>,
    private val play: (List<Item>, Item) -> Unit,
    private val onError: (Exception) -> Unit,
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

    fun start(item: Item) {
        val session = activeSession.value ?: return
        val expectedIdentity = identity(session)
        stationJob?.cancel()
        stationJob = scope.launch {
            try {
                val tracks = catalog.mix(session, item.id)
                musicRequire(tracks.isNotEmpty(), MusicErrorKind.EmptyStation)
                if (identity(activeSession.value) == expectedIdentity) play(tracks.distinctBy { it.id }, item)
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                if (identity(activeSession.value) == expectedIdentity) onError(error)
            }
        }
    }
}
