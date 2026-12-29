// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayServerTime
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemoteHandoffOptions
import com.mocharealm.bell.domain.repository.RemoteOutputFollow
import com.mocharealm.bell.domain.repository.RemoteFollowSignal
import com.mocharealm.bell.domain.repository.RemoteFollowSignal.Phase
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.repository.sameRemotePlaybackOwner
import com.mocharealm.bell.domain.time.monotonicMillis
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.random.Random
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow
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
        overlap = overlap?.takeIf { !buffering && !showSource && !hasFreshSeek(device.id, monotonicMillis()) &&
            it.matches(device.id, item?.id, entryId, monotonicMillis()) },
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
    private val foreground: StateFlow<Boolean> = MutableStateFlow(true),
    private val discoveryEvents: Flow<Unit> = emptyFlow(),
) {
    private val mutable = MutableStateFlow(RemotePlaybackState())
    private val discoveryWake = Channel<Unit>(Channel.CONFLATED)
    private data class ResolvedQueueItems(
        val accountScope: RemotePlaybackAccountScope,
        val targetId: String,
        val items: Map<String, Item>,
    )
    private val resolvedQueueItems = MutableStateFlow<ResolvedQueueItems?>(null)
    private val trackPreview = MutableStateFlow<TrackPreview?>(null)
    private var trackPreviewTimeout: Job? = null
    private val volumePreview = MutableStateFlow<VolumeRequest?>(null)
    private val volumeRequests = Channel<VolumeRequest>(Channel.CONFLATED)
    private var clearVolumePreview: Job? = null

    private data class VolumeRequest(val session: Session, val deviceId: String, val percent: Int)

    private class TrackPreview(
        val accountScope: RemotePlaybackAccountScope?,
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

    private val overlapRelay = RemoteOverlapRelay(
        scope, sessions.current, repository, mutable, { runtime.playback.value.paused && !playback.state.value.buffering }, runtime.playback, queue.state,
        { localHandoffId }, listening.map { it.active || it.busy }.distinctUntilChanged(), foreground,
    )

    val state: StateFlow<RemotePlaybackState> =
        combine(
                combine(mutable, sessions.current) { remote, session ->
                    remote.takeIf { it.belongsTo(session) } ?: RemotePlaybackState()
                },
                runtime.playback.map { it.paused }.distinctUntilChanged(),
                playback.state.map { it.buffering }.distinctUntilChanged(),
                listening.map { it.active || it.busy }.distinctUntilChanged(),
                overlapRelay.subscribed,
            ) { remote, paused, buffering, inGroup, overlap ->
                if (inGroup) remote.copy(selectedId = null, followRemote = false, overlap = null)
                else remote.copy(followRemote = paused && !buffering,
                    overlap = overlap?.takeIf { sample ->
                        sample.accountScope == remote.accountScope &&
                            remote.devices.any { it.id == sample.deviceId }
                    })
            }
            .stateIn(scope, SharingStarted.Eagerly, RemotePlaybackState())
    private val target = state.map { it.accountScope to it.playerDevice() }.distinctUntilChanged()

    val playerTarget: StateFlow<RemotePlayerTarget?> =
        combine(target, resolvedQueueItems, volumePreview, trackPreview) {
                (account, device),
                items,
                volume,
                track ->
                if (account?.matches(sessions.current.value) != true) return@combine null
                val pending = track?.takeIf { it.accountScope == account && it.deviceId == device?.id }
                device?.copy(
                    accountScope = account,
                    item = pending?.item ?: device.item,
                    playingEntryId =
                        if (pending == null) device.playingEntryId else pending.entry.entryId,
                    canSeek = pending == null && device.canSeek,
                    buffering = device.buffering || pending != null,
                    awaitingTrack = pending != null,
                    overlap = if (pending == null) device.overlap else null,
                    queueItems = device.queueItems +
                        items?.takeIf { it.accountScope == account && it.targetId == device.id }?.items.orEmpty(),
                    volume =
                        volume?.takeIf { it.session == sessions.current.value && it.deviceId == device.id }?.percent?.div(100f)
                            ?: device.volume,
                )
            }
            .stateIn(scope, SharingStarted.Eagerly, null)

    private val commands = Mutex()
    private val refreshes = Mutex()
    private var request: Job? = null
    private var stationRequest: Any? = null
    private var returnJob: Job? = null
    private var takeoverJob: Job? = null
    private var leaveGroupJob: Job? = null
    private var clockJob: Job? = null
    private var outgoing: OutgoingHandoff? = null
    private var incoming: IncomingHandoff? = null
    private var followJob: Job? = null
    private var prepareOutputJob: Job? = null
    private var sourceReservation: FollowReservation? = null
    private var readyOutput: FollowReservation? = null
    private var outputProbe: FollowReservation? = null
    private var waitingController: RemoteOutputFollow? = null
    private val controllerReplies = MutableStateFlow<Set<Phase>>(emptySet())
    private var waitingAnswer: RemoteFollowSignal? = null
    private val answer = MutableStateFlow<RemoteFollowSignal?>(null)
    private val followedProofs = LinkedHashSet<String>()

    private data class FollowReservation(
        val session: Session, val body: RemoteOutputFollow, val revision: Long, val entryKey: Long?, val expiresAt: Long,
    )

    // Legacy handoff reporting stays unchanged. New moves keep their nonce
    // entirely inside directed Bell commands, never in server queue identity.
    val localHandoffId get() = incoming?.takeUnless { it.privateFollow }?.id

    @OptIn(ExperimentalUuidApi::class)
    private fun newFollowProof() = Uuid.random().toString()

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
        val privateFollow: Boolean = false,
        val privateExpiresAt: Long? = null,
        val privateRevision: Long? = null,
    )

    init {
        scope.launch { foreground.collect { discoveryWake.trySend(Unit) } }
        scope.launch { discoveryEvents.collect { discoveryWake.trySend(Unit) } }
        scope.launch {
            combine(runtime.playback.map { it.paused }.distinctUntilChanged(), listening) { paused, group ->
                !paused || group.active || group.busy
            }.distinctUntilChanged().collectLatest { localOrGroup ->
                if (localOrGroup && (!runtime.playback.value.paused || !canControl())) {
                    mutable.update {
                        if (it.handoffFollowId == null) it
                        else it.copy(handoffFollowId = null, preferLocal = true)
                    }
                }
            }
        }
        scope.launch {
            for (request in volumeRequests) {
                try {
                    commands.withLock {
                        if (stillSelected(request.session, request.deviceId, explicit = false)) {
                            repository.setVolume(request.session, request.deviceId, request.percent)
                            discoveryWake.trySend(Unit)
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
            var cacheScope: RemotePlaybackAccountScope? = null
            var cacheTarget: String? = null
            val cache = mutableMapOf<String, Item>()
            combine(sessions.current, target) { session, (account, device) ->
                if (session != null && account?.matches(session) == true && device != null)
                    Triple(session, account, device.id to device.entries)
                else null
            }.distinctUntilChanged().collectLatest { requested ->
                if (requested == null) {
                    cache.clear()
                    cacheScope = null
                    cacheTarget = null
                    resolvedQueueItems.value = null
                    return@collectLatest
                }
                val (session, account, request) = requested
                val (deviceId, entries) = request
                if (cacheScope != account || cacheTarget != deviceId) {
                    cache.clear()
                    cacheScope = account
                    cacheTarget = deviceId
                }
                if (sessions.current.value != session) return@collectLatest
                val ids = entries.map { it.id }.distinctBy { it.normalizedPlaybackItemId() }
                val needed = ids.mapTo(mutableSetOf()) { it.normalizedPlaybackItemId() }
                cache.keys.retainAll(needed)
                resolvedQueueItems.value = ResolvedQueueItems(account, deviceId, cache.toMap())
                val missing = ids.filterNot { it.normalizedPlaybackItemId() in cache }
                try {
                    for (batch in missing.chunked(100)) {
                        if (sessions.current.value != session) return@collectLatest
                        val songs = catalog.byIds(session, batch)
                        if (sessions.current.value != session) return@collectLatest
                        songs.filter { it.type == "Audio" }
                            .associateByTo(cache) { it.id.normalizedPlaybackItemId() }
                        resolvedQueueItems.value = ResolvedQueueItems(account, deviceId, cache.toMap())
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
                stationRequest = null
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
                followJob?.cancel()
                prepareOutputJob?.cancel()
                sourceReservation = null
                readyOutput = null
                outputProbe = null
                waitingController = null
                controllerReplies.value = emptySet()
                waitingAnswer = null
                answer.value = null
                followedProofs.clear()
                resolvedQueueItems.value = null
                mutable.value = RemotePlaybackState(accountScope = session?.let(::RemotePlaybackAccountScope))
                if (session == null) return@collectLatest
                while (isActive) {
                    // Event delivery differs by server. Receive hints from the existing socket
                    // and network callback, keeping a slower fallback even when neither is sent.
                    discoveryWake.tryReceive()
                    val started = monotonicMillis()
                    refresh(session)
                    val current = state.value
                    val visible = foreground.value
                    val remotePlaying = current.target?.let { it.item != null && it.playback?.paused == false } == true
                    val interval = when {
                        current.transfer != null || current.takingOverFrom != null -> 1_500L
                        remotePlaying -> if (visible) 3_000L else 8_000L
                        current.targetId != null -> if (visible) 12_000L else 60_000L
                        visible -> 12_000L
                        else -> 120_000L
                    }
                    val remaining = (interval - (monotonicMillis() - started)).coerceAtLeast(750L)
                    if (withTimeoutOrNull(remaining) { discoveryWake.receive() } != null)
                        delay((1_500L - (monotonicMillis() - started)).coerceAtLeast(0L))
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
        if (sessions.current.value != session || !mutable.value.belongsTo(session)) return@withLock
        try {
            val devices = repository.playbackDevices(session).filter { session.allowsRemoteDevice(it) }
            if (sessions.current.value != session) return@withLock
            mutable.update { if (it.belongsTo(session)) it.withDevices(devices, monotonicMillis()) else it }
            if (outgoing?.targetId?.let { id -> devices.none { it.id == id } } == true) outgoing = null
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
            if (sessions.current.value == session) {
                outgoing = null
                trackPreview.value = null
                volumePreview.value = null
                mutable.update {
                    if (it.belongsTo(session)) it.withDevices(emptyList(), monotonicMillis()).copy(failed = true)
                    else it
                }
            }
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
        val session = sessions.current.value ?: return
        if (takeoverJob?.isActive == true || !mutable.value.belongsTo(session)) return
        val requested = deviceId?.let { id ->
            mutable.value.devices.firstOrNull { it.id == id && session.allowsRemoteDevice(it) } ?: return
        }
        val activeId = effectiveTargetId()
        if (deviceId != activeId) trackPreview.value = null
        followJob?.cancel()
        sourceReservation = null
        if (requested != null && canControl() && runtime.playback.value.paused &&
            session.protocol == ServerProtocol.Jellyfin && requested.supportsHandoff && requested.id != activeId
        ) {
            val source = mutable.value.devices.firstOrNull {
                it.id == activeId && session.allowsRemoteDevice(it) && it.supportsHandoff &&
                    it.audioItem != null && it.playback?.paused == false && it.playingEntryId != null
            }
            if (source != null) {
                moveBetweenRemotes(session, source, requested)
                return
            }
        }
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
        val target = mutable.value.devices.firstOrNull { it.id == deviceId && session.allowsRemoteDevice(it) } ?: return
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
                handoffFollowId = null,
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
                handoffFollowId = null,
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
                            if (offerSelfTakeover(session, latest, revision)) {
                                // Commit may have reached the source even if the
                                // acknowledgement was lost. Do not roll back the
                                // newly playing receiver or send an unsafe Pause.
                                localReady = true
                            } else {
                                val oldSource = readDevice(session, source.id)
                                if (sessions.current.value != session || playback.revision != revision || !canControl() ||
                                    runtime.playback.value.paused || playback.state.value.buffering
                                ) return@withLock
                                check(oldSource.audioItem?.id?.normalizedPlaybackItemId() == target.audioItem?.id?.normalizedPlaybackItemId() &&
                                    (latest.playingEntryId == null || oldSource.playingEntryId == latest.playingEntryId))
                                if (oldSource.playback?.paused == false) {
                                    if (target.supportsHandoff) repository.selectOutput(session, source.id)
                                    repository.controlDevice(
                                        session, source.id, RemotePlaybackCommand.Transport(RemoteTransport.Pause),
                                    )
                                }
                                localReady = true
                            }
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

    private fun startFollowExchange(body: RemoteOutputFollow) {
        waitingController = body
        controllerReplies.value = emptySet()
    }

    private fun endFollowExchange(body: RemoteOutputFollow) {
        if (waitingController == body) {
            waitingController = null
            controllerReplies.value = emptySet()
        }
    }

    private suspend fun awaitFollowReply(body: RemoteOutputFollow, phase: Phase, timeout: Long): Boolean =
        withTimeoutOrNull(timeout) {
            controllerReplies.first { waitingController != body || phase in it }
            waitingController == body && phase in controllerReplies.value
        } == true

    private fun currentQueueKey(): Long? = queue.state.value.let { it.keys.getOrNull(it.currentIndex) }

    private fun currentItemMatches(body: RemoteOutputFollow): Boolean = queue.state.value.let {
        it.items.getOrNull(it.currentIndex)?.id?.normalizedPlaybackItemId() == body.itemId.normalizedPlaybackItemId()
    }

    private fun rememberReadyOutput(session: Session, body: RemoteOutputFollow, revision: Long): Boolean {
        val key = currentQueueKey() ?: return false
        if (sessions.current.value != session || playback.revision != revision || !canControl() ||
            !currentItemMatches(body) || runtime.playback.value.paused || playback.state.value.buffering
        ) return false
        readyOutput = FollowReservation(session, body, revision, key, monotonicMillis() + 25_000)
        return true
    }

    private suspend fun offerSelfTakeover(session: Session, source: RemotePlaybackDevice, revision: Long): Boolean {
        if (session.protocol != ServerProtocol.Jellyfin || !source.supportsHandoff) return false
        val entry = source.playingEntryId ?: return false
        val item = source.audioItem?.id ?: return false
        val selfId = try {
            repository.overlapSelfSessionId(session)
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            null
        } ?: return false
        val body = RemoteOutputFollow(source.id, selfId, selfId, newFollowProof(), item, entry)
        if (!body.isWellFormed() || !rememberReadyOutput(session, body, revision)) return false
        startFollowExchange(body)
        var commitSent = false
        try {
            repository.followHandoff(session, RemoteFollowSignal(Phase.SourceProbe, body))
            if (!awaitFollowReply(body, Phase.SourceAck, 2_000)) return false
            if (!rememberReadyOutput(session, body, revision)) return false
            commitSent = true
            repository.followHandoff(session, RemoteFollowSignal(Phase.Commit, body))
            if (!awaitFollowReply(body, Phase.Committed, 8_000))
                mutable.update { if (it.belongsTo(session)) it.copy(failed = true) else it }
        } catch (error: CancellationException) {
            throw error
        } catch (_: Exception) {
            if (commitSent) mutable.update { if (it.belongsTo(session)) it.copy(failed = true) else it }
        } finally {
            endFollowExchange(body)
        }
        return commitSent
    }

    private fun moveBetweenRemotes(
        session: Session,
        source: RemotePlaybackDevice,
        destination: RemotePlaybackDevice,
    ) {
        takeoverJob = scope.launch {
            commands.withLock {
                if (!stillSelected(session, source.id, explicit = false)) return@withLock
                val proof = newFollowProof()
                var began = false
                var commitSent = false
                var exchange: RemoteOutputFollow? = null
                try {
                    mutable.update { it.copy(takingOverFrom = source.id, failed = false) }
                    val latest = readDevice(session, source.id)
                    val item = checkNotNull(latest.audioItem)
                    val entry = checkNotNull(latest.playingEntryId)
                    check(latest.playback?.paused == false)
                    val selfId = checkNotNull(repository.overlapSelfSessionId(session))
                    val body = RemoteOutputFollow(source.id, destination.id, selfId, proof, item.id, entry)
                    check(body.isWellFormed())
                    startFollowExchange(body)
                    exchange = body
                    repository.followHandoff(session, RemoteFollowSignal(Phase.Probe, body))
                    repository.followHandoff(session, RemoteFollowSignal(Phase.SourceProbe, body))
                    // Older endpoints cannot truthfully accept this transaction.
                    // Do not start a third-device move when either peer cannot negotiate it.
                    check(awaitFollowReply(body, Phase.ProbeAck, 2_000) &&
                        awaitFollowReply(body, Phase.SourceAck, 2_000))
                    val local = playback.state.value
                    val checkpoint = readRemoteQueue(
                        session, latest, sampleTime(latest),
                        PlaybackCheckpoint(
                            emptyList(), -1, 0L, autoPlay = local.autoPlay, autoMix = local.autoMix,
                            repeat = local.repeat, repeatOne = local.repeatOne, history = local.history,
                        ),
                    )
                    val playable = checkpoint.queue.withIndex().filter { it.value.type == "Audio" && jellyfinId.matches(it.value.id) }
                    val start = playable.indexOfFirst { it.index == checkpoint.index }
                    check(start >= 0 && playable[start].value.id.normalizedPlaybackItemId() == item.id.normalizedPlaybackItemId())
                    check(stillSelected(session, source.id, explicit = false))
                    repository.handoff(
                        session, destination.id,
                        RemotePlaybackCommand.Handoff(
                            proof, restore = false,
                            RemotePlaybackCommand.Play(playable.map { it.value.id }, RemoteQueueMode.PlayNow, start, checkpoint.positionMs),
                            RemoteHandoffOptions(checkpoint.autoPlay, checkpoint.repeat, checkpoint.repeatOne),
                            follow = body,
                        ),
                    )
                    began = true
                    check(awaitFollowReply(body, Phase.Ready, 12_000))
                    val ready = withTimeoutOrNull(7_000) {
                        state.first { view ->
                            !view.belongsTo(session) || view.devices.any {
                                it.id == destination.id && session.allowsRemoteDevice(it) &&
                                    it.confirmsFollow(body, afterPositionMs = checkpoint.positionMs)
                            }
                        }.belongsTo(session)
                    } == true
                    check(ready && stillSelected(session, source.id, explicit = false))
                    val fresh = repository.playbackDevices(session).filter { session.allowsRemoteDevice(it) }
                    val current = fresh.firstOrNull { it.id == source.id } ?: error("Playback source is unavailable")
                    check(current.playingEntryId == entry && current.audioItem?.id?.normalizedPlaybackItemId() == item.id.normalizedPlaybackItemId())
                    check(fresh.any { it.confirmsFollow(body, afterPositionMs = checkpoint.positionMs) } &&
                        current.playback?.paused == false && stillSelected(session, source.id, explicit = false))
                    commitSent = true
                    repository.followHandoff(session, RemoteFollowSignal(Phase.Commit, body))
                    check(awaitFollowReply(body, Phase.Committed, 8_000))
                    if (sessions.current.value != session || !canControl()) return@withLock
                    outgoing = null
                    mutable.update {
                        if (!it.belongsTo(session)) it else it.copy(
                            selectedId = destination.id, handoffFollowId = null, preferLocal = false,
                            transfer = null, failed = false,
                        )
                    }
                    refresh(session)
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (sessions.current.value == session && canControl()) {
                        if (began && !commitSent) try {
                            repository.handoff(session, destination.id, RemotePlaybackCommand.Handoff(proof, restore = true))
                        } catch (error: CancellationException) {
                            throw error
                        } catch (_: Exception) {
                            // The destination disappeared; do not send a broad Stop.
                        }
                        mutable.update { if (it.belongsTo(session)) it.copy(failed = true) else it }
                    }
                } finally {
                    exchange?.let(::endFollowExchange)
                    if (sessions.current.value == session) mutable.update { it.copy(takingOverFrom = null) }
                }
            }
        }
    }

    private fun RemotePlaybackDevice.confirmsFollow(
        body: RemoteOutputFollow,
        afterPositionMs: Long? = null,
    ): Boolean =
        id == body.to && supportsHandoff &&
            playback?.let { !it.paused && (afterPositionMs == null || (it.ticks ?: 0L) / 10_000L > afterPositionMs) } == true &&
            audioItem?.id?.normalizedPlaybackItemId() == body.itemId.normalizedPlaybackItemId() &&
            !playingEntryId.isNullOrBlank()

    private fun currentLocalEntryMatches(body: RemoteOutputFollow): Boolean {
        val local = queue.state.value
        val item = local.items.getOrNull(local.currentIndex) ?: return false
        val key = local.keys.getOrNull(local.currentIndex) ?: return false
        val entry = localHandoffId?.let { "$it/$key" } ?: key.toString()
        return entry == body.fromEntry && item.id.normalizedPlaybackItemId() == body.itemId.normalizedPlaybackItemId()
    }

    private fun receiveFollowHandoff(session: Session, command: RemotePlaybackCommand.FollowHandoff) {
        val signal = command.signal
        val body = signal.body
        if (session.protocol != ServerProtocol.Jellyfin || !canControl() ||
            !sameRemotePlaybackOwner(session.user.id, command.controllingUserId) || !signal.isWellFormed()
        ) return
        when (signal.phase) {
            Phase.ProbeAck, Phase.SourceAck, Phase.Ready, Phase.Committed -> {
                if (waitingController == body) controllerReplies.update { it + signal.phase }
            }
            Phase.Answer -> {
                val pending = waitingAnswer
                if (pending?.body == body && pending.challenge == signal.challenge) answer.value = signal
            }
            Phase.Probe, Phase.SourceProbe, Phase.Challenge -> scope.launch {
                try {
                    if (sessions.current.value != session || !canControl() ||
                        repository.overlapSelfSessionId(session) != signal.recipient ||
                        sessions.current.value != session || !canControl()
                    ) return@launch
                    when (signal.phase) {
                        Phase.Probe -> {
                            if (incoming?.let { it.privateExpiresAt != null && monotonicMillis() > it.privateExpiresAt } == true)
                                incoming = null
                            if (incoming != null) return@launch
                            outputProbe = FollowReservation(session, body, playback.revision, currentQueueKey(), monotonicMillis() + 10_000)
                            repository.followHandoff(session, RemoteFollowSignal(Phase.ProbeAck, body))
                        }
                        Phase.SourceProbe -> {
                            if (body.proof in followedProofs || !currentLocalEntryMatches(body) ||
                                runtime.playback.value.paused || playback.state.value.buffering
                            ) return@launch
                            sourceReservation = FollowReservation(
                                session, body, playback.revision, currentQueueKey(), monotonicMillis() + 32_000,
                            )
                            repository.followHandoff(session, RemoteFollowSignal(Phase.SourceAck, body))
                        }
                        Phase.Challenge -> {
                            val ready = readyOutput ?: return@launch
                            if (ready.session != session || ready.body != body || ready.revision != playback.revision ||
                                ready.entryKey != currentQueueKey() || monotonicMillis() > ready.expiresAt ||
                                !currentItemMatches(body) || runtime.playback.value.paused || playback.state.value.buffering
                            ) return@launch
                            repository.followHandoff(session, RemoteFollowSignal(Phase.Answer, body, signal.challenge))
                        }
                        else -> Unit
                    }
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    // No response is authorization to do nothing.
                }
            }
            Phase.Commit -> commitFollowSource(session, body)
        }
    }

    private fun commitFollowSource(session: Session, body: RemoteOutputFollow) {
        val reserved = sourceReservation?.takeIf { it.session == session && it.body == body } ?: return
        // Do not block the WebSocket command worker: the target's Answer is
        // read by that same worker. A Stop or explicit selection cancels this lease.
        if (followJob?.isActive == true || body.proof in followedProofs) return
        followJob = scope.launch {
            fun stillCurrent() = sessions.current.value == session && mutable.value.belongsTo(session) &&
                canControl() && sourceReservation == reserved && monotonicMillis() <= reserved.expiresAt &&
                playback.revision == reserved.revision && currentQueueKey() == reserved.entryKey && currentLocalEntryMatches(body)
            try {
                if (!stillCurrent()) return@launch
                val probe = RemoteFollowSignal(Phase.Challenge, body, newFollowProof())
                waitingAnswer = probe
                answer.value = null
                repository.followHandoff(session, probe)
                val backed = withTimeoutOrNull(3_500) {
                    answer.first { reply -> reply != null && reply.body == body && reply.challenge == probe.challenge }
                } != null
                if (!backed || !stillCurrent()) return@launch
                val devices = repository.playbackDevices(session).filter { session.allowsRemoteDevice(it) }
                if (!stillCurrent() || runtime.playback.value.paused || playback.state.value.buffering ||
                    devices.none { it.confirmsFollow(body) }
                ) return@launch
                playback.setPaused(true)
                val paused = withTimeoutOrNull(1_500) {
                    runtime.playback.first { it.paused || it.revision != reserved.revision }.paused
                } == true
                if (!paused || !stillCurrent()) return@launch
                followedProofs.add(body.proof)
                if (followedProofs.size > 24) followedProofs.remove(followedProofs.first())
                mutable.update {
                    if (!it.belongsTo(session) || !stillCurrent()) it else
                        it.withDevices(devices, monotonicMillis()).copy(
                            selectedId = null, handoffFollowId = body.to, preferLocal = false,
                            failed = false, transfer = null,
                        )
                }
                repository.followHandoff(session, RemoteFollowSignal(Phase.Committed, body))
            } catch (error: CancellationException) {
                throw error
            } catch (_: Exception) {
                // A missing/revoked target or mismatched transaction does not cause a Pause.
            } finally {
                if (waitingAnswer?.body == body) {
                    waitingAnswer = null
                    answer.value = null
                }
                if (sourceReservation == reserved) sourceReservation = null
            }
        }
    }

    private suspend fun readDevice(session: Session, id: String): RemotePlaybackDevice {
        check(sessions.current.value == session && mutable.value.belongsTo(session))
        val owned = repository.playbackDevices(session).firstOrNull { it.id == id && session.allowsRemoteDevice(it) }
        check(sessions.current.value == session && mutable.value.belongsTo(session))
        return owned ?: error("Playback device is unavailable")
    }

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
        check(sessions.current.value == session && mutable.value.belongsTo(session) && session.allowsRemoteDevice(device))
        val currentId = device.audioItem?.id?.normalizedPlaybackItemId() ?: return fallback
        val cached =
            fallback.queue.associateBy { it.id.normalizedPlaybackItemId() } +
                queueItemsFor(session, device.id)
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
                    .flatMap {
                        check(sessions.current.value == session && mutable.value.belongsTo(session))
                        catalog.byIds(session, it)
                    }
                    .filter { it.type == "Audio" }
                    .associateBy { it.id.normalizedPlaybackItemId() }
        check(sessions.current.value == session && mutable.value.belongsTo(session))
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

    /**
     * The UI can show an explicitly selected output, an accepted handoff, or an
     * automatically followed session. A stale displayed endpoint claims the
     * action without sending it; it must never fall through to local playback.
     */
    private data class ContentRoute(
        val deviceId: String,
        val account: RemotePlaybackAccountScope?,
        val explicit: Boolean,
    )

    private fun contentRoute(): ContentRoute? {
        val visible = playerTarget.value
        val remote = mutable.value
        val selected = remote.selectedId.takeIf { remote.belongsTo(sessions.current.value) }
        val target = visible?.id ?: selected ?: return null
        return ContentRoute(
            target,
            if (visible != null) visible.accountScope else remote.accountScope,
            target == selected,
        )
    }

    private fun ContentRoute.isCurrent(session: Session): Boolean {
        val remote = mutable.value
        return account != null && remote.accountScope === account &&
            sessions.current.value == session && contentRoute() == this &&
            monotonicMillis() - remote.sampledAt in 0L..8_000L &&
            remote.transfer?.buffering != true && remote.takingOverFrom == null &&
            stillSelected(session, deviceId, explicit)
    }

    fun hasContentTarget(): Boolean = contentRoute() != null

    fun play(
        items: List<Item>,
        index: Int = 0,
        positionMs: Long = 0,
        mode: RemoteQueueMode = RemoteQueueMode.PlayNow,
    ): Boolean {
        val route = contentRoute() ?: return false
        val session = sessions.current.value ?: return true
        val condition = { route.isCurrent(session) }
        if (condition()) {
            if (mode == RemoteQueueMode.PlayNow && items.getOrNull(index)?.let { session.canSendPlaybackItem(it) } != true) {
                failTransfer(route.deviceId)
                return true
            }
            if (mode == RemoteQueueMode.PlayNow) stationRequest = null
            // Subsonic's PlayNext emulation replaces the live jukebox queue.
            // Append instead of disturbing the remote track when adding music.
            val supportedMode =
                if (session.protocol == ServerProtocol.Subsonic && mode == RemoteQueueMode.PlayNext)
                    RemoteQueueMode.PlayLast else mode
            playOnTarget(route.deviceId, route.explicit, items, index, positionMs, supportedMode,
                condition = condition)
        }
        return true
    }

    fun prepareStation(seed: Item): ((List<Item>) -> Unit)? {
        val route = contentRoute() ?: return null
        val request = Any()
        stationRequest = request
        val session = sessions.current.value ?: return {}
        fun isCurrent() = stationRequest === request && route.isCurrent(session)
        if (!isCurrent()) return {}
        val target = route.deviceId
        val original = mutable.value.devices.firstOrNull { it.id == target } ?: return {}
        val shown = playerTarget.value?.takeIf { it.id == target && it.accountScope === route.account }
        fun sameTrack(id: String?) = seed.type == "Audio" && id != null &&
            session.samePlaybackItemId(seed.id, id)
        val wasCurrent = sameTrack(original.audioItem?.id) || sameTrack(shown?.item?.id)
        val expectedEntry = when {
            sameTrack(original.audioItem?.id) -> original.playingEntryId
            sameTrack(shown?.item?.id) && shown?.awaitingTrack != true -> shown?.playingEntryId
            else -> null
        }?.takeUnless { it.startsWith("source:") }

        return start@{ items ->
            if (items.isEmpty() || !isCurrent()) return@start
            scope.launch {
                // The radio catalogue request is asynchronous. Recheck the
                // destination's own current entry, not this device's queue.
                val originalSampledAt = mutable.value.sampledAt
                val fresh = try {
                    if (seed.type == "Audio") {
                        withTimeoutOrNull(4_000L) {
                            refreshes.withLock {
                                if (!isCurrent()) return@withLock null
                                repository.playbackDevices(session).firstOrNull {
                                    it.id == target && session.allowsRemoteDevice(it)
                                }
                            }
                        } ?: return@launch
                    } else original
                } catch (error: CancellationException) {
                    throw error
                } catch (_: Exception) {
                    if (isCurrent()) failTransfer(target)
                    return@launch
                }
                if (!isCurrent()) return@launch
                if (wasCurrent &&
                    (!sameTrack(fresh.audioItem?.id) ||
                        (expectedEntry != null && fresh.playingEntryId != expectedEntry))
                ) return@launch
                val current = sameTrack(fresh.audioItem?.id)
                val condition = {
                    val latest = mutable.value
                    val localSamplePredatesRequest = latest.sampledAt <= originalSampledAt
                    val live = latest.devices.firstOrNull { it.id == target }
                    isCurrent() && (localSamplePredatesRequest || live != null &&
                        if (current)
                            sameTrack(live.audioItem?.id) &&
                                (fresh.playingEntryId == null || live.playingEntryId == fresh.playingEntryId)
                        else !sameTrack(live.audioItem?.id))
                }
                if (!current) {
                    playOnTarget(target, route.explicit, items, 0, 0, RemoteQueueMode.PlayNow,
                        condition = condition)
                    return@launch
                }
                val upcoming = items.filter { !sameTrack(it.id) }.distinctBy {
                    if (session.protocol == ServerProtocol.Jellyfin) it.id.normalizedPlaybackItemId()
                    else it.id
                }
                if (upcoming.isEmpty()) return@launch
                val mode = if (session.protocol == ServerProtocol.Subsonic) RemoteQueueMode.PlayLast
                    else RemoteQueueMode.PlayNext
                playOnTarget(target, route.explicit, upcoming, 0, 0, mode, condition = condition)
            }
        }
    }

    private fun Session.samePlaybackItemId(first: String, second: String): Boolean =
        if (protocol == ServerProtocol.Jellyfin)
            first.normalizedPlaybackItemId() == second.normalizedPlaybackItemId()
        else first == second

    private fun Session.canSendPlaybackItem(item: Item): Boolean =
        item.type == "Audio" && item.id.isNotBlank() &&
            when (protocol) {
                ServerProtocol.Jellyfin -> jellyfinId.matches(item.id)
                ServerProtocol.Emby -> item.id.none { it == ',' || it.isISOControl() }
                ServerProtocol.Plex, ServerProtocol.Subsonic -> item.id.none { it.isISOControl() }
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
        condition: (() -> Boolean)? = null,
    ): Boolean {
        val session = sessions.current.value ?: return false
        val device = mutable.value.devices.firstOrNull { it.id == target && session.allowsRemoteDevice(it) }
            ?: return false
        if (!canControl()) return false
        val playable = items.withIndex().filter { (_, item) -> session.canSendPlaybackItem(item) }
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
        dispatch(target, explicit, preview, stillCurrent = condition) { session ->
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
                if (!stillSelected(session, target, explicit) || condition?.invoke() == false) return@dispatch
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

    internal fun systemMediaState(remote: RemotePlaybackState): PlaybackServiceState? {
        val session = sessions.current.value ?: return null
        val account = remote.accountScope?.takeIf { it.matches(session) } ?: return null
        val device = remote.target?.takeIf { session.allowsRemoteDevice(it) && it.id == effectiveTargetId() }
            ?: return null
        val player = remote.playerDevice() ?: return null
        val item = player.item
        val duration = item?.durationMs?.coerceAtLeast(0L) ?: 0L
        val now = monotonicMillis()
        val source = remote.transfer?.source?.takeIf { player.showSourceTrack }
        val status = device.playback
        val sampledAt = remote.positionSampledAt(device)
        val seek = remote.seek?.takeIf {
            it.deviceId == device.id && it.itemId == item?.id && remote.hasFreshSeek(device.id, now)
        }
        val base = when {
            item == null -> 0L
            source != null -> source.positionMs
            seek != null -> seek.positionMs
            else -> (status?.ticks ?: 0L) / 10_000L
        }
        val elapsed = if (item == null || status?.ticks == null || player.paused || player.buffering) 0L
            else (now - (seek?.requestedAt ?: sampledAt)).coerceIn(0L, 12_000L)
        return PlaybackServiceState(
            current = item,
            sessionAvailable = true,
            buffering = player.buffering,
            audio = AudioSnapshot(
                positionMs = (base.coerceAtLeast(0L) + elapsed)
                    .coerceAtMost(duration.takeIf { it > 0L } ?: Long.MAX_VALUE),
                durationMs = duration,
                paused = player.paused || (status == null && source == null),
                sampledAt = now,
                revision = seek?.requestedAt ?: 0L,
                buffering = player.buffering,
            ),
            remoteTarget = SystemMediaRemoteTarget(account, device.id),
            remoteEntryId = player.playingEntryId,
            canSeek = player.canSeek && duration > 0,
        )
    }

    internal fun systemMediaTargetId(): String? = effectiveTargetId()

    internal fun transportSystemMedia(
        expected: PlaybackServiceState,
        action: RemoteTransport,
        positionMs: Long?,
    ): Boolean {
        val target = expected.remoteTarget ?: return false
        val item = expected.current ?: return false
        val session = sessions.current.value ?: return false
        fun isCurrent(): Boolean {
            if (!target.account.matches(sessions.current.value) || effectiveTargetId() != target.deviceId)
                return false
            val player = mutable.value.copy(selectedId = target.deviceId).playerDevice() ?: return false
            return player.item?.id == item.id && player.playingEntryId == expected.remoteEntryId
        }
        if (!isCurrent()) return false
        return transport(action, positionMs, expectedTarget = target.deviceId) {
            sessions.current.value == session && isCurrent()
        }
    }

    fun transport(
        action: RemoteTransport,
        positionMs: Long? = null,
        knownTracks: List<Item> = emptyList(),
    ): Boolean = transport(action, positionMs, knownTracks, null, null)

    private fun transport(
        action: RemoteTransport,
        positionMs: Long?,
        knownTracks: List<Item> = emptyList(),
        expectedTarget: String?,
        stillCurrent: (() -> Boolean)?,
    ): Boolean {
        val target = effectiveTargetId() ?: return false
        if (expectedTarget != null && (target != expectedTarget || stillCurrent?.invoke() != true))
            return false
        val device = mutable.value.devices.firstOrNull { it.id == target }
        if (
            action == RemoteTransport.Seek &&
                (device?.playback?.canSeek != true || trackPreview.value?.deviceId == target)
        )
            return true
        val preview = device?.let { previewAdjacentTrack(it, action, knownTracks) }
        dispatch(target, preview = preview, stillCurrent = stillCurrent) { session ->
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
                ?: queueItemsFor(sessions.current.value, device.id)[id]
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
        val preview = TrackPreview(mutable.value.accountScope, deviceId, entry, item, matchEntryId)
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

    private fun queueItemsFor(session: Session?, deviceId: String): Map<String, Item> =
        resolvedQueueItems.value?.takeIf {
            it.accountScope.matches(session) && it.targetId == deviceId
        }?.items.orEmpty()

    private fun Session.allowsRemoteDevice(device: RemotePlaybackDevice): Boolean =
        when (protocol) {
            ServerProtocol.Jellyfin, ServerProtocol.Emby -> sameRemotePlaybackOwner(user.id, device.ownerUserId)
            // Their native adapters expose shared outputs, not user-owned media sessions.
            ServerProtocol.Plex, ServerProtocol.Subsonic -> true
        }

    private fun effectiveTargetId(): String? {
        val active = sessions.current.value ?: return null
        val remote = mutable.value.takeIf { it.belongsTo(active) } ?: return null
        if (!canControl()) return null
        val localIdle = runtime.playback.value.paused && !playback.state.value.buffering
        return remote.copy(followRemote = localIdle).target?.takeIf { active.allowsRemoteDevice(it) }?.id
    }

    private fun stillSelected(session: Session, target: String, explicit: Boolean) =
        sessions.current.value == session &&
            mutable.value.belongsTo(session) &&
            mutable.value.devices.any { it.id == target && session.allowsRemoteDevice(it) } &&
            canControl() &&
            (if (explicit) mutable.value.selectedId else effectiveTargetId()) == target

    private fun dispatch(
        target: String,
        explicit: Boolean = false,
        preview: TrackPreview? = null,
        stillCurrent: (() -> Boolean)? = null,
        send: suspend (Session) -> Unit,
    ) {
        val session = sessions.current.value ?: return
        scope.launch {
            commands.withLock {
                if (!stillSelected(session, target, explicit) || stillCurrent?.invoke() == false) {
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
        if (command is RemotePlaybackCommand.Overlap) {
            overlapRelay.receive(session, command)
            return
        }
        if (command is RemotePlaybackCommand.FollowHandoff) {
            receiveFollowHandoff(session, command)
            return
        }
        if (command is RemotePlaybackCommand.SetVolume) {
            deviceVolume?.set(command.percent / 100f)
            if (deviceVolume != null) reportVolume()
            return
        }
        if (command is RemotePlaybackCommand.Handoff && command.follow != null && !canControl()) return
        if (listening.value.busy) return
        if (listening.value.active) {
            val handoff = command is RemotePlaybackCommand.Handoff && !command.restore
            if (!handoff && command != RemotePlaybackCommand.SelectOutput) return
            leaveListening()
            if (sessions.current.value != session || !canControl()) return
        }
        when (command) {
            RemotePlaybackCommand.SelectOutput, is RemotePlaybackCommand.Overlap, is RemotePlaybackCommand.FollowHandoff -> Unit
            is RemotePlaybackCommand.JumpToQueueEntry -> {
                val key =
                    (localHandoffId?.let { command.entryId.removePrefix("$it/") }
                            ?: command.entryId)
                        .toLongOrNull() ?: return
                val local = queue.state.value
                val index = local.keys.indexOf(key)
                if (index >= 0) {
                    mutable.update { it.copy(selectedId = null, failed = false) }
                    playback.playOwnedQueue(local.items, index)
                }
            }
            is RemotePlaybackCommand.SetVolume -> Unit
            is RemotePlaybackCommand.Handoff -> {
                if (command.restore) {
                    val previous = incoming?.takeIf { it.id == command.id } ?: return
                    if (previous.privateFollow && (previous.privateRevision != playback.revision ||
                            monotonicMillis() > (previous.privateExpiresAt ?: 0L))
                    ) return
                    incoming = null
                    if (readyOutput?.body?.proof == command.id) readyOutput = null
                    prepareOutputJob?.cancel()
                    mutable.update {
                        it.copy(selectedId = null, handoffFollowId = null, preferLocal = true, failed = false)
                    }
                    restoreLocal(previous.checkpoint, previous.lyrics, previous.paused)
                    if (previous.checkpoint == null) playback.restoreSession(previous.state)
                } else if (incoming == null) {
                    val commandPlay = command.play ?: return
                    val follow = command.follow
                    if (follow != null) {
                        val offer = outputProbe ?: return
                        if (session.protocol != ServerProtocol.Jellyfin || !canControl() ||
                            offer.session != session || offer.body != follow || offer.revision != playback.revision ||
                            offer.entryKey != currentQueueKey() || monotonicMillis() > offer.expiresAt ||
                            commandPlay.ids.getOrNull(commandPlay.index)?.normalizedPlaybackItemId() != follow.itemId.normalizedPlaybackItemId()
                        ) return
                        outputProbe = null
                    }
                    val projection = playback.state.value
                    val audio = runtime.playback.value
                    incoming =
                        IncomingHandoff(
                            command.id,
                            captureCheckpoint(audio.positionMs),
                            projection.lyrics,
                            audio.paused,
                            projection,
                            privateFollow = follow != null,
                            privateExpiresAt = follow?.let { monotonicMillis() + 35_000 },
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
                    if (follow != null) {
                        val revision = playback.revision
                        incoming = incoming?.takeIf { it.id == command.id }?.copy(privateRevision = revision)
                        prepareOutputJob?.cancel()
                        prepareOutputJob = scope.launch {
                            try {
                                if (awaitLocalOutput(revision, commandPlay.positionMs) &&
                                    incoming?.id == follow.proof && rememberReadyOutput(session, follow, revision)
                                ) repository.followHandoff(session, RemoteFollowSignal(Phase.Ready, follow))
                            } catch (error: CancellationException) {
                                throw error
                            } catch (_: Exception) {
                                // The controller never pauses the source without readiness.
                            }
                        }
                    }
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
                followJob?.cancel()
                sourceReservation = null
                mutable.update {
                    it.copy(
                        selectedId = null, handoffFollowId = null, failed = false,
                        preferLocal = it.preferLocal || command.mode == RemoteQueueMode.PlayNow,
                    )
                }
                val items = ordered.map { it.value }
                when (command.mode) {
                    RemoteQueueMode.PlayNow -> {
                        val index =
                            ordered.indexOfFirst { it.index >= command.index }.coerceAtLeast(0)
                        playback.playOwnedQueue(
                            items,
                            index,
                            command.positionMs.takeIf {
                                ordered[index].index == command.index
                            } ?: 0,
                        )
                    }
                    RemoteQueueMode.PlayNext -> queue.enqueueLocally(items, next = true)
                    RemoteQueueMode.PlayLast -> queue.enqueueLocally(items)
                }
            }
            is RemotePlaybackCommand.Transport -> {
                // Any transport action invalidates this endpoint's readiness to take over.
                // A legacy Pause does not revoke an already proved follow target.
                readyOutput = null
                if (command.action != RemoteTransport.Pause) {
                    followJob?.cancel()
                    sourceReservation = null
                    outputProbe = null
                    if (incoming?.privateFollow == true) {
                        incoming = null
                        prepareOutputJob?.cancel()
                    }
                }
                mutable.update {
                    it.copy(
                        selectedId = null, failed = false,
                        handoffFollowId = it.handoffFollowId?.takeIf { command.action == RemoteTransport.Pause },
                        preferLocal = it.preferLocal || (command.action == RemoteTransport.Stop && it.handoffFollowId != null),
                    )
                }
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
