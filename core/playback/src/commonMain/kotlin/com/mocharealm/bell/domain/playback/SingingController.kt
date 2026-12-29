// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

data class SingingState(
    val enabled: Boolean = false,
    val volume: Float = .4f,
    val semitones: Int = 0,
) {
    companion object {
        const val MaxShift = 6
    }
}

/** Keep gesture updates responsive while the first inference session opens. */
class SingingController(
    scope: CoroutineScope,
    private val engine: AudioPlayer,
    private val keyLookup: suspend (String) -> String? = { null },
) {
    private val current = MutableStateFlow(SingingState())
    val state = current.asStateFlow()
    private val requests = Channel<SingingState>(Channel.CONFLATED)

    init {
        scope.launch {
            var applied = SingingState()
            for (request in requests) {
                val gain = request.volume.takeIf { request.enabled }
                val failure = SingingApplyResult(false, false)
                val result = try {
                    engine.applyIndependentSinging(gain, request.semitones)
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    failure
                }
                if (result == null) {
                    val accepted = try {
                        engine.setSinging(gain, request.semitones)
                    } catch (e: CancellationException) {
                        throw e
                    } catch (_: Exception) {
                        false
                    }
                    if (!accepted && request.enabled)
                        current.compareAndSet(request, request.copy(enabled = false, semitones = 0))
                    continue
                }
                val pitch = if (result.pitchAccepted) request.semitones else applied.semitones
                val vocalEnabled = if (result.vocalAccepted) request.enabled else applied.enabled
                val volume = when {
                    result.vocalAccepted && (request.enabled || pitch == 0) -> request.volume
                    result.vocalAccepted || (!applied.enabled && pitch != 0) -> 1f
                    else -> applied.volume
                }
                // The slider may ask for both changes, but failure of one
                // should not undo an already active effect of the other.
                applied = SingingState(vocalEnabled || pitch != 0, volume, pitch)
                current.compareAndSet(request, applied)
            }
        }
    }

    suspend fun originalKey(itemId: String): String? =
        try {
            keyLookup(itemId)
        } catch (e: CancellationException) {
            throw e
        } catch (_: Exception) {
            null
        }

    fun toggle() = update(current.value.copy(enabled = !current.value.enabled, semitones = 0))

    fun transpose(semitones: Int) {
        val state = current.value
        if (state.enabled) {
            update(
                state.copy(
                    semitones = semitones.coerceIn(-SingingState.MaxShift, SingingState.MaxShift)
                )
            )
        }
    }

    fun adjust(volume: Float) {
        if (volume.isFinite())
            update(current.value.copy(enabled = true, volume = volume.coerceIn(0f, 1f)))
    }

    fun finishDrag(startVolume: Float) {
        val state = current.value
        if (state.enabled && state.volume >= 1f && state.semitones == 0) {
            // Reopening should restore the last committed level, not full vocals.
            update(SingingState(enabled = false, volume = startVolume))
        }
    }

    private fun update(value: SingingState) {
        if (value == current.value) return
        current.value = value
        requests.trySend(value)
    }
}
