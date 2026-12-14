// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.utils

import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.domain.playback.RemotePlaybackState
import com.mocharealm.bell.domain.playback.RemoteSeek
import com.mocharealm.bell.domain.time.monotonicMillis
import kotlin.math.abs
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest

internal class PlaybackPositionCursor {
    private var revision = Long.MIN_VALUE
    private var previousAt = 0L
    private var position = 0.0
    private var paused = true

    fun update(sample: AudioSnapshot, now: Long): Int {
        val halted = sample.paused || sample.buffering || sample.ended
        val target =
            sample.positionMs + (if (halted) 0 else (now - sample.sampledAt).coerceIn(0, 150))
        if (revision != sample.revision || halted || paused) position = target.toDouble()
        else {
            val elapsed = (now - previousAt).coerceAtLeast(0).toDouble()
            val predicted = position + elapsed
            // Ordinary status jitter changes speed slightly instead of freezing or
            // stepping the highlighted syllable at each 100 ms native poll.
            val correction = ((target - predicted) / 500.0).coerceIn(-.1, .1)
            position += elapsed * (1.0 + correction)
        }
        // A stalled native sample must never become an indefinitely running lyric clock.
        position = position.coerceAtMost((sample.positionMs + if (halted) 0 else 150).toDouble())
        revision = sample.revision
        paused = halted
        previousAt = now
        position =
            position.coerceIn(
                0.0,
                (sample.durationMs.takeIf { it > 0 } ?: Int.MAX_VALUE.toLong()).toDouble(),
            )
        return position.toInt()
    }
}

// Same sample/controller split as accompanist lyrics-ui:sample. The lyric draw clock runs per
// frame; native status is sampled less frequently, and explicit seeks reset monotonic smoothing.
@Composable
fun rememberPlaybackPosition(playback: StateFlow<AudioSnapshot>, active: Boolean = true): IntState {
    val position = remember(playback) { mutableIntStateOf(0) }
    LaunchedEffect(playback, active) {
        if (!active) return@LaunchedEffect
        val cursor = PlaybackPositionCursor()
        playback.collectLatest { sample ->
            fun update() {
                position.intValue = cursor.update(sample, monotonicMillis())
            }
            update()
            if (!sample.paused && !sample.buffering && !sample.ended)
                while (true) withFrameNanos { update() }
        }
    }
    return position
}

@Composable
internal fun rememberRemotePlaybackPosition(
    playback: StateFlow<RemotePlaybackState>,
    deviceId: String,
    itemId: String,
    duration: Long,
    active: Boolean = true,
): IntState {
    val position = remember(deviceId, itemId) { mutableIntStateOf(0) }
    LaunchedEffect(playback, deviceId, itemId, duration, active) {
        if (!active) return@LaunchedEffect
        val cursor = RemotePlaybackCursor()
        playback.collectLatest { state ->
            val device =
                state.target?.takeIf { it.id == deviceId && it.item?.id == itemId }
                    ?: return@collectLatest
            val sample = device.playback ?: return@collectLatest
            val ticks = sample.ticks ?: return@collectLatest
            val seek = state.seek?.takeIf { it.deviceId == deviceId && it.itemId == itemId }
            val sampledAt = state.positionSampledAt(device)
            fun update() {
                position.intValue =
                    cursor
                        .update(
                            ticks / 10_000,
                            sampledAt,
                            sample.paused,
                            seek,
                            monotonicMillis(),
                        )
                        .coerceIn(0L, duration.takeIf { it > 0 } ?: Int.MAX_VALUE.toLong())
                        .coerceAtMost(Int.MAX_VALUE.toLong())
                        .toInt()
            }
            update()
            if (!sample.paused) while (true) withFrameNanos { update() }
        }
    }
    return position
}

internal class RemotePlaybackCursor {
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
