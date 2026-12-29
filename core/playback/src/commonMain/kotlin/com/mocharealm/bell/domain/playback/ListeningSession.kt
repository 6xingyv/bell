// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.model.ServerProtocol
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.SyncPlayAction
import com.mocharealm.bell.domain.model.SyncPlayCommandEvent
import com.mocharealm.bell.domain.model.SyncPlayEvent
import com.mocharealm.bell.domain.model.SyncPlayGroupEvent
import com.mocharealm.bell.domain.model.SyncPlayQueue
import com.mocharealm.bell.domain.model.SyncPlayQueueReason
import com.mocharealm.bell.domain.model.SyncPlayRequest
import com.mocharealm.bell.domain.model.SyncPlayShuffleMode
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.time.monotonicMillis
import kotlin.math.abs
import kotlin.random.Random
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

/** Maintains server-authoritative SyncPlay state and applies scheduled commands to the player. */
class ListeningSession(
    private val repository: SyncPlayRepository,
    private val scope: CoroutineScope,
    private val queue: suspend (List<ListeningEntry>, Int, Long, Boolean) -> Unit,
    private val command: suspend (SyncPlayAction, Long?) -> Unit,
    private val snapshot: () -> AudioSnapshot,
    private val error: (Exception) -> Unit,
    private val libraryChanged: (Boolean) -> Unit = {},
    private val diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    private val clock: Clock = Clock.System,
    private val networkChanges: Flow<Unit> = emptyFlow(),
    private val devicesChanged: () -> Unit = {},
    private val remotePlayback: suspend (Session, RemotePlaybackCommand) -> Unit = { _, _ -> },
) {
    private val mutable = MutableStateFlow(ListeningState())
    val state = mutable.asStateFlow()

    private var session: Session? = null
    private var connection: Job? = null
    private var connectionOwner = 0L
    private val reconnectWake = Channel<Unit>(Channel.CONFLATED)
    private var scheduled: Job? = null
    private var serverOffset = 0L
    private var calibratedAt: Long? = null
    private var pingMs = 1000L
    private var loaded: String? = null
    // Set on receipt of the authoritative queue, before a suspending local track lookup.
    private var announcedOccurrence: String? = null
    private var membershipEpoch = 0L

    fun confirmsQueueOccurrence(groupId: String, epoch: Long, occurrence: String?): Boolean {
        val live = mutable.value
        return live.connected && epoch > 0 && live.confirmationEpoch == epoch && live.hasConfirmedQueue &&
            live.group?.id == groupId && announcedOccurrence == occurrence
    }

    private fun invalidateSocketAuthority(connected: Boolean) {
        membershipEpoch++
        announcedOccurrence = null
        queueBeforeJoin = null // a queue that beat Joined must belong to this socket, not the previous attempt
        mutable.update { it.copy(connected = connected, confirmationEpoch = 0L, hasConfirmedQueue = false) }
    }
    private var commandStamp = Long.MIN_VALUE
    private var anchor: Pair<Long, Long>? = null
    private var queueStamp = Long.MIN_VALUE
    private var leavingForOutput = false
    private var joiningGroupId: String? = null
    private var queueBeforeJoin: SyncPlayQueue? = null
    private var memberRefresh: Job? = null

    private fun now() = clock.now().toEpochMilliseconds()

    fun connect(value: Session?) {
        val owner = ++connectionOwner
        membershipEpoch++
        connection?.cancel()
        reconnectWake.tryReceive()
        scheduled?.cancel()
        memberRefresh?.cancel()
        session = value
        serverOffset = 0L
        calibratedAt = null
        pingMs = 1000L
        loaded = null
        announcedOccurrence = null
        anchor = null
        commandStamp = Long.MIN_VALUE
        queueStamp = Long.MIN_VALUE
        leavingForOutput = false
        joiningGroupId = null
        queueBeforeJoin = null
        mutable.value = ListeningState()
        // Jellyfin owns the incoming socket; the other stock protocols expose no event stream.
        if (value?.protocol != ServerProtocol.Jellyfin) return

        connection = scope.launch {
            launch { networkChanges.collect { reconnectWake.trySend(Unit) } }
            var retryMs = 2_000L
            while (isActive) {
                val started = monotonicMillis()
                reconnectWake.tryReceive()
                try {
                    coroutineScope {
                        val remoteCommands = Channel<RemotePlaybackCommand>(Channel.BUFFERED)
                        val worker = launch {
                            for (command in remoteCommands) {
                                val allowedInGroup =
                                    command == RemotePlaybackCommand.SelectOutput ||
                                        command is RemotePlaybackCommand.SetVolume ||
                                        command is RemotePlaybackCommand.Handoff && !command.restore
                                if (session == value && (!mutable.value.active || allowedInGroup)) {
                                    handleSafely { remotePlayback(value, command) }
                                }
                            }
                        }
                        try {
                            repository.events(value).collect { event ->
                                if (owner != connectionOwner) return@collect
                                if (event is SyncPlayEvent.RemotePlayback)
                                    remoteCommands.send(event.command)
                                else handleSafely { handle(event) }
                            }
                        } finally {
                            // Invalidate before waiting for child cancellation; never clear a replacement account's socket.
                            if (owner == connectionOwner) invalidateSocketAuthority(connected = false)
                            remoteCommands.cancel()
                            worker.cancel()
                        }
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    diagnostics.record(
                        DiagnosticCode.SyncPlayConnectionFailure,
                        e::class.simpleName,
                    )
                    if (mutable.value.active) error(e)
                }
                if (owner != connectionOwner) return@launch
                scheduled?.cancel()
                anchor = null
                if (mutable.value.active && !snapshot().paused)
                    handleSafely { command(SyncPlayAction.Pause, null) }
                if (monotonicMillis() - started >= 60_000L) retryMs = 2_000L
                val limit = if (mutable.value.active || mutable.value.busy) 15_000L else 120_000L
                val wait = retryMs.coerceAtMost(limit)
                val retryNow = withTimeoutOrNull(wait + Random.nextLong(wait / 5 + 1)) {
                    reconnectWake.receive()
                } != null
                retryMs = if (retryNow) 2_000L else (wait * 2).coerceAtMost(limit)
            }
        }
    }

    private suspend fun handleSafely(block: suspend () -> Unit) {
        try {
            block()
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            diagnostics.record(DiagnosticCode.SyncPlayMessageFailure, e::class.simpleName)
            error(e)
        }
    }

    fun moveEntriesLocally(from: Int, to: Int) {
        mutable.update { current ->
            val entries = current.entries.toMutableList()
            if (from !in entries.indices || to !in entries.indices) return@update current
            entries.add(to, entries.removeAt(from))
            current.copy(entries = entries)
        }
    }

    private suspend fun handle(event: SyncPlayEvent) {
        when (event) {
            SyncPlayEvent.Connected -> {
                invalidateSocketAuthority(connected = true)
                devicesChanged()
                // Rejoin after a socket disconnect to receive the service's current queue.
                mutable.value.group?.let {
                    session?.let { active -> calibrate(active, force = true) }
                    joiningGroupId = it.id
                    request(SyncPlayRequest(SyncPlayAction.Join, groupId = it.id))
                }
            }
            SyncPlayEvent.PlaybackDevicesChanged -> devicesChanged()
            SyncPlayEvent.LibraryChanged -> libraryChanged(true)
            SyncPlayEvent.UserDataChanged -> libraryChanged(false)
            is SyncPlayEvent.GroupChanged -> handleGroupEvent(event.event)
            is SyncPlayEvent.CommandScheduled -> schedule(event.command)
            is SyncPlayEvent.RemotePlayback -> Unit
        }
    }

    private suspend fun calibrate(value: Session, force: Boolean = false) {
        if (!force && calibratedAt?.let { monotonicMillis() - it < 60_000L } == true) return
        var best = Long.MAX_VALUE
        repeat(3) {
            val before = now()
            val result = try {
                withTimeoutOrNull(1_500L) { repository.serverTime(value) }
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                null
            }
            val after = now()
            if (session != value) return
            if (result != null && after - before < best) {
                best = after - before
                serverOffset =
                    ((result.requestReceptionEpochMs - before) +
                        (result.responseTransmissionEpochMs - after)) / 2
            }
        }
        if (best != Long.MAX_VALUE && session == value) {
            calibratedAt = monotonicMillis()
            pingMs = best.coerceIn(0L, 1_000L)
        }
    }

    suspend fun refreshGroups() {
        val value = session ?: return
        val groups = repository.groups(value)
        if (session != value) return
        mutable.update {
            it.copy(
                groups = groups,
                group = groups.find { group -> group.id == it.group?.id } ?: it.group,
            )
        }
        refreshMembers()
    }

    private suspend fun refreshMembers() {
        val value = session ?: return
        val groupId = mutable.value.group?.id ?: return
        val users =
            try {
                repository.users(value)
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                emptyList()
            }
        if (session != value) return
        mutable.update { current ->
            val group = current.group
            if (group?.id != groupId) current
            else
                current.copy(
                    members =
                        (users + value.user)
                            .distinctBy { it.id }
                            .filter { it.name in group.participants }
                )
        }
    }

    suspend fun create(name: String, beforeRequest: () -> Unit = {}) {
        createWithReceipt(name, beforeRequest)
    }

    /** When New returns a group, expose its identity to the caller. A late response
     * may never replace the membership established by a newer socket or command. */
    suspend fun createWithReceipt(name: String, beforeRequest: () -> Unit = {}): String? {
        val value = session ?: throw CancellationException("SyncPlay session unavailable")
        val owner = connectionOwner
        awaitConnection(value)
        calibrate(value)
        if (session !== value || connectionOwner != owner) throw CancellationException("SyncPlay session changed")
        beforeRequest()
        val membership = membershipEpoch
        val response = request(SyncPlayRequest(SyncPlayAction.New, groupName = name))
        if (session !== value || connectionOwner != owner) throw CancellationException("SyncPlay session changed")
        val group = response.group
        if (membershipEpoch != membership) {
            val confirmed = mutable.value
            if (!confirmed.connected || confirmed.confirmationEpoch <= 0L ||
                confirmed.group?.name != name || (group != null && confirmed.group?.id != group.id))
                throw CancellationException("SyncPlay membership changed")
            // The authenticated Joined event already owns the group. The HTTP
            // response is only a receipt and cannot overwrite newer state.
            return group?.id ?: confirmed.group?.id
        }
        group?.let {
            if (mutable.value.group?.id != it.id) {
                membershipEpoch++
                announcedOccurrence = null
                mutable.update { state -> state.copy(group = it, confirmationEpoch = 0L, hasConfirmedQueue = false) }
            } else mutable.update { state -> state.copy(group = it) }
            refreshMembers()
        }
        if (session !== value || connectionOwner != owner) throw CancellationException("SyncPlay session changed")
        return group?.id
    }

    suspend fun join(id: String) {
        val value = session ?: return
        if (mutable.value.busy) return
        joiningGroupId = id
        queueBeforeJoin = null
        mutable.update { it.copy(busy = true) }
        try {
            awaitConnection(value)
            calibrate(value)
            if (session != value) return
            request(SyncPlayRequest(SyncPlayAction.Join, groupId = id))
            check(withTimeoutOrNull(10_000) { state.first { !it.busy } } != null) {
                "SyncPlay did not confirm the group join"
            }
        } finally {
            if (session == value) {
                mutable.update { it.copy(busy = false) }
                if (joiningGroupId == id) {
                    joiningGroupId = null
                    queueBeforeJoin = null
                }
            }
        }
    }

    private suspend fun awaitConnection(value: Session) {
        if (value.protocol != ServerProtocol.Jellyfin || mutable.value.connected) return
        reconnectWake.trySend(Unit)
        check(withTimeoutOrNull(7_500L) { state.first { it.connected } } != null && session == value) {
            "SyncPlay is waiting for the server connection"
        }
    }

    suspend fun leave(preservePlayback: Boolean = false) { leaveGroup(preservePlayback, null, 0L) }

    /** A delayed confirmation must not leave a different group or reset its state on an old response. */
    suspend fun leaveConfirmed(groupId: String, epoch: Long): Boolean = leaveGroup(false, groupId, epoch)

    private suspend fun leaveGroup(preservePlayback: Boolean, expectedGroup: String?, expectedEpoch: Long): Boolean {
        val value = session
        val membership = membershipEpoch
        fun ownsGroup() = expectedGroup == null || (value != null && session === value && membership == membershipEpoch &&
            mutable.value.group?.id == expectedGroup && !mutable.value.busy && mutable.value.connected &&
            expectedEpoch > 0L && mutable.value.confirmationEpoch == expectedEpoch)
        if (!ownsGroup() || (expectedGroup != null && leavingForOutput)) return false
        leavingForOutput = preservePlayback
        if (preservePlayback) {
            scheduled?.cancel()
            anchor = null
        }
        try {
            request(SyncPlayRequest(SyncPlayAction.Leave))
            if (session == value && ownsGroup()) reset()
            return true
        } finally {
            // A guarded leave never sets this flag. Do not clear a newer handoff's flag on its return.
            if (expectedGroup == null && session == value) leavingForOutput = false
        }
    }

    private fun reset() {
        membershipEpoch++
        scheduled?.cancel()
        memberRefresh?.cancel()
        loaded = null
        announcedOccurrence = null
        anchor = null
        joiningGroupId = null
        queueBeforeJoin = null
        mutable.update {
            it.copy(group = null, members = emptyList(), entries = emptyList(), busy = false,
                confirmationEpoch = 0L, hasConfirmedQueue = false)
        }
    }

    suspend fun request(value: SyncPlayRequest): com.mocharealm.bell.domain.model.SyncPlayResponse {
        val current = session ?: return com.mocharealm.bell.domain.model.SyncPlayResponse()
        return try {
            repository.request(current, value)
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            diagnostics.record(DiagnosticCode.SyncPlayCommandFailure, e::class.simpleName)
            throw e
        }
    }

    private suspend fun handleGroupEvent(event: SyncPlayGroupEvent) {
        when (event) {
            is SyncPlayGroupEvent.Joined -> {
                membershipEpoch++
                val earlyQueue = queueBeforeJoin?.takeIf { it.groupId == event.group.id }
                joiningGroupId = null
                queueBeforeJoin = null
                announcedOccurrence = null
                mutable.update { it.copy(group = event.group, busy = false,
                    confirmationEpoch = if (it.connected) membershipEpoch else 0L, hasConfirmedQueue = false) }
                loaded = null
                commandStamp = Long.MIN_VALUE
                queueStamp = Long.MIN_VALUE
                memberRefresh?.cancel()
                earlyQueue?.let { applyQueue(it) }
                memberRefresh = scope.launch {
                    handleSafely {
                        session?.let { calibrate(it) }
                        if (mutable.value.group?.id == event.group.id)
                            request(SyncPlayRequest(SyncPlayAction.Ping, pingMs = pingMs))
                        refreshMembers()
                    }
                }
            }
            SyncPlayGroupEvent.MembershipChanged -> {
                memberRefresh?.cancel()
                memberRefresh = scope.launch { handleSafely { refreshGroups() } }
            }
            SyncPlayGroupEvent.Left -> reset()
            SyncPlayGroupEvent.GroupUnavailable -> {
                reset()
                error(IllegalStateException("SyncPlay group is unavailable"))
            }
            SyncPlayGroupEvent.AccessDenied -> {
                reset()
                error(IllegalStateException("SyncPlay library access was denied"))
            }
            is SyncPlayGroupEvent.QueueChanged -> applyQueue(event.queue)
        }
    }

    private suspend fun applyQueue(queueState: SyncPlayQueue) {
        if (queueState.groupId == joiningGroupId) {
            val pending = queueBeforeJoin
            if (
                pending == null ||
                    (queueState.lastUpdateEpochMs ?: Long.MAX_VALUE) >=
                        (pending.lastUpdateEpochMs ?: Long.MIN_VALUE)
            )
                queueBeforeJoin = queueState
            return
        }
        if (queueState.groupId != mutable.value.group?.id) return
        val stamp = queueState.lastUpdateEpochMs ?: now()
        if (stamp < queueStamp) return
        queueStamp = stamp
        announcedOccurrence = queueState.entries.getOrNull(queueState.playingIndex)?.id
        val changed =
            loaded != queueState.entries.getOrNull(queueState.playingIndex)?.id ||
                queueState.reason in
                    setOf(SyncPlayQueueReason.NewPlaylist, SyncPlayQueueReason.SetCurrentItem)
        if (changed) {
            scheduled?.cancel()
            anchor = null
        }
        mutable.update {
            it.copy(
                entries = queueState.entries,
                hasConfirmedQueue = it.connected && it.confirmationEpoch > 0L,
                shuffle = queueState.shuffleMode == SyncPlayShuffleMode.Shuffle,
                repeatMode = queueState.repeatMode,
            )
        }
        queue(queueState.entries, queueState.playingIndex, queueState.positionMs, changed)
        if (queueState.groupId != mutable.value.group?.id || queueStamp != stamp) return
        diagnostics.record(DiagnosticCode.SyncPlayQueueUpdated)
        if (changed && queueState.entries.getOrNull(queueState.playingIndex) != null) {
            loaded = queueState.entries[queueState.playingIndex].id
            anchor = null
            ready(queueState.positionMs, false)
        }
    }

    private fun schedule(value: SyncPlayCommandEvent) {
        if (leavingForOutput || value.groupId != mutable.value.group?.id) return
        if (value.playlistItemId != loaded) return
        val emitted = value.emittedAtEpochMs ?: now()
        if (emitted < commandStamp) return
        commandStamp = emitted
        scheduled?.cancel()
        scheduled = scope.launch {
            val whenAt = value.whenEpochMs
            val target = value.positionMs
            // Prime a targeted restart before its audible deadline. Keep the anchor in server
            // time, even when the command arrived too late to hide all of the processing delay.
            val restart = value.action == SyncPlayAction.Unpause && target != null
            val preRoll = if (restart) snapshot().processingLatencyMs else 0L
            delay((whenAt - now() - serverOffset - preRoll).coerceAtLeast(0))
            val latency = if (restart) snapshot().processingLatencyMs else 0L
            if (latency < preRoll) delay((whenAt - now() - serverOffset - latency).coerceAtLeast(0))
            if (
                leavingForOutput ||
                    value.groupId != mutable.value.group?.id ||
                    value.playlistItemId != loaded
            )
                return@launch
            val late = (now() + serverOffset + latency - whenAt).coerceAtLeast(0)
            command(
                value.action,
                target?.plus(if (value.action == SyncPlayAction.Unpause) late else 0),
            )
            diagnostics.record(DiagnosticCode.SyncPlayCommandApplied)
            if (value.action == SyncPlayAction.Seek) ready(target ?: snapshot().positionMs, false)
            anchor =
                if (value.action == SyncPlayAction.Unpause)
                    whenAt to (target ?: snapshot().positionMs)
                else null
            while (isActive && anchor != null) {
                delay(2000)
                val sample = snapshot()
                val (at, position) = anchor ?: break
                if (!sample.buffering && !sample.paused && !sample.ended) {
                    val expected = position + now() + serverOffset - at
                    if (abs(sample.positionMs - expected) > 300) {
                        // A seek primes the graph again. Aim for where the group will be when
                        // audio emerges, not where it was when we detected the drift.
                        command(SyncPlayAction.Correct, expected + sample.processingLatencyMs)
                    }
                }
            }
        }
    }

    suspend fun ready(
        position: Long = snapshot().positionMs,
        playing: Boolean = !snapshot().paused,
    ) {
        val id = loaded ?: mutable.value.entries.firstOrNull()?.id ?: return
        request(
            SyncPlayRequest(
                action = SyncPlayAction.Ready,
                whenEpochMs = now() + serverOffset,
                positionMs = position,
                isPlaying = playing,
                playlistItemId = id,
            )
        )
    }

    suspend fun buffering() {
        val id = loaded ?: return
        anchor = null
        request(
            SyncPlayRequest(
                action = SyncPlayAction.Buffering,
                whenEpochMs = now() + serverOffset,
                positionMs = snapshot().positionMs,
                isPlaying = !snapshot().paused,
                playlistItemId = id,
            )
        )
    }
}
