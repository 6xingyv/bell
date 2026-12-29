// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.CatalogRepository
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.RemoteQueueMode
import com.mocharealm.bell.domain.repository.RemoteTransport
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.repository.sameRemotePlaybackOwner
import com.mocharealm.bell.domain.time.monotonicMillis
import kotlinx.coroutines.CancellationException
import com.mocharealm.bell.domain.playback.RemoteSeek
import com.mocharealm.bell.domain.playback.RemoteServerClock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull

/** Device discovery and outgoing stock protocol commands. Ownership is rechecked at dispatch. */
internal class AppleRemotePlayback(
    private val scope: CoroutineScope,
    private val repository: SyncPlayRepository,
    private val catalog: CatalogRepository,
    private val localPlaying: () -> Boolean,
    private val inListeningGroup: () -> Boolean,
    private val publish: () -> Unit,
) {
    private val requests = Mutex()
    private val wake = Channel<Unit>(Channel.CONFLATED)
    private var owner: Session? = null
    private var overlapSeek: RemoteSeek? = null
    private var rosterAttempt = Long.MIN_VALUE
    private var overlapRosterUsable = false
    fun overlapSeek(session: Session) = overlapSeek.takeIf { owner === session }
    fun overlapDevices(session: Session): List<RemotePlaybackDevice> =
        if (owner === session && overlapRosterUsable && sampledAt != Long.MIN_VALUE &&
            monotonicMillis() - sampledAt in 0L..12_000L) devices else emptyList()

    /** Same authorized discovery path as the picker, also usable by a screen-off source.
     * A stream of watch requests may ask for one refresh, never a network hit per message. */
    suspend fun ensureOverlapRoster(session: Session) {
        requireOwner(session)
        val now = monotonicMillis()
        if ((overlapRosterUsable && sampledAt != Long.MIN_VALUE && now - sampledAt in 0L..6000L) ||
            (rosterAttempt != Long.MIN_VALUE && now - rosterAttempt in 0L..2000L)) return
        rosterAttempt = now
        overlapRosterUsable = false
        try { withTimeoutOrNull(1500) { refresh(session, hydrate = false) } }
        catch (cancel: CancellationException) { throw cancel }
        catch (_: Exception) { /* do not extend stale authority */ }
    }
    private var devices: List<RemotePlaybackDevice> = emptyList()
    private var explicit: RemotePlaybackDevice? = null
    private var followedId: String? = null
    private var observedId: String? = null
    private var preferLocal = false
    private var queueHydration = emptyMap<String, Item>()
    private var hydratedDevice: String? = null
    private var attemptedQueue = emptySet<String>()
    private var lastVolume: Pair<String, Int>? = null
    private var foreground = false
    private var browserVisible = false
    private var sampledAt = Long.MIN_VALUE
    private var serverClock: RemoteServerClock? = null
    private var serverClockAttemptAt = Long.MIN_VALUE
    private var discovery: Job? = null
    private var failure: BellFailure? = null

    fun connect(session: Session?) {
        discovery?.cancel()
        owner = session
        rosterAttempt = Long.MIN_VALUE
        overlapRosterUsable = false
        overlapSeek = null
        devices = emptyList()
        explicit = null
        followedId = null
        observedId = null
        preferLocal = false
        queueHydration = emptyMap()
        hydratedDevice = null
        attemptedQueue = emptySet()
        lastVolume = null
        sampledAt = Long.MIN_VALUE
        serverClock = null
        serverClockAttemptAt = Long.MIN_VALUE
        failure = null
        wake.tryReceive()
        discovery = session?.let { active -> scope.launch {
            while (isActive) {
                val requiresDiscovery = foreground || browserVisible || explicit != null || followedId != null
                if (!requiresDiscovery) {
                    wake.receive()
                    continue
                }
                val time = monotonicMillis()
                try {
                    refresh(active, hydrate = browserVisible || explicit != null || followedId != null)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    if (owner === active) {
                        failure = BellFailure("RemoteDiscovery")
                        publish()
                    }
                }
                val selected = target(active)
                val interval = when {
                    selected?.item != null && selected.playback?.paused == false -> if (foreground) 3_000L else 8_000L
                    browserVisible -> 12_000L
                    foreground -> 30_000L
                    else -> 60_000L
                }
                if (withTimeoutOrNull((interval - (monotonicMillis() - time)).coerceAtLeast(750L)) {
                        wake.receive()
                    } != null) delay((1_500L - (monotonicMillis() - time)).coerceAtLeast(0L))
            }
        } }
    }

    fun setForeground(value: Boolean) {
        if (foreground == value) return
        foreground = value
        wake()
    }

    fun setBrowserVisible(value: Boolean) {
        if (browserVisible == value) return
        browserVisible = value
        wake()
    }

    fun wake() { wake.trySend(Unit) }

    fun snapshot(transferBusy: Boolean = false, canReturn: Boolean = false,
        handoffEnabled: Boolean = false,
    ): BellRemoteState {
        val session = owner ?: return BellRemoteState()
        val presented = target(session)?.bellDevice(session)
        val seek = overlapSeek?.takeIf { it.deviceId == presented?.id && it.itemId == presented?.item?.id }
        return BellRemoteState(
            outputs = devices.map { it.bellDevice(session) },
            selectedId = explicit?.id,
            presentationTarget = presented,
            canDiscover = true,
            explicitOutput = explicit != null,
            failure = failure,
            transferBusy = transferBusy,
            canReturnFromTransfer = canReturn,
            canTakePlaybackHere = handoffEnabled && session.protocol == ServerProtocol.Jellyfin &&
                (canReturn || presented?.let { it.supportsBellHandoff && !it.isPaused && it.item != null } == true),
            seekPositionMs = seek?.positionMs ?: -1L,
            seekRequestedAtMs = seek?.requestedAt ?: -1L,
        )
    }

    /** Preserve explicit-but-disconnected intent as distinct from this device. */
    fun routeIdentity(): String? = explicit?.id ?: owner?.let(::target)?.id

    fun claimsLocalAction(): Boolean {
        val session = owner ?: return false
        return !inListeningGroup() && (explicit != null || target(session) != null)
    }

    suspend fun adoptVerifiedTransfer(session: Session, device: RemotePlaybackDevice?) = requests.withLock {
        requireOwner(session)
        if (inListeningGroup()) throw CoreError("ListeningGroupActive")
        if (device != null) {
            require(device.controllable && device.reachable && device.supportsHandoff &&
                sameRemotePlaybackOwner(session.user.id, device.ownerUserId))
            devices = devices.filterNot { it.id == device.id } + device
        }
        explicit = device
        followedId = null
        preferLocal = device == null
        publish()
        wake()
    }

    suspend fun followVerifiedTransfer(session: Session, device: RemotePlaybackDevice) = requests.withLock {
        requireOwner(session)
        if (inListeningGroup()) throw CoreError("ListeningGroupActive")
        require(device.controllable && device.reachable && device.supportsHandoff &&
            sameRemotePlaybackOwner(session.user.id, device.ownerUserId))
        devices = devices.filterNot { it.id == device.id } + device
        explicit = null
        followedId = device.id
        preferLocal = false
        publish()
        wake()
    }

    suspend fun refresh(session: Session, hydrate: Boolean = true) = requests.withLock {
        requireOwner(session)
        readDevices(session, hydrate)
    }

    suspend fun select(session: Session, id: String?) = requests.withLock {
        requireOwner(session)
        if (inListeningGroup()) throw CoreError("ListeningGroupActive")
        if (id == null) {
            explicit = null
            followedId = null
            preferLocal = true
            queueHydration = emptyMap()
            hydratedDevice = null
            publish()
            return@withLock
        }
        // Never accept a raw target string absent from the trusted owner-scoped response.
        freshIfNecessary(session)
        val chosen = devices.firstOrNull { it.id == id } ?: throw CoreError("RemoteOutputUnavailable")
        explicit = chosen
        followedId = null
        preferLocal = false
        hydrateQueue(session, chosen)
        publish()
        wake()
    }

    suspend fun play(session: Session, id: String, itemIds: List<String>, index: Int, positionMs: Long, mode: RemoteQueueMode) =
        dispatch(session, id) { actual ->
            require(itemIds.isNotEmpty() && itemIds.size <= 10_000 && index in itemIds.indices)
            val requestedMode = if (session.protocol == ServerProtocol.Subsonic && mode == RemoteQueueMode.PlayNext)
                RemoteQueueMode.PlayLast else mode
            repository.playOnDevice(session, actual.id,
                RemotePlaybackCommand.Play(itemIds, requestedMode, index, positionMs.coerceAtLeast(0L)))
        }

    suspend fun station(session: Session, id: String, seedId: String, starter: List<String>, upcoming: List<String>) =
        dispatch(session, id) { actual ->
            // Compare against the freshly scoped target, not a row sampled before mix lookup.
            val same = actual.item?.id == seedId
            val ids = if (same) upcoming else starter
            if (ids.isNotEmpty()) {
                val mode = when {
                    !same -> RemoteQueueMode.PlayNow
                    session.protocol == ServerProtocol.Subsonic -> RemoteQueueMode.PlayLast
                    else -> RemoteQueueMode.PlayNext
                }
                repository.playOnDevice(session, actual.id, RemotePlaybackCommand.Play(ids, mode, 0, 0L))
            }
        }

    suspend fun control(session: Session, id: String, action: RemoteTransport, positionMs: Long?,
        expectedItemId: String? = null, expectedEntryId: String? = null, current: () -> Boolean = { true },
    ) =
        dispatch(session, id) { actual ->
            // Revalidate after device discovery, inside the same dispatch lock.
            if (!current() || expectedItemId != null &&
                (actual.item?.id != expectedItemId || actual.playingEntryId != expectedEntryId ||
                    actual.playback == null)) throw CoreError("Stale")
            if (action == RemoteTransport.Seek && actual.playback?.canSeek != true)
                throw CoreError("Unsupported")
            if (action == RemoteTransport.Seek) {
                require(positionMs != null && positionMs >= 0)
                overlapSeek = RemoteSeek(actual.id, actual.item?.id.orEmpty(), positionMs, monotonicMillis())
                publish()
            }
            repository.controlDevice(session, actual.id, RemotePlaybackCommand.Transport(action, positionMs))
        }

    suspend fun volume(session: Session, id: String, percent: Int) = dispatch(session, id) { actual ->
        if ("SetVolume" !in actual.commands) throw CoreError("Unsupported")
        val level = actual.id to percent.coerceIn(0, 100)
        if (lastVolume != level || actual.playback?.volume?.let { it != level.second } == true) {
            repository.setVolume(session, actual.id, level.second)
            lastVolume = level
        }
    }

    suspend fun jump(session: Session, id: String, entryId: String) = dispatch(session, id) { actual ->
        if (actual.queue.none { it.entryId != null && it.entryId == entryId }) throw CoreError("Stale")
        repository.jumpToQueueEntry(session, actual.id, entryId)
    }

    private suspend fun dispatch(session: Session, id: String, work: suspend (RemotePlaybackDevice) -> Unit) =
        requests.withLock {
            requireOwner(session)
            if (inListeningGroup()) throw CoreError("ListeningGroupActive")
            if (target(session)?.id != id) throw CoreError("Stale")
            freshIfNecessary(session)
            val device = target(session)?.takeIf { it.id == id } ?: throw CoreError("Stale")
            work(device)
            requireOwner(session)
            // An acknowledged command must not be reported as failed just because the next
            // catalog/sidebar refresh is unavailable. Use the existing discovery wake.
            wake()
        }

    private suspend fun freshIfNecessary(session: Session) {
        if (sampledAt == Long.MIN_VALUE || monotonicMillis() - sampledAt > 8_000L)
            readDevices(session, hydrate = false)
    }

    private suspend fun readDevices(session: Session, hydrate: Boolean) {
        if (session.protocol == ServerProtocol.Jellyfin && (serverClockAttemptAt == Long.MIN_VALUE ||
                monotonicMillis() - serverClockAttemptAt >= 60_000L)) {
            val start = monotonicMillis()
            serverClockAttemptAt = start
            try {
                val server = withTimeoutOrNull(1500L) { repository.serverTime(session) }
                val end = monotonicMillis()
                requireOwner(session)
                if (server != null) serverClock = RemoteServerClock(
                    server.requestReceptionEpochMs + (server.responseTransmissionEpochMs - server.requestReceptionEpochMs) / 2,
                    start + (end - start) / 2)
            } catch (e: CancellationException) { throw e }
            catch (_: Exception) { /* Receipt time remains authoritative fallback. */ }
        }
        val result = repository.playbackDevices(session)
        requireOwner(session)
        devices = result.filter { it.controllable && it.reachable &&
            it.mediaTypes.any { type -> type.equals("audio", true) } &&
            (session.protocol !in setOf(ServerProtocol.Jellyfin, ServerProtocol.Emby) ||
                sameRemotePlaybackOwner(session.user.id, it.ownerUserId)) }
        val candidates = devices.filter { it.item?.type == "Audio" && it.playback?.paused != true }
        observedId = candidates.firstOrNull { it.id == observedId }?.id ?: candidates.firstOrNull()?.id
        explicit?.let { last ->
            // Preserve a selected but disconnected route as intent so an unhandled action
            // cannot fall through to local playback. The presented remote state is absent.
            explicit = devices.firstOrNull { it.id == last.id } ?: last
        }
        sampledAt = monotonicMillis()
        overlapRosterUsable = true
        failure = null
        val current = target(session)
        if (hydrate && current != null) hydrateQueue(session, current)
        publish()
    }

    /** A naturally followed output doesn't hydrate the entire queue. Load only the incoming
     * authenticated overlap item, retaining the same account/device-scoped metadata cache. */
    suspend fun hydrateOverlapItem(session: Session, id: String, entryId: String, itemId: String,
        current: () -> Boolean) = requests.withLock {
        fun occurrence(): String? {
            if (owner !== session || !current()) return null
            val device = target(session)?.takeIf { it.id == id } ?: return null
            return device.queue.firstOrNull { it.entryId == entryId &&
                it.id.replace("-", "").equals(itemId.replace("-", ""), ignoreCase = true) }?.id
        }
        val raw = occurrence() ?: return@withLock
        if (hydratedDevice == id && (raw in attemptedQueue || raw in queueHydration)) return@withLock
        val item = try { withTimeoutOrNull(2000) {
            catalog.byIds(session, listOf(raw)).firstOrNull { it.type == "Audio" &&
                it.id.replace("-", "").equals(raw.replace("-", ""), ignoreCase = true) }
        } } catch (cancel: CancellationException) { throw cancel } catch (_: Exception) { null }
        if (occurrence() != raw || item == null) return@withLock
        if (hydratedDevice != id) { hydratedDevice = id; queueHydration = emptyMap(); attemptedQueue = emptySet() }
        queueHydration = queueHydration + (raw to item)
        attemptedQueue = attemptedQueue + raw
        publish()
    }

    private suspend fun hydrateQueue(session: Session, target: RemotePlaybackDevice) {
        if (hydratedDevice != target.id) {
            hydratedDevice = target.id
            queueHydration = emptyMap()
            attemptedQueue = emptySet()
        }
        val needed = target.queue.mapTo(linkedSetOf()) { it.id }
        val byId = queueHydration.filterKeys { it in needed }.toMutableMap()
        attemptedQueue = attemptedQueue.intersect(needed)
        try {
            for (batch in needed.filterNot { it in attemptedQueue || it in byId }.chunked(100)) {
                val found = catalog.byIds(session, batch)
                requireOwner(session)
                found.filter { it.type == "Audio" }.associateByTo(byId) { it.id }
                attemptedQueue = attemptedQueue + batch
            }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            requireOwner(session)
        }
        queueHydration = byId.toMap()
    }

    private fun requireOwner(expected: Session) {
        if (owner !== expected) throw CoreError("Stale")
    }

    private fun target(session: Session): RemotePlaybackDevice? {
        if (owner !== session || inListeningGroup()) return null
        val id = explicit?.id ?: (followedId ?: observedId)?.takeIf { !preferLocal && !localPlaying() } ?: return null
        return devices.firstOrNull { it.id == id }
    }

    private fun RemotePlaybackDevice.bellDevice(session: Session): BellRemoteDevice {
        val glyph = appearance?.glyph
        return BellRemoteDevice(id, label, client, glyph?.name ?: "airplay.audio", glyph?.rotateDegrees ?: 0,
            item?.takeIf { it.type == "Audio" }?.bellItem(), playback?.ticks?.takeIf { it >= 0L }?.div(10_000L) ?: -1L,
            playback?.paused != false, playback?.canSeek == true, playback?.volume ?: -1,
            "SetVolume" in commands, session.protocol != ServerProtocol.Subsonic,
            queue.map { BellRemoteQueueEntry(it.id, it.entryId,
                queueHydration[it.id]?.takeIf { hydratedDevice == id }?.bellItem()) }, playingEntryId,
            session.protocol == ServerProtocol.Jellyfin && supportsHandoff,
            if (sampledAt == Long.MIN_VALUE) -1L else serverClock?.sampleTime(activityTime, sampledAt) ?: sampledAt,
            if (sampledAt == Long.MIN_VALUE) -1L else sampledAt)
    }
}
