// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.playback.AutoMixHints

enum class DiagnosticCode(val id: String) {
    ApplicationStarted("application_started"),
    PreviousRunAbnormal("previous_run_abnormal"),
    PreviousExitJvmCrash("previous_exit_jvm_crash"),
    PreviousExitNativeCrash("previous_exit_native_crash"),
    PreviousExitAnr("previous_exit_anr"),
    PreviousExitSystemReclaimed("previous_exit_system_reclaimed"),
    PreviousExitNormal("previous_exit_normal"),
    PreviousExitOther("previous_exit_other"),
    PlaybackStarted("playback_started"),
    PlaybackRestored("playback_restored"),
    PlaybackStartFailure("playback_start_failure"),
    AudioEngineBuffering("audio_engine_buffering"),
    AudioEngineStoppedEarly("audio_engine_stopped_early"),
    UncaughtJvmException("uncaught_jvm_exception"),
    SyncPlayMessageFailure("syncplay_message_failure"),
    SyncPlayConnectionFailure("syncplay_connection_failure"),
    AudioRangeReadSlow("audio_range_read_slow"),
    AudioRangeReadFailure("audio_range_read_failure"),
    AudioCacheTransferStarted("audio_cache_transfer_started"),
    AudioCacheTransferRetrying("audio_cache_transfer_retrying"),
    AudioCacheTransferCompleted("audio_cache_transfer_completed"),
    AudioCacheTransferFailure("audio_cache_transfer_failure"),
    AudioCacheNetworkFallback("audio_cache_network_fallback"),
    DownloadStarted("download_started"),
    DownloadCancelled("download_cancelled"),
    DownloadCompleted("download_completed"),
    DownloadFailure("download_failure"),
    SyncPlayQueueUpdated("syncplay_queue_updated"),
    SyncPlayCommandApplied("syncplay_command_applied"),
    SyncPlayCommandFailure("syncplay_command_failure"),
    PlaybackCheckpointCorrupt("playback_checkpoint_corrupt"),
    PlaybackCheckpointInvalid("playback_checkpoint_invalid"),
    PlaybackCheckpointWriteFailure("playback_checkpoint_write_failure"),
    PlaybackRestoreFailure("playback_restore_failure"),
    PlaybackRecoveryFailed("playback_recovery_failed"),
    DiagnosticExportFailure("diagnostic_export_failure"),
}

interface DiagnosticReporter {
    fun recordPresentedMix(plan: AutoMixHints) = Unit

    fun record(code: DiagnosticCode, exceptionType: String? = null)

    fun createArchive(): ByteArray

    fun lastExitSummary(): String
}

object NoopDiagnosticReporter : DiagnosticReporter {
    override fun record(code: DiagnosticCode, exceptionType: String?) = Unit

    override fun createArchive(): ByteArray = byteArrayOf()

    override fun lastExitSummary(): String = "No previous exit information"
}
