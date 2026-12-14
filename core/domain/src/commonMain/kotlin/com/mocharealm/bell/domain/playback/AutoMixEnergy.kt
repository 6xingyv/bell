// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.playback.AutoMixHints.MixStyle
import kotlin.math.pow
import kotlin.math.roundToInt

internal data class MixEnergy(
    val quietRun: Double,
    val audibleOverlap: Double,
    val continuousOverlap: Double,
    val relativeDip: Double,
    val rawQuietRun: Double,
    val vocalLoss: Double,
    val preMixQuiet: Double,
    val postMixQuiet: Double,
    val simultaneousVocals: Double,
    val handoffDifference: Double,
)

internal fun fadeWeight(progress: Double): Double =
    progress * progress * progress * (10 + progress * (6 * progress - 15))

private const val QuietPower = 0.0000630957
private const val AudiblePower = 0.0001258925

// Keep both shoulders in the observation window even for a 65 ms beat cut.
internal fun mixEnergy(
    lead: Profile, next: Profile, plan: AutoMixHints,
    stemsAvailable: Boolean = true, legacyPreview: Boolean = false,
): MixEnergy? {
    val start = plan.outgoing.cueMs / 1000.0
    val opening = plan.incoming.cueMs / 1000.0
    val end = if (plan.endMs > 0) plan.endMs / 1000.0 else lead.duration
    val length = end - start
    if (length <= 0 || !lead.coversLevels(start, end) ||
        !next.coversLevels(opening, opening + length)) return null
    val quietIntro = plan.mixStyle == MixStyle.QuietIntro
    val separated = stemsAvailable && !quietIntro && plan.mixStyle != MixStyle.Matched &&
        length > 1 && lead.hasStemEnergy && next.hasStemEnergy
    val before = minOf(2.0, start)
    val after = minOf(3.0, next.duration - opening - length)
    val count = maxOf(1, ((before + length + after) * 25).roundToInt())
    val step = (before + length + after) / count
    val trimA = 10.0.pow(-lead.loudnessTrim / 10)
    val trimB = 10.0.pow(-next.loudnessTrim / 10)
    // Reference the quieter shoulder so a deliberate change of dynamics is not a drop.
    fun reference(track: Profile, at: Double, span: Double): Double {
        var power = 0.0
        for (i in 0..9) power += track.powerAt(at + span * (i + 0.5) / 10)
        return power / 10
    }
    val floor = minOf(reference(lead, start - before, before),
        reference(next, opening + length, after)) * 0.0316228
    var quiet = 0
    var raw = 0
    var dip = 0
    var common = 0
    var total = 0
    var longestQuiet = 0
    var longestRaw = 0
    var longestDip = 0
    var longestCommon = 0
    var lost = 0
    var competingVoices = 0.0
    var preMixQuiet = 0
    var postMixQuiet = 0
    var postRun = 0
    var outgoingPower = 0.0
    var incomingPower = 0.0
    for (i in 0 until count) {
        val elapsed = step * (i + 0.5) - before
        val progress = (elapsed / length).coerceIn(0.0, 1.0)
        val weight = mixWeight(plan, progress, length, stemsAvailable, legacyPreview)
        val a = if (progress == 1.0) 0.0 else weightedEnergy(lead, start + elapsed, progress,
            weight, plan, false, length, separated && progress > 0)
        val b = if (progress == 0.0) 0.0 else weightedEnergy(next, opening + elapsed, progress,
            weight, plan, true, length, separated && progress < 1)
        quiet = if (a + b < QuietPower) quiet + 1 else 0
        raw = if (a * trimA + b * trimB < QuietPower) raw + 1 else 0
        dip = if (a + b < floor) dip + 1 else 0
        common = if (minOf(a, b) >= AudiblePower && minOf(a, b) * 40 >= maxOf(a, b)) common + 1 else 0
        if (common > 0) total++
        if (progress > 0 && progress < 1) {
            // Compare the source levels when both faders are open.
            // A single 40 ms sample cannot represent a very short cut.
            if (length >= 0.4) {
                val shared = 4 * weight * (1 - weight)
                outgoingPower += lead.powerAt(start + elapsed) * shared
                incomingPower += next.powerAt(opening + elapsed) * shared
            }
            val voice = if (!separated) weight else {
                val window = plan.vocalWindow
                fadeWeight(((progress - (window?.start ?: 0.35)) /
                    ((window?.end ?: 0.65) - (window?.start ?: 0.35))).coerceIn(0.0, 1.0))
            }
            val singingA = lead.vocalAt(start + elapsed) && !lead.quietAt(start + elapsed)
            val singingB = next.vocalAt(opening + elapsed) && !next.quietAt(opening + elapsed)
            if ((voice > 0.65 && singingA) || (voice < 0.35 && singingB)) lost++
            if (singingA && singingB) competingVoices += 4 * voice * (1 - voice)
        }
        if (elapsed < 0) preMixQuiet = maxOf(preMixQuiet, quiet)
        if (elapsed >= length) {
            postRun = if (quiet > 0) postRun + 1 else 0
            postMixQuiet = maxOf(postMixQuiet, postRun)
        }
        longestQuiet = maxOf(longestQuiet, quiet)
        longestRaw = maxOf(longestRaw, raw)
        longestDip = maxOf(longestDip, dip)
        longestCommon = maxOf(longestCommon, common)
    }
    val difference = if (minOf(outgoingPower, incomingPower) > 1e-10)
        kotlin.math.abs(10 * kotlin.math.log10(outgoingPower / incomingPower)) else 0.0
    return MixEnergy(longestQuiet * step, total * step, longestCommon * step,
        longestDip * step, longestRaw * step, lost * step, preMixQuiet * step, postMixQuiet * step, competingVoices * step, difference)
}

