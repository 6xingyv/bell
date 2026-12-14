// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.playback.AutoMixHints.MixStyle
import com.mocharealm.bell.domain.playback.AutoMixHints.Strategy
import com.mocharealm.bell.domain.playback.AutoMixHints.VocalWindow
import kotlin.math.abs
import kotlin.math.roundToInt

internal fun decayBridges(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
    if (!lead.hasStemEnergy || !next.hasStemEnergy) return emptyList()
    val anchor = lead.sustainedEnding() ?: lead.foregroundEnding()?.takeIf {
        !lead.audibleVocals(it, lead.duration)
    } ?: return emptyList()
    val beat = lead.localBeat(anchor) ?: next.localBeat(opening) ?: 0.5
    val first = next.voiceOnset(opening, opening + 12)?.minus(opening)
    val release = lead.lastVocalRelease(20.0)?.takeIf { it <= anchor + 0.15 }
    val entrance = (next.intermittentOpening(opening) ?: next.foregroundOpening(opening))?.minus(opening)
    val end = minOf(lead.duration - 0.15, anchor + beat)
    if (end <= anchor || opening > 30 || !lead.coversDynamics(anchor, end)) return emptyList()
    if (first != null && first < 0.55) {
        // A sung pickup needs the fader open by the first syllable.
        val start = maxOf(anchor - first, release ?: 0.0)
        if (start < 0 || lead.audibleVocals(start + 0.04, lead.duration)) return emptyList()
        val longest = (first * 1.5 + 0.08).coerceIn(0.10, 0.65)
        return listOf(longest, minOf(longest, beat / 2), maxOf(0.08, first)).distinct().mapNotNull { span ->
            if (start + span >= lead.duration) return@mapNotNull null
            early(lead, next, start, opening, start + span, Strategy.TailRelease)
        }
    }
    return buildList {
        val lengths = listOfNotNull(first?.plus(beat), entrance?.plus(beat), beat * 4, beat * 8,
            release?.let { if (first != null) end - it + first - 0.14 else null })
        for (length in lengths.distinct()) {
            val start = end - length
            if (length !in 1.05..15.95 || start < 0 || first != null && first < length * 0.52 ||
                !lead.coversDynamics(start, end) || !next.coversDynamics(opening, opening + length)) continue
            val swaps = first != null && first <= length && release != null && release in start..end &&
                start + first - release in 0.05..0.85
            val window = if (swaps) VocalWindow((release - start) / length, (first - 0.02) / length) else null
            if (window == null && lead.audibleVocals(start + length * 0.4, end)) continue
            val strongA = lead.audibleDrums(start, anchor)
            val strongB = next.audibleDrums(opening, opening + length)
            val outBeat = lead.nearDownbeat(start)
            val inBeat = next.firstBar(opening, beat)
            val shift = if (outBeat != null && inBeat != null) abs(outBeat - start - (inBeat - opening)) else null
            val ratio = next.localBeat(opening)?.div(beat)
            val synced = shift != null && shift < 0.09 && ratio != null && ratio in TempoRange &&
                abs(ratio - 1) * length < 0.17
            val clash = lead.clashesWith(next, anchor, opening)
            val quiet = entrance != null && length >= entrance && window == null
            val isolate = clash && !quiet && (strongA || strongB)
            val style = when {
                quiet -> MixStyle.QuietIntro
                isolate -> MixStyle.Percussion
                synced && strongA && strongB -> MixStyle.BassSwap
                else -> MixStyle.Blend
            }
            val strategy = when (style) {
                MixStyle.QuietIntro -> Strategy.QuietIntro
                MixStyle.Percussion -> Strategy.Percussion
                else -> Strategy.Accompaniment
            }
            val hints = early(lead, next, start, opening, end, strategy).copy(
                vocalWindow = window, mixStyle = style, accompanimentRatio = ratio?.takeIf { synced && !quiet },
            )
            add(hints)
        }
    }
}

