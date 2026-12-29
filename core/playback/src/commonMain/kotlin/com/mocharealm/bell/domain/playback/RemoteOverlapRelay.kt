// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemoteOverlapMessage
import com.mocharealm.bell.domain.repository.RemoteOverlapMessage.Kind
import com.mocharealm.bell.domain.repository.RemoteOverlapSample
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.repository.sameRemotePlaybackOwner
import com.mocharealm.bell.domain.time.monotonicMillis
import kotlin.uuid.ExperimentalUuidApi
import kotlin.uuid.Uuid
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

data class RemoteOverlapVisualSample(
    val deviceId: String,
    val sample: RemoteOverlapSample,
    val sampledAt: Long,
    internal val accountScope: RemotePlaybackAccountScope? = null,
) {
    fun matches(device: String, item: String?, entry: String?, now: Long): Boolean =
        deviceId == device && entry == sample.outgoing.entryId &&
            item?.normalizedPlaybackItemId() == sample.outgoing.id.normalizedPlaybackItemId() &&
            now - sampledAt in -250L..600L
}

/**
 * Stock Jellyfin authenticates the user in GeneralCommand, but it doesn't transmit the
 * authenticating session ID. Send no timeline until a returned one-use random challenge
 * proves the session named by the controller received it. Both endpoint IDs must also
 * exist as controllable same-user Bell sessions from the authenticated owner-only route.
 * This is observation only: no relay message starts or changes playback.
 */
