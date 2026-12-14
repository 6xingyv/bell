// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayServerTime
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemoteHandoffOptions
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.time.monotonicMillis
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.time.Instant
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

data class RemotePlaybackState(
    val devices: List<RemotePlaybackDevice> = emptyList(),
    val selectedId: String? = null,
    val observedId: String? = null,
    val preferLocal: Boolean = false,
    val followRemote: Boolean = false,
    val sampledAt: Long = 0L,
    val clock: RemoteServerClock? = null,
    val seek: RemoteSeek? = null,
    val failed: Boolean = false,
    val transfer: RemoteTransfer? = null,
    val takingOverFrom: String? = null,
) {
    val targetId
        get() = selectedId ?: observedId?.takeIf { followRemote && !preferLocal }

    val target
        get() = devices.firstOrNull { it.id == targetId }

    fun positionSampledAt(device: RemotePlaybackDevice): Long =
        clock?.sampleTime(device.activityTime, sampledAt) ?: sampledAt

    internal fun withDevices(devices: List<RemotePlaybackDevice>, now: Long): RemotePlaybackState {
        val inFlight = transfer?.takeIf { it.buffering && it.device.id == selectedId }?.device
        val selected = devices.firstOrNull { it.id == selectedId } ?: inFlight
        val activeAudioDevices = devices.filter {
            it.audioItem != null && it.playback?.paused != true
        }
        val observed =
            activeAudioDevices.firstOrNull { it.id == observedId }
                ?: activeAudioDevices.firstOrNull()
        return copy(
            devices =
                if (inFlight != null && devices.none { it.id == inFlight.id }) devices + inFlight
                else devices,
            selectedId = selected?.id,
            observedId = observed?.id,
            sampledAt = now,
            failed = selectedId != null && selected == null,
        )
    }
}

data class RemoteTransfer(
    val device: RemotePlaybackDevice,
    val source: PlaybackCheckpoint,
    val buffering: Boolean = true,
    val returning: Boolean = false,
)

data class RemoteServerClock(val serverMs: Long, val monotonicMs: Long) {
    fun sampleTime(activityTime: String?, receivedAt: Long): Long {
        val activityMs =
            activityTime?.let {
                try {
                    Instant.parse(it).toEpochMilliseconds()
                } catch (_: IllegalArgumentException) {
                    null
                }
            } ?: return receivedAt
        val sample = monotonicMs + (activityMs - serverMs)
        return if (sample in receivedAt - 3_000L..receivedAt) sample else receivedAt
    }
}

data class RemoteSeek(
    val deviceId: String,
    val itemId: String,
    val positionMs: Long,
    val requestedAt: Long,
)

data class RemotePlayerTarget(
    val id: String,
    val label: String,
    val item: Item?,
    val paused: Boolean,
    val canSeek: Boolean,
    val entries: List<PlaybackQueueEntry> = emptyList(),
    val playingEntryId: String? = null,
    val queueItems: Map<String, Item> = emptyMap(),
    val volume: Float? = null,
    val buffering: Boolean = false,
    val showSourceTrack: Boolean = false,
    val awaitingTrack: Boolean = false,
)

fun String.normalizedPlaybackItemId() = replace("-", "").lowercase()

private val RemotePlaybackDevice.audioItem
    get() = item?.takeIf { it.type == "Audio" }

internal fun RemotePlaybackState.playerDevice(): RemotePlayerTarget? {
    val device = target ?: return null
    val handoff = transfer?.takeIf { it.device.id == device.id }
    val source = handoff?.source
    val showSource = handoff?.buffering == true && !handoff.returning
    val buffering = handoff?.buffering == true || takingOverFrom == device.id
    val item = if (showSource) source?.queue?.getOrNull(source.index) else device.audioItem
    val usingSourceQueue = source != null && (showSource || device.queue.isEmpty())
    val entries =
        if (usingSourceQueue && source != null)
            source.queue.mapIndexed { index, track ->
                PlaybackQueueEntry(track.id, "source:$index")
            }
        else device.queue
    val entryId =
        if (usingSourceQueue && source != null && item != null)
            "source:${source.indexOfTrack(item)}"
        else device.playingEntryId
    return RemotePlayerTarget(
        device.id,
        device.label,
        item,
        if (showSource) false else item == null || device.playback?.paused == true,
        !buffering && device.playback?.canSeek == true,
        entries,
        entryId,
        source?.queue?.associateBy { it.id.normalizedPlaybackItemId() }.orEmpty(),
        device.playback
            ?.volume
            ?.takeIf { "SetVolume" in device.commands }
            ?.coerceIn(0, 100)
            ?.div(100f),
        buffering = buffering,
        showSourceTrack = showSource,
    )
}

internal fun PlaybackCheckpoint.indexOfTrack(track: Item): Int {
    val id = track.id.normalizedPlaybackItemId()
    return if (queue.getOrNull(index)?.id?.normalizedPlaybackItemId() == id) index
    else queue.indexOfFirst { it.id.normalizedPlaybackItemId() == id }
}

