// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.playback.PlaybackNavigationController
import com.mocharealm.bell.domain.playback.PlaybackNavigationOptions
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackQueueState
import kotlinx.coroutines.Job
import kotlin.test.Test
import kotlin.test.assertEquals

class PlaybackNavigationControllerTest {
    @Test
    fun nextAndPreviousRespectQueueAndPositionPolicies() {
        val items = listOf(Item("first"), Item("second"), Item("third"))
        val queue = PlaybackQueueController(PlaybackQueueState(items, listOf(1, 2, 3), 1, 0))
        val played = mutableListOf<Pair<List<Item>, Int>>()
        val seeks = mutableListOf<Long>()
        var position = 0L
        val controller =
            PlaybackNavigationController(
                queue = queue,
                options = { PlaybackNavigationOptions() },
                routeListeningCommand = { false },
                play = { queueItems, index -> played += queueItems to index },
                seek = { seeks.add(it) },
                pauseEngine = {},
                report = {},
                persistPlayback = { Job() },
                continueQueue = {},
                position = { position },
            )

        controller.next()
        controller.previous()
        position = 4000
        controller.previous()

        assertEquals(listOf(items to 2, items to 0), played)
        assertEquals(listOf(0L), seeks)
    }

    @Test
    fun automaticEndRequestsContinuationOrStopsAccordingToQueuePolicy() {
        val queue =
            PlaybackQueueController(PlaybackQueueState(listOf(Item("only")), listOf(1), 0, 0))
        var continuation = 0
        var paused = 0
        val controller =
            PlaybackNavigationController(
                queue = queue,
                options = { PlaybackNavigationOptions(autoPlay = true) },
                routeListeningCommand = { false },
                play = { _, _ -> error("Queue is already at its end") },
                seek = {},
                pauseEngine = { paused++ },
                report = {},
                persistPlayback = { Job() },
                continueQueue = { continuation++ },
                position = { 0 },
            )

        controller.next(automatic = true)

        assertEquals(1, continuation)
        assertEquals(0, paused)
    }
}
