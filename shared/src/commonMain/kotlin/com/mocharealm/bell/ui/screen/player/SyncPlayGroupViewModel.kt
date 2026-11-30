// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player

import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.playback.SyncPlayPlaybackCoordinator
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.launch

/** Owns the player feature's SyncPlay group actions. */
class SyncPlayGroupViewModel
internal constructor(
    private val coordinator: SyncPlayPlaybackCoordinator,
    private val queue: PlaybackQueueController,
    private val playbackSession: PlaybackSessionController,
    private val runtime: PlaybackRuntimeController,
    private val onError: (Exception) -> Unit,
    private val prepareOutput: suspend () -> Unit,
) : FeatureViewModel<Nothing>() {
    override fun accept(intent: Nothing) = when (intent) {}

    fun refreshGroups() = launchAction { coordinator.refreshGroups() }

    fun create(name: String) = launchAction {
        prepareOutput()
        val current = queue.state.value
        playbackSession.seedListeningQueue(current.items)
        coordinator.create(name)
        if (current.items.isNotEmpty()) {
            coordinator.request(
                SyncPlayRequest(
                    action = SyncPlayAction.SetNewQueue,
                    queueItemIds = current.items.map { it.id },
                    index = current.currentIndex.coerceAtLeast(0),
                    positionMs = runtime.playback.value.positionMs,
                )
            )
        }
    }

    fun join(id: String) = launchAction {
        prepareOutput()
        coordinator.join(id)
    }

    fun leave() = launchAction { coordinator.leave() }

    private fun launchAction(block: suspend () -> Unit) = scope.launch {
        try {
            block()
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            onError(error)
        }
    }
}
