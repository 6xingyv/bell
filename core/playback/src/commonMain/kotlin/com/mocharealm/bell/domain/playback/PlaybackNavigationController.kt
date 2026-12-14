// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import kotlinx.coroutines.Job

data class PlaybackNavigationOptions(
    val repeat: Boolean = false,
    val repeatOne: Boolean = false,
    val autoPlay: Boolean = false,
)

/**
 * Applies next/previous policy against the owned queue while delegating track startup to a port.
 */
class PlaybackNavigationController(
    private val queue: PlaybackQueueController,
    private val options: () -> PlaybackNavigationOptions,
    private val routeListeningCommand: (ListeningCommand) -> Boolean,
    private val play: (List<Item>, Int) -> Unit,
    private val seek: (Long) -> Unit,
    private val pauseEngine: (Boolean) -> Unit,
    private val report: (String) -> Unit,
    private val persistPlayback: () -> Job,
    private val continueQueue: () -> Unit,
    private val position: () -> Long,
) {
    fun next(automatic: Boolean = false) {
        if (routeListeningCommand(ListeningCommand.Next(automatic))) return
        val current = queue.state.value
        val prefs = options()
        val index =
            PlaybackQueueEditor.nextIndex(
                currentIndex = current.currentIndex,
                queueSize = current.items.size,
                repeat = prefs.repeat,
                repeatOne = prefs.repeatOne,
                automatic = automatic,
            )
        if (index == null) {
            if ((prefs.autoPlay || current.stationSeed != null) && !prefs.repeat) {
                continueQueue()
                return
            }
            if (automatic) {
                pauseEngine(true)
                report("/Stopped")
                persistPlayback()
            }
            return
        }
        play(current.items, index)
    }

    fun previous() {
        if (routeListeningCommand(ListeningCommand.Previous)) return
        val current = queue.state.value
        if (position() > 3000) seek(0)
        else {
            val modes = options()
            val previous = if (current.currentIndex == 0 && modes.repeat && !modes.repeatOne)
                current.items.lastIndex else (current.currentIndex - 1).coerceAtLeast(0)
            play(current.items, previous)
        }
    }
}