// Place the incoming pickup under an actual phrase, accent or final decay.
internal fun musicalReleases(lead: Profile, next: Profile, opening: Double, end: Double): List<AutoMixHints> {
    val entrance = next.voiceOnset(opening, opening + 8)?.minus(opening)
    val last = lead.foregroundEnding() ?: return emptyList()
    val anchors = lead.tailAnchors(minOf(last, end))
    val release = lead.lastVocalRelease(25.0)?.takeIf { it <= end }
    return buildList {
        for (start in anchors) {
            val length = end - start
            if (length !in 1.05..7.0 || end >= lead.duration && length < 1.25 ||
                !lead.coversDynamics(start, end) || !next.coversDynamics(opening, opening + length) ||
                entrance != null && entrance < length * 0.55 ||
                release != null && release > start + length * 0.40 ||
                lead.audibleVocals(start + length * 0.43, end)) continue
            val entry = next.firstBar(opening, 0.28)
            val ratio = entry?.let { next.localBeat(it) }?.let { period -> lead.localBeat(start)?.let { period / it } }
            val synced = ratio != null && ratio in TempoRange && abs(ratio - 1) * length < 0.17 &&
                abs((lead.nearDownbeat(start + entry - opening) ?: -1.0) - (start + entry - opening)) < 0.09
            val drums = lead.audibleDrums(start, end) && next.audibleDrums(opening, opening + length)
            val clash = lead.clashesWith(next, start, opening)
            val style = when {
                drums && clash -> MixStyle.Percussion
                drums -> MixStyle.BassSwap
                else -> MixStyle.Blend
            }
            // Only an explicit handoff carries a non-default mixer style.
            if (style != MixStyle.Blend && end >= lead.duration) continue
            val strategy = if (style == MixStyle.Percussion) Strategy.Percussion else Strategy.Accompaniment
            val hints = early(lead, next, start, opening, end, strategy).copy(
                endMs = if (end >= lead.duration) 0 else (end * 1000).roundToInt(),
                accompanimentRatio = ratio?.takeIf { synced }, mixStyle = style,
            )
            add(hints)
        }
    }
}

// Try shorter releases if a two-beat fade masks an opening syllable or
// starts before the outgoing vocal is finished. Keep the verified endpoint.
internal fun tailAlternatives(lead: Profile, next: Profile, opening: Double, end: Double): List<AutoMixHints> {
    if (!lead.hasStemEnergy || !next.hasStemEnergy) return emptyList()
    val beat = lead.localBeat(end) ?: next.localBeat(opening) ?: 0.5
    val pickup = next.firstVocal?.minus(opening)
    val room = end - (lead.finalVocal?.takeIf { it <= end } ?: 0.0)
    val maxLength = minOf(1.9, room * 1.6, pickup?.let { maxOf(0.12, it * 1.65) } ?: 1.9)
    val decay = end - (lead.foregroundEnding() ?: end)
    val lengths = listOf(beat * 0.5, beat, beat * 2, decay + beat, maxLength)
    return lengths.distinct().mapNotNull { span ->
        if (span !in 0.09..maxLength || !lead.coversDynamics(end - span, end) ||
            (end < (lead.finalVocal ?: 0.0) && lead.audibleVocals(end - span * 0.55, end - 0.01)) ||
            !next.coversDynamics(opening, opening + span)) return@mapNotNull null
        early(lead, next, end - span, opening, end, Strategy.TailRelease)
    }
}

internal fun tailHandoffs(lead: Profile, next: Profile, opening: Double, end: Double): List<AutoMixHints> {
    val firstVoice = next.voiceOnset(opening, opening + 2)?.minus(opening)
    val beat = lead.localBeat(end) ?: next.localBeat(opening)
    val decay = (end - (lead.foregroundEnding() ?: end)).coerceAtLeast(0.0)
    val length = when {
        firstVoice != null && firstVoice < 0.45 -> (firstVoice + decay + 0.12).coerceIn(0.22, 0.45)
        beat != null -> (beat * 2 + decay).coerceIn(0.45, 1.8)
        else -> (0.65 + decay).coerceAtMost(1.75)
    }
    return listOf(length, length / 2, minOf(beat ?: 0.5, length)).distinct().mapNotNull { span ->
        val start = end - span
        if (!lead.coversDynamics(start, end) || !next.coversDynamics(opening, opening + span + 0.2) ||
            lead.audibleVocals(start + span * 0.44, lead.duration - 0.05) ||
            next.levelAt(opening + span) < -42 && next.levelAt(opening + span + 0.15) < -42) return@mapNotNull null
        early(lead, next, start, opening, end, Strategy.TailRelease)
    }
}

internal fun quietIntroHandoff(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
    val softPickup = next.firstVocal?.takeIf { it - opening in 1.25..14.9 && !next.audibleAccent(opening, it - 0.2) }
    val entrances = listOfNotNull(next.intermittentOpening(opening), next.foregroundOpening(opening), softPickup).distinct()
    if (entrances.isEmpty()) return emptyList()
    val endings = listOfNotNull(lead.sustainedEnding(), lead.foregroundEnding()).distinct()
    return entrances.flatMap { entrance ->
        endings.flatMap { last -> quietHandoffs(lead, next, opening, entrance, last) }
    }
}

