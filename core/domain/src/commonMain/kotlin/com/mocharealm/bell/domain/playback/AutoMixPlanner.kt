// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.playback.AutoMixHints.MixStyle
import com.mocharealm.bell.domain.playback.AutoMixHints.Strategy
import com.mocharealm.bell.domain.playback.AutoMixHints.Track
import com.mocharealm.bell.domain.playback.AutoMixHints.VocalWindow
import com.mocharealm.bell.domain.repository.TrackAnalysis
import com.mocharealm.bell.domain.repository.AnalysisLoopMatch
import kotlin.math.abs
import kotlin.math.roundToInt

internal val TempoRange = 0.92..1.08

internal fun early(lead: Profile, next: Profile, start: Double, opening: Double, end: Double, strategy: Strategy) =
    AutoMixHints(lead.hint(Point(start)), next.hint(Point(opening)), (end * 1000).roundToInt(), strategy)

internal object AutoMixPlanner {
    fun select(
        outgoing: TrackAnalysis?,
        incoming: TrackAnalysis?,
        outgoingDurationMs: Long,
        incomingDurationMs: Long,
    ): AutoMixHints? {
        val lead = profile(outgoing, outgoingDurationMs)
        val next = if (outgoing === incoming && outgoingDurationMs == incomingDurationMs) lead
            else profile(incoming, incomingDurationMs)
        if (lead == null && next == null) return null
        if (lead == null || next == null) return AutoMixHints(
            lead?.hint(lead.shortExit()) ?: EmptyTrack, next?.hint(next.opening()) ?: EmptyTrack,
        )
        return plan(lead, next)
    }

    fun plan(lead: Profile, next: Profile, onScored: ((AutoMixHints) -> Unit)? = null): AutoMixHints {
        val opening = next.opening()
        val fallback = AutoMixHints(lead.hint(lead.shortExit()), next.hint(if (lead === next) Point(0.0) else opening))
        val candidates = transitions(lead, next, opening)
        if (lead === next) {
            for (match in lead.shortHooks()) candidates += phraseCandidates(lead, match, 0.09)
            for (match in lead.loopMatches()) {
                candidates += phraseCandidates(lead, match, 0.075)
                candidates += matchedCrossfades(lead, match)
            }
            if (opening.at > 0) candidates += accompaniment(lead, next, 0.0)
            candidates += phraseHandoffs(lead)
        }
        return rankTransitions(lead, next, candidates, fallback, onScored)
    }

    private fun transitions(lead: Profile, next: Profile, opening: Point): MutableList<AutoMixHints> {
        val candidates = accompaniment(lead, next, opening.at).toMutableList()
        candidates += vocalHandoffs(lead, next, opening.at)
        for (at in next.lateIntroCues(opening.at)) {
            candidates += vocalHandoffs(lead, next, at)
            candidates += rhythmicBridges(lead, next, at)
        }
        candidates += rhythmicBridges(lead, next, opening.at)
        candidates += outroHandoffs(lead, next, opening.at)
        candidates += beatHandoff(lead, next, opening.at)
        val audibleEnd = lead.audibleEnd()
        val entries = next.entries(opening)
        for (exit in lead.exits(audibleEnd)) {
            if (!exit.phrase && !(exit.downbeat && lead.instrumentalAt(exit.at))) continue
            for (entry in entries) {
                val ratio = beatRatio(exit, entry)
                candidates += AutoMixHints(
                    lead.hint(exit),
                    next.hint(entry),
                    endMs = if (audibleEnd < lead.duration) (audibleEnd * 1000).roundToInt() else 0,
                    strategy = Strategy.Accompaniment,
                    accompanimentRatio = ratio,
                )
            }
        }
        for (entry in entries) {
            if (entry.at == opening.at || !next.audibleAccent(opening.at, entry.at)) {
                candidates += dynamicOverlap(lead, next, entry.at)
            }
        }
        candidates += quietIntroHandoff(lead, next, opening.at)
        candidates += phraseResets(lead, next, opening.at)
        candidates += decayBridges(lead, next, opening.at)
        candidates += closingLineBridge(lead, next, opening.at)
        candidates += pickupBridge(lead, next, opening.at)
        candidates += naturalFades(lead, next, opening)
        val ends = buildSet {
            add(audibleEnd)
            addAll(lead.releaseAnchors())
            lead.ambientTail()?.let { add(it + (lead.localBeat(it) ?: 0.5) * 0.5) }
            lead.foregroundEnding()?.plus(0.38)?.takeIf {
                it < audibleEnd - 0.45 && !lead.audibleAccent(it, audibleEnd)
            }?.let(::add)
            lead.finalVocal?.plus(0.24)?.takeIf {
                it < lead.duration && !lead.audibleAccent(it, lead.duration)
            }?.let(::add)
        }
        for (end in ends) {
            candidates += musicalReleases(lead, next, opening.at, end)
            if (end >= lead.duration) continue
            candidates += tailAlternatives(lead, next, opening.at, end)
            candidates += tailHandoffs(lead, next, opening.at, end)
        }
        return candidates
    }