internal class RemoteOverlapRelay(
    scope: CoroutineScope,
    sessions: StateFlow<Session?>,
    private val api: SyncPlayRepository,
    private val remote: StateFlow<RemotePlaybackState>,
    private val canFollowRemote: () -> Boolean,
    private val localAudio: StateFlow<AudioSnapshot>,
    private val queue: StateFlow<PlaybackQueueState>,
    private val handoffId: () -> String?,
    private val group: Flow<Boolean>,
    private val visible: StateFlow<Boolean>,
    // Native hosts signal state edges without publishing every render sample to collectors.
    private val readAudio: () -> AudioSnapshot = { localAudio.value },
    private val readQueue: () -> PlaybackQueueState = { queue.value },
    private val endpointCurrent: () -> Boolean = { true },
) {
    private val mailbox = Channel<Pair<Session, RemotePlaybackCommand.Overlap>>(32)
    private val mutable = MutableStateFlow<RemoteOverlapVisualSample?>(null)
    val subscribed: StateFlow<RemoteOverlapVisualSample?> = mutable

    init {
        scope.launch {
            sessions.collectLatest { session ->
                mutable.value = null
                if (session?.protocol != ServerProtocol.Jellyfin) return@collectLatest
                val peer = Peer(session)
                try {
                    coroutineScope {
                        val wake = Channel<Unit>(Channel.CONFLATED)
                        launch {
                            combine(
                                visible, group,
                                remote.map { value ->
                                    val id = value.selectedId ?: value.observedId?.takeUnless { value.preferLocal }
                                    val target = value.devices.firstOrNull { it.id == id }
                                    val ready = target != null && target.item != null && target.supportsHandoff &&
                                        value.belongsTo(session) && sameRemotePlaybackOwner(session.user.id, target.ownerUserId)
                                    Triple(id.takeIf { ready }, target?.playback?.paused, value.transfer != null || value.takingOverFrom != null)
                                }.distinctUntilChanged(),
                                localAudio.map {
                                    Triple(it.paused || it.ended || it.failed, it.buffering, it.presentedOverlap != null)
                                }.distinctUntilChanged(),
                            ) { _, inGroup, _, _ -> inGroup }.collect {
                                peer.inGroup = it
                                wake.trySend(Unit)
                            }
                        }
                        while (isActive) {
                            wake.tryReceive()
                            peer.tick()
                            suspend fun awaitWork() = select<Pair<Session, RemotePlaybackCommand.Overlap>?> {
                                mailbox.onReceive { it }
                                wake.onReceive { null }
                            }
                            val interval = peer.interval()
                            val message = if (interval == null) awaitWork()
                                else withTimeoutOrNull(interval) { awaitWork() }
                            message?.let { (account, command) ->
                                if (account == session) peer.receive(command)
                            }
                        }
                    }
                } finally { mutable.value = null }
            }
        }
    }

    fun receive(session: Session, message: RemotePlaybackCommand.Overlap) {
        if (session.protocol == ServerProtocol.Jellyfin &&
            sameRemotePlaybackOwner(session.user.id, message.controllingUserId)
        ) mailbox.trySend(session to message)
    }

    private data class Watch(
        val id: String, val token: String, var proof: String? = null,
        var renewed: Long = Long.MIN_VALUE, var sequence: Long = 0, var challengedAt: Long = Long.MIN_VALUE,
    )

    private data class Grant(
        val receiver: String, val token: String, val proof: String,
        var challengedAt: Long, var confirmedAt: Long? = null, var active: Boolean = false,
        var sequence: Long = 0, var stamp: Long? = null,
    )

    private data class Clock(val server: Long, val local: Long) {
        fun fromLocal(value: Long) = server + (value - local)
        fun toLocal(value: Long) = local + (value - server)
    }

    @OptIn(ExperimentalUuidApi::class)
    private fun nonce() = Uuid.random().toString()

    private inner class Peer(private val session: Session) {
        private var localId: String? = null
        private var identityRetry = Long.MIN_VALUE
        private var timeRetry = Long.MIN_VALUE
        private var timing: Clock? = null
        private var watch: Watch? = null
        private var grant: Grant? = null
        private val upcoming = ArrayDeque<RemoteOverlapVisualSample>(4)

        var inGroup = true // Wait for the first authoritative group state.

        fun interval(): Long? {
            val now = monotonicMillis()
            val watchAt = watch?.let { w ->
                minOf(
                    maxOf(w.renewed, identityRetry),
                    upcoming.firstOrNull()?.sampledAt ?: Long.MAX_VALUE,
                    mutable.value?.sampledAt?.plus(601L) ?: Long.MAX_VALUE,
                )
            }
            val grantAt = grant?.let { g ->
                if (g.active || localAudio.value.presentedOverlap != null) now + 120L
                else (g.confirmedAt?.plus(9_001L) ?: (g.challengedAt + 10_001L))
            }
            return listOfNotNull(watchAt, grantAt).minOrNull()?.let { (it - now).coerceAtLeast(32L) }
        }

        private fun allowed(id: String) = endpointCurrent() && remote.value.let { state ->
            state.belongsTo(session) && state.devices.any {
                it.id == id && it.supportsHandoff &&
                    sameRemotePlaybackOwner(session.user.id, it.ownerUserId)
            }
        }

        private fun selection(): String? {
            if (inGroup || !visible.value) return null
            val state = remote.value
            val selectedId = state.selectedId ?: state.observedId?.takeIf { canFollowRemote() && !state.preferLocal }
            val target = state.devices.firstOrNull { it.id == selectedId } ?: return null
            return target.id.takeIf {
                target.item != null && target.playback?.paused == false &&
                    allowed(it) && state.transfer == null && state.takingOverFrom == null
            }
        }

        private suspend fun identity(): String? {
            localId?.let { return it }
            val now = monotonicMillis()
            if (now < identityRetry) return null
            identityRetry = now + 3000
            localId = request { api.overlapSelfSessionId(session) }?.takeIf { it.isNotBlank() }
            return localId
        }

        private suspend fun clock(): Clock? {
            val now = monotonicMillis()
            val current = timing
            if (current != null && now - current.local <= 15_000) return current
            if (now < timeRetry) return current?.takeIf { now - it.local <= 25_000 }
            timeRetry = now + 2500
            val server = request { api.serverTime(session) } ?: return current?.takeIf { now - it.local <= 25_000 }
            val end = monotonicMillis()
            val serverElapsed = server.responseTransmissionEpochMs - server.requestReceptionEpochMs
            val adjustedRtt = end - now - serverElapsed
            if (serverElapsed !in 0L..100L || adjustedRtt !in 0L..120L)
                return current?.takeIf { now - it.local <= 25_000 }
            return Clock(server.requestReceptionEpochMs + serverElapsed / 2, now + (end - now) / 2)
                .also { timing = it }
        }

        private suspend fun <T> request(block: suspend () -> T): T? = try {
            withTimeoutOrNull(750) { block() }
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

        private suspend fun send(destination: String, body: RemoteOverlapMessage): Boolean =
            allowed(destination) && request { api.sendOverlap(session, destination, body); true } == true

        suspend fun tick() {
            val now = monotonicMillis()
            val selected = selection()
            if (watch?.id != selected || inGroup) {
                val previous = watch
                watch = selected?.let { Watch(it, nonce()) }
                clearView()
                if (previous?.proof != null && localId != null)
                    send(previous.id, RemoteOverlapMessage(Kind.Leave, previous.id, localId!!, previous.token, previous.proof))
            }
            val target = remote.value.devices.firstOrNull { it.id == selected }
            if (target?.playback?.paused != false || remote.value.hasFreshSeek(target.id, now)) clearView()
            else {
                while (upcoming.firstOrNull()?.let { it.sampledAt <= now } == true) {
                    val candidate = upcoming.removeFirst()
                    if (candidate.matches(target.id, target.item?.id, target.playingEntryId, now))
                        mutable.value = candidate
                }
                val current = mutable.value
                if (current != null && !current.matches(target.id, target.item?.id, target.playingEntryId, now))
                    mutable.value = null
            }
            watch?.let { w ->
                if (now >= w.renewed && identity() != null) {
                    w.renewed = now + if (w.proof == null) 4000 else 3000
                    w.challengedAt = now
                    send(w.id, RemoteOverlapMessage(Kind.Request, w.id, localId!!, w.token))
                    clock()
                }
            }
            val g = grant ?: return
            val confirmed = g.confirmedAt
            if (inGroup || localAudio.value.paused || localAudio.value.ended || !allowed(g.receiver) ||
                (confirmed != null && now - confirmed > 9000) || now - (confirmed ?: g.challengedAt) > 10000) {
                clear(g)
                grant = null
                return
            }
            if (confirmed == null) return
            val audio = readAudio()
            val overlap = audio.presentedOverlap
            if (overlap == null || audio.paused || audio.buffering || audio.ended ||
                now - overlap.estimatedPresentationAtMs !in -250L..250L || selection() != null) {
                clear(g)
                return
            }
            if (overlap.estimatedPresentationAtMs == g.stamp) return
            val q = readQueue()
            val nextIndex = q.keys.indexOf(overlap.targetKey)
            if (nextIndex < 0 || nextIndex == q.currentIndex) { clear(g); return }
            val from = q.items.getOrNull(q.currentIndex) ?: return
            val fromKey = q.keys.getOrNull(q.currentIndex) ?: return
            val to = q.items.getOrNull(nextIndex) ?: return
            val handoffAtCapture = handoffId()
            fun entry(key: Long): String = handoffAtCapture?.let { "$it/$key" } ?: key.toString()
            val clock = clock() ?: return
            val sample = RemoteOverlapSample(
                overlap.epoch, overlap.mode.preference,
                PlaybackQueueEntry(from.id, entry(fromKey)),
                PlaybackQueueEntry(to.id, entry(overlap.targetKey)),
                overlap.outgoingMs, overlap.incomingMs, overlap.progress,
                clock.fromLocal(overlap.estimatedPresentationAtMs),
            )
            // Server-clock calibration can suspend. Revalidate the real render owner and
            // both occurrences (not just track IDs) before putting a sample on the wire.
            val latest = readAudio()
            val qNow = readQueue()
            val incoming = qNow.keys.indexOf(overlap.targetKey)
            if (inGroup || !allowed(g.receiver) || selection() != null || latest.failed || latest.paused ||
                latest.buffering || latest.ended || latest.presentedOverlap?.epoch != overlap.epoch ||
                latest.presentedOverlap?.targetKey != overlap.targetKey ||
                qNow.keys.getOrNull(qNow.currentIndex) != fromKey || qNow.items.getOrNull(qNow.currentIndex)?.id != from.id ||
                qNow.items.getOrNull(incoming)?.id != to.id || handoffId() != handoffAtCapture ||
                monotonicMillis() - overlap.estimatedPresentationAtMs !in -250L..250L) { clear(g); return }
            if (sample.isWellFormed()) {
                g.stamp = overlap.estimatedPresentationAtMs
                g.active = send(g.receiver, RemoteOverlapMessage(
                    Kind.Sample, localId!!, g.receiver, g.token, g.proof, ++g.sequence, sample,
                )) || g.active
            }
        }

        private fun clearView() {
            upcoming.clear()
            mutable.value = null
        }

        private suspend fun clear(g: Grant) {
            if (!g.active) return
            g.active = false
            g.stamp = null
            send(g.receiver, RemoteOverlapMessage(Kind.Clear, localId ?: return, g.receiver, g.token, g.proof, ++g.sequence))
        }

        suspend fun receive(command: RemotePlaybackCommand.Overlap) {
            val m = command.body
            if (inGroup || !endpointCurrent() || !m.isWellFormed()) return
            if (m.kind == Kind.Request && (localAudio.value.paused || localAudio.value.ended)) return
            when (m.kind) {
                Kind.Challenge, Kind.Sample, Kind.Clear -> if (watch == null) return
                Kind.Accept, Kind.Leave -> if (grant == null) return
                Kind.Request -> Unit
            }
            val id = identity() ?: return
            if (inGroup || !endpointCurrent()) return
            val now = monotonicMillis()
            when (m.kind) {
                Kind.Request -> {
                    if (m.source != id || !allowed(m.receiver) || localAudio.value.paused || selection() != null) return
                    val g = grant
                    if (g != null && (g.receiver != m.receiver || g.token != m.watch)) return
                    if (g != null && now - g.challengedAt < 500) return
                    val candidate = g ?: Grant(m.receiver, m.watch, nonce(), now)
                    candidate.challengedAt = now
                    grant = candidate
                    send(candidate.receiver, RemoteOverlapMessage(Kind.Challenge, id, candidate.receiver, candidate.token, candidate.proof))
                }
                Kind.Accept, Kind.Leave -> {
                    val g = grant ?: return
                    if (m.source != id || g.receiver != m.receiver || g.token != m.watch || g.proof != m.proof ||
                        !allowed(g.receiver)) return
                    if (m.kind == Kind.Accept) g.confirmedAt = now
                    else { clear(g); grant = null }
                }
                Kind.Challenge, Kind.Sample, Kind.Clear -> {
                    val w = watch ?: return
                    if (m.receiver != id || m.source != w.id || m.source != selection() || w.token != m.watch) return
                    if (m.kind == Kind.Challenge) {
                        if (now !in w.challengedAt..w.challengedAt + 2000 || m.proof == null) return
                        if (w.proof != null && w.proof != m.proof) {
                            w.sequence = 0
                            clearView()
                        }
                        w.proof = m.proof
                        send(w.id, RemoteOverlapMessage(Kind.Accept, w.id, id, w.token, m.proof))
                        return
                    }
                    if (w.proof == null || w.proof != m.proof || m.sequence <= w.sequence) return
                    w.sequence = m.sequence
                    if (m.kind == Kind.Clear) { clearView(); return }
                    val payload = m.sample ?: return
                    val anchor = clock()?.toLocal(payload.serverPresentationMs) ?: return
                    if (inGroup || w !== watch || selection() != m.source || !allowed(m.source)) return
                    val source = remote.value.devices.firstOrNull { it.id == m.source } ?: return
                    if (source.playback?.paused != false || remote.value.hasFreshSeek(source.id, monotonicMillis()) ||
                        source.queue.none { it.entryId == payload.incoming.entryId &&
                            it.id.normalizedPlaybackItemId() == payload.incoming.id.normalizedPlaybackItemId() }
                    ) return
                    val account = remote.value.takeIf { it.belongsTo(session) }?.accountScope ?: return
                    val view = RemoteOverlapVisualSample(m.source, payload, anchor, account)
                    val observed = monotonicMillis()
                    if (!view.matches(source.id, source.item?.id, source.playingEntryId, observed)) return
                    val lastEpoch = upcoming.lastOrNull()?.sample?.epoch ?: mutable.value?.sample?.epoch
                    if (lastEpoch != null && payload.epoch < lastEpoch) return
                    if (lastEpoch != null && payload.epoch != lastEpoch) clearView()
                    if (anchor <= observed) {
                        upcoming.clear()
                        mutable.value = view
                    } else {
                        while (upcoming.lastOrNull()?.let { it.sampledAt >= anchor } == true) upcoming.removeLast()
                        if (upcoming.size == 4) upcoming.removeFirst()
                        upcoming.addLast(view)
                    }
                }
            }
        }
    }
}
