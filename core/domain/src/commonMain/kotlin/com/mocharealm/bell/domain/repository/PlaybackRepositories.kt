// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.AudioQuality
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session

interface PlaybackRepository {
    suspend fun report(
        session: Session,
        event: String,
        item: Item,
        position: Long,
        paused: Boolean,
        queue: List<PlaybackQueueEntry>,
        playingEntryId: String?,
        volume: Int?,
    )
}

interface StreamRepository {
    suspend fun stream(
        session: Session,
        id: String,
        quality: AudioQuality = AudioQuality.Original,
    ): String

    fun timeSeekUrl(session: Session, id: String, quality: AudioQuality): ((Long) -> String)? = null
}

interface ArtworkRepository {
    suspend fun load(url: String): ByteArray
}