internal fun PlaybackCheckpoint.returnedQueue(
    items: List<Item>,
    index: Int,
    positionMs: Long,
): PlaybackCheckpoint {
    val sameQueue =
        queue.size == items.size &&
            queue.indices.all {
                queue[it].id.normalizedPlaybackItemId() == items[it].id.normalizedPlaybackItemId()
            }
    return copy(
        queue = items,
        index = index,
        positionMs = positionMs,
        queueKeys = if (sameQueue) queueKeys else emptyList(),
        unshuffledKeys = if (sameQueue) unshuffledKeys else emptyList(),
        manualQueueCount = if (sameQueue) (manualQueueCount + this.index - index)
            .coerceIn(0, items.lastIndex - index) else items.lastIndex - index,
        stationSeed = stationSeed.takeIf { sameQueue },
    )
}

internal fun PlaybackCheckpoint.withRemoteQueue(
    device: RemotePlaybackDevice,
    tracks: Map<String, Item>,
    positionMs: Long,
): PlaybackCheckpoint {
    val item = device.audioItem ?: return this
    val currentId = item.id.normalizedPlaybackItemId()
    val entries =
        device.queue.mapNotNull { entry ->
            val id = entry.id.normalizedPlaybackItemId()
            (if (id == currentId) item else tracks[id])?.let { entry to it }
        }
    if (entries.isEmpty()) {
        val sourceIndex = indexOfTrack(item)
        return if (sourceIndex >= 0) copy(index = sourceIndex, positionMs = positionMs)
        else returnedQueue(queue + item, queue.size, positionMs)
    }
    val index =
        entries
            .indexOfFirst { (entry, _) ->
                device.playingEntryId != null && entry.entryId == device.playingEntryId
            }
            .takeIf { it >= 0 }
            ?: entries.indexOfFirst { (_, track) ->
                track.id.normalizedPlaybackItemId() == currentId
            }
    val items = entries.map { it.second }
    return if (index >= 0) returnedQueue(items, index, positionMs)
    else returnedQueue(listOf(item) + items, 0, positionMs)
}

