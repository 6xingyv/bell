// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.LyricsRepository
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch

/** Loads optional lyrics and applies a result only to the playback occurrence that requested it. */
class PlaybackLyricsController(
    private val scope: CoroutineScope,
    private val media: LocalMediaLibrary,
    private val repository: LyricsRepository,
    private val sessions: ActiveSessionRepository,
    private val queue: PlaybackQueueController,
    private val revision: () -> Long,
    private val apply: (LyricDocument) -> Unit,
    private val foreground: StateFlow<Boolean> = MutableStateFlow(true),
) {
    private var job: Job? = null

    suspend fun load(session: Session, item: Item, offlineOnly: Boolean = false): LyricDocument {
        val cached = media.lyrics(session, item.id)
        if (offlineOnly) return cached ?: LyricDocument()
        return cached?.takeIf { it.hasLyrics() } ?: repository.lyrics(session, item.id)
    }

    @OptIn(ExperimentalCoroutinesApi::class)
    fun fetch(session: Session, item: Item, expectedRevision: Long) {
        job?.cancel()
        job = scope.launch {
            try {
                // Keep foreground warm-up even if the player is still collapsed. A new
                // background track records its request, but cannot fetch until visible.
                val entry = queue.state.value.let { it.keys.getOrNull(it.currentIndex) }
                val lyrics = foreground.transformLatest { started ->
                    if (started && sessions.current.value == session)
                        emit(load(session, item))
                }.first()
                val currentQueue = queue.state.value
                if (
                    sessions.current.value == session &&
                        currentQueue.items.getOrNull(currentQueue.currentIndex)?.id == item.id &&
                        (revision() == expectedRevision ||
                            (entry != null && currentQueue.keys.getOrNull(currentQueue.currentIndex) == entry))
                ) {
                    apply(lyrics)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Lyrics are optional; a fetch failure must not affect audio playback.
            }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
    }

    fun isLoading(): Boolean = job?.isActive == true

    private fun LyricDocument?.hasLyrics(): Boolean =
        this != null && (legacy.isNotEmpty() || tracks.any { it.lines.isNotEmpty() })
}
