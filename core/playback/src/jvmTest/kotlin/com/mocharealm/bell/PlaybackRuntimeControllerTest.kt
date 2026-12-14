// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.User
import com.mocharealm.bell.domain.playback.AudioPlayer
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackQueueState
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.playback.SingingController
import com.mocharealm.bell.domain.playback.SingingState
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackRuntimeControllerTest {
    private class Engine : AudioPlayer {
        val vocals = mutableListOf<Float?>()
        val pitches = mutableListOf<Int>()
        var opening: CompletableDeferred<Boolean>? = null

        override suspend fun setSinging(gain: Float?, semitones: Int): Boolean {
            vocals.add(gain)
            pitches.add(semitones)
            return opening?.await() ?: true
        }

        override suspend fun play(url: String, durationMs: Long) = Unit

        override fun pause(paused: Boolean) = Unit

        override fun seek(positionMs: Long) = Unit

        override fun snapshot() = AudioSnapshot()

        override fun stop() = Unit

        override fun close() = Unit
    }

    @Test
    fun closingSingDuringModelLoadingSupersedesPendingDrags() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val engine = Engine()
            val opening = CompletableDeferred<Boolean>()
            engine.opening = opening
            val singing = SingingController(scope, engine)
            assertEquals(SingingState(), singing.state.value)
            singing.toggle()
            singing.adjust(.25f)
            singing.adjust(.7f)
            singing.toggle()
            assertEquals(SingingState(false, .7f), singing.state.value)
            opening.complete(true)
            assertEquals(listOf(.4f, null), engine.vocals.toList())
            singing.toggle()
            singing.adjust(Float.NaN)
            singing.adjust(-1f)
            singing.adjust(2f)
            assertEquals(listOf(.4f, null, .7f, 0f, 1f), engine.vocals.toList())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun fullVocalsOnlyCloseSingOnReleaseAndReopeningRestoresThePreviousLevel() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val engine = Engine()
            val singing = SingingController(scope, engine)
            singing.toggle()
            singing.adjust(1f)
            assertEquals(SingingState(true, 1f), singing.state.value)
            singing.adjust(.7f)
            singing.finishDrag(.4f)
            assertEquals(SingingState(true, .7f), singing.state.value)
            singing.adjust(1.1f)
            singing.finishDrag(.7f)
            assertEquals(SingingState(false, .7f), singing.state.value)
            assertEquals(null, engine.vocals.last())
            singing.toggle()
            assertEquals(.7f, engine.vocals.last())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun pitchSurvivesVolumeDragsButResetsWhenSingCloses() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val engine = Engine()
            val singing = SingingController(scope, engine)
            singing.transpose(3)
            singing.toggle()
            singing.transpose(8)
            singing.adjust(.5f)
            singing.transpose(-2)
            singing.adjust(1f)
            singing.finishDrag(.5f)
            assertEquals(SingingState(true, 1f, -2), singing.state.value)
            assertEquals(1f, engine.vocals.last())
            assertEquals(-2, engine.pitches.last())
            singing.adjust(.5f)
            singing.transpose(3)
            singing.adjust(1f)
            singing.finishDrag(.5f)
            assertEquals(SingingState(true, 1f, 3), singing.state.value)
            singing.toggle()
            assertEquals(SingingState(false, 1f, 0), singing.state.value)
            assertEquals(0, engine.pitches.last())
            assertEquals(null, engine.vocals.last())
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun failedModelInitializationRestoresTheOriginalMode() {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined)
        try {
            val engine = Engine()
            engine.opening = CompletableDeferred(false)
            val singing = SingingController(scope, engine)
            singing.toggle()
            assertEquals(SingingState(), singing.state.value)
        } finally {
            scope.cancel()
        }
    }

    @Test
    fun serviceStateComesFromPlaybackOwnerAndRoutesMediaCommands() {
        val session = Session("https://music.example", "token", User("user"), "device")
        val queue =
            PlaybackQueueController(
                PlaybackQueueState(listOf(Item("first"), Item("current")), listOf(1, 2), 1, 0)
            )
        val paused = mutableListOf<Boolean>()
        var toggled = false
        var next = false
        var previous = false
        var seeked = -1L
        val controller =
            PlaybackRuntimeController(
                scope = CoroutineScope(SupervisorJob() + Dispatchers.Unconfined),
                engine = Engine(),
                queue = queue.state,
                session = MutableStateFlow(session),
                buffering = MutableStateFlow(false),
                setPausedAction = { paused.add(it) },
                toggleAction = { toggled = true },
                nextAction = { next = true },
                previousAction = { previous = true },
                seekAction = { seeked = it },
                persistAction = { SupervisorJob() },
                artworkAction = { _, _, _ -> null },
            )

        assertEquals("current", controller.playbackServiceState.value.current?.id)
        assertEquals(true, controller.playbackServiceState.value.sessionAvailable)
        assertEquals(false, controller.playbackServiceState.value.buffering)
        controller.setPaused(false)
        controller.togglePlayback()
        controller.nextTrack()
        controller.previousTrack()
        controller.seekPlayback(250)

        assertEquals(listOf(false), paused)
        assertEquals(true, toggled)
        assertEquals(true, next)
        assertEquals(true, previous)
        assertEquals(250L, seeked)
    }
}
