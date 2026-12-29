// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.PlaybackQueueEntry
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import kotlin.time.Instant
import kotlin.math.abs

/** The credential-bearing session is private and must not appear in UI state diagnostics. */
class RemotePlaybackAccountScope internal constructor(private val session: Session) {
    internal fun matches(candidate: Session?) = session == candidate
    override fun toString() = "RemotePlaybackAccountScope"
}

data class RemotePlaybackState(
    val devices: List<RemotePlaybackDevice> = emptyList(),
    val selectedId: String? = null,
    val observedId: String? = null,
    val preferLocal: Boolean = false,
    val followRemote: Boolean = false,
    val sampledAt: Long = 0L,
    val clock: RemoteServerClock? = null,
    val seek: RemoteSeek? = null,
    val failed: Boolean = false,
    val transfer: RemoteTransfer? = null,
    val takingOverFrom: String? = null,
    val overlap: RemoteOverlapVisualSample? = null,
    internal val accountScope: RemotePlaybackAccountScope? = null,
    internal val handoffFollowId: String? = null,
) {
    fun belongsTo(session: Session?) = accountScope?.matches(session) == true

    val targetId
        get() = selectedId ?: (handoffFollowId ?: observedId)?.takeIf { followRemote && !preferLocal }

    val target
        get() = devices.firstOrNull { it.id == targetId }

    internal fun hasFreshSeek(deviceId: String, now: Long): Boolean =
        seek?.let { it.deviceId == deviceId && now - it.requestedAt in 0L..3000L } == true

    fun positionSampledAt(device: RemotePlaybackDevice): Long =
        clock?.sampleTime(device.activityTime, sampledAt) ?: sampledAt

    internal fun withDevices(devices: List<RemotePlaybackDevice>, now: Long): RemotePlaybackState {
        // Absence from the authorized list revokes the target, including an in-flight handoff.
        val selected = devices.firstOrNull { it.id == selectedId }
        val activeAudioDevices = devices.filter {
            it.audioItem != null && it.playback?.paused != true
        }
        val observed =
            activeAudioDevices.firstOrNull { it.id == observedId }
                ?: activeAudioDevices.firstOrNull()
        return copy(
            devices = devices,
            selectedId = selected?.id,
            observedId = observed?.id,
            handoffFollowId = handoffFollowId?.takeIf { id -> devices.any { it.id == id } },
            preferLocal = preferLocal || handoffFollowId?.let { id -> devices.none { it.id == id } } == true,
            transfer = transfer?.takeIf { selected?.id == it.device.id },
            seek = seek?.takeIf { pending -> devices.any { it.id == pending.deviceId } },
            takingOverFrom = takingOverFrom?.takeIf { id -> devices.any { it.id == id } },
            sampledAt = now,
            failed = selectedId != null && selected == null,
        )
    }
}

data class RemoteTransfer(
    val device: RemotePlaybackDevice,
    val source: PlaybackCheckpoint,
    val buffering: Boolean = true,
    val returning: Boolean = false,
)

data class RemoteServerClock(val serverMs: Long, val monotonicMs: Long) {
    fun sampleTime(activityTime: String?, receivedAt: Long): Long {
        val activityMs =
            activityTime?.let {
                try {
                    Instant.parse(it).toEpochMilliseconds()
                } catch (_: IllegalArgumentException) {
                    null
                }
            } ?: return receivedAt
        val sample = monotonicMs + (activityMs - serverMs)
        return if (sample in receivedAt - 3_000L..receivedAt) sample else receivedAt
    }
}

data class RemoteSeek(
    val deviceId: String,
    val itemId: String,
    val positionMs: Long,
    val requestedAt: Long,
)

data class RemotePlayerTarget(
    val id: String,
    val label: String,
    val item: Item?,
    val paused: Boolean,
    val canSeek: Boolean,
    val entries: List<PlaybackQueueEntry> = emptyList(),
    val playingEntryId: String? = null,
    val queueItems: Map<String, Item> = emptyMap(),
    val volume: Float? = null,
    val buffering: Boolean = false,
    val showSourceTrack: Boolean = false,
    val awaitingTrack: Boolean = false,
    val overlap: RemoteOverlapVisualSample? = null,
    internal val accountScope: RemotePlaybackAccountScope? = null,
)

fun String.normalizedPlaybackItemId() = replace("-", "").lowercase()

internal val RemotePlaybackDevice.audioItem
    get() = item?.takeIf { it.type == "Audio" }

class RemotePlaybackCursor {
    // Bell sends a native playback report about every ten seconds.
    private val reportWindowMs = 12_000L
    private var position = 0.0
    private var anchorMs = 0L
    private var anchorAt = 0L
    private var previousAt: Long? = null
    private var lastSampleMs: Long? = null
    private var lastSeekAt: Long? = null
    private var pendingSeek: RemoteSeek? = null
    private var paused = true

    fun remainingMs(now: Long): Long =
        if (previousAt == null || paused) 0L else (reportWindowMs - (now - anchorAt).coerceAtLeast(0L)).coerceAtLeast(0L)

    fun update(
        sampleMs: Long,
        sampledAt: Long,
        pausedNow: Boolean,
        seek: RemoteSeek?,
        now: Long,
    ): Long {
        val lastFrame = previousAt
        previousAt = now
        if (lastFrame == null) {
            anchorMs = sampleMs
            anchorAt = sampledAt
            position =
                (sampleMs + if (pausedNow) 0L else (now - sampledAt).coerceIn(0L, reportWindowMs))
                    .toDouble()
        }
        val explicitSeek =
            seek != null && lastSeekAt != seek.requestedAt && now - seek.requestedAt <= 3_000L
        if (seek != null) lastSeekAt = seek.requestedAt
        if (seek != null && explicitSeek) {
            pendingSeek = seek
            anchorMs = seek.positionMs
            anchorAt = seek.requestedAt
            position = seek.positionMs.toDouble()
        }
        val previousSample = lastSampleMs
        val changed = sampleMs != previousSample
        lastSampleMs = sampleMs
        pendingSeek?.let {
            if (
                now - it.requestedAt > 3_000L ||
                    (changed &&
                        sampledAt >= it.requestedAt &&
                        abs(sampleMs - it.positionMs) <= 1_500L)
            )
                pendingSeek = null
        }
        var reanchored = explicitSeek
        if (pendingSeek == null && (changed || pausedNow != paused)) {
            anchorMs = sampleMs
            anchorAt = sampledAt
            // Small differences in server reports adjust speed without rewinding the lyric clock.
            if (previousSample != null && sampleMs < previousSample - 2_000L) {
                position = sampleMs.toDouble()
                reanchored = true
            } else if (!pausedNow && changed && !explicitSeek) {
                val observed = sampleMs + (now - sampledAt).coerceIn(0L, reportWindowMs)
                if (observed > position + 120.0) {
                    position = observed.toDouble()
                    reanchored = true
                }
            }
        }
        val elapsed =
            if (lastFrame == null || paused || pausedNow || reanchored) 0L
            else (now - lastFrame).coerceAtLeast(0L)
        val target = anchorMs + if (pausedNow) 0L else (now - anchorAt).coerceIn(0L, reportWindowMs)
        val speed = 1.0 + ((target - position) / 2_000.0).coerceIn(-.05, .05)
        val cap = anchorMs + if (pausedNow) 0L else reportWindowMs
        position = maxOf(position, (position + elapsed * speed).coerceAtMost(cap.toDouble()))
        paused = pausedNow
        return position.toLong()
    }
}