internal class MixSample {
    var drum = 0.0
    var bass = 0.0
    var melody = 0.0
    var drumTime = 0.0
    var bedTime = 0.0
}

internal fun weightedEnergy(
    track: Profile, at: Double, progress: Double, dry: Double, plan: AutoMixHints,
    incoming: Boolean, length: Double, separated: Boolean, sample: MixSample? = null,
): Double {
    val full = track.powerAt(at)
    val dryGain = if (incoming) dry else 1 - dry
    // The matched mixer compensates coherent summation using the live
    // stereo covariance. Its target is a power interpolation.
    if (!separated && sample != null) {
        val gain = if (plan.mixStyle == MixStyle.Matched) kotlin.math.sqrt(dryGain.coerceIn(0.0, 1.0)) else dryGain
        sample.drum = gain
        sample.bass = gain
        sample.melody = gain
        sample.drumTime = at
        sample.bedTime = at
    }
    if (plan.mixStyle == MixStyle.Matched) return full * dryGain
    if (!separated) return full * dryGain * dryGain
    val window = plan.vocalWindow
    fun ease(value: Double) = fadeWeight(value.coerceIn(0.0, 1.0))
    val voice = if (window != null) ease((progress - window.start) / (window.end - window.start))
        else ease((progress - 0.35) / 0.30)
    val bed = if (window != null && (1 - window.end) * length >= 0.6) {
        if (progress <= window.end) 0.55 * ease(progress / window.end)
        else 0.55 + 0.45 * ease((progress - window.end) / (1 - window.end))
    } else dry
    val vocal = if (incoming) voice else 1 - voice
    val drum: Double
    val bass: Double
    val melody: Double
    when (plan.mixStyle) {
        MixStyle.Blend, MixStyle.QuietIntro, MixStyle.Matched -> {
            drum = if (incoming) bed else 1 - bed
            bass = drum
            melody = drum
        }
        MixStyle.BassSwap -> {
            val drumProgress = ease((progress - 0.06) / 0.78)
            val bassProgress = ease((progress - 0.44) / 0.20)
            drum = if (incoming) drumProgress else 1 - drumProgress
            bass = if (incoming) bassProgress else 1 - bassProgress
            melody = if (incoming) bed else 1 - bed
        }
        MixStyle.Percussion, MixStyle.DrumLoop -> {
            val drumProgress = ease((progress - 0.04) / 0.92)
            val harmony = if (window != null) bed else progress
            drum = if (incoming) drumProgress else 1 - drumProgress
            bass = if (incoming) ease((harmony - 0.53) / 0.20) else 1 - ease((harmony - 0.23) / 0.30)
            melody = if (incoming) ease((harmony - 0.55) / 0.23) else 1 - ease((harmony - 0.33) / 0.22)
        }
    }
    // Match accompanimentTiming in foundation-audio. Vocal time stays on the source clock.
    val ratio = plan.accompanimentRatio?.let { (it * 10000).roundToInt() / 10000.0 } ?: 1.0
    val drift = ((ratio - 1) * length * 0.5).coerceIn(-0.064 / 0.75, 0.064 / 0.75)
    val offset = (drift * progress * (1 - ease((progress - 0.68) / 0.32))).coerceIn(-0.064, 0.064)
    val bedTime = (at + if (incoming) offset else -offset).coerceIn(0.0, track.duration)
    val loopTime = if (!incoming && plan.drumLoopMs > 0) {
        val period = plan.drumLoopMs / 1000.0
        plan.outgoing.cueMs / 1000.0 + progress * length % period
    } else bedTime
    if (sample != null) {
        sample.drum = drum
        sample.bass = bass
        sample.melody = melody
        sample.drumTime = loopTime
        sample.bedTime = bedTime
    }
    val reserve = 1 - 0.09 * ease(minOf(progress, 1 - progress) * 8)
    return full * reserve * reserve * track.weightedStemPower(at, bedTime, loopTime, vocal, drum, bass, melody)
}


internal fun mixWeight(
    plan: AutoMixHints, progress: Double, length: Double, stemsAvailable: Boolean, legacyPreview: Boolean = false,
): Double {
    val elapsed = progress * length
    val mix = if (plan.mixStyle == MixStyle.QuietIntro && progress > 0 && progress < 1) {
        val preview = if (legacyPreview) 0.18 * fadeWeight((elapsed / 0.45).coerceAtMost(1.0))
            else 0.34 * fadeWeight((elapsed / (length - 1).coerceIn(0.45, 3.0)).coerceAtMost(1.0))
        preview + (1 - preview) * (1 - (length - elapsed)).coerceIn(0.0, 1.0)
    } else if (!stemsAvailable && plan.vocalWindow != null) {
        val window = plan.vocalWindow
        val voice = ((progress - window.start) / (window.end - window.start)).coerceIn(0.0, 1.0)
        0.55 * progress + 0.45 * fadeWeight(voice)
    } else progress
    return fadeWeight(mix).coerceIn(0.0, 1.0)
}
