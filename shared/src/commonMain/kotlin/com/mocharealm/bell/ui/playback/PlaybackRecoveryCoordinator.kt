// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.PlaybackCheckpointCoordinator
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.ui.screen.downloaded.DownloadViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow

/**
 * Applies the account-local recovery snapshot to its owning library, download and playback
 * features.
 */
class PlaybackRecoveryCoordinator
internal constructor(
    private val sessions: ActiveSessionRepository,
    private val checkpoints: PlaybackCheckpointCoordinator,
    private val playback: PlaybackSessionController,
    private val library: LibraryViewModel,
    private val downloads: DownloadViewModel,
    private val clientPreferences: StateFlow<Map<String, String>>,
    private val fetchLyrics: (Session, Item, Long) -> Unit,
    private val diagnostics: DiagnosticReporter,
) {
    suspend fun restore(session: Session) {
        try {
            val recovery = checkpoints.loadRecovery(session)
            if (sessions.current.value != session) return

            library.applyRecovery(session, recovery.library)
            downloads.applyRecovery(
                session,
                recovery.offlineLibrary,
                recovery.downloaded,
                recovery.downloadedCollections,
            )

            val saved = recovery.checkpoint ?: return
            val autoMix =
                clientPreferences.value["audio.transitions"]?.let { it != "off" } ?: saved.autoMix
            if (playback.restoreCheckpoint(saved, recovery.currentLyrics, autoMix)) {
                if (!recovery.currentLyrics.hasLyrics()) {
                    fetchLyrics(session, saved.queue[saved.index], playback.revision)
                }
                diagnostics.record(DiagnosticCode.PlaybackRestored)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            playback.restoredPending = false
            diagnostics.record(DiagnosticCode.PlaybackRestoreFailure, error::class.simpleName)
        } finally {
            checkpoints.finishRestore(session)
        }
    }

    private fun com.mocharealm.bell.domain.model.LyricDocument.hasLyrics(): Boolean =
        legacy.isNotEmpty() || tracks.any { track -> track.lines.isNotEmpty() }
}
