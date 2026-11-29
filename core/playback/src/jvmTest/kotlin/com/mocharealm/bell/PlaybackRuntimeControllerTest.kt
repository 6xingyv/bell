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
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackRuntimeControllerTest {
    private class Engine : AudioPlayer {
        override suspend fun play(url: String, durationMs: Long) = Unit

        override fun pause(paused: Boolean) = Unit

        override fun seek(positionMs: Long) = Unit

        override fun snapshot() = AudioSnapshot()

        override fun stop() = Unit

        override fun close() = Unit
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
