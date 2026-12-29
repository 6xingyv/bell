// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

data class PlaybackSessionStart(
    val history: List<PlaybackHistoryEntry>,
    val context: String?,
    val manualQueueCount: Int,
    val audio: AudioSnapshot,
    val revision: Long,
    val recovering: Boolean,
)

data class PlaybackNativeTransition(
    val history: List<PlaybackHistoryEntry>,
    val current: Item,
    val audio: AudioSnapshot,
)

data class PlaybackPlanningOptions(
    val autoPlay: Boolean,
    val autoMix: Boolean,
    val repeat: Boolean,
    val repeatOne: Boolean,
    val shuffle: Boolean,
    val syncPlayActive: Boolean,
    val mixSingleRepeat: Boolean = false,
)

/** Owns track startup, queue replacement, playback revisions, and startup cancellation. */
class PlaybackSessionController(
    private val scope: CoroutineScope,
    private val queue: PlaybackQueueController,
    private val runtime: PlaybackRuntimeController,
    private val syncPlay: SyncPlayPlaybackCoordinator,
    private val session: () -> Session?,
    private val nextKey: () -> Long,
    private val stateHolder: PlaybackSessionStateHolder = PlaybackSessionStateHolder(),
    private val contextForQueue: (List<Item>, Int) -> String?,
    private val source: suspend (Session, Item) -> PlaybackSource,
    private val onQueueChanged: (Boolean) -> Unit,
    private val onStarting: (PlaybackSessionStart) -> Unit,
    private val onLyricsRequested: (Session, Item, Long) -> Unit,
    private val onStarted: (Item, Long) -> Unit,
    private val onFailed: (Exception, Long) -> Unit,
    private val onAudioChanged: (AudioSnapshot) -> Unit,
    private val onNativeTransition: (PlaybackNativeTransition) -> Unit,
    private val onRecoveryFailed: (AudioSnapshot) -> Unit,
    private val autoPlay: () -> Boolean,
    private val repeat: () -> Boolean,
    private val continuationCandidates: suspend (Session, Item) -> List<Item>,
    private val onQueueExtended: () -> Unit,
    private val onAccountChanged: () -> Unit,
    private val planningOptions: () -> PlaybackPlanningOptions,
    private val isBuffering: () -> Boolean,
    private val prepareTransition: suspend (Session, Item, Long) -> Unit,
    private val onEngineSample: (AudioSnapshot) -> Unit,
    private val automaticNext: () -> Unit,
    private val report: (String) -> Unit,
    private val persistPlayback: () -> Job,
    private val diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    private val routeRemotePlay: (List<Item>, Int, Long) -> Boolean = { _, _, _ -> false },
    private val persistTransitionStyle: (SongTransition) -> Unit = {},
    private val captureRemoteStation: (Item) -> ((List<Item>) -> Unit)? = { null },
    private val hasRemoteContentTarget: () -> Boolean = { false },
) {
    val state = stateHolder.state

    fun updateState(update: (PlaybackSessionState) -> PlaybackSessionState) =
        stateHolder.update(update)

    fun replaceState(state: PlaybackSessionState) = stateHolder.replace(state)

    fun clearHistory() = stateHolder.update { it.copy(history = emptyList()) }

    fun toggleAutoPlay(): Boolean {
        stateHolder.update { it.copy(autoPlay = !it.autoPlay) }
        return state.value.autoPlay
    }

    fun setAutoPlay(enabled: Boolean) = stateHolder.update { it.copy(autoPlay = enabled) }

    fun setAutoMix(enabled: Boolean) = stateHolder.update { it.copy(autoMix = enabled) }

    fun toggleAutoMix(): Boolean {
        stateHolder.update { it.copy(autoMix = !it.autoMix) }
        return state.value.autoMix
    }

    fun toggleAutoPlayCommand() {
        if (syncPlay.route(ListeningCommand.AutoPlay)) return
        val enabled = toggleAutoPlay()
        val current = queue.state.value
        if (!enabled && current.stationSeed == null) {
            cancelContinuation()
            val end = current.currentIndex + 1 + current.manualCount
            publishQueue(current.copy(items = current.items.take(end), keys = current.keys.take(end)))
            invalidatePlan()
        }
        extendQueue()
        persistPlayback()
    }

    fun toggleAutoMixCommand() {
        if (syncPlay.route(ListeningCommand.AutoMix)) return
        val enabled = toggleAutoMix()
        val style = if (enabled) SongTransition.AutoMix else SongTransition.Off
        persistTransitionStyle(style)
        runtime.setAutoMix(enabled)
        invalidatePlan()
        persistPlayback()
    }

    private fun publishQueue(value: PlaybackQueueState) {
        val modes = state.value
        queue.replace(
            if (modes.repeat && !modes.repeatOne && !modes.autoPlay && !syncPlay.state.value.active)
                PlaybackQueueEditor.rotateForRepeat(value)
            else value
        )
    }

    fun setPlaybackModes(shuffle: Boolean, repeat: Boolean, repeatOne: Boolean) {
        stateHolder.update {
            it.copy(shuffle = shuffle, repeat = repeat, repeatOne = repeatOne)
        }
        if (repeat && !repeatOne) publishQueue(queue.state.value)
    }

    fun setLyrics(lyrics: LyricDocument) = stateHolder.update { it.copy(lyrics = lyrics) }

    fun restoreSession(state: PlaybackSessionState) {
        stateHolder.replace(state)
    }

    fun restoreCheckpoint(
        checkpoint: PlaybackCheckpoint,
        lyrics: LyricDocument,
        autoMix: Boolean = checkpoint.autoMix,
    ): Boolean {
        if (
            checkpoint.index !in checkpoint.queue.indices ||
                queue.state.value.let { it.currentIndex in it.items.indices }
        )
            return false

        restoredPending = true
        val item = checkpoint.queue[checkpoint.index]
        runtime.publish(
            AudioSnapshot(
                if (item.durationMs > 0) checkpoint.positionMs.coerceIn(0, item.durationMs)
                else checkpoint.positionMs.coerceAtLeast(0),
                item.durationMs,
                true,
                revision = revision,
            )
        )
        val restoredKeys =
            checkpoint.queueKeys.takeIf { it.size == checkpoint.queue.size }
                ?: queue.keys(checkpoint.queue.size)
        queue.advanceKeyPast(restoredKeys.maxOrNull() ?: 0L)
        val history =
            checkpoint.history
                ?: checkpoint.queue.take(checkpoint.index).zip(queue.keys(checkpoint.index)).map {
                    (historyItem, key) ->
                    PlaybackHistoryEntry(key, historyItem)
                }
        queue.advanceKeyPast(history.maxOfOrNull { it.key } ?: 0L)
        queue.setShuffleOrder(checkpoint.unshuffledKeys)
        runtime.setAutoMix(autoMix)
        restoreSession(
            PlaybackSessionState(
                history = history,
                queueContext = checkpoint.context,
                autoPlay = checkpoint.autoPlay,
                autoMix = autoMix,
                buffering = false,
                shuffle = checkpoint.shuffle,
                repeat = checkpoint.repeat,
                repeatOne = checkpoint.repeatOne,
                lyrics = lyrics,
            )
        )
        publishQueue(
            PlaybackQueueState(
                checkpoint.queue,
                restoredKeys,
                checkpoint.index,
                (if (checkpoint.stationSeed == null && !checkpoint.autoPlay)
                    checkpoint.queue.lastIndex - checkpoint.index else checkpoint.manualQueueCount).coerceIn(
                    0,
                    checkpoint.queue.size - checkpoint.index - 1,
                ),
                checkpoint.stationSeed,
            )
        )
        return true
    }

    fun setBuffering(buffering: Boolean) = stateHolder.update { it.copy(buffering = buffering) }

    var revision: Long = 0
        private set

    var restoredPending: Boolean = false

    private var completedRevision: Long = -1
    private var firstProgressPosition: Long? = null

    private var recoveryKey: Long? = null
    private var recoveryAttempts = 0
    private var nativeTransitions = 0L
    private var continuationJob: Job? = null
    private var continuationKey: Pair<Long?, Long?>? = null
    private var awaitingContinuation = false
    private var monitorJob: Job? = null
    private var transitionJob: Job? = null
    private var plannedKey: PlaybackPlanKey? = null
    private var stationQueueEdit: Job? = null

    private data class PlaybackPlanKey(
        val items: List<Item>,
        val index: Int,
        val shuffle: Boolean,
        val repeat: Boolean,
        val repeatOne: Boolean,
    )

    fun startMonitoring() {
        if (monitorJob?.isActive == true) return
        monitorJob = scope.launch {
            var reportRevision = -1L
            var lastReportAt = 0L
            fun shouldMonitor(queued: PlaybackQueueState, audio: AudioSnapshot) =
                queued.currentIndex in queued.items.indices && !audio.paused && !audio.ended
            while (true) {
                if (!shouldMonitor(queue.state.value, runtime.playback.value)) {
                    // Resume/seek/restore publish their own samples; a stationary native
                    // engine needs neither a timer nor a JNI call.
                    combine(queue.state, runtime.playback, ::shouldMonitor).first { it }
                }
                kotlinx.coroutines.delay(100)
                val current = queue.state.value
                if (
                    !shouldMonitor(current, runtime.playback.value) ||
                        isBuffering() ||
                        pauseJob?.isActive == true ||
                        seekJob?.isActive == true ||
                        restoredPending
                )
                    continue
                val sampledRevision = revision
                val snapshot =
                    withContext(Dispatchers.IO) { runtime.snapshot() }
                        .copy(revision = sampledRevision)
                if (sampledRevision != revision) continue
                if (handleFailure(snapshot)) continue
                if (handleNativeTransition(snapshot)) continue

                runtime.publish(snapshot)
                onEngineSample(snapshot)
                val startingPosition = firstProgressPosition
                if (
                    startingPosition != null &&
                        !snapshot.paused &&
                        !snapshot.buffering &&
                        !snapshot.ended &&
                        snapshot.positionMs > startingPosition
                ) {
                    firstProgressPosition = null
                    reportRevision = sampledRevision
                    lastReportAt = snapshot.sampledAt
                    report("/Progress")
                }
                if (snapshot.ended && !isCompleted()) {
                    markCompleted()
                    automaticNext()
                }
                if (!snapshot.paused && !snapshot.ended && !snapshot.failed) {
                    planUpcomingTransition(snapshot)
                    extendQueue()
                    // Preserve progress heartbeats while a local track is actually active.
                    if (sampledRevision != reportRevision) {
                        reportRevision = sampledRevision
                        lastReportAt = snapshot.sampledAt
                    } else if (snapshot.sampledAt - lastReportAt >= 10_000L) {
                        lastReportAt = snapshot.sampledAt
                        report("/Progress")
                    }
                }
            }
        }
    }

    fun invalidatePlan() {
        plannedKey = null
        transitionJob?.cancel()
        runtime.cancelTransition()
    }

    private fun planUpcomingTransition(snapshot: AudioSnapshot) {
        if (stationQueueEdit?.isActive == true) return
        val current = queue.state.value
        val options = planningOptions()
        val item = current.items.getOrNull(current.currentIndex) ?: return
        if (!options.autoMix || options.syncPlayActive) return
        // A server AutoMix plan can start well before the final 25 seconds. Keep the existing
        // planning horizon; the transition source buffers on demand rather than downloading a
        // speculative full file separately.
        val lead = minOf(maxOf(90_000L, snapshot.durationMs / 2), snapshot.durationMs * 4 / 5)
        if (
            snapshot.paused ||
                snapshot.buffering ||
                snapshot.durationMs <= 0 ||
                snapshot.durationMs - snapshot.positionMs > lead
        )
            return
        val key =
            PlaybackPlanKey(
                current.items,
                current.currentIndex,
                options.shuffle,
                options.repeat,
                options.repeatOne,
            )
        if (plannedKey == key) return
        plannedKey = key
        val index =
            PlaybackQueueEditor.nextIndex(
                current.currentIndex,
                current.items.size,
                options.repeat,
                options.repeatOne,
                automatic = true,
            ) ?: return
        val activeSession = session() ?: return
        val nextItem = current.items.getOrNull(index) ?: return
        if (index == current.currentIndex && !(options.repeatOne && options.mixSingleRepeat)) return
        val entryKey = current.keys.getOrNull(index) ?: return
        transitionJob = scope.launch {
            if (plannedKey == key)
                try {
                    prepareTransition(activeSession, nextItem, entryKey)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {}
        }
    }

    private var listeningSeed: List<Item>? = null
    private val listeningKeys = mutableMapOf<String, Long>()

    private var playJob: Job? = null
    private var pauseJob: Job? = null
    private var requestedPause: Boolean? = null
    private var startupPaused: Boolean? = null
    private var startupSeek: Long? = null
    private var seekJob: Job? = null
    private val seekLock = Mutex()

    fun advanceRevision(): Long {
        seekJob?.cancel()
        firstProgressPosition = null
        revision++
        return revision
    }

    fun markCompleted() {
        completedRevision = revision
    }

    fun isCompleted(): Boolean = completedRevision == revision

    fun handleFailure(snapshot: AudioSnapshot): Boolean {
        val current = queue.state.value
        val key = current.keys.getOrNull(current.currentIndex)
        if (key != recoveryKey) {
            recoveryKey = key
            recoveryAttempts = 0
        }
        if (!snapshot.failed || snapshot.paused) return false
        if (recoveryAttempts < 2) {
            recoveryAttempts++
            play(current.items, current.currentIndex, snapshot.positionMs, recovering = true)
        } else {
            diagnostics.record(DiagnosticCode.PlaybackRecoveryFailed)
            cancelPendingPlay()
            runtime.pauseEngine(true)
            val stopped = snapshot.copy(paused = true, buffering = false)
            runtime.publish(stopped)
            setBuffering(false)
            onAudioChanged(stopped)
            onRecoveryFailed(stopped)
        }
        return true
    }

    fun handleNativeTransition(snapshot: AudioSnapshot): Boolean {
        if (snapshot.transitionCount <= nativeTransitions) return false
        nativeTransitions = snapshot.transitionCount
        val currentQueue = queue.state.value
        val index = currentQueue.keys.indexOf(snapshot.nativeEntryKey)
        if (index < 0) {
            playOwnedQueue(currentQueue.items, currentQueue.currentIndex, runtime.playback.value.positionMs)
            return true
        }
        invalidatePlan()
        report("/Stopped")
        val transitionRevision = advanceRevision()
        val sample = snapshot.copy(revision = transitionRevision)
        val current = currentQueue.items[index]
        val previous = state.value
        val history =
            currentQueue.items.getOrNull(currentQueue.currentIndex)?.let { item ->
                (previous.history + PlaybackHistoryEntry(nextKey(), item)).takeLast(200)
            } ?: previous.history
        publishQueue(
            currentQueue.copy(
                currentIndex = index,
                manualCount =
                    (currentQueue.manualCount -
                            (index - currentQueue.currentIndex).coerceAtLeast(0))
                        .coerceAtLeast(0),
            )
        )
        runtime.publish(sample)
        stateHolder.update { it.copy(history = history, lyrics = LyricDocument()) }
        onNativeTransition(PlaybackNativeTransition(history, current, sample))
        session()?.let { onLyricsRequested(it, current, revision) }
        report("")
        return true
    }

    fun requestContinuation() {
        if (continuationJob?.isActive != true) continuationKey = null
        awaitingContinuation = true
        extendQueue()
    }

    fun extendQueue() {
        val current = queue.state.value
        val activeSession = session() ?: return
        val item = current.items.getOrNull(current.currentIndex) ?: return
        if (
            (current.stationSeed == null && !autoPlay()) ||
                syncPlay.state.value.active ||
                repeat() ||
                current.items.size - current.currentIndex > 4 ||
                continuationJob?.isActive == true
        )
            return
        val key = current.keys.getOrNull(current.currentIndex) to current.keys.lastOrNull()
        if (key == continuationKey) return
        continuationKey = key
        continuationJob = scope.launch {
            val candidates =
                try {
                    continuationCandidates(activeSession, current.stationSeed ?: item)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    emptyList()
                }
            val latest = queue.state.value
            ensureActive()
            if (session() != activeSession || repeat() || syncPlay.state.value.active ||
                (latest.stationSeed == null && !autoPlay()) ||
                latest.keys.getOrNull(latest.currentIndex) != key.first ||
                latest.keys.lastOrNull() != key.second)
                return@launch
            val pending = latest.items.drop(latest.currentIndex).mapTo(mutableSetOf()) { it.id }
            val lastPlayed = latest.items.take(latest.currentIndex).withIndex()
                .associate { it.value.id to it.index }
            val available = candidates.distinctBy { it.id }.filterNot { it.id in pending }
            val added = available.filterNot { it.id in lastPlayed }.ifEmpty {
                available.sortedBy { lastPlayed[it.id] }
            }
            if (added.isNotEmpty()) {
                queue.replace(
                    latest.copy(
                        items = latest.items + added,
                        keys = latest.keys + queue.keys(added.size),
                    )
                )
                invalidatePlan()
                continuationKey = key.first to queue.state.value.keys.lastOrNull()
                onQueueExtended()
                if (awaitingContinuation) {
                    awaitingContinuation = false
                    val updated = queue.state.value
                    playOwnedQueue(updated.items, updated.currentIndex + 1)
                }
            } else if (awaitingContinuation) {
                awaitingContinuation = false
                runtime.pauseEngine(true)
            }
        }
    }

    fun cancelContinuation() {
        continuationJob?.cancel()
        continuationJob = null
        continuationKey = null
        awaitingContinuation = false
    }

    fun seedListeningQueue(items: List<Item>) {
        listeningSeed = items
    }

    suspend fun applyRemoteQueue(
        entries: List<ListeningEntry>,
        index: Int,
        positionMs: Long,
        changed: Boolean,
        resolveItems: suspend (Session, List<ListeningEntry>, List<Item>) -> List<Item>,
        onApplied: (Boolean) -> Unit,
    ) {
        val activeSession = session() ?: return
        val groupId = syncPlay.state.value.group?.id ?: return
        val queueRevision = revision
        invalidatePlan()
        cancelContinuation()
        recoveryKey = null
        recoveryAttempts = 0
        nativeTransitions = 0
        val seed = listeningSeed.orEmpty()
        if (entries.isEmpty() && seed.isNotEmpty()) return
        val items = resolveItems(activeSession, entries, seed)
        if (
            session() != activeSession ||
                syncPlay.state.value.group?.id != groupId ||
                revision != queueRevision
        )
            return
        listeningSeed = null
        val keys = entries.map { entry -> listeningKeys.getOrPut(entry.id) { nextKey() } }
        onQueueChanged(false)
        runtime.suspendSongTransition()
        if (index !in items.indices) {
            stopLocalPlayback()
            queue.replace(PlaybackQueueState(items, keys, -1, 0))
            onApplied(false)
            return
        }
        if (changed) {
            startLocal(items, index, positionMs, recovering = false, paused = true)
        }
        queue.replace(
            PlaybackQueueState(items, keys, index, (items.size - index - 1).coerceAtLeast(0))
        )
        val appliedRevision = revision
        if (changed) playJob?.join()
        if (
            session() != activeSession ||
                syncPlay.state.value.group?.id != groupId ||
                revision != appliedRevision
        )
            return
        check(
            !changed || runtime.playback.value.let { it.revision == appliedRevision && !it.failed }
        ) {
            "SyncPlay audio failed to load"
        }
        onApplied(true)
    }

    suspend fun applyRemoteCommand(
        command: SyncPlayAction,
        positionMs: Long?,
        onApplied: (AudioSnapshot) -> Unit,
    ) {
        if (command == SyncPlayAction.Stop) {
            stopLocalPlayback()
            onApplied(runtime.playback.value)
            return
        }
        val expectedRevision = revision
        if (positionMs != null)
            seekLock.withLock {
                if (expectedRevision != revision) return
                withContext(Dispatchers.IO) { runtime.seekEngine(positionMs.coerceAtLeast(0)) }
            }
        if (expectedRevision != revision) return
        when (command) {
            SyncPlayAction.Pause -> runtime.pauseEngine(true)
            SyncPlayAction.Unpause -> runtime.pauseEngine(false)
            else -> Unit
        }
        val audio = withContext(Dispatchers.IO) { runtime.snapshot() }
        if (expectedRevision != revision) return
        val sample = audio.copy(revision = advanceRevision())
        runtime.publish(sample)
        if (command == SyncPlayAction.Pause || command == SyncPlayAction.Unpause ||
            command == SyncPlayAction.Seek
        ) {
            persistPlayback()
            report("/Progress")
        }
        check(command != SyncPlayAction.Unpause || !sample.paused || sample.ended) {
            "Local playback could not be resumed"
        }
        onApplied(sample)
    }

    fun setPaused(paused: Boolean) {
        if (syncPlay.route(ListeningCommand.SetPaused(paused))) return
        setLocalPaused(paused)
    }

    fun setLocalPaused(paused: Boolean) {
        if (startupPaused != null) {
            startupPaused = paused
            runtime.publish(runtime.playback.value.copy(paused = paused))
            return
        }
        val current = queue.state.value
        if (!paused && runtime.playback.value.failed) {
            play(
                current.items,
                current.currentIndex,
                runtime.playback.value.positionMs,
                recovering = true,
            )
            return
        }
        if (restoredPending) {
            if (!paused) resumeRestoredPlayback()
            return
        }
        if (
            !paused &&
                completedRevision == revision &&
                current.currentIndex in current.items.indices
        ) {
            playOwnedQueue(current.items, current.currentIndex)
            return
        }
        pauseJob?.cancel()
        requestedPause = paused
        pauseJob = scope.launch {
            val expectedRevision = revision
            val sample = seekLock.withLock {
                withContext(Dispatchers.IO) {
                        runtime.pauseEngine(paused)
                        runtime.snapshot()
                    }
                    .copy(revision = expectedRevision)
            }
            requestedPause = null
            if (expectedRevision != revision || seekJob?.isActive == true) return@launch
            if (paused && transitionJob?.isActive == true) {
                transitionJob?.cancel()
                plannedKey = null
            }
            runtime.publish(sample)
            onAudioChanged(sample)
            persistPlayback()
            report("/Progress")
        }
    }

    internal fun resumeRestoredPlayback() {
        val current = queue.state.value
        if (restoredPending && current.currentIndex in current.items.indices)
            startLocal(
                current.items,
                current.currentIndex,
                runtime.playback.value.positionMs,
                recovering = false,
            )
    }

    fun toggle() {
        if (syncPlay.route(ListeningCommand.Toggle)) return
        setPaused(!(startupPaused ?: requestedPause ?: runtime.playback.value.paused))
    }

    fun seek(positionMs: Long) {
        if (syncPlay.route(ListeningCommand.Seek(positionMs))) return
        if (restoredPending) {
            val nextRevision = advanceRevision()
            val audio = runtime.playback.value
            val sample =
                audio.copy(
                    positionMs = positionMs.coerceIn(0, audio.durationMs.coerceAtLeast(0)),
                    revision = nextRevision,
                )
            runtime.publish(sample)
            onAudioChanged(sample)
            persistPlayback()
            return
        }
        if (startupPaused != null) {
            startupSeek = positionMs.coerceAtLeast(0)
            return
        }
        invalidatePlan()
        val expectedRevision = advanceRevision()
        seekJob = scope.launch {
            // Scrubber updates arriving within one frame supersede the previous target.
            delay(16)
            val sample =
                try {
                    seekLock
                        .withLock {
                            ensureActive()
                            if (expectedRevision != revision) return@launch
                            withContext(Dispatchers.IO) {
                                runtime.seekEngine(positionMs.coerceAtLeast(0))
                                runtime.snapshot()
                            }
                        }
                        .copy(revision = expectedRevision)
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    if (expectedRevision == revision) onFailed(e, expectedRevision)
                    return@launch
                }
            if (expectedRevision != revision) return@launch
            runtime.publish(sample)
            onAudioChanged(sample)
            persistPlayback()
            report("/Progress")
        }
    }

    /** Capture the target before the mix request, not when its network reply arrives. */
    fun prepareStation(seed: Item): (List<Item>) -> Unit {
        val account = session()
        val group = syncPlay.state.value.group?.id
        val remoteClaimed = hasRemoteContentTarget()
        val remoteStart = if (group == null) captureRemoteStation(seed) else null
        val initial = queue.state.value
        val occurrence = initial.keys.getOrNull(initial.currentIndex)
            ?.takeIf { initial.items.getOrNull(initial.currentIndex)?.id == seed.id && seed.type == "Audio" }
        return start@{ items ->
            if (session() != account || syncPlay.state.value.group?.id != group ||
                hasRemoteContentTarget() != remoteClaimed ||
                (remoteStart == null && occurrence != null &&
                    queue.state.value.let { it.keys.getOrNull(it.currentIndex) } != occurrence)
            ) return@start
            if (remoteStart != null) remoteStart(items) else playStation(items, seed)
        }
    }

    fun playStation(items: List<Item>, seed: Item) {
        if (items.isEmpty()) return
        stationQueueEdit?.cancel()
        val current = queue.state.value
        val seedIsCurrent = seed.type == "Audio" && current.items.getOrNull(current.currentIndex)?.id == seed.id
        val upcoming = items.filterNot { it.id == seed.id }.distinctBy { it.id }
        if (syncPlay.state.value.active) {
            if (seedIsCurrent) {
                // Stock SyncPlay cannot atomically replace only the future while guarding
                // the current server playlist occurrence. Enqueue without a transport reset.
                if (upcoming.isNotEmpty()) syncPlay.route(ListeningCommand.Enqueue(upcoming, next = true))
            } else {
                syncPlay.route(ListeningCommand.Play(items, 0, 0))
            }
            return
        }
        captureRemoteStation(seed)?.let { it(items); return }
        if (routeRemotePlay(items, 0, 0)) return
        if (!seedIsCurrent) {
            setPlaybackModes(shuffle = false, repeat = false, repeatOne = false)
            startLocal(items, 0, 0, recovering = false, stationSeed = seed)
            return
        }
        if (upcoming.isEmpty()) return
        val key = current.keys.getOrNull(current.currentIndex) ?: return
        val account = session() ?: return
        fun stillCurrent(): Boolean = session() == account && !syncPlay.state.value.active &&
            !hasRemoteContentTarget() &&
            queue.state.value.let { it.keys.getOrNull(it.currentIndex) } == key

        stationQueueEdit = scope.launch {
            plannedKey = null
            transitionJob?.cancel()
            transitionJob?.join()
            if (!stillCurrent()) return@launch
            if (!restoredPending && startupPaused == null) {
                if (!runtime.withdrawTransitionForQueueEdit()) return@launch
                val snapshot = withContext(Dispatchers.IO) { runtime.snapshot() }
                // If a successor was already presented, let the normal monitor
                // adopt its intact occurrence instead of removing it and replaying.
                if (snapshot.transitionCount > nativeTransitions) return@launch
            }
            if (!stillCurrent()) return@launch
            val latest = queue.state.value
            val prefixEnd = latest.currentIndex + 1
            cancelContinuation()
            setPlaybackModes(shuffle = false, repeat = false, repeatOne = false)
            onQueueChanged(false)
            publishQueue(
                latest.copy(
                    items = latest.items.take(prefixEnd) + upcoming,
                    keys = latest.keys.take(prefixEnd) + queue.keys(upcoming.size),
                    manualCount = 0,
                    stationSeed = seed,
                )
            )
            stateHolder.update { it.copy(queueContext = seed.name) }
            extendQueue()
            persistPlayback()
        }
    }

    fun play(
        items: List<Item>,
        index: Int = 0,
        positionMs: Long = 0,
        recovering: Boolean = false,
    ) {
        if (syncPlay.route(ListeningCommand.Play(items, index, positionMs))) return
        if (index !in items.indices) return
        if (!recovering && routeRemotePlay(items, index, positionMs)) return
        startLocal(items, index, positionMs, recovering)
    }

    /** Engine housekeeping and incoming remote commands are already addressed locally. */
    fun playOwnedQueue(
        items: List<Item>,
        index: Int,
        positionMs: Long = 0,
        recovering: Boolean = false,
    ) {
        if (syncPlay.route(ListeningCommand.Play(items, index, positionMs))) return
        if (index in items.indices) startLocal(items, index, positionMs, recovering)
    }

    private fun startLocal(
        items: List<Item>,
        index: Int,
        positionMs: Long,
        recovering: Boolean,
        paused: Boolean = false,
        stationSeed: Item? = null,
    ) {
        val activeSession = session() ?: return
        val item = items[index]
        val previousQueue = queue.state.value
        val previousProjection = state.value
        val sameQueue =
            stationSeed == null && items === previousQueue.items
        val keys =
            if (sameQueue && previousQueue.keys.size == items.size) previousQueue.keys
            else queue.keys(items.size)
        val currentIndex = previousQueue.currentIndex
        val previousCurrent = previousQueue.items.getOrNull(currentIndex)
        val history =
            if (previousCurrent != null && (!sameQueue || index != currentIndex))
                (previousProjection.history + PlaybackHistoryEntry(nextKey(), previousCurrent))
                    .takeLast(200)
            else previousProjection.history
        val seed = if (sameQueue) previousQueue.stationSeed else stationSeed
        val manualCount = when {
            !sameQueue -> if (seed == null) items.lastIndex - index else 0
            seed == null && !autoPlay() -> items.lastIndex - index
            seed != null && index < currentIndex && previousQueue.manualCount == 0 -> 0
            else -> (previousQueue.manualCount + currentIndex - index).coerceIn(0, items.lastIndex - index)
        }
        val context = seed?.name

        invalidatePlan()
        onQueueChanged(sameQueue)
        cancelContinuation()
        if (!recovering) {
            recoveryKey = null
            recoveryAttempts = 0
        }
        nativeTransitions = 0
        cancelPendingPlay()
        if (!restoredPending) report("/Stopped")
        restoredPending = false
        advanceRevision()
        startupPaused = paused
        val waiting =
            if (recovering)
                runtime.playback.value.copy(
                    buffering = true,
                    revision = revision,
                    failed = false,
                    paused = paused,
                )
            else
                AudioSnapshot(
                    positionMs = positionMs,
                    durationMs = item.durationMs,
                    paused = paused,
                    buffering = true,
                    revision = revision,
                )
        runtime.publish(waiting)
        publishQueue(PlaybackQueueState(items, keys, index, manualCount, seed))
        stateHolder.update {
            it.copy(
                history = history,
                queueContext = context,
                buffering = true,
                lyrics = if (recovering) it.lyrics else LyricDocument(),
            )
        }
        onStarting(
            PlaybackSessionStart(
                history = history,
                context = context,
                manualQueueCount = manualCount,
                audio = waiting,
                revision = revision,
                recovering = recovering,
            )
        )

        onLyricsRequested(activeSession, item, revision)
        val expectedRevision = revision
        playJob = scope.launch {
            try {
                val source = source(activeSession, item)
                if (session() != activeSession || expectedRevision != revision) return@launch
                val initialPosition = startupSeek ?: positionMs
                startupSeek = null
                var appliedPause = checkNotNull(startupPaused)
                seekLock.withLock {
                    runtime.play(source, item.durationMs, initialPosition, appliedPause)
                }
                var sample: AudioSnapshot
                do {
                    val target = startupSeek
                    startupSeek = null
                    val desiredPause = checkNotNull(startupPaused)
                    val updatePause = desiredPause != appliedPause
                    appliedPause = desiredPause
                    sample =
                        withContext(Dispatchers.IO) {
                                if (target != null) runtime.seekEngine(target)
                                if (updatePause) runtime.pauseEngine(desiredPause)
                                runtime.snapshot()
                            }
                            .copy(revision = expectedRevision)
                    if (session() != activeSession || expectedRevision != revision) return@launch
                } while (startupSeek != null || startupPaused != appliedPause)
                startupPaused = null
                runtime.publish(sample)
                setBuffering(false)
                firstProgressPosition = initialPosition
                onStarted(item, expectedRevision)
                report("")
                diagnostics.record(DiagnosticCode.PlaybackStarted)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                if (session() != activeSession || expectedRevision != revision) return@launch
                diagnostics.record(DiagnosticCode.PlaybackStartFailure, e::class.simpleName)
                startupPaused = null
                runtime.publish(
                    runtime.playback.value.copy(paused = true, failed = true, buffering = false)
                )
                setBuffering(false)
                onFailed(e, expectedRevision)
            }
        }
    }

    fun cancelPendingPlay() {
        stationQueueEdit?.cancel()
        stationQueueEdit = null
        pauseJob?.cancel()
        pauseJob = null
        requestedPause = null
        playJob?.cancel()
        playJob = null
        startupSeek = null
        startupPaused = null
    }

    fun stopLocalPlayback() {
        cancelPendingPlay()
        invalidatePlan()
        cancelContinuation()
        report("/Stopped")
        runtime.stopEngine()
        restoredPending = false
        queue.replace(PlaybackQueueState(emptyList(), emptyList(), -1, 0))
        val sample = AudioSnapshot(revision = advanceRevision())
        runtime.publish(sample)
        setBuffering(false)
        onAudioChanged(sample)
        persistPlayback()
    }

    fun resetForAccountChange() {
        cancelPendingPlay()
        cancelContinuation()
        stateHolder.replace(PlaybackSessionState())
        restoredPending = false
        completedRevision = -1
        recoveryKey = null
        recoveryAttempts = 0
        nativeTransitions = 0
        invalidatePlan()
        runtime.stopEngine()
        queue.replace(PlaybackQueueState(emptyList(), emptyList(), -1, 0))
        advanceRevision()
        runtime.publish(AudioSnapshot(revision = revision))
        onAccountChanged()
    }

    fun invalidate() {
        cancelPendingPlay()
        cancelContinuation()
        advanceRevision()
    }
}
