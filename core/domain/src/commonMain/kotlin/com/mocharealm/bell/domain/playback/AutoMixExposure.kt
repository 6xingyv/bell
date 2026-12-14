// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.playback.AutoMixHints.MixStyle
import kotlin.math.abs
import kotlin.math.round
import kotlin.math.sqrt

// Sample both rendered envelopes at corresponding instants. An encoded
// tempo ratio is a request, not evidence of phase lock.
internal class MixExposure(private val a: Profile, private val b: Profile) {
    private val left = MixSample()
    private val right = MixSample()
    var drift = 0.0
    var harmony = 0.0
    var spectrum = 0.0

    fun measure(plan: AutoMixHints, start: Double, entry: Double, span: Double, similarity: Double): MixExposure {
        drift = 0.0
        harmony = 0.0
        spectrum = 0.0
        val split = span > 1 && a.hasStemEnergy && b.hasStemEnergy &&
            plan.mixStyle != MixStyle.Matched && plan.mixStyle != MixStyle.QuietIntro
        val beatA = a.beatPeriod(start)
        val beatB = b.beatPeriod(entry)
        val period = if (beatA != null && beatB != null) minOf(beatA, beatB) else null
        val weight = minOf(1.0, span / 1.5) / 7
        val drumGrid = a.hasDrumData() && b.hasDrumData() && a.strongStem(1, start + 0.05)
        val competingParts = 1 - similarity
        for (i in 1..7) {
            val progress = i / 8.0
            val t = span * progress
            val mix = mixWeight(plan, progress, span, true)
            weightedEnergy(a, start + t, progress, mix, plan, false, span, split, left)
            weightedEnergy(b, entry + t, progress, mix, plan, true, span, split, right)
            val drums = 4 * left.drum * right.drum * weight
            val drumAt = if (plan.drumLoopMs > 0) start + t % (plan.drumLoopMs / 1000.0) else left.drumTime
            val leadDrum = a.strongStem(1, drumAt)
            val nextDrum = b.strongStem(1, right.drumTime)
            if (drumGrid && nextDrum && !leadDrum) drift += weight * left.drum * left.drum
            if (drums > 0 && leadDrum && nextDrum) {
                val phaseA = beatA?.let { a.beatOffset(left.drumTime, it) }
                val phaseB = beatB?.let { b.beatOffset(right.drumTime, it) }
                val error = if (phaseA != null && phaseB != null && period != null) {
                    val delta = phaseA - phaseB
                    abs(delta - round(delta / period) * period)
                } else 0.1
                drift += drums * 3 * ((error - 0.025) / 0.10).coerceIn(0.0, 1.0)
            }
            val low = 4 * left.bass * right.bass * weight
            val mid = 4 * left.melody * right.melody * weight
            val bass = overlap(a, left.bedTime, b, right.bedTime, 2, 0, 250)
            val melody = overlap(a, left.bedTime, b, right.bedTime, 3, 250, 4000)
            spectrum += competingParts * (low * bass * 2.4 + mid * melody * 0.18)
            if (a.clashesWith(b, left.bedTime, right.bedTime)) {
                val strength = if (a.hasStemEnergy && b.hasStemEnergy) melody else {
                    ((minOf(a.levelAt(start + t), b.levelAt(entry + t)) + 38) / 18).coerceIn(0.0, 1.0)
                }
                harmony += competingParts * (4 * mid * strength + low * bass) * minOf(2.5, 0.5 + span / 1.5)
            }
        }
        // Shared loud material drives all three measurements. Avoid charging
        // three independent full penalties for the same competing onset.
        val sum = drift + spectrum + harmony
        if (sum > 0) {
            val scale = sqrt(drift * drift + spectrum * spectrum + harmony * harmony) / sum
            drift *= scale
            spectrum *= scale
            harmony *= scale
        }
        return this
    }

    private fun overlap(a: Profile, at: Double, b: Profile, bt: Double, stem: Int, low: Int, high: Int): Double {
        fun activity(track: Profile, t: Double): Double {
            val band = track.bandLevel(t, low, high)
            val energy = if (band != null) ((band + 38) / 18).coerceIn(0.0, 1.0) else 0.0
            return if (track.strongStem(stem, t)) maxOf(energy, 0.8) else if (track.hasStemEnergy) energy * 0.35 else energy
        }
        return minOf(activity(a, at), activity(b, bt))
    }
}
