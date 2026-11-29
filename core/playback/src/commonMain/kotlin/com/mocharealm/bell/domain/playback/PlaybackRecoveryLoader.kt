// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.SavedLibrary

data class PlaybackRecoverySnapshot(
    val library: SavedLibrary?,
    val offlineLibrary: SavedLibrary?,
    val downloaded: Set<String>,
    val downloadedCollections: Set<String>,
    val checkpoint: PlaybackCheckpoint?,
    val currentLyrics: LyricDocument,
)

/** Loads the account-local data needed before the app applies a recovered player state. */
class PlaybackRecoveryLoader(
    private val media: LocalMediaLibrary,
    private val checkpoints: PlaybackCheckpointStore,
) {
    suspend fun load(session: Session): PlaybackRecoverySnapshot {
        val library = media.loadLibrary(session)
        val offlineLibrary = media.offlineLibrary(session)
        val checkpoint = checkpoints.loadPlayback(session)
        val currentLyrics =
            checkpoint?.queue?.getOrNull(checkpoint.index)?.let { media.lyrics(session, it.id) }
                ?: LyricDocument()
        return PlaybackRecoverySnapshot(
            library = library,
            offlineLibrary = offlineLibrary,
            downloaded = media.downloaded(session),
            downloadedCollections = media.downloadedCollections(session),
            checkpoint = checkpoint,
            currentLyrics = currentLyrics,
        )
    }
}