    fun forSingleRepeat(analysis: TrackAnalysis?, durationMs: Long): AutoMixHints {
        val track = profile(analysis, durationMs)
        if (track == null) return AutoMixHints(EmptyTrack, EmptyTrack.copy(cueMs = 0))
        return plan(track, track)
    }

    // Keep the natural end available even when the final syllable reaches EOF.
    private fun naturalFades(lead: Profile, next: Profile, opening: Point): List<AutoMixHints> {
        if (!lead.hasStemEnergy || !next.hasStemEnergy) return emptyList()
        val beat = lead.localBeat(lead.duration) ?: next.localBeat(opening.at) ?: 0.5
        return listOf(beat * 2, beat, beat / 2, beat / 4).mapNotNull { span ->
            if (span >= lead.duration || !next.coversDynamics(opening.at, opening.at + span)) return@mapNotNull null
            val cue = lead.hint(Point(lead.duration - span))
            val strategy = if (span < beat) Strategy.TailRelease else Strategy.ShortFade
            AutoMixHints(cue, next.hint(opening), strategy = strategy)
        }
    }

    private fun phraseCandidates(track: Profile, match: AnalysisLoopMatch, fade: Double) =
        (if (track.hasRms()) listOf(fade, fade * 2 / 3, fade * 1.5) else listOf(fade)).map { span ->
            early(track, track, match.outgoing - span, match.incoming - span, match.outgoing, Strategy.Phrase)
        }

    private fun accompaniment(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
        val entrance = next.firstBar(opening, if (lead === next) 1.2 else 2.4)
        val firstVoice = next.voiceOnset(opening, opening + 12.0)
        if (firstVoice == null && !next.hasVocalsData) return emptyList()

        val outro = lead.outroBars()
        val barsToTry = if (lead === next) outro else (outro + lead.closingBars()).distinct()
        return listOf(2, 1).flatMap { count ->
            val nextBars = entrance?.let { next.barsAfter(it, count) }
            barsToTry.mapNotNull { outBar ->
                val bars = lead.barsAfter(outBar, count) ?: return@mapNotNull null
                val end = bars.last()
                val ratio = if (entrance != null && nextBars != null) (nextBars.last() - entrance) / (end - outBar) else null
                if (ratio != null && abs(ratio - 1) * (end - outBar) > 0.17) return@mapNotNull null
                if (outBar !in outro && (lead.duration - end > 2.5 ||
                    lead.vocalIntersects(end, lead.duration - 0.05) != false)) return@mapNotNull null
                val preRoll = if (entrance != null && nextBars != null) {
                    if (ratio == null || ratio !in TempoRange ||
                        bars.zip(nextBars).any { (out, into) -> abs((out - outBar) * ratio - (into - entrance)) > 0.09 }) return@mapNotNull null
                    entrance - opening
                } else {
                    // A quiet, unmetered introduction can enter under a
                    // decaying outro while the old grid stays audible.
                    val length = end - outBar
                    if (!next.unmeteredOpening(opening, length) ||
                        !lead.canReleaseInto(next, end, opening + length)) return@mapNotNull null
                    0.0
                }
                val start = outBar - preRoll
                if (start < 0 || firstVoice != null && firstVoice < opening + end - start + 0.20) return@mapNotNull null
                if (lead.duration - end < 0.4 || lead.vocalIntersects(start, end + 0.15) != false) return@mapNotNull null
                if (lead.silentAt(outBar) || next.silentAt(opening + preRoll + 0.6)) return@mapNotNull null
                val style = if (lead !== next && ratio != null && lead.audibleDrums(outBar, end) &&
                    next.audibleDrums(opening, opening + end - start)) MixStyle.BassSwap else MixStyle.Blend
                early(lead, next, start, opening, end, Strategy.Accompaniment)
                    .copy(accompanimentRatio = ratio, mixStyle = style)
            }
        }
    }

