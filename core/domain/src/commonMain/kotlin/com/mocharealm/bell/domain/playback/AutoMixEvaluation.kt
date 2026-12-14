// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.playback.AutoMixHints.MixStyle
import kotlin.math.abs
import kotlin.math.sqrt

internal data class TransitionScore(
    val structure: Double,
    val rhythm: Double,
    val vocals: Double,
    val harmony: Double,
    val spectrum: Double,
    val energy: Double,
    val execution: Double,
) {
    val total = structure + rhythm + vocals + harmony + spectrum + energy + execution
}

// The analysis is shared by every candidate for this pair. A return to a
// verified copy of a phrase can replace a coda without cutting a syllable.
internal class TransitionEvaluator(private val a: Profile, private val b: Profile) {
    private val opening = b.opening().at
    private val release = a.finalVocal ?: a.lastVocalRelease(61.0)
    private val entrance = b.firstVocal ?: b.voiceOnset(0.0, 32.0)
    private val returns = if (a === b) a.shortHooks() + a.loopMatches() else emptyList()
    private val sung = if (a === b) a.firstSungPhrase() else null
    private val outro = a.outroStart()
    private val codaVoice = outro?.let { a.voiceOnset(maxOf(it, a.duration - 8), a.duration) }
    private val accent = a.lastMusicalBeat()
    private val grids = MixExposure(a, b)

    fun evaluate(plan: AutoMixHints): TransitionScore? {
        val start = plan.outgoing.cueMs / 1000.0
        val entry = plan.incoming.cueMs / 1000.0
        val end = if (plan.endMs == 0) a.duration else plan.endMs / 1000.0
        val length = end - start
        val window = plan.vocalWindow
        if (plan.accompanimentRatio?.let { it !in TempoRange } == true ||
            (plan.drumLoopMs != 0 && (window != null || plan.drumLoopMs !in 180..1200)) ||
            (plan.mixStyle == MixStyle.DrumLoop) != (plan.drumLoopMs != 0)) return null
        if (entry !in 0.0..30.0 || start < 0 || length !in 0.04..16.0 ||
            entry + length > b.duration || a.duration - start > 61 ||
            (plan.endMs != 0 && end >= a.duration) ||
            (plan.endMs == 0 && (window != null || plan.mixStyle != MixStyle.Blend)) ||
            (window != null && (window.start !in 0.0..1.0 || window.end !in 0.0..1.0 ||
                window.end - window.start < 0.0001))) return null

        val match = returns.filter {
            val shift = start - it.outgoing
            abs(shift - (entry - it.incoming)) < 0.025 &&
                (abs(end - it.outgoing) < 0.002 || (shift in -0.001..6.0 && plan.mixStyle == MixStyle.Matched))
        }.minByOrNull { abs(start - it.outgoing) }
        if (plan.mixStyle == MixStyle.Matched && match == null) return null
        val pickup = sung != null && abs(entry + length - sung) <= 0.2 &&
            a.inOutro(start) && !a.audibleVocals(start, end)
        val coda = a === b && a.inOutro(start) && entry <= opening + 0.001 &&
            !a.audibleVocals(start, end + 0.12) && a.downbeatAt(end)
        if (entry > (b.firstVocal ?: b.duration) + 0.001 && match == null && !pickup) return null
        val omission = if (match != null || pickup || coda) 0.0 else a.vocalEditCost(end) * 1.35
        if (!omission.isFinite()) return null
        val preserved = if (pickup) requireNotNull(sung) else opening
        val trim = (a.duration - end + entry) * 0.013 + maxOf(0.0, entry - preserved) * 0.065
        val beat = a.localBeat(start) ?: b.localBeat(entry) ?: 0.5
        val inBar = b.nextDownbeat(entry, minOf(length, 2.4))
        val alignment = inBar?.let { start + it - entry }
        val aligned = alignment != null && a.downbeatAt(alignment)
        val bars = if (aligned) a.barCount(requireNotNull(alignment), end) else 0
        val portion = if (release != null && entrance != null) start + entrance - entry - release else null
        val voiceLink = if (portion != null && release != null && release in start..end &&
            portion in 0.0..0.8) (1 - abs(portion - 0.14) / 0.66).coerceAtLeast(0.0) else 0.0
        val outgoingBoundary = a.structureAt(start) || alignment != null && a.structureAt(alignment)
        // Only a resolved accent followed by an incoming downbeat
        // supports a short cut. A grid marker alone says little about it.
        val accentFit = if (accent != null && abs(end - accent - beat) < 0.06 &&
            end < a.duration && b.downbeatAt(entry + length)) {
            3.0 * ((a.levelAt(accent) - a.levelAt(end)) / 16).coerceIn(0.0, 1.0)
        } else 0.0
        val similarity = if (match == null) 0.0 else {
            val first = returns.filter { abs(it.incoming - match.incoming) < 0.08 }.minOf { it.outgoing }
            val mismatch = if (plan.mixStyle == MixStyle.Matched)
                levelMismatch(a, start, entry, length) ?: return null else 0.0
            7 * match.score - maxOf(0.0, start - first) * 0.22 -
                mismatch * 0.32 - abs(length / beat - 2) * 0.04
        }
        val pickupFit = if (pickup && codaVoice != null)
            3.5 - abs(codaVoice - end - 3 * beat) / beat * 0.25 else 0.0
        val wait = if (outro != null && start >= outro && match == null)
            (start - maxOf(outro, release?.takeIf { it < start } ?: outro)).coerceAtMost(24.0) else 0.0
        // A cue, phrase match and section marker often describe the same
        // event. Count the strongest structural evidence only once.
        val boundary = maxOf(if (outgoingBoundary) 1.5 else 0.0,
            if (a.inOutro(start) && bars > 0) 0.85 else 0.0,
            accentFit, a.cueAt(start) * 0.55 + b.cueAt(entry) * 0.35)
        val structure = maxOf(similarity, pickupFit, boundary) - wait * 0.085 - trim - omission -
            (if (entry > opening + 0.08 && match == null && !pickup) 0.55 else 0.0)

        val measured = mixEnergy(a, b, plan)
        val exposure = grids.measure(plan, start, entry, length, match?.score ?: 0.0)
        val fullBars = if (bars > 0) bars else a.barCount(start, end)
        val closesOnBeat = abs(a.beatOffset(end, beat) ?: 1.0) < 0.045
        val commonPulse = aligned && closesOnBeat &&
            abs(b.beatOffset(entry + length, b.localBeat(entry) ?: beat) ?: 1.0) < 0.045
        val barFit = when {
            commonPulse -> 1.4 + 0.18 * minOf(2.0, length / beat)
            fullBars > 0 -> 0.55 + 0.25 * minOf(2, fullBars)
            else -> 0.0
        }
        val closesTogether = fullBars > 0 && b.downbeatAt(entry + length)
        val rhythm = (if (aligned) 0.85 else 0.0) + barFit + (if (closesTogether) 0.12 else 0.0) - exposure.drift -
            abs((plan.accompanimentRatio ?: 1.0) - 1) * 2
        val lost = measured?.vocalLoss ?: 0.0
        val simultaneous = measured?.simultaneousVocals ?: 0.0
        val vocals = voiceLink * 2.9 - lost * 14 - simultaneous * 6
        val execution = if (measured == null) {
            if (a.hasRms() && b.hasRms()) -2.0 else 0.0
        } else if (length > 1 && a.hasStemEnergy && b.hasStemEnergy &&
            plan.mixStyle != MixStyle.QuietIntro && plan.mixStyle != MixStyle.Matched) {
            val dry = mixEnergy(a, b, plan, stemsAvailable = false) ?: return null
            -(dry.quietRun - measured.quietRun).coerceIn(0.0, 1.0) -
                (dry.vocalLoss - lost).coerceIn(0.0, 1.0) * 0.25
        } else 0.0
        val anchor = maxOf(boundary, pickupFit, similarity)
        // A summed RMS curve alone cannot distinguish two instrumental
        // beds from competing lead vocals. Require corroborating stems.
        val backing = a.hasStemEnergy && b.hasStemEnergy
        val energy = measured?.continuity((anchor / 2.8).coerceIn(0.0, 1.0), beat, length, backing) ?: 0.0
        return TransitionScore(structure, rhythm, vocals, -exposure.harmony, -exposure.spectrum, energy, execution)
            .takeIf { it.total.isFinite() }
    }
}

