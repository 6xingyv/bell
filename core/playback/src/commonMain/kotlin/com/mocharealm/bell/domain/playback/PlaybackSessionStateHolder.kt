// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update

data class PlaybackSessionState(
    val history: List<PlaybackHistoryEntry> = emptyList(),
    val queueContext: String? = null,
    val autoPlay: Boolean = false,
    val autoMix: Boolean = false,
    val buffering: Boolean = false,
    val lyrics: LyricDocument = LyricDocument(),
    val repeat: Boolean = false,
    val repeatOne: Boolean = false,
    val shuffle: Boolean = false,
)

/** Holds the playback session feature state consumed by the player projection. */
class PlaybackSessionStateHolder(initial: PlaybackSessionState = PlaybackSessionState()) {
    private val mutable = MutableStateFlow(initial)
    val state = mutable.asStateFlow()

    internal fun update(value: (PlaybackSessionState) -> PlaybackSessionState) =
        mutable.update(value)

    internal fun replace(value: PlaybackSessionState) {
        mutable.value = value
    }
}
