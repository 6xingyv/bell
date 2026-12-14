// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.DiagnosticCode
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow

/**
 * Applies the account-local recovery snapshot to its owning library, download and playback
 * features.
 */
class PlaybackRecoveryCoordinator(
    private val sessions: ActiveSessionRepository,
    private val checkpoints: PlaybackCheckpointCoordinator,
    private val playback: PlaybackSessionController,
    private val publishRecovery: (Session, PlaybackRecoverySnapshot) -> Unit,
    private val clientPreferences: StateFlow<Map<String, String>>,
    private val fetchLyrics: (Session, Item, Long) -> Unit,
    private val diagnostics: DiagnosticReporter,
) {
    suspend fun restore(session: Session) {
        val revision = playback.revision
        try {
            val recovery = checkpoints.loadRecovery(session)
            if (sessions.current.value != session) return

            publishRecovery(session, recovery)

            val saved = recovery.checkpoint ?: return
            if (revision != playback.revision) return
            val autoMix =
                clientPreferences.value.songTransition()?.let { it == SongTransition.AutoMix }
                    ?: saved.autoMix
            if (playback.restoreCheckpoint(saved, recovery.currentLyrics, autoMix)) {
                if (!recovery.currentLyrics.hasLyrics()) {
                    fetchLyrics(session, saved.queue[saved.index], playback.revision)
                }
                diagnostics.record(DiagnosticCode.PlaybackRestored)
            }
        } catch (error: CancellationException) {
            throw error
        } catch (error: Exception) {
            if (sessions.current.value == session && revision == playback.revision)
                playback.restoredPending = false
            diagnostics.record(DiagnosticCode.PlaybackRestoreFailure, error::class.simpleName)
        } finally {
            checkpoints.finishRestore(session)
        }
    }

    private fun com.mocharealm.bell.domain.model.LyricDocument.hasLyrics(): Boolean =
        legacy.isNotEmpty() || tracks.any { track -> track.lines.isNotEmpty() }
}