private fun MixEnergy.continuity(anchor: Double, beat: Double, length: Double, backing: Boolean): Double {
    val gap = maxOf(quietRun, rawQuietRun * 0.85)
    val overlap = sqrt(continuousOverlap.coerceAtMost(2.0)) + 0.35 * sqrt(audibleOverlap.coerceAtMost(3.0))
    val presence = 1.25 * (continuousOverlap / 0.30).coerceAtMost(1.0) -
        0.85 * (1 - anchor) * (1 - continuousOverlap / 0.12).coerceAtLeast(0.0)
    val interruption = ((gap - 0.19) / 0.13).coerceIn(0.0, 1.0) * 3.2
    val imbalance = ((handoffDifference - 6) / 12).coerceIn(0.0, 1.4)
    val abrupt = (1 - anchor) * (1 - length / (beat * 2)).coerceAtLeast(0.0)
    // Reward a full audible beat, with diminishing returns after two.
    // A strong structural splice does not need the same length of blend.
    val sustained = if (backing) {
        val clean = (continuousOverlap - simultaneousVocals).coerceAtLeast(0.0)
        (1 - anchor) * (clean / beat).coerceIn(0.0, 2.0) * 0.52
    } else 0.0
    return overlap + presence + sustained - abrupt - imbalance - interruption - (gap - 0.08).coerceAtLeast(0.0) * 7 -
        (relativeDip - 0.16).coerceAtLeast(0.0) * 2.5
}
