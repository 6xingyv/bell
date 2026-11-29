// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.credits

import com.mocharealm.bell.domain.model.CreditDocument
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.usecase.LoadCredits
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch

data class CreditsContentState(
    val item: Item? = null,
    val document: CreditDocument? = null,
    val loading: Boolean = false,
)

data class CreditsState(
    val item: Item?,
    val document: CreditDocument?,
    val loading: Boolean,
    val currentId: String?,
    val paused: Boolean,
    val artwork: MusicArtworkState = MusicArtworkState(sessionAvailable = false),
)

sealed interface CreditsIntent {
    data object Close : CreditsIntent

    data object Play : CreditsIntent

    data object Lyrics : CreditsIntent
}

internal data class CreditsActions(
    val play: (Item) -> Unit,
    val toggle: () -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
    val currentItemId: () -> String? = { null },
)

class CreditsViewModel
internal constructor(
    private val sessions: ActiveSessionRepository,
    private val loadCredits: LoadCredits,
    private val actions: CreditsActions,
) : FeatureViewModel<CreditsIntent>() {
    private val mutable = MutableStateFlow(CreditsContentState())
    val content: StateFlow<CreditsContentState> = mutable.asStateFlow()
    private var request: Job? = null
    private var requestId = 0L

    init {
        scope.launch {
            var lastSession = sessions.current.value
            sessions.current.collect { session ->
                if (lastSession != session) {
                    lastSession = session
                    requestId++
                    request?.cancel()
                    mutable.value = CreditsContentState()
                }
            }
        }
    }

    fun open(item: Item) {
        val session = sessions.current.value ?: return
        val id = ++requestId
        request?.cancel()
        mutable.value = CreditsContentState(item = item, loading = true)
        request = scope.launch {
            try {
                val details = loadCredits(session, item)
                if (id == requestId && sessions.current.value == session)
                    mutable.value = CreditsContentState(details.item, details.document)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                if (id == requestId && sessions.current.value == session)
                    mutable.value = CreditsContentState(item = item)
            }
        }
    }

    fun dismiss() {
        requestId++
        request?.cancel()
        mutable.value = CreditsContentState()
    }

    override fun accept(intent: CreditsIntent) {
        if (intent == CreditsIntent.Close) {
            dismiss()
            return
        }
        val current = content.value
        val item = current.item ?: return
        when (intent) {
            CreditsIntent.Close -> Unit
            CreditsIntent.Play ->
                if (actions.currentItemId() == item.id) actions.toggle() else actions.play(item)
            CreditsIntent.Lyrics -> if (actions.currentItemId() != item.id) actions.play(item)
        }
    }

    fun loadArtwork(item: Item, width: Int, offlineOnly: Boolean) =
        actions.loadArtwork(item, width, offlineOnly)
}