    private fun vocalHandoffs(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
        val entrance = next.voiceOnset(opening, opening + 15.8) ?: return emptyList()
        val preRoll = entrance - opening
        if (preRoll !in 1.05..15.4) return emptyList()
        val release = lead.lastVocalRelease() ?: return emptyList()
        val start = release + 0.14 - preRoll
        if (start < 0 || release + 0.32 >= lead.duration - 0.1) return emptyList()
        val clashes = lead.clashesWith(next, release, entrance)
        val inBeat = next.firstBar(opening)
        val outBeat = if (inBeat == null) null else lead.nearDownbeat(start + inBeat - opening)
        val shift = if (inBeat == null || outBeat == null) 0.0 else outBeat - (start + inBeat - opening)
        // Keep the first vocal late enough to follow the old syllable.
        val aligned = shift in -0.05..0.14
        val adjusted = start + if (aligned) shift else 0.0
        val introBeat = inBeat?.let(next::localBeat)
        val outroBeat = outBeat?.let(lead::localBeat)
        val ratio = if (introBeat != null && outroBeat != null) introBeat / outroBeat else null
        if (adjusted < 0) return emptyList()
        val sync = aligned && (ratio == null || (ratio in TempoRange && abs(ratio - 1) * minOf(preRoll, 4.0) <= 0.12))
        val swap = adjusted + preRoll
        val tails = lead.bedReleases(swap, adjusted)
        val percussion = tails.isNotEmpty() && clashes && sync && ratio != null && preRoll in 1.5..5.5 &&
            lead.audibleDrums(adjusted, swap) && next.audibleDrums(opening, entrance)
        // Preserve both vocal boundaries while varying only the backing tail.
        // Evaluate the original, shorter and sustained beds against the same criteria.
        return tails.ifEmpty { listOf(release + 0.32) }.mapNotNull { end ->
            val length = end - adjusted
            if (preRoll < 1.5 && length < 3.0) return@mapNotNull null
            // With incomplete dynamics retain the nominal bar, without
            // letting unmeasured extensions outrank measured alternatives.
            if (tails.isNotEmpty() && end != tails.first() && !next.coversDynamics(opening, opening + length))
                return@mapNotNull null
            val window = VocalWindow((release - adjusted) / length, (swap - 0.02 - adjusted) / length)
            val strategy = if (percussion) Strategy.Percussion else Strategy.Accompaniment
            early(lead, next, adjusted, opening, end, strategy)
                .copy(vocalWindow = window, accompanimentRatio = ratio?.takeIf { sync },
                    mixStyle = if (percussion) MixStyle.Percussion else MixStyle.Blend)
        }
    }

