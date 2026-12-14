// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

/** Smoothed playback spectrum, independent of microphone input. */
data class MusicSpectrum(val low: Float, val mid: Float, val high: Float) {
    companion object {
        val Zero = MusicSpectrum(0f, 0f, 0f)
    }
}

/** Advance the history only for new FFT windows. The peak filters run at 120 Hz. */
class MusicSpectrumEnvelope {
    private val history = FloatArray(12)
    private val peaks = FloatArray(3)
    private val current = FloatArray(3)
    private val decay = floatArrayOf(.98f, .99f, .999f)
    private var remainder = 0f
    private var index = 0
    private var lastSequence = 0

    fun update(levels: FloatArray, seconds: Float): MusicSpectrum {
        val sequence = levels[3].toRawBits()
        // Repeated reads of a single window must not extend its attack.
        // No data (pause, seek, underrun) advances the history towards silence.
        if (sequence == 0 || sequence != lastSequence) {
            for (band in 0..2) {
                val value = levels[band]
                history[index * 3 + band] =
                    if (sequence != 0 && value.isFinite()) value.coerceIn(0f, 1f) else 0f
            }
            index = (index + 1) % 4
            lastSequence = sequence
        }
        remainder += seconds.coerceIn(0f, .5f) * 120f
        val ticks = remainder.toInt().coerceAtMost(8)
        remainder = if (remainder >= 9f) 0f else remainder - ticks
        for (band in 0..2) {
            var weighted = 0f
            for (age in 0..3) {
                weighted += history[((index + age) % 4) * 3 + band] * ((age + 1) * .1f)
            }
            repeat(ticks) {
                peaks[band] = maxOf(peaks[band] * decay[band], weighted)
                current[band] += (peaks[band] - current[band]) * .5f
            }
            if (current[band] < .0001f) current[band] = 0f
        }
        return MusicSpectrum(response(current[0]), response(current[1]), response(current[2]))
    }

    private fun response(x: Float) = (x * x * x * (x * (6f * x - 15f) + 10f)).coerceIn(0f, 1f)
}
