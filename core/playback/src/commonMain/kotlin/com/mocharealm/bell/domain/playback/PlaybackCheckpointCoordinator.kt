// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.PlaybackHistoryEntry
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.DiagnosticReporter
import com.mocharealm.bell.domain.repository.LocalMediaLibrary
import com.mocharealm.bell.domain.repository.NoopDiagnosticReporter
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlin.time.Clock

data class PlaybackCheckpointState(
    val queue: List<com.mocharealm.bell.domain.model.Item>,
    val index: Int,
    val positionMs: Long,
    val shuffle: Boolean,
    val repeat: Boolean,
    val repeatOne: Boolean,
    val queueKeys: List<Long>,
    val history: List<PlaybackHistoryEntry>,
    val manualQueueCount: Int,
    val stationSeed: com.mocharealm.bell.domain.model.Item? = null,
    val context: String?,
    val autoPlay: Boolean,
    val autoMix: Boolean,
    val unshuffledKeys: List<Long>,
)

/** Coordinates per-account playback checkpoint capture, ordered saves and local recovery data. */
class PlaybackCheckpointCoordinator(
    scope: CoroutineScope,
    private val sessions: ActiveSessionRepository,
    checkpointStore: PlaybackCheckpointStore,
    media: LocalMediaLibrary,
    diagnostics: DiagnosticReporter = NoopDiagnosticReporter,
    private val checkpointState: () -> PlaybackCheckpointState?,
) {
    private val recoveryLoader = PlaybackRecoveryLoader(media, checkpointStore)
    private var restoringFor: Session? = null
    private var owner: PlaybackCheckpointOwner? = null
    private val persistence =
        PlaybackPersistenceCoordinator(scope, checkpointStore, diagnostics, ::capture)

    fun isRestoring(session: Session): Boolean = restoringFor == session

    fun beginRestore(session: Session?) {
        owner = session?.checkpointOwner()
        restoringFor = session
    }

    suspend fun loadRecovery(session: Session): PlaybackRecoverySnapshot {
        beginRestore(session)
        return recoveryLoader.load(session).also { recovery ->
            persistence.seed(session, recovery.checkpoint)
        }
    }

    fun finishRestore(session: Session) {
        if (restoringFor == session) restoringFor = null
    }

    suspend fun persist() {
        persistence.persist()
    }

    fun persistNow(): Job = persistence.persistNow()

    private fun capture(): PlaybackPersistenceSnapshot? {
        val session = sessions.current.value ?: return null
        if (owner != session.checkpointOwner() ||
            restoringFor?.checkpointOwner() == owner
        ) return null
        val value = checkpointState() ?: return null
        val now = Clock.System.now()
        return PlaybackPersistenceSnapshot(
            session,
            PlaybackCheckpoint(
                queue = value.queue,
                index = value.index,
                positionMs = value.positionMs,
                shuffle = value.shuffle,
                repeat = value.repeat,
                repeatOne = value.repeatOne,
                capturedAt = now.epochSeconds * 1_000_000_000L + now.nanosecondsOfSecond,
                queueKeys = value.queueKeys,
                history = value.history,
                manualQueueCount = value.manualQueueCount,
                stationSeed = value.stationSeed,
                context = value.context,
                autoPlay = value.autoPlay,
                autoMix = value.autoMix,
                unshuffledKeys = value.unshuffledKeys,
            ),
        )
    }
}