private fun quietHandoffs(
    lead: Profile, next: Profile, opening: Double, entrance: Double, last: Double,
): List<AutoMixHints> {
    val intro = entrance - opening
    return listOf(0.15, 0.35, 0.55).flatMap { tail ->
        val end = minOf(last + tail, lead.duration - 0.13)
        listOf(0.25, 0.45, 0.65).mapNotNull { afterEntrance ->
            val length = intro + afterEntrance
            val start = end - length
            if (length > 15.9 || start < 0 || end >= lead.duration - 0.12 ||
                !lead.coversDynamics(start, end) || !next.coversDynamics(opening, entrance + 0.65)) return@mapNotNull null
            if (lead.audibleVocals(end - 0.28, lead.duration - 0.05) ||
                next.audibleVocals(opening, entrance - 0.25)) return@mapNotNull null
            early(lead, next, start, opening, end, Strategy.QuietIntro).copy(mixStyle = MixStyle.QuietIntro)
        }
    }
}

internal fun dynamicOverlap(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
    val end = lead.audibleEnd()
    val beat = lead.localBeat(end) ?: next.localBeat(opening) ?: 0.5
    return listOf(3.2, 4.0, 5.0, 6.0, beat * 4, beat * 8).distinct().mapNotNull { length ->
        val start = end - length
        if (start < 0 || !lead.coversDynamics(start, end) ||
            !next.coversDynamics(opening, opening + length)) return@mapNotNull null
        val hints = early(lead, next, start, opening, end, Strategy.Accompaniment)
        if (end < lead.duration) hints else hints.copy(endMs = 0)
    }
}

// Keep A's detached closing vocal over B's instrumental opening. Start the
// bed early enough to reach an audible level before the rest in A.
internal fun closingLineBridge(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
    if (!lead.hasStemEnergy || !next.hasStemEnergy) return emptyList()
    val release = lead.finalVocal ?: return emptyList()
    if (lead.duration - release !in 0.16..15.0 || lead.audibleAccent(release + 0.25, lead.duration)) return emptyList()
    val rest = lead.restBeforeFinalLine(release) ?: return emptyList()
    val available = (next.firstVocal ?: next.duration) - opening
    if (available < release - rest + 0.35) return emptyList()
    val end = minOf(lead.duration - 0.06, release + 0.32)
    val beat = lead.localBeat(rest) ?: next.localBeat(opening) ?: 0.5
    val spans = listOf(available - 0.12, beat * 4, beat * 8, beat * 12, beat * 16)
    return spans.distinct().mapNotNull { span ->
        val start = release - span
        val length = end - start
        if (length !in 1.1..15.9 || start < 0 || start > rest - 0.3 || span > available - 0.08 ||
            !lead.coversDynamics(start, end) || !next.coversDynamics(opening, opening + length)) return@mapNotNull null
        val swap = minOf(span + 0.12, available - 0.02, length)
        val window = VocalWindow(span / length, swap / length)
        early(lead, next, start, opening, end, Strategy.Accompaniment).copy(vocalWindow = window)
    }
}

// The incoming track can start singing before its accompaniment becomes
// continuous. Carry the old bed through the rests without losing the pickup.
internal fun pickupBridge(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
    if (!lead.hasStemEnergy || !next.hasStemEnergy) return emptyList()
    val pickup = (next.firstVocal ?: return emptyList()) - opening
    if (pickup !in 0.0..2.0) return emptyList()
    val restart = next.intermittentOpening(opening, allowVoice = true) ?: return emptyList()
    val anchor = lead.sustainedEnding() ?: lead.foregroundEnding() ?: return emptyList()
    val end = minOf(anchor + 0.3, lead.duration - 0.12)
    val bar = (lead.localBeat(anchor) ?: 0.5) * 4
    return listOf(restart - opening + 0.55, bar * 2, bar * 3).distinct().mapNotNull { span ->
        val start = end - span
        if (span !in 1.1..12.0 || span < restart - opening + 0.15 || start < 0 ||
            !lead.coversDynamics(start, end) || !next.coversDynamics(opening, opening + span) ||
            lead.audibleVocals(start, lead.duration) || !lead.audibleAccent(start, anchor)) return@mapNotNull null
        val swap = pickup.coerceIn(0.05, 0.25)
        val hints = early(lead, next, start, opening, end, Strategy.Accompaniment)
        hints.copy(vocalWindow = VocalWindow(0.0, swap / span))
    }
}
