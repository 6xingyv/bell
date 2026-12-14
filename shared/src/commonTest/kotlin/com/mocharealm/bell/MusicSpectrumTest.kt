// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.playback.MusicSpectrum
import com.mocharealm.bell.domain.playback.MusicSpectrumEnvelope
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class MusicSpectrumTest {
    @Test
    fun advancingTheClockDoesNotDuplicateAnFftWindow() {
        val envelope = MusicSpectrumEnvelope()
        val window = floatArrayOf(1f, 0f, 0f, Float.fromBits(2))
        val step = 1f / 120f
        // The newest sample has weight .4, and attack covers half the distance per tick.
        assertEquals(.05792f, envelope.update(window, step).low, .00001f)
        assertEquals(.16308f, envelope.update(window, step).low, .00001f)
        window[3] = Float.fromBits(4)
        val advanced = envelope.update(window, step)
        assertEquals(.5f, advanced.low, .00001f)
        assertEquals(0f, advanced.mid)
        assertEquals(0f, advanced.high)
    }

    @Test
    fun releaseIsFasterForBassAndIndependentOfPollingRate() {
        fun sample(ticksPerRead: Int): MusicSpectrum {
            val envelope = MusicSpectrumEnvelope()
            for (i in 1..4) {
                envelope.update(floatArrayOf(.8f, .8f, .8f, Float.fromBits(i)), 1f / 30)
            }
            val silence = floatArrayOf(0f, 0f, 0f, Float.fromBits(5))
            var value = MusicSpectrum.Zero
            repeat(48 / ticksPerRead) {
                value = envelope.update(silence, ticksPerRead / 120f)
            }
            return value
        }
        val value = sample(1)
        assertEquals(value, sample(4))
        assertTrue(value.low < value.mid && value.mid < value.high)
    }

    @Test
    fun bandsStayFiniteAndSilenceReturnsToZero() {
        val envelope = MusicSpectrumEnvelope()
        val invalid = floatArrayOf(Float.NaN, Float.POSITIVE_INFINITY, -1f, Float.fromBits(2))
        assertEquals(MusicSpectrum.Zero, envelope.update(invalid, 1f / 60))
        repeat(10) {
            val value = envelope.update(floatArrayOf(.1f, .2f, 3f, Float.fromBits(it + 3)), 1f / 60)
            assertTrue(listOf(value.low, value.mid, value.high).all { it.isFinite() && it in 0f..1f })
        }
        val silent = FloatArray(4)
        repeat(1400) { envelope.update(silent, .25f) }
        assertEquals(MusicSpectrum.Zero, envelope.update(silent, .25f))
    }
}
