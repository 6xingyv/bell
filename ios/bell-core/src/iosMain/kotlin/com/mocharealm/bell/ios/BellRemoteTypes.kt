// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

import com.mocharealm.bell.domain.playback.RemotePlaybackCursor
import com.mocharealm.bell.domain.playback.RemoteSeek
import com.mocharealm.bell.domain.time.monotonicMillis

class BellRemoteQueueEntry internal constructor(val itemId: String, val entryId: String?, val item: BellItem?)

class BellRemoteDevice internal constructor(
    val id: String,
    val name: String,
    val client: String,
    val symbol: String,
    val symbolRotation: Int,
    val item: BellItem?,
    val positionMs: Long,
    val isPaused: Boolean,
    val canSeek: Boolean,
    val volumePercent: Int,
    val canSetVolume: Boolean,
    val canInsertNext: Boolean,
    val queue: List<BellRemoteQueueEntry>,
    val playingEntryId: String?,
    val supportsBellHandoff: Boolean = false,
    val sampledAtMs: Long = -1L,
    val rosterStampMs: Long = -1L,
)

class BellRemoteState internal constructor(
    val outputs: List<BellRemoteDevice> = emptyList(),
    val selectedId: String? = null,
    val presentationTarget: BellRemoteDevice? = null,
    val canDiscover: Boolean = false,
    val explicitOutput: Boolean = false,
    val failure: BellFailure? = null,
    val transferBusy: Boolean = false,
    val canReturnFromTransfer: Boolean = false,
    val canTakePlaybackHere: Boolean = false,
    val seekPositionMs: Long = -1L,
    val seekRequestedAtMs: Long = -1L,
)

/** Validated observation only; identity/queue occurrence tokens are never authorization to command playback. */
class BellOverlapPoint internal constructor(val identity: Long, val device: String, val epoch: Long,
    val fromId: String, val fromEntry: String, val toId: String, val toEntry: String,
    val outgoingMs: Long, val incomingMs: Long, val progress: Float, val autoMix: Boolean,
    val remainingMs: Long, val sampledAtMs: Long)

// Display-only cursor. Swift owns one instance per account/route/occurrence
// and serializes accesses; it never feeds inferred values to playback reports.
class BellRemoteVisualCursor {
    private var cursor = RemotePlaybackCursor()
    private var sampleMs = -1L
    private var sampledAtMs = -1L
    private var paused = true
    private var seek: RemoteSeek? = null
    private var validUntilMs = Long.MAX_VALUE

    fun updateSample(positionMs: Long, sampledAt: Long, pausedNow: Boolean,
                     seekPositionMs: Long, seekRequestedAtMs: Long, maxAgeMs: Long) {
        if (positionMs < 0L || sampledAt < 0L) { invalidate(); return }
        sampleMs = positionMs
        sampledAtMs = sampledAt
        paused = pausedNow
        seek = if (seekPositionMs >= 0L && seekRequestedAtMs >= 0L)
            RemoteSeek("", "", seekPositionMs, seekRequestedAtMs) else null
        validUntilMs = if (maxAgeMs in 0L..600L) sampledAt + maxAgeMs else Long.MAX_VALUE
        positionMilliseconds()
    }

    fun positionMilliseconds(): Long {
        if (sampleMs < 0L) return -1L
        val now = monotonicMillis().coerceAtMost(validUntilMs)
        return cursor.update(sampleMs, sampledAtMs, paused, seek, now)
    }

    fun remainingMilliseconds(): Long {
        if (sampleMs < 0L || paused) return 0L
        val now = monotonicMillis()
        return minOf(cursor.remainingMs(now), (validUntilMs - now).coerceAtLeast(0L))
    }

    fun invalidate() {
        cursor = RemotePlaybackCursor()
        sampleMs = -1L
        sampledAtMs = -1L
        paused = true
        seek = null
        validUntilMs = Long.MAX_VALUE
    }
}

class BellNativeVolumeIntent internal constructor(val id: Long, val identityRevision: Long, val percent: Int)
