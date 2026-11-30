// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.ListeningCommandState
import com.mocharealm.bell.domain.playback.PlaybackPlanningOptions
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackQueueState
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.playback.SyncPlayPlaybackCoordinator
import com.mocharealm.bell.domain.repository.NoopSyncPlayRepository
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout

class PlaybackSessionControllerTest {
    private class Engine : AudioPlayer {
        val played = mutableListOf<String>()
        var stopCount = 0
        var onSeek: suspend (Long) -> Unit = {}
        @Volatile private var position = 0L

        override suspend fun play(url: String, durationMs: Long) {
            played += url
        }

        override fun pause(paused: Boolean) = Unit

        override fun seek(positionMs: Long) = Unit

        override suspend fun seekTo(positionMs: Long) {
            onSeek(positionMs)
            position = positionMs
        }

        override fun snapshot() = AudioSnapshot(positionMs = position, paused = false)

        override fun stop() {
            stopCount++
        }

        override fun close() = Unit
    }

    @Test
    fun staleAccountSourceCompletionDoesNotStartPlayback() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val firstSession = Session("https://one.example", "token-1", User("user"), "device")
        val secondSession = firstSession.copy(server = "https://two.example", token = "token-2")
        val session = MutableStateFlow<Session?>(firstSession)
        val engine = Engine()
        val queue = PlaybackQueueController()
        val sourceGate = CompletableDeferred<PlaybackSource>()
        val controller = controller(scope, queue, session, engine, { _, _ -> sourceGate.await() })

        controller.play(listOf(Item("track")))
        session.value = secondSession
        controller.resetForAccountChange()
        sourceGate.complete(PlaybackSource("https://one.example/audio", "track"))
        kotlinx.coroutines.yield()

