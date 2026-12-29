// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.PlaybackRepository
import kotlin.math.roundToInt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** Reports playback progress and updates the library's recently-played feed. */
class PlaybackReportController(
    private val scope: CoroutineScope,
    private val sessions: ActiveSessionRepository,
    private val playbackRepository: PlaybackRepository,
    private val queue: PlaybackQueueController,
    private val runtime: PlaybackRuntimeController,
    private val onTrackStarted: (Item) -> Unit,
    private val deviceVolume: PlaybackVolume?,
    private val handoffId: () -> String?,
    private val listening: () -> ListeningState,
) {
    private val reportOrder = Mutex()
    private data class QueueSource(
        val owner: Session,
        val tracks: List<Item>,
        val keys: List<Long>,
        val groupEntries: List<com.mocharealm.bell.domain.model.ListeningEntry>?,
        val handoff: String?,
    )
    private data class Contents(
        val owner: Session,
        val itemId: String,
        val occurrence: Long?,
        val position: Long,
        val paused: Boolean,
        val entries: List<PlaybackQueueEntry>,
        val entryId: String?,
        val volume: Int?,
    )
    private var encodedSource: QueueSource? = null
    private var encodedEntries: List<PlaybackQueueEntry> = emptyList()
    private var lastProgress: Contents? = null
    private var lastStop: Contents? = null

    init {
        scope.launch {
            queue.state.collectLatest { changed ->
                val occurrence = changed.keys.getOrNull(changed.currentIndex) ?: return@collectLatest
                delay(250L)
                val audio = runtime.playback.value
                if (!audio.buffering && !audio.ended && !audio.failed &&
                    lastProgress?.let { it.owner == sessions.current.value && it.occurrence == occurrence } == true
                ) report("/Progress")
            }
        }
        if (deviceVolume != null)
            scope.launch {
                combine(queue.state, sessions.current) { current, owner ->
                    if (owner?.protocol == ServerProtocol.Jellyfin || owner?.protocol == ServerProtocol.Emby)
                        current.keys.getOrNull(current.currentIndex)
                    else null
                }.distinctUntilChanged().collectLatest { occurrence ->
                        if (occurrence == null) return@collectLatest
                        deviceVolume.changes.map { (it * 100).roundToInt() }.distinctUntilChanged()
                            .collect { level ->
                                val audio = runtime.playback.value
                                if (!audio.buffering && !audio.ended && !audio.failed && audio.durationMs > 0L &&
                                    lastProgress?.let { it.occurrence == occurrence && it.volume != level } == true
                                ) report("/Progress", level)
                            }
                    }
            }
    }

    fun report(event: String) = report(event, null)

    private fun report(event: String, observedVolume: Int?) {
        val session = sessions.current.value ?: return
        val currentQueue = queue.state.value
        val item: Item = currentQueue.items.getOrNull(currentQueue.currentIndex) ?: return
        val audio = runtime.playback.value
        if (event == "/Progress" && session.protocol == ServerProtocol.Subsonic) return
        val volume = if (session.protocol in setOf(ServerProtocol.Jellyfin, ServerProtocol.Emby))
            observedVolume ?: deviceVolume?.read()?.let { (it * 100).roundToInt() }
        else null
        val group = listening().takeIf { it.active }
        val handoff = if (group == null) handoffId() else null
        val entries =
            if (event == "/Stopped" || session.protocol !in setOf(ServerProtocol.Jellyfin, ServerProtocol.Emby))
                emptyList()
            else {
                val source = QueueSource(session, currentQueue.items, currentQueue.keys, group?.entries, handoff)
                if (source != encodedSource) {
                    encodedSource = source
                    encodedEntries = if (group != null) group.entries.map { PlaybackQueueEntry(it.itemId, it.id) }
                    else currentQueue.items.mapIndexed { index, track ->
                        val key = currentQueue.keys.getOrNull(index)?.let {
                            if (handoff == null) it.toString() else "$handoff/$it"
                        }
                        PlaybackQueueEntry(track.id, key)
                    }
                }
                encodedEntries
            }
        val entryId = entries.getOrNull(currentQueue.currentIndex)
            ?.takeIf { it.id.normalizedPlaybackItemId() == item.id.normalizedPlaybackItemId() }?.entryId
        val content = Contents(session, item.id, currentQueue.keys.getOrNull(currentQueue.currentIndex),
            audio.positionMs, audio.paused, entries, entryId, volume)
        if ((event == "/Progress" && content == lastProgress) ||
            (event == "/Stopped" && content == lastStop)
        ) return
        if (event == "/Stopped") lastStop = content else lastStop = null
        lastProgress = content.takeUnless { event == "/Stopped" }
        if (event.isEmpty()) onTrackStarted(item)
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
                        entryId,
                        volume,
                    )
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (lastProgress === content) lastProgress = null
                if (lastStop === content) lastStop = null
                // Playback reporting is best effort and must not interrupt audio.
            }
        }
    }
}
