// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.domain.model.ListeningState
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
import kotlin.math.abs
import kotlin.time.Clock
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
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
    private val remotePlayback: suspend (Session, RemotePlaybackCommand) -> Unit = { _, _ -> },
) {
    private val mutable = MutableStateFlow(ListeningState())
    val state = mutable.asStateFlow()

    private var session: Session? = null
    private var connection: Job? = null
    private var scheduled: Job? = null
    private var serverOffset = 0L
    private var loaded: String? = null
    private var commandStamp = Long.MIN_VALUE
    private var anchor: Pair<Long, Long>? = null
    private var queueStamp = Long.MIN_VALUE
    private var leavingForOutput = false
    private var joiningGroupId: String? = null
    private var queueBeforeJoin: SyncPlayQueue? = null
    private var memberRefresh: Job? = null

    private fun now() = Clock.System.now().toEpochMilliseconds()

    fun connect(value: Session?) {
        connection?.cancel()
        scheduled?.cancel()
        memberRefresh?.cancel()
        session = value
        loaded = null
        anchor = null
        commandStamp = Long.MIN_VALUE
        queueStamp = Long.MIN_VALUE
        leavingForOutput = false
        joiningGroupId = null
        queueBeforeJoin = null
        mutable.value = ListeningState()
        if (value == null) return

        connection = scope.launch {
            while (isActive) {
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
                                if (event is SyncPlayEvent.RemotePlayback)
                                    remoteCommands.send(event.command)
                                else handleSafely { handle(event) }
                            }
                        } finally {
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
                mutable.update { it.copy(connected = false) }
                scheduled?.cancel()
                anchor = null
                if (mutable.value.active) command(SyncPlayAction.Pause, null)
                delay(2000)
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
                mutable.update { it.copy(connected = true) }
                session?.let { calibrate(it) }
                // Rejoin after a socket disconnect to receive the service's current queue.
                mutable.value.group?.let {
                    joiningGroupId = it.id
                    request(SyncPlayRequest(SyncPlayAction.Join, groupId = it.id))
                }
            }
            SyncPlayEvent.LibraryChanged -> libraryChanged(true)
            SyncPlayEvent.UserDataChanged -> libraryChanged(false)
            is SyncPlayEvent.GroupChanged -> handleGroupEvent(event.event)
            is SyncPlayEvent.CommandScheduled -> schedule(event.command)
            is SyncPlayEvent.RemotePlayback -> Unit
        }
    }

    private suspend fun calibrate(value: Session) {
        var best = Long.MAX_VALUE
        repeat(3) {
            val before = now()
            val result = repository.serverTime(value)
            val after = now()
            if (session != value) return
            if (result != null && after - before < best) {
                best = after - before
                serverOffset =
                    ((result.requestReceptionEpochMs - before) +
                        (result.responseTransmissionEpochMs - after)) / 2
            }
        }
        if (mutable.value.active)
            request(SyncPlayRequest(SyncPlayAction.Ping, pingMs = best.coerceAtMost(1000)))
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

    suspend fun create(name: String) {
        val response = request(SyncPlayRequest(SyncPlayAction.New, groupName = name))
        response.group?.let { group ->
            mutable.update { it.copy(group = group) }
            refreshMembers()
        }
    }

    suspend fun join(id: String) {
        val value = session ?: return
        if (mutable.value.busy) return
        joiningGroupId = id
        queueBeforeJoin = null
        mutable.update { it.copy(busy = true) }
        try {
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

    suspend fun leave(preservePlayback: Boolean = false) {
        val value = session
        leavingForOutput = preservePlayback
        if (preservePlayback) {
            scheduled?.cancel()
            anchor = null
        }
        try {
            request(SyncPlayRequest(SyncPlayAction.Leave))
            if (session == value) reset()
        } finally {
            if (session == value) leavingForOutput = false
        }
    }

    private fun reset() {
        scheduled?.cancel()
        memberRefresh?.cancel()
        loaded = null
        anchor = null
        joiningGroupId = null
        queueBeforeJoin = null
        mutable.update {
            it.copy(group = null, members = emptyList(), entries = emptyList(), busy = false)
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
                val earlyQueue = queueBeforeJoin?.takeIf { it.groupId == event.group.id }
                joiningGroupId = null
                queueBeforeJoin = null
                mutable.update { it.copy(group = event.group, busy = false) }
                loaded = null
                commandStamp = Long.MIN_VALUE
                queueStamp = Long.MIN_VALUE
                memberRefresh?.cancel()
                memberRefresh = scope.launch { handleSafely { refreshMembers() } }
                earlyQueue?.let { applyQueue(it) }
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
            delay((whenAt - now() - serverOffset).coerceAtLeast(0))
            if (
                leavingForOutput ||
                    value.groupId != mutable.value.group?.id ||
                    value.playlistItemId != loaded
            )
                return@launch
            val late = (now() + serverOffset - whenAt).coerceAtLeast(0)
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
                    if (abs(sample.positionMs - expected) > 300)
                        command(SyncPlayAction.Correct, expected)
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