/** Explicit selection routes new playback. Discovery exposes an existing session while idle. */
class RemotePlaybackController(
    private val scope: CoroutineScope,
    private val sessions: ActiveSessionRepository,
    private val repository: SyncPlayRepository,
    private val catalog: CatalogRepository,
    private val playback: PlaybackSessionController,
    private val runtime: PlaybackRuntimeController,
    private val queue: PlaybackQueueController,
    private val navigation: PlaybackNavigationController,
    private val listening: StateFlow<ListeningState>,
    private val leaveListening: suspend () -> Unit,
    private val serverTime: suspend (Session) -> SyncPlayServerTime?,
    private val deviceVolume: PlaybackVolume?,
    private val reportVolume: () -> Unit,
) {
    private val mutable = MutableStateFlow(RemotePlaybackState())
    private val resolvedQueueItems = MutableStateFlow<Map<String, Item>>(emptyMap())
    private val trackPreview = MutableStateFlow<TrackPreview?>(null)
    private var trackPreviewTimeout: Job? = null
    private val volumePreview = MutableStateFlow<VolumeRequest?>(null)
    private val volumeRequests = Channel<VolumeRequest>(Channel.CONFLATED)
    private var clearVolumePreview: Job? = null

    private data class VolumeRequest(val session: Session, val deviceId: String, val percent: Int)

    private class TrackPreview(
        val deviceId: String,
        val entry: PlaybackQueueEntry,
        val item: Item,
        val matchEntryId: Boolean,
    ) {
        fun confirmedBy(device: RemotePlaybackDevice): Boolean =
            device.id == deviceId &&
                device.audioItem?.id?.normalizedPlaybackItemId() ==
                    item.id.normalizedPlaybackItemId() &&
                (!matchEntryId ||
                    entry.entryId == null ||
                    device.playingEntryId == null ||
                    device.playingEntryId == entry.entryId)
    }

    val state: StateFlow<RemotePlaybackState> =
        combine(
                mutable,
                runtime.playback.map { it.paused }.distinctUntilChanged(),
                playback.state.map { it.buffering }.distinctUntilChanged(),
                listening.map { it.active || it.busy }.distinctUntilChanged(),
            ) { remote, paused, buffering, inGroup ->
                if (inGroup) remote.copy(selectedId = null, followRemote = false)
                else remote.copy(followRemote = paused && !buffering)
            }
            .stateIn(scope, SharingStarted.Eagerly, RemotePlaybackState())
    private val target = state.map(RemotePlaybackState::playerDevice).distinctUntilChanged()

    val playerTarget: StateFlow<RemotePlayerTarget?> =
        combine(target, resolvedQueueItems, volumePreview, trackPreview) {
                device,
                items,
                volume,
                track ->
                val pending = track?.takeIf { it.deviceId == device?.id }
                device?.copy(
                    item = pending?.item ?: device.item,
                    playingEntryId =
                        if (pending == null) device.playingEntryId else pending.entry.entryId,
                    canSeek = pending == null && device.canSeek,
                    buffering = device.buffering || pending != null,
                    awaitingTrack = pending != null,
                    queueItems = device.queueItems + items,
                    volume =
                        volume?.takeIf { it.deviceId == device.id }?.percent?.div(100f)
                            ?: device.volume,
                )
            }
            .stateIn(scope, SharingStarted.Eagerly, null)

    private val commands = Mutex()
    private val refreshes = Mutex()
    private var request: Job? = null
    private var returnJob: Job? = null
    private var takeoverJob: Job? = null
    private var leaveGroupJob: Job? = null
    private var clockJob: Job? = null
    private var outgoing: OutgoingHandoff? = null
    private var incoming: IncomingHandoff? = null
    val localHandoffId
        get() = incoming?.id

    private data class OutgoingHandoff(
        val session: Session,
        val targetId: String,
        val id: String,
        val source: PlaybackCheckpoint,
    )

    private data class IncomingHandoff(
        val id: String,
        val checkpoint: PlaybackCheckpoint?,
        val lyrics: LyricDocument,
        val paused: Boolean,
        val state: PlaybackSessionState,
    )

    init {
        scope.launch {
            for (request in volumeRequests) {
                try {
                    commands.withLock {
                        if (stillSelected(request.session, request.deviceId, explicit = false)) {
                            repository.setVolume(request.session, request.deviceId, request.percent)
                        }
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (stillSelected(request.session, request.deviceId, explicit = false)) {
                        mutable.update { it.copy(failed = true) }
                    }
                }
                delay(100)
            }
        }
        scope.launch {
            var cachedSession: Session? = null
            val cache = mutableMapOf<String, Item>()
            combine(
                    sessions.current,
                    target.map { it?.entries.orEmpty() }.distinctUntilChanged(),
                ) { session, entries ->
                    session to entries
                }
                .collectLatest { (session, entries) ->
                    if (session != cachedSession) {
                        cache.clear()
                        cachedSession = session
                        resolvedQueueItems.value = emptyMap()
                    }
                    if (session == null) return@collectLatest
                    val ids = entries.map { it.id }.distinctBy { it.normalizedPlaybackItemId() }
                    val needed = ids.mapTo(mutableSetOf()) { it.normalizedPlaybackItemId() }
                    cache.keys.retainAll(needed)
                    resolvedQueueItems.value = cache.toMap()
                    val missing = ids.filterNot { it.normalizedPlaybackItemId() in cache }
                    try {
                        for (batch in missing.chunked(100)) {
                            catalog
                                .byIds(session, batch)
                                .filter { it.type == "Audio" }
                                .associateByTo(cache) { it.id.normalizedPlaybackItemId() }
                            resolvedQueueItems.value = cache.toMap()
                        }
                    } catch (error: CancellationException) {
                        throw error
                    } catch (_: Exception) {
                        // The catalog already available to the player can still resolve queue rows.
                    }
                }
        }
        scope.launch {
            sessions.current.collectLatest { session ->
                request?.cancel()
                trackPreviewTimeout?.cancel()
                trackPreview.value = null
                clearVolumePreview?.cancel()
                volumePreview.value = null
                returnJob?.cancel()
                takeoverJob?.cancel()
                leaveGroupJob?.cancel()
                clockJob?.cancel()
                clockJob = null
                outgoing = null
                incoming = null
                mutable.value = RemotePlaybackState()
                if (session == null) return@collectLatest
                while (isActive) {
                    refresh(session)
                    delay(if (state.value.targetId == null) 4_000 else 1_500)
                }
            }
        }
    }

    fun refresh() {
        request?.cancel()
        val session = sessions.current.value ?: return
        request = scope.launch { refresh(session) }
    }

    private suspend fun refresh(session: Session) = refreshes.withLock {
        if (sessions.current.value != session) return@withLock
        try {
            val devices = repository.playbackDevices(session)
            if (sessions.current.value != session) return@withLock
            mutable.update { it.withDevices(devices, monotonicMillis()) }
            trackPreview.value?.let { preview ->
                if (devices.any(preview::confirmedBy)) trackPreview.compareAndSet(preview, null)
            }
            if (
                mutable.value.clock == null && clockJob == null && devices.any { it.item != null }
            ) {
                clockJob = scope.launch { updateClock(session) }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            if (sessions.current.value == session) mutable.update { it.copy(failed = true) }
        }
    }

    private suspend fun updateClock(session: Session) {
        val start = monotonicMillis()
        try {
            val time = serverTime(session) ?: return
            val end = monotonicMillis()
            if (sessions.current.value == session) {
                val serverMs =
                    time.requestReceptionEpochMs +
                        (time.responseTransmissionEpochMs - time.requestReceptionEpochMs) / 2
                mutable.update {
                    it.copy(clock = RemoteServerClock(serverMs, start + (end - start) / 2))
                }
            }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            // Use receipt time if the server does not expose a clock.
        }
    }

    fun select(deviceId: String?) {
        if (takeoverJob?.isActive == true) return
        if (deviceId != effectiveTargetId()) trackPreview.value = null
        val handoff = outgoing
        if (handoff != null && deviceId != handoff.targetId) {
            returnFromHandoff(handoff, deviceId)
            return
        }
        if (deviceId == null) {
            val activeId = effectiveTargetId()
            val source = mutable.value.devices.firstOrNull { it.id == activeId }
            if (source?.audioItem != null) {
                takeOverPlayback(source)
            } else {
                selectLocal()
            }
            return
        }
        val session = sessions.current.value ?: return
        val target = mutable.value.devices.firstOrNull { it.id == deviceId } ?: return
        if (listening.value.active) {
            if (leaveGroupJob?.isActive == true) return
            leaveGroupJob = scope.launch {
                try {
                    leaveListening()
                    if (sessions.current.value == session && !listening.value.active)
                        select(deviceId)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (sessions.current.value == session) mutable.update { it.copy(failed = true) }
                }
            }
            return
        }
        if (!canControl()) {
            mutable.update { it.copy(failed = true) }
            return
        }
        if (mutable.value.selectedId == deviceId) return
        val playing = !runtime.playback.value.paused
        val source =
            if (playing && (target.supportsHandoff || target.item == null))
                captureCheckpoint(runtime.snapshot().positionMs)
            else null
        mutable.update {
            it.copy(
                selectedId = deviceId,
                preferLocal = false,
                failed = false,
                transfer = source?.let { checkpoint -> RemoteTransfer(target, checkpoint) },
            )
        }
        if (source != null) {
            val transfer =
                if (target.supportsHandoff)
                    OutgoingHandoff(session, target.id, Random.nextLong().toString(), source)
                else null
            outgoing = transfer
            playOnTarget(
                target.id,
                true,
                source.queue,
                source.index,
                source.positionMs,
                RemoteQueueMode.PlayNow,
                transfer,
            )
        } else if (playing) {
            playback.setPaused(true)
        } else if (target.supportsHandoff) {
            dispatch(deviceId, explicit = true) { repository.selectOutput(it, deviceId) }
        }
    }

    private fun selectLocal() {
        mutable.update {
            it.copy(
                selectedId = null,
                preferLocal = true,
                failed = false,
                transfer = null,
                takingOverFrom = null,
            )
        }
    }

    private fun takeOverPlayback(source: RemotePlaybackDevice) {
        val session = sessions.current.value ?: return
        takeoverJob = scope.launch {
            commands.withLock {
                if (!stillSelected(session, source.id, explicit = false)) return@withLock
                val selection = mutable.value
                mutable.update { it.copy(takingOverFrom = source.id, failed = false) }
                val previousAudio = runtime.playback.value
                val previousState = playback.state.value
                val previous = captureCheckpoint(previousAudio.positionMs)
                var switched = false
                var localReady = false
                try {
                    val target = readDevice(session, source.id)
                    check(target.audioItem != null)
                    val sampledAt = sampleTime(target)
                    // An independent device's queue takes precedence. Preserve this player's modes.
                    val fallback =
                        selection.transfer?.source
                            ?: PlaybackCheckpoint(
                                emptyList(),
                                -1,
                                0L,
                                autoPlay = previousState.autoPlay,
                                autoMix = previousState.autoMix,
                                repeat = previousState.repeat,
                                repeatOne = previousState.repeatOne,
                                history = previousState.history,
                            )
                    val checkpoint = readRemoteQueue(session, target, sampledAt, fallback)
                    if (!stillSelected(session, source.id, explicit = false)) return@withLock
                    val play = target.playback?.paused != true
                    selectLocal()
                    switched = true
                    restoreLocal(checkpoint, LyricDocument(), paused = !play)
                    if (play) {
                        val revision = playback.revision
                        val ready = awaitLocalOutput(revision, checkpoint.positionMs)
                        if (sessions.current.value != session || playback.revision != revision)
                            return@withLock
                        check(ready)
                        val latest = readDevice(session, source.id)
                        if (sessions.current.value != session || playback.revision != revision)
                            return@withLock
                        check(
                            latest.audioItem?.id?.normalizedPlaybackItemId() ==
                                target.audioItem?.id?.normalizedPlaybackItemId() &&
                                (target.playingEntryId == null ||
                                    latest.playingEntryId == target.playingEntryId)
                        )
                        val remotePosition = remotePosition(latest, sampleTime(latest))
                        if (latest.playback?.paused != true) {
                            if (target.supportsHandoff) repository.selectOutput(session, source.id)
                            repository.controlDevice(
                                session,
                                source.id,
                                RemotePlaybackCommand.Transport(RemoteTransport.Pause),
                            )
                        }
                        localReady = true
                        if (
                            sessions.current.value == session &&
                                playback.revision == revision &&
                                latest.playback?.ticks != null &&
                                abs(remotePosition - runtime.playback.value.positionMs) > 750L
                        )
                            playback.seek(remotePosition)
                    }
                    refresh(session)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (sessions.current.value == session) {
                        if (switched && !localReady) {
                            restoreLocal(previous, previousState.lyrics, previousAudio.paused)
                            if (previous == null) playback.restoreSession(previousState)
                            mutable.update {
                                it.copy(
                                    selectedId = selection.selectedId,
                                    preferLocal = selection.preferLocal,
                                    transfer = selection.transfer,
                                    failed = true,
                                )
                            }
                        } else mutable.update { it.copy(failed = true) }
                    }
                } finally {
                    if (sessions.current.value == session) {
                        mutable.update { it.copy(takingOverFrom = null) }
                    }
                }
            }
        }
    }

    private suspend fun readDevice(session: Session, id: String): RemotePlaybackDevice =
        repository.playbackDevices(session).firstOrNull { it.id == id }
            ?: error("Playback device is unavailable")

    private fun sampleTime(device: RemotePlaybackDevice): Long {
        val now = monotonicMillis()
        return mutable.value.clock?.sampleTime(device.activityTime, now) ?: now
    }

    private suspend fun readRemoteQueue(
        session: Session,
        device: RemotePlaybackDevice,
        sampledAt: Long,
        fallback: PlaybackCheckpoint,
    ): PlaybackCheckpoint {
        val currentId = device.audioItem?.id?.normalizedPlaybackItemId() ?: return fallback
        val cached =
            fallback.queue.associateBy { it.id.normalizedPlaybackItemId() } +
                resolvedQueueItems.value
        val missing =
            device.queue
                .map { it.id }
                .distinctBy { it.normalizedPlaybackItemId() }
                .filterNot {
                    val id = it.normalizedPlaybackItemId()
                    id == currentId || id in cached
                }
        val tracks =
            cached +
                missing
                    .chunked(100)
                    .flatMap { catalog.byIds(session, it) }
                    .filter { it.type == "Audio" }
                    .associateBy { it.id.normalizedPlaybackItemId() }
        return fallback.withRemoteQueue(device, tracks, remotePosition(device, sampledAt))
    }

    private fun remotePosition(device: RemotePlaybackDevice, sampledAt: Long): Long {
        val ticks = device.playback?.ticks ?: return 0L
        val elapsed = if (device.playback?.paused == true) 0L else monotonicMillis() - sampledAt
        return ticks / 10_000L + elapsed
    }

    private suspend fun awaitLocalOutput(revision: Long, startMs: Long): Boolean =
        withTimeoutOrNull(15_000) {
            runtime.playback
                .first { audio ->
                    audio.revision != revision ||
                        audio.failed ||
                        audio.ended ||
                        (!audio.paused && !audio.buffering && audio.positionMs > startMs)
                }
                .let { it.revision == revision && !it.failed && !it.ended }
        } == true

    suspend fun prepareForSyncPlay() {
        if (listening.value.active) return
        outgoing?.let {
            returnFromHandoff(it, null)
            returnJob?.join()
        }
        val resumeLocal = outgoing != null
        outgoing = null
        mutable.update { it.copy(selectedId = null, failed = false, transfer = null) }
        if (resumeLocal) playback.setPaused(false)

        incoming?.let { previous ->
            incoming = null
            restoreLocal(previous.checkpoint, previous.lyrics, previous.paused)
            if (previous.checkpoint == null) playback.restoreSession(previous.state)
        }
        if (playback.state.value.buffering) {
            withTimeoutOrNull(15_000) { playback.state.first { !it.buffering } }
        }
    }

    private fun returnFromHandoff(transfer: OutgoingHandoff, nextDevice: String?) {
        if (returnJob?.isActive == true) return
        returnJob = scope.launch {
            val previousAudio = runtime.playback.value
            val previousLyrics = playback.state.value.lyrics
            val previous = captureCheckpoint(previousAudio.positionMs)
            var localRevision: Long? = null
            try {
                commands.withLock {
                    if (outgoing != transfer || sessions.current.value != transfer.session)
                        return@launch
                    mutable.update { current ->
                        current.copy(
                            transfer = current.transfer?.copy(buffering = true, returning = true)
                        )
                    }
                    val target = readDevice(transfer.session, transfer.targetId)
                    val sampledAt = sampleTime(target)
                    val current = target.audioItem
                    if (
                        current != null &&
                            target.playingEntryId?.startsWith("${transfer.id}/") != true
                    ) {
                        outgoing = null
                        selectLocal()
                        playback.setPaused(false)
                        return@withLock
                    }
                    val paused = current == null || target.playback?.paused != false
                    val resumed =
                        readRemoteQueue(transfer.session, target, sampledAt, transfer.source)
                    if (sessions.current.value != transfer.session || outgoing != transfer)
                        return@withLock
                    restoreLocal(resumed, LyricDocument(), paused)
                    val revision = playback.revision
                    localRevision = revision
                    if (!paused)
                        check(awaitLocalOutput(revision, runtime.playback.value.positionMs))
                    if (sessions.current.value != transfer.session || playback.revision != revision)
                        return@withLock
                    repository.handoff(
                        transfer.session,
                        transfer.targetId,
                        RemotePlaybackCommand.Handoff(transfer.id, restore = true),
                    )
                    if (sessions.current.value != transfer.session) return@launch
                    outgoing = null
                    selectLocal()
                }
                if (nextDevice != null) {
                    withTimeoutOrNull(15_000) { playback.state.first { !it.buffering } }
                    if (sessions.current.value == transfer.session) select(nextDevice)
                }
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                if (sessions.current.value == transfer.session) {
                    if (localRevision == playback.revision)
                        restoreLocal(previous, previousLyrics, previousAudio.paused)
                    mutable.update {
                        it.copy(
                            failed = true,
                            transfer = it.transfer?.copy(buffering = false, returning = false),
                        )
                    }
                }
            }
        }
    }

    fun play(
        items: List<Item>,
        index: Int = 0,
        positionMs: Long = 0,
        mode: RemoteQueueMode = RemoteQueueMode.PlayNow,
    ): Boolean {
        val target = mutable.value.selectedId ?: return false
        return playOnTarget(target, true, items, index, positionMs, mode)
    }

    fun playQueue(deviceId: String, items: List<Item>, index: Int, entryId: String?) {
        if (effectiveTargetId() != deviceId || mutable.value.transfer?.buffering == true) return
        val item = items.getOrNull(index) ?: return
        val device = mutable.value.devices.firstOrNull { it.id == deviceId } ?: return
        val entry = PlaybackQueueEntry(item.id, entryId)
        if (entryId != null && !entryId.startsWith("source:") && device.supportsHandoff) {
            val preview = showTrackPreview(deviceId, entry, item, matchEntryId = true)
            dispatch(deviceId, preview = preview) {
                repository.jumpToQueueEntry(it, deviceId, entryId)
            }
            return
        }
        if (item.type != "Audio" || !jellyfinId.matches(item.id)) return
        val preview = showTrackPreview(deviceId, entry, item, matchEntryId = false)
        if (
            !playOnTarget(
                deviceId,
                false,
                items,
                index,
                0L,
                RemoteQueueMode.PlayNow,
                preview = preview,
            )
        )
            trackPreview.compareAndSet(preview, null)
    }

    private fun playOnTarget(
        target: String,
        explicit: Boolean,
        items: List<Item>,
        index: Int,
        positionMs: Long,
        mode: RemoteQueueMode,
        transfer: OutgoingHandoff? = null,
        preview: TrackPreview? = null,
    ): Boolean {
        val device = mutable.value.devices.firstOrNull { it.id == target } ?: return false
        if (!canControl()) return false
        val playable =
            items.withIndex().filter { (_, item) ->
                item.type == "Audio" && jellyfinId.matches(item.id)
            }
        val start = playable.indexOfFirst { it.index >= index }
        if (start < 0) {
            failTransfer(target)
            return true
        }
        val firstIndex =
            if (mode == RemoteQueueMode.PlayNow && device.client == "Bell")
                (start - 20).coerceAtLeast(0)
            else start
        val ids = playable.drop(firstIndex).map { it.value.id }
        dispatch(target, explicit, preview) { session ->
            if (transfer != null) {
                repository.handoff(
                    session,
                    target,
                    RemotePlaybackCommand.Handoff(
                        transfer.id,
                        restore = false,
                        RemotePlaybackCommand.Play(
                            playable.map { it.value.id },
                            mode,
                            start,
                            positionMs,
                        ),
                        options =
                            RemoteHandoffOptions(
                                transfer.source.autoPlay,
                                transfer.source.repeat,
                                transfer.source.repeatOne,
                            ),
                    ),
                )
                val confirmed =
                    withTimeoutOrNull(12_000) {
                        state.first { remote ->
                            remote.devices.any {
                                it.id == target &&
                                    it.playingEntryId?.startsWith("${transfer.id}/") == true &&
                                    it.playback?.let { status ->
                                        !status.paused &&
                                            (status.ticks ?: 0L) / 10_000L > positionMs
                                    } == true
                            }
                        }
                    } != null
                if (!stillSelected(session, target, explicit)) return@dispatch
                if (!confirmed) {
                    failTransfer(target)
                    repository.handoff(
                        session,
                        target,
                        RemotePlaybackCommand.Handoff(transfer.id, restore = true),
                    )
                } else {
                    playback.setPaused(true)
                    finishTransfer(target)
                }
                return@dispatch
            }
            val batches = ids.chunked(80)
            val position = positionMs.takeIf { playable[start].index == index } ?: 0
            // Jellyfin accepts item IDs in the request URL, so send long queues in bounded batches.
            // PlayNext inserts at the head of the upcoming queue, making its batch order
            // significant.
            val orderedBatches =
                when {
                    mode == RemoteQueueMode.PlayNext -> batches.asReversed()
                    mode == RemoteQueueMode.PlayNow && device.client != "Bell" -> batches.take(1)
                    else -> batches
                }
            for ((batchIndex, batch) in orderedBatches.withIndex()) {
                if (!stillSelected(session, target, explicit)) return@dispatch
                val batchMode =
                    if (batchIndex > 0 && mode == RemoteQueueMode.PlayNow) RemoteQueueMode.PlayLast
                    else mode
                repository.playOnDevice(
                    session,
                    target,
                    RemotePlaybackCommand.Play(
                        batch,
                        batchMode,
                        if (batchIndex == 0) start - firstIndex else 0,
                        position,
                    ),
                )
            }
            // Standard Jellyfin clients acknowledge PlayNow through their session report.
            if (
                mode == RemoteQueueMode.PlayNow &&
                    mutable.value.transfer?.let { it.device.id == target && it.buffering } == true
            ) {
                val expected = playable[start].value.id.normalizedPlaybackItemId()
                val confirmed =
                    withTimeoutOrNull(12_000) {
                        state.first { remote ->
                            remote.devices.any {
                                it.id == target &&
                                    it.audioItem?.id?.normalizedPlaybackItemId() == expected &&
                                    it.playback?.let { status ->
                                        !status.paused &&
                                            (status.ticks?.let { ticks ->
                                                ticks / 10_000L > position
                                            } ?: true)
                                    } == true
                            }
                        }
                    } != null
                if (!stillSelected(session, target, explicit)) return@dispatch
                if (!confirmed) {
                    failTransfer(target)
                    return@dispatch
                }
                finishTransfer(target)
            }
            if (
                mode == RemoteQueueMode.PlayNow &&
                    stillSelected(session, target, explicit) &&
                    !runtime.playback.value.paused
            )
                playback.setPaused(true)
        }
        return true
    }

    private fun finishTransfer(target: String) {
        mutable.update { current ->
            if (current.transfer?.device?.id != target) current
            else
                current.copy(transfer = current.transfer.copy(buffering = false, returning = false))
        }
    }

    private fun failTransfer(target: String) {
        val transfer = mutable.value.transfer
        if (transfer?.device?.id == target && transfer.buffering && !transfer.returning) {
            outgoing = null
            mutable.update {
                it.copy(selectedId = null, preferLocal = true, failed = true, transfer = null)
            }
        } else {
            mutable.update { it.copy(failed = true) }
        }
    }

    fun transport(
        action: RemoteTransport,
        positionMs: Long? = null,
        knownTracks: List<Item> = emptyList(),
    ): Boolean {
        val target = effectiveTargetId() ?: return false
        val device = mutable.value.devices.firstOrNull { it.id == target }
        if (
            action == RemoteTransport.Seek &&
                (device?.playback?.canSeek != true || trackPreview.value?.deviceId == target)
        )
            return true
        val preview = device?.let { previewAdjacentTrack(it, action, knownTracks) }
        dispatch(target, preview = preview) { session ->
            repository.controlDevice(
                session,
                target,
                RemotePlaybackCommand.Transport(action, positionMs),
            )
            val item = device?.audioItem
            if (
                action == RemoteTransport.Seek &&
                    positionMs != null &&
                    item != null &&
                    stillSelected(session, target, explicit = false)
            ) {
                mutable.update {
                    it.copy(seek = RemoteSeek(target, item.id, positionMs, monotonicMillis()))
                }
            }
        }
        return true
    }

    private fun previewAdjacentTrack(
        device: RemotePlaybackDevice,
        action: RemoteTransport,
        knownTracks: List<Item>,
    ): TrackPreview? {
        val direction =
            when (action) {
                RemoteTransport.NextTrack -> 1
                RemoteTransport.PreviousTrack -> -1
                else -> return null
            }
        val target =
            state.value.playerDevice()?.takeIf { it.id == device.id && !it.buffering }
                ?: return null
        val pending = trackPreview.value?.takeIf { it.deviceId == device.id }
        val previousRestarts =
            direction < 0 &&
                device.client == "Bell" &&
                pending == null &&
                remotePosition(device, state.value.positionSampledAt(device)) > 3_000L
        if (previousRestarts) return null
        val currentEntryId = if (pending == null) target.playingEntryId else pending.entry.entryId
        val currentId =
            (pending?.item ?: target.item)?.id?.normalizedPlaybackItemId() ?: return null
        val currentIndex =
            target.entries
                .indexOfFirst {
                    currentEntryId != null && it.entryId == currentEntryId
                }
                .takeIf { it >= 0 }
                ?: target.entries.indexOfFirst {
                    it.id.normalizedPlaybackItemId() == currentId
                }
        if (currentIndex < 0) return null
        val entry = target.entries.getOrNull(currentIndex + direction) ?: return null
        val id = entry.id.normalizedPlaybackItemId()
        val item =
            target.queueItems[id]
                ?: resolvedQueueItems.value[id]
                ?: knownTracks.firstOrNull { it.id.normalizedPlaybackItemId() == id }
                ?: return null
        return showTrackPreview(
            device.id,
            entry,
            item,
            matchEntryId = entry.entryId?.startsWith("source:") != true,
        )
    }

    private fun showTrackPreview(
        deviceId: String,
        entry: PlaybackQueueEntry,
        item: Item,
        matchEntryId: Boolean,
    ): TrackPreview {
        val preview = TrackPreview(deviceId, entry, item, matchEntryId)
        trackPreview.value = preview
        trackPreviewTimeout?.cancel()
        trackPreviewTimeout = scope.launch {
            delay(5_000)
            trackPreview.compareAndSet(preview, null)
        }
        return preview
    }

    fun setVolume(fraction: Float) {
        val session = sessions.current.value ?: return
        val targetId = effectiveTargetId() ?: return
        val device = mutable.value.devices.firstOrNull { it.id == targetId } ?: return
        if ("SetVolume" !in device.commands) return
        val next = VolumeRequest(session, targetId, (fraction.coerceIn(0f, 1f) * 100).roundToInt())
        if (volumePreview.value == next) return
        volumePreview.value = next
        volumeRequests.trySend(next)
        clearVolumePreview?.cancel()
        clearVolumePreview = scope.launch {
            delay(2_000)
            volumePreview.compareAndSet(next, null)
        }
    }

    private fun canControl() = !listening.value.active && !listening.value.busy

    private fun effectiveTargetId(): String? {
        if (!canControl()) return null
        val localIdle = runtime.playback.value.paused && !playback.state.value.buffering
        return mutable.value.copy(followRemote = localIdle).targetId
    }

    private fun stillSelected(session: Session, target: String, explicit: Boolean) =
        sessions.current.value == session &&
            canControl() &&
            (if (explicit) mutable.value.selectedId else effectiveTargetId()) == target

    private fun dispatch(
        target: String,
        explicit: Boolean = false,
        preview: TrackPreview? = null,
        send: suspend (Session) -> Unit,
    ) {
        val session = sessions.current.value ?: return
        scope.launch {
            commands.withLock {
                if (!stillSelected(session, target, explicit)) {
                    if (preview != null) trackPreview.compareAndSet(preview, null)
                    return@withLock
                }
                try {
                    send(session)
                    if (stillSelected(session, target, explicit)) refresh(session)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (preview != null) trackPreview.compareAndSet(preview, null)
                    if (stillSelected(session, target, explicit)) {
                        failTransfer(target)
                    }
                }
            }
        }
    }

    suspend fun receive(session: Session, command: RemotePlaybackCommand) {
        if (sessions.current.value != session) return
        if (command is RemotePlaybackCommand.SetVolume) {
            deviceVolume?.set(command.percent / 100f)
            if (deviceVolume != null) reportVolume()
            return
        }
        if (listening.value.busy) return
        if (listening.value.active) {
            val handoff = command is RemotePlaybackCommand.Handoff && !command.restore
            if (!handoff && command != RemotePlaybackCommand.SelectOutput) return
            leaveListening()
            if (sessions.current.value != session || !canControl()) return
        }
        when (command) {
            RemotePlaybackCommand.SelectOutput -> Unit
            is RemotePlaybackCommand.JumpToQueueEntry -> {
                val key =
                    (localHandoffId?.let { command.entryId.removePrefix("$it/") }
                            ?: command.entryId)
                        .toLongOrNull() ?: return
                val local = queue.state.value
                val index = local.keys.indexOf(key)
                if (index >= 0) {
                    mutable.update { it.copy(selectedId = null, failed = false) }
                    playback.play(local.items, index)
                }
            }
            is RemotePlaybackCommand.SetVolume -> Unit
            is RemotePlaybackCommand.Handoff -> {
                if (command.restore) {
                    val previous = incoming?.takeIf { it.id == command.id } ?: return
                    incoming = null
                    mutable.update {
                        it.copy(selectedId = null, preferLocal = true, failed = false)
                    }
                    restoreLocal(previous.checkpoint, previous.lyrics, previous.paused)
                    if (previous.checkpoint == null) playback.restoreSession(previous.state)
                } else if (incoming == null) {
                    val commandPlay = command.play ?: return
                    val projection = playback.state.value
                    val audio = runtime.playback.value
                    incoming =
                        IncomingHandoff(
                            command.id,
                            captureCheckpoint(audio.positionMs),
                            projection.lyrics,
                            audio.paused,
                            projection,
                        )
                    command.options?.let {
                        playback.restoreSession(
                            projection.copy(
                                autoPlay = it.autoPlay,
                                repeat = it.repeat,
                                repeatOne = it.repeatOne,
                            )
                        )
                    }
                    receive(session, commandPlay)
                }
            }
            is RemotePlaybackCommand.Play -> {
                val found =
                    command.ids
                        .distinct()
                        .chunked(100)
                        .flatMap { catalog.byIds(session, it) }
                        .filter { it.type == "Audio" }
                        .associateBy { it.id.normalizedPlaybackItemId() }
                if (sessions.current.value != session || !canControl()) return
                val ordered =
                    command.ids.withIndex().mapNotNull {
                        val item =
                            found[it.value.normalizedPlaybackItemId()] ?: return@mapNotNull null
                        IndexedValue(it.index, item)
                    }
                if (ordered.isEmpty()) return
                mutable.update { it.copy(selectedId = null, failed = false) }
                val items = ordered.map { it.value }
                when (command.mode) {
                    RemoteQueueMode.PlayNow -> {
                        val index =
                            ordered.indexOfFirst { it.index >= command.index }.coerceAtLeast(0)
                        playback.play(
                            items,
                            index,
                            command.positionMs.takeIf {
                                ordered[index].index == command.index
                            } ?: 0,
                        )
                    }
                    RemoteQueueMode.PlayNext -> queue.enqueue(items, next = true)
                    RemoteQueueMode.PlayLast -> queue.enqueue(items)
                }
            }
            is RemotePlaybackCommand.Transport -> {
                mutable.update { it.copy(selectedId = null, failed = false) }
                when (command.action) {
                    RemoteTransport.Pause -> playback.setPaused(true)
                    RemoteTransport.Unpause -> playback.setPaused(false)
                    RemoteTransport.PlayPause -> playback.toggle()
                    RemoteTransport.Stop -> playback.stopLocalPlayback()
                    RemoteTransport.NextTrack -> navigation.next()
                    RemoteTransport.PreviousTrack -> navigation.previous()
                    RemoteTransport.Seek -> command.positionMs?.let(playback::seek)
                }
            }
        }
    }

    private fun captureCheckpoint(positionMs: Long): PlaybackCheckpoint? {
        val local = queue.state.value
        if (local.currentIndex !in local.items.indices) return null
        val projection = playback.state.value
        return PlaybackCheckpoint(
            local.items,
            local.currentIndex,
            positionMs,
            shuffle = projection.shuffle,
            repeat = projection.repeat,
            repeatOne = projection.repeatOne,
            queueKeys = local.keys,
            history = projection.history,
            manualQueueCount = local.manualCount,
            stationSeed = local.stationSeed,
            context = projection.queueContext,
            autoPlay = projection.autoPlay,
            autoMix = projection.autoMix,
            unshuffledKeys = queue.shuffleOrder,
        )
    }

    private fun restoreLocal(
        checkpoint: PlaybackCheckpoint?,
        lyrics: LyricDocument,
        paused: Boolean,
    ) {
        playback.stopLocalPlayback()
        if (checkpoint != null && playback.restoreCheckpoint(checkpoint, lyrics) && !paused)
            playback.resumeRestoredPlayback()
        runtime.persistPlaybackNow()
    }

    private companion object {
        val jellyfinId =
            Regex("[a-fA-F0-9]{32}|[a-fA-F0-9]{8}(?:-[a-fA-F0-9]{4}){3}-[a-fA-F0-9]{12}")
    }
}
