// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.PlaybackRepository
import com.mocharealm.bell.ui.composables.DeviceVolume
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Reports playback progress and updates the library's recently-played feed. */
class PlaybackReportController
internal constructor(
    private val scope: CoroutineScope,
    private val sessions: ActiveSessionRepository,
    private val playbackRepository: PlaybackRepository,
    private val queue: PlaybackQueueController,
    private val runtime: PlaybackRuntimeController,
    private val library: LibraryViewModel,
    private val deviceVolume: DeviceVolume?,
    private val handoffId: () -> String?,
    private val listening: () -> ListeningState,
) {
    private var lastReportedVolume: Int? = null
    private val reportOrder = Mutex()

    init {
        if (deviceVolume != null)
            scope.launch {
                queue.state
                    .map { it.items.getOrNull(it.currentIndex)?.id }
                    .distinctUntilChanged()
                    .collectLatest { trackId ->
                        if (trackId == null) return@collectLatest
                        while (isActive) {
                            delay(750)
                            val level = (deviceVolume.read() * 100).roundToInt()
                            val audio = runtime.playback.value
                            if (
                                !audio.buffering &&
                                    audio.durationMs > 0L &&
                                    lastReportedVolume?.let { it != level } == true
                            )
                                report("/Progress")
                        }
                    }
            }
    }

    fun report(event: String) {
        val session = sessions.current.value ?: return
        val currentQueue = queue.state.value
        val item: Item = currentQueue.items.getOrNull(currentQueue.currentIndex) ?: return
        val audio = runtime.playback.value
        val volume = deviceVolume?.read()?.let { (it * 100).roundToInt() }
        lastReportedVolume = volume
        val group = listening().takeIf { it.active }
        val handoff = if (group == null) handoffId() else null
        val entries =
            if (event == "/Stopped") emptyList()
            else if (group != null) group.entries.map { PlaybackQueueEntry(it.itemId, it.id) }
            else
                currentQueue.items.mapIndexed { index, track ->
                    val key =
                        currentQueue.keys.getOrNull(index)?.let {
                            if (handoff == null) it.toString() else "$handoff/$it"
                        }
                    PlaybackQueueEntry(track.id, key)
                }
        if (event.isEmpty()) {
            library.state.value.albums
                .firstOrNull { it.id == item.albumId }
                ?.let {
                    library.recordRecentlyPlayed(it)
                }
        }
        scope.launch {
            try {
                reportOrder.withLock {
                    playbackRepository.report(
                        session,
                        event,
                        item,
                        audio.positionMs,
                        audio.paused,
                        entries,
                        entries
                            .getOrNull(currentQueue.currentIndex)
                            ?.takeIf {
                                it.id.normalizedPlaybackItemId() ==
                                    item.id.normalizedPlaybackItemId()
                            }
                            ?.entryId,
                        volume,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // Playback reporting is best effort and must not interrupt audio.
            }
        }
    }
}