    private fun rhythmicBridges(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
        val entry = next.firstBar(opening, 1.4) ?: return emptyList()
        val preRoll = entry - opening
        val bars = (lead.outroBars() + lead.closingBars()).distinct()
        return (1..2).flatMap { count ->
            bars.mapNotNull { bar ->
                val rate = lead.beatPeriod(bar) ?: return@mapNotNull null
                val nextRate = next.beatPeriod(entry) ?: return@mapNotNull null
                val ratio = nextRate / rate
                val multiple = when {
                    ratio in 0.46..0.54 -> 2
                    ratio in 1.84..2.16 -> -2
                    ratio in TempoRange -> 1
                    else -> return@mapNotNull null
                }
                val clashes = lead.clashesWith(next, bar, entry)

                val start = bar - preRoll
                val outBars = if (multiple == -2) count * 2 else count
                val inBars = if (multiple == 2) count * 2 else count
                val end = lead.barsAfter(bar, outBars)?.lastOrNull() ?: return@mapNotNull null
                val nextEnd = next.barsAfter(entry, inBars)?.lastOrNull() ?: return@mapNotNull null
                val length = end - start
                val gridRatio = (nextEnd - entry) / (end - bar)
                if (gridRatio !in TempoRange || abs(gridRatio - 1) * (end - bar) > 0.16 ||
                    length !in 1.25..6.5 || start < 0 || end >= lead.duration - 0.1) return@mapNotNull null
                if (!lead.steadyPulse(bar, end, rate) || !next.steadyPulse(entry, nextEnd, nextRate)) return@mapNotNull null
                if (lead.vocalIntersects(start + length * 0.35, lead.duration - 0.05) != false ||
                    next.vocalIntersects(opening, opening + length * 0.65) != false) return@mapNotNull null
                if (!lead.audibleDrums(bar, bar + rate) || !next.audibleDrums(entry, nextEnd)) return@mapNotNull null
                val leadKeepsDrums = lead.audibleDrums(bar, end)

                val capture = lead.nextAccent(bar)?.minus(bar)?.takeIf { abs(it - rate) < 0.07 }
                val loop = multiple == 1 && !leadKeepsDrums && abs(gridRatio - 1) <= 0.025 &&
                    capture != null && length >= capture * 2.5 && lead.stemDropsAfter(bar, capture, end)
                if (!leadKeepsDrums && !loop) return@mapNotNull null
                val style = when {
                    loop -> MixStyle.DrumLoop
                    clashes -> MixStyle.Percussion
                    else -> MixStyle.BassSwap
                }
                // Loop playback starts on the capture grid, not in an
                // incoming pickup. The latter can use the ordinary bridge.
                if ((loop && preRoll > 0.045) || (!loop && multiple == 1 && !clashes)) return@mapNotNull null
                val strategy = when {
                    loop -> Strategy.DrumLoop
                    multiple != 1 -> Strategy.HalfTime
                    clashes -> Strategy.Percussion
                    else -> Strategy.Accompaniment
                }
                early(lead, next, start, opening, end, strategy).copy(
                    accompanimentRatio = gridRatio, mixStyle = style,
                    drumLoopMs = if (loop) (requireNotNull(capture) * 1000).roundToInt() else 0,
                )
            }
        }
    }

    private fun phraseResets(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
        val release = lead.lastVocalRelease(maxTail = 25.0) ?: return emptyList()
        val entryBeat = next.firstBar(opening, 1.5)
        val inVoice = next.voiceOnset(opening, opening + 1.5)
        val nextBeat = entryBeat?.let(next::localBeat)
        val spacious = next.unmeteredOpening(opening, 1.25) ||
            (entryBeat == null && next.hasCleanIntro(opening) && !next.audibleDrums(opening, opening + 1.25))
        return lead.outroBars().filter { it in release + 0.10..release + 2.0 }.flatMap { exit ->
            val beat = lead.localBeat(exit)
            val ratio = if (beat != null && nextBeat != null) nextBeat / beat else null
            val incompatible = ratio != null && ratio !in TempoRange && ratio !in 0.46..0.54 && ratio !in 1.84..2.16
            if (inVoice == null && !incompatible && !spacious ||
                lead.vocalIntersects(exit, lead.duration - 0.05) != false) return@flatMap emptyList()
            // Keep the pickup intact and finish the fade near its consonant.
            val lengths = when {
                inVoice != null -> listOf(0.06, 0.0, 0.12).map { (inVoice - opening + it).coerceIn(0.085, 0.45) }
                spacious -> listOf(1.15, beat ?: 0.5, (beat ?: 0.5) * 2)
                else -> listOf(0.30, (beat ?: 0.5) / 2)
            }
            lengths.distinct().mapNotNull { length ->
                val end = exit + length
                if (end >= lead.duration - 0.12 || !lead.coversDynamics(exit, end) ||
                    !next.coversDynamics(opening, opening + length + 0.15) ||
                    next.quietAt(opening + length)) return@mapNotNull null
                early(lead, next, exit, opening, end, Strategy.Phrase)
            }
        }
    }

