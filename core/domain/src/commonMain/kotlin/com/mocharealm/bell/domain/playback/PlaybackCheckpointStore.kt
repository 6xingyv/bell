// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.model.Session
import kotlinx.serialization.Serializable

@Serializable
data class PlaybackCheckpoint(
    val queue: List<Item>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean = false,
    val repeat: Boolean = false,
    val repeatOne: Boolean = false,
    val capturedAt: Long = 0,
    val queueKeys: List<Long> = emptyList(),
    val history: List<PlaybackHistoryEntry>? = null,
    val manualQueueCount: Int = (queue.lastIndex - index).coerceAtLeast(0),
    val stationSeed: Item? = null,
    val context: String? = null,
    val autoPlay: Boolean = false,
    val autoMix: Boolean = false,
    val unshuffledKeys: List<Long> = emptyList(),
)

/** Durable playback state is keyed by account and survives player and application lifetimes. */
interface PlaybackCheckpointStore {
    suspend fun loadPlayback(session: Session): PlaybackCheckpoint?

    suspend fun savePlayback(session: Session, checkpoint: PlaybackCheckpoint)
}

object NoopPlaybackCheckpointStore : PlaybackCheckpointStore {
    override suspend fun loadPlayback(session: Session): PlaybackCheckpoint? = null

    override suspend fun savePlayback(session: Session, checkpoint: PlaybackCheckpoint) = Unit
}
