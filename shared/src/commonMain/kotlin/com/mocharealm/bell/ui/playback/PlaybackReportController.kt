// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.PlaybackRepository
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** Reports playback progress and updates the library's recently-played feed. */
class PlaybackReportController
internal constructor(
    private val scope: CoroutineScope,
    private val sessions: ActiveSessionRepository,
    private val playbackRepository: PlaybackRepository,
    private val queue: PlaybackQueueController,
    private val runtime: PlaybackRuntimeController,
    private val library: LibraryViewModel,
) {
    fun report(event: String) {
        val session = sessions.current.value ?: return
        val currentQueue = queue.state.value
        val item: Item = currentQueue.items.getOrNull(currentQueue.currentIndex) ?: return
        val audio = runtime.playback.value
        if (event.isEmpty()) {
            library.state.value.albums
                .firstOrNull { it.id == item.albumId }
                ?.let {
                    library.recordRecentlyPlayed(it)
                }
        }
        scope.launch {
            try {
                playbackRepository.report(
                    session,
                    event,
                    item,
                    audio.positionMs,
                    audio.paused,
                )
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Playback reporting is best effort and must not interrupt audio.
            }
        }
    }
}