    private fun phraseHandoffs(track: Profile): List<AutoMixHints> {
        val section = track.firstSungPhrase() ?: return emptyList()
        val entryBeat = track.firstBar(section - 0.18) ?: return emptyList()
        val pickup = track.voiceOnset(entryBeat - 0.45, entryBeat) ?: entryBeat
        val preroll = maxOf(0.12, entryBeat - pickup + 0.05).coerceAtMost(0.5)
        return track.quietCodaBeats(preroll).map { outBeat ->
            early(track, track, outBeat - preroll, entryBeat - preroll, outBeat, Strategy.Phrase)
        }
    }

    private fun outroHandoffs(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
        val release = lead.lastVocalRelease(maxTail = 25.0) ?: return emptyList()
        if (!next.hasCleanIntro(opening) || lead.vocalIntersects(release + 0.12, lead.duration - 0.05) != false)
            return emptyList()
        val entry = next.firstBar(opening, lookahead = 0.35) ?: return emptyList()
        return lead.outroBars().filter { it in release + 0.15..release + 1.8 }.flatMap { bar ->
            val start = bar - (entry - opening)
            if (start < release + 0.08 || lead.duration - bar < 7.0) return@flatMap emptyList()
            val ends = listOfNotNull(
                lead.nextAccent(bar),
                if (lead.clashesWith(next, bar, entry)) null else lead.barsAfter(bar, 1)?.first(),
            )
            ends.distinct().mapNotNull { end ->
                val length = end - start
                if (length !in 0.25..3.0 || !lead.coversDynamics(start, end) ||
                    !next.coversDynamics(opening, opening + length) ||
                    lead.quietAt(start + length / 2) && next.quietAt(opening + length / 2) ||
                    next.quietAt(opening + length)) return@mapNotNull null
                early(lead, next, start, opening, end, Strategy.Beats)
            }
        }
    }

    private fun beatHandoff(lead: Profile, next: Profile, opening: Double): List<AutoMixHints> {
        val last = lead.lastMusicalBeat() ?: return emptyList()
        val head = maxOf(opening, next.opening().at)
        val first = next.firstBar(head) ?: return emptyList()
        val beat = lead.localBeat(last) ?: return emptyList()
        val preroll = maxOf(first - head, 0.065)
        return listOf(1.0, 0.5, 2.0).mapNotNull { delay ->
            val end = last + delay * beat
            val start = end - preroll
            if (start < last || lead.duration - end < 0.3 || lead.audibleVocals(end, lead.duration)) return@mapNotNull null
            if (lead.vocalIntersects(start, end) != false || lead.levelAt(end) > -17) return@mapNotNull null
            early(lead, next, start, head, end, Strategy.Beats)
        }
    }

    private fun profile(analysis: TrackAnalysis?, durationMs: Long): Profile? {
        if (analysis == null || !analysis.duration.isFinite() || analysis.duration <= 0) return null
        val duration = if (durationMs > 0) durationMs / 1000.0 else analysis.duration
        // An analysis of a different cut should not select a point in the wrong phrase.
        if (abs(duration - analysis.duration) > maxOf(2.0, duration * 0.03)) return null
        return Profile(analysis, duration)
    }

    private fun beatRatio(exit: Point, entry: Point): Double? {
        if (!exit.downbeat || !entry.downbeat || exit.bpm == null || entry.bpm == null) return null
        val ratio = exit.bpm / entry.bpm
        return ratio.takeIf { it in TempoRange }
    }

    private val EmptyTrack = Track(0, -1, 0, -1)
}