        assertEquals(emptyList(), engine.played)
        assertEquals(1, engine.stopCount)
        assertEquals(emptyList(), queue.state.value.items)
        assertEquals(2L, controller.revision)
        scope.coroutineContext.cancelChildren()
    }

    @Test
    fun failedEngineRetriesTwiceThenPausesAndReportsFailure() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        val session = Session("https://music.example", "token", User("user"), "device")
        val activeSession = MutableStateFlow<Session?>(session)
        val engine = Engine()
        val queue =
            PlaybackQueueController(PlaybackQueueState(listOf(Item("track")), listOf(1), 0, 0))
        val runtime =
            PlaybackRuntimeController(
                scope = scope,
                engine = engine,
                queue = queue.state,
                session = activeSession,
                buffering = MutableStateFlow(false),
                setPausedAction = {},
                toggleAction = {},
                nextAction = {},
                previousAction = {},
                seekAction = {},
                persistAction = { SupervisorJob() },
                artworkAction = { _, _, _ -> null },
            )
        val syncPlay =
            SyncPlayPlaybackCoordinator(
                repository = NoopSyncPlayRepository,
                scope = scope,
                snapshot = {
                    ListeningCommandState(
                        active = false,
                        entries = emptyList(),
                        queue = emptyList(),
                        queueKeys = emptyList(),
                        queueIndex = -1,
                        history = emptyList(),
                        paused = true,
                        shuffle = false,
                        repeat = false,
                        repeatOne = false,
                    )
                },
                applyQueue = { _, _, _, _ -> },
                applyCommand = { _, _ -> },
                audioSnapshot = { runtime.playback.value },
                moveQueueLocally = { _, _ -> },
                moveEntriesLocally = { _, _ -> },
                onError = {},
            )
        var starts = 0
        var failures = 0
        val controller =
            PlaybackSessionController(
                scope = scope,
                queue = queue,
                runtime = runtime,
                syncPlay = syncPlay,
                session = { activeSession.value },
                nextKey = { 2L },
                contextForQueue = { _, _ -> null },
                source = { _, _ ->
                    starts++
                    PlaybackSource("https://music.example/audio", "track")
                },
                onQueueChanged = {},
                onStarting = {},
                onLyricsRequested = { _, _, _ -> },
                onStarted = { _, _ -> },
                onFailed = { _, _ -> },
                onAudioChanged = {},
                onNativeTransition = {},
                onRecoveryFailed = { failures++ },
                autoPlay = { false },
                repeat = { false },
                continuationCandidates = { _, _ -> emptyList() },
                onQueueExtended = {},
                onAccountChanged = {},
                planningOptions = {
                    PlaybackPlanningOptions(false, false, false, false, false, false)
                },
                isBuffering = { false },
                prefetch = { _, _ -> },
                prepareTransition = { _, _, _ -> },
                onEngineSample = {},
                automaticNext = {},
                report = {},
                persistPlayback = { SupervisorJob() },
            )

        val failed = AudioSnapshot(positionMs = 200, paused = false, failed = true)
        controller.handleFailure(failed)
        controller.handleFailure(failed)
        controller.handleFailure(failed)

        assertEquals(2, starts)
        assertEquals(1, failures)
        assertEquals(true, runtime.playback.value.paused)
        scope.coroutineContext.cancelChildren()
    }

    @Test
    fun rapidSeekKeepsTheLatestTargetAndCancelsAnInFlightSeek() = runBlocking {
        val scope =
            CoroutineScope(SupervisorJob() + coroutineContext.minusKey(kotlinx.coroutines.Job))
        val session =
            MutableStateFlow<Session?>(
                Session("https://one.example", "token", User("user"), "device")
            )
        val queue = PlaybackQueueController()
        val engine = Engine()
        val attempted = Channel<Long>(Channel.UNLIMITED)
        val completed = Channel<AudioSnapshot>(Channel.UNLIMITED)
        val cancelled = CompletableDeferred<Unit>()
        val blocker = CompletableDeferred<Unit>()
        engine.onSeek = { position ->
            attempted.send(position)
            if (position == 300L)
                try {
                    blocker.await()
                } finally {
                    cancelled.complete(Unit)
                }
        }
        val controller =
            controller(scope, queue, session, engine, { _, _ -> error("Unexpected source") }) {
                completed.trySend(it)
            }
        try {
            controller.seek(100)
            controller.seek(200)
            controller.seek(300)
            assertEquals(300L, withTimeout(2000) { attempted.receive() })

            controller.seek(400)
            controller.seek(500)
            withTimeout(2000) { cancelled.await() }
            assertEquals(500L, withTimeout(2000) { attempted.receive() })
            val sample = withTimeout(2000) { completed.receive() }
            assertEquals(500L, sample.positionMs)
            assertEquals(controller.revision, sample.revision)
            assertEquals(null, completed.tryReceive().getOrNull())
        } finally {
            scope.coroutineContext.cancelChildren()
        }
    }

    private fun controller(
        scope: CoroutineScope,
        queue: PlaybackQueueController,
        session: MutableStateFlow<Session?>,
        engine: Engine,
        source: suspend (Session, Item) -> PlaybackSource,
        onAudioChanged: (AudioSnapshot) -> Unit = {},
    ): PlaybackSessionController {
        val runtime =
            PlaybackRuntimeController(
                scope = scope,
                engine = engine,
                queue = queue.state,
                session = session,
                buffering = MutableStateFlow(false),
                setPausedAction = {},
                toggleAction = {},
                nextAction = {},
                previousAction = {},
                seekAction = {},
                persistAction = { SupervisorJob() },
                artworkAction = { _, _, _ -> null },
            )
        val coordinator =
            SyncPlayPlaybackCoordinator(
                repository = NoopSyncPlayRepository,
                scope = scope,
                snapshot = {
                    ListeningCommandState(
                        active = false,
                        entries = emptyList(),
                        queue = emptyList(),
                        queueKeys = emptyList(),
                        queueIndex = -1,
                        history = emptyList(),
                        paused = true,
                        shuffle = false,
                        repeat = false,
                        repeatOne = false,
                    )
                },
                applyQueue = { _, _, _, _ -> },
                applyCommand = { _, _ -> },
                audioSnapshot = { runtime.playback.value },
                moveQueueLocally = { _, _ -> },
                moveEntriesLocally = { _, _ -> },
                onError = {},
            )
        return PlaybackSessionController(
            scope = scope,
            queue = queue,
            runtime = runtime,
            syncPlay = coordinator,
            session = { session.value },
            nextKey = { 1L },
            contextForQueue = { _, _ -> null },
            source = source,
            onQueueChanged = {},
            onStarting = {},
            onLyricsRequested = { _, _, _ -> },
            onStarted = { _, _ -> },
            onFailed = { _, _ -> },
            onAudioChanged = onAudioChanged,
            onNativeTransition = {},
            onRecoveryFailed = {},
            autoPlay = { false },
            repeat = { false },
            continuationCandidates = { _, _ -> emptyList() },
            onQueueExtended = {},
            onAccountChanged = {},
            planningOptions = {
                PlaybackPlanningOptions(false, false, false, false, false, false)
            },
            isBuffering = { false },
            prefetch = { _, _ -> },
            prepareTransition = { _, _, _ -> },
            onEngineSample = {},
            automaticNext = {},
            report = {},
            persistPlayback = { SupervisorJob() },
        )
    }
}
