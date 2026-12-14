// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.repository.TrackAnalysis
import com.mocharealm.bell.domain.playback.AutoMixHints.Track
import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToInt

private val StemNames = listOf("vocals", "drums", "bass", "other")
private val PitchClasses = listOf("C", "C#", "D", "D#", "E", "F", "F#", "G", "G#", "A", "A#", "B")
private val InstrumentalSections = setOf("intro", "outro", "break", "inst", "instrumental")

private fun String.tonic(): Int = PitchClasses.indexOf(substringBefore(':'))

internal data class Point(
    val at: Double,
    val bpm: Double? = null,
    val downbeat: Boolean = false,
    val phrase: Boolean = false,
)

internal class Profile(analysis: TrackAnalysis, val duration: Double) {
    private val features = analysis.features
    private val rhythm = features.rhythm?.takeIf { (it.confidence ?: 0.0) >= 0.55 }
    private val downbeats = rhythm?.downbeats.orEmpty().filter { it.isFinite() && it in 0.0..duration }.sorted()
    private val beats = rhythm?.beats.orEmpty().filter { it.isFinite() && it in 0.0..duration }.sorted()
    private val cues =
        features.cues?.points.orEmpty().filter {
            it.at.isFinite() && it.at in 0.0..duration && it.confidence.isFinite() && it.confidence >= 0.60
        }
    private val sections =
        features.structure?.segments.orEmpty().filter {
            it.start.isFinite() && it.end.isFinite() && it.start >= 0 && it.end - it.start >= 1.5
        }
    private val silence =
        features.dsp?.silence.orEmpty().filter { it.start.isFinite() && it.end.isFinite() && it.end > it.start }
    private val vocals = features.stems?.takeIf { it.step.isFinite() && it.step > 0 && it.vocalActivity.isNotEmpty() }
    private val rms = features.dsp?.rmsDbfs?.takeIf { it.step.isFinite() && it.step > 0 && it.values.isNotEmpty() }
    val loudnessTrim = features.dsp?.integratedLufs?.takeIf { it.isFinite() && it in -36.0..0.0 }
        ?.let { (-11 - it).coerceIn(-9.0, 9.0) } ?: 0.0
    private val key = features.key?.global?.takeIf { it.confidence >= 0.55 }?.key
    val hasVocalsData get() = vocals != null
    private val stemLevels = vocals?.let { curve -> StemNames.map { curve.energyDbfs[it].orEmpty() } }
    val hasStemEnergy = stemLevels?.all { it.isNotEmpty() } == true

    // Protect even an isolated syllable when the vocal stem corroborates it.
    // This is only applied across different tracks, never to a repeat hook.
    private fun vocalBoundary(first: Boolean): Double? {
        val curve = vocals ?: return null
        val voice = curve.energyDbfs["vocals"] ?: return null
        val indices = if (first) voice.indices else voice.indices.reversed()
        val index = indices.firstOrNull {
            curve.vocalActivity.getOrNull(it) == true && voice[it] + loudnessTrim > -36
        } ?: return null
        return if (first) index * curve.step else minOf(duration, (index + 1) * curve.step)
    }

    val firstVocal by lazy(LazyThreadSafetyMode.NONE) { vocalBoundary(true) }
    val finalVocal by lazy(LazyThreadSafetyMode.NONE) { vocalBoundary(false) }

    // Price every possible exit with the same vocal and accompaniment data.
    // A rest with no backing music provides no evidence for a phrase change.
    private data class Rest(val start: Double, val end: Double, val bed: Double, val remaining: Double)
    private val rests by lazy(LazyThreadSafetyMode.NONE) {
        val curve = vocals ?: return@lazy emptyList()
        val levels = stemLevels ?: return@lazy emptyList()
        val last = finalVocal ?: return@lazy emptyList()
        if (!hasStemEnergy) return@lazy emptyList()
        val step = curve.step
        val first = maxOf(0, ((duration - 61.0) / step).toInt())
        val active = curve.vocalActivity
        var previous: Int? = null
        var bed = 0.0
        buildList {
            for (i in first..active.lastIndex) {
                if (active[i] && (levels[0].getOrNull(i) ?: -120.0) + loudnessTrim > -36) {
                    val start = previous
                    if (start != null && start + 1 < i) {
                        add(Rest((start + 1) * step, i * step, bed, last - i * step))
                    }
                    previous = i
                    bed = 0.0
                } else {
                    val db = (1..3).maxOf { levels[it].getOrNull(i) ?: -120.0 } + loudnessTrim
                    bed += step * ((db + 48) / 18).coerceIn(0.0, 1.0)
                }
            }
        }
    }

    fun vocalEditCost(end: Double): Double {
        val last = finalVocal ?: return 0.0
        if (end + 0.001 >= last) return 0.0
        val rest = rests.firstOrNull { end >= it.start && end < it.end } ?: return Double.POSITIVE_INFINITY
        val bar = 4 * (localBeat(end) ?: 0.5)
        val remainingBars = rest.remaining / bar
        val backingBars = rest.bed / bar
        val mainSection = sections.any {
            (it.type == "verse" || it.type == "chorus" || it.type == "bridge") && it.end > rest.end
        }
        val material = 1 + remainingBars + remainingBars * remainingBars
        val boundary = minOf(end - rest.start, rest.end - end) / bar
        // Backing supports a clean edit but cannot cancel the cost of
        // discarding a verse. Charge separately for the omitted vocal span.
        val phraseLength = rest.remaining * rest.remaining + remainingBars * remainingBars
        val omission = 0.025 * phraseLength * phraseLength
        val isolation = material * 2 / (0.025 + backingBars * backingBars)
        return omission + isolation * (if (mainSection) 3.0 else 1.0) +
            0.15 / (0.05 + boundary) + (duration - last) / (bar * 10)
    }

    // Keep a small set of phrase boundaries for the more expensive paired evaluation.
    fun releaseAnchors(): List<Double> {
        val grid = downbeats + cues.map { it.at } + sections.map { it.start }
        return grid.asSequence().filter { duration - it in 0.15..61.0 && !quietAt(it) }
            .distinct().filter { vocalEditCost(it).isFinite() }
            .sortedDescending().distinctBy { at ->
                rests.indexOfFirst { at in it.start..it.end } to ((duration - at) / 4).toInt()
            }.toList()
    }

    fun strongStem(stem: Int, at: Double): Boolean {
        val curve = vocals ?: return false
        val level = stemLevels?.get(stem)?.getOrNull((at / curve.step).toInt()) ?: return false
        return level + loudnessTrim > -26
    }

    fun shortHooks() = features.shortHooks.filter { match ->
        match.score in 0.872..1.0 && match.incoming in 2.0..30.0 &&
            match.outgoing in (duration - 7.4)..(duration - 0.55) &&
            !quietAt(match.incoming) && !silentAt(match.outgoing)
    }

    fun loopMatches() = features.loopMatches.filter { match ->
        match.score in 0.94..1.0 && match.incoming in 2.0..30.0 &&
            match.outgoing in duration - minOf(60.0, duration / 4)..duration - 6 &&
            vocalIntersects(match.outgoing - 0.65, match.outgoing + 0.12) == false &&
            !silentAt(match.incoming)
    }.sortedBy { it.outgoing }

    // The worker matches at least two bars. Only use the measured beat
    // grid inside that phrase, never extrapolate a global BPM across it.
    fun phraseBeats(anchor: Double): List<Double> {
        val first = beats.indexOfFirst { abs(it - anchor) <= 0.04 }
        if (first < 0) return emptyList()
        return beats.subList(first, minOf(first + 9, beats.size))
    }

    fun firstBar(at: Double, lookahead: Double = 1.2): Double? = downbeats.firstOrNull { it in at..at + lookahead }

    fun closingBars(): List<Double> = downbeats.filter { duration - it in 2.6..8.0 }

    fun nearDownbeat(at: Double): Double? = downbeats.nearest(at)
        ?.takeIf { abs(it - at) <= 0.22 }

    fun barsAfter(at: Double, count: Int): List<Double>? =
        downbeats.asSequence().filter { it > at }.take(count).toList().takeIf { it.size == count }

    fun unmeteredOpening(at: Double, length: Double): Boolean =
        hasVocalsData && rms != null && beats.isNotEmpty() && beats.first() > at + length + 0.25 &&
            vocalIntersects(at, at + length) == false && sections.any { it.type == "intro" && it.start <= at + 0.8 }

    fun hasCleanIntro(at: Double): Boolean =
        sections.any { it.type == "intro" && it.start <= at + 0.35 && it.end >= at + 4.0 } &&
            vocalIntersects(at, at + 4.0) == false

    fun lateIntroCues(at: Double): List<Double> {
        if (!hasCleanIntro(at)) return emptyList()
        val intro = sections.firstOrNull { it.type == "intro" && it.start <= at + 0.35 } ?: return emptyList()
        val voice = voiceOnset(at, minOf(at + 29.0, intro.end + 1.0)) ?: return emptyList()
        if (voice - at < 10 || vocalIntersects(at, voice - 0.2) != false) return emptyList()
        return downbeats.asSequence().filter { it >= at + 4 && it in voice - 10..voice - 1.5 && it <= 30 }
            .filter { audibleDrums(it, minOf(voice, it + 2.0)) }
            .distinct().toList()
    }

    fun nextAccent(at: Double): Double? = beats.firstOrNull { it - at in 0.24..1.05 }

    fun canReleaseInto(next: Profile, at: Double, entry: Double): Boolean {
        if (rms == null) return false
        val leaving = (0..7).map { levelAt(at + it * 0.1) }.average()
        val entering = (0..7).map { next.levelAt(entry + it * 0.1) }.average()
        return leaving < -22 && leaving - entering <= 8
    }

    fun outroBars(): List<Double> {
        val start = sections.firstOrNull { it.type == "outro" && it.start >= duration - 30 }?.start ?: return emptyList()
        return downbeats.filter { it >= start && duration - it in 4.0..27.0 }
    }

    fun voiceOnset(start: Double, end: Double): Double? {
        val curve = vocals ?: return null
        val first = (maxOf(0.0, start) / curve.step).toInt()
        val last = (end / curve.step).toInt().coerceAtMost(curve.vocalActivity.lastIndex)
        return (first..last).firstOrNull { i ->
            curve.vocalActivity[i] && (i..minOf(last, i + 3)).count { curve.vocalActivity[it] } >= 2
        }?.times(curve.step)
    }

    fun vocalIntersects(start: Double, end: Double): Boolean? {
        val curve = vocals ?: return null
        if (end > curve.vocalActivity.size * curve.step) return null
        return voiceOnset(start, end) != null
    }

    fun lastVocalRelease(maxTail: Double = 16.0): Double? {
        val curve = vocals ?: return null
        val voice = curve.energyDbfs["vocals"]
        val last = curve.vocalActivity.indices.lastOrNull {
            curve.vocalActivity[it] && (voice?.getOrNull(it) ?: 0.0) + loudnessTrim > -42
        } ?: return null
        if (last < 2 || curve.vocalActivity.subList(last - 2, last + 1).count { it } < 2) return null
        val end = (last + 1) * curve.step
        if (curve.vocalActivity.size * curve.step < end + 0.32) return null
        return end.takeIf { duration - it in 0.45..maxTail }
    }

    fun firstSungPhrase(): Double? = sections.firstOrNull {
        it.type in setOf("verse", "chorus") && it.start in 3.0..25.0 &&
            voiceOnset(it.start - 0.45, it.start + 2.0) != null
    }?.start

    fun quietCodaBeats(preroll: Double): List<Double> {
        val outro = sections.lastOrNull { it.type == "outro" } ?: return emptyList()
        val vocalCoda = voiceOnset(maxOf(outro.start, duration - 8), duration) ?: return emptyList()
        if (rms == null) return emptyList()
        return beats.filter { it in maxOf(outro.start + preroll, vocalCoda - 3.0)..vocalCoda - 0.8 }
            .filter { levelAt(it) < -21 && vocalIntersects(it - preroll, it + 0.2) == false }
    }

    fun lastMusicalBeat(): Double? {
        if (rms == null) return null
        return beats.lastOrNull { it in duration - 5..duration - 0.5 && levelAt(it) > -20 }
    }

    fun barCount(at: Double, end: Double): Int {
        if (!downbeatAt(at) || !downbeatAt(end)) return 0
        val from = downbeats.binarySearch(at + 0.055)
        val to = downbeats.binarySearch(end + 0.055)
        return (if (to < 0) -to - 1 else to) - (if (from < 0) -from - 1 else from)
    }

    fun beatPeriod(at: Double): Double? = bpmAt(at)?.let { 60 / it }

    fun localBeat(at: Double): Double? = beatPeriod(at)?.takeIf { it in 0.25..0.9 }

    fun steadyPulse(start: Double, end: Double, period: Double): Boolean {
        var observed = 0
        var aligned = 0
        for (beat in beats) {
            if (beat < start) continue
            if (beat > end) break
            val elapsed = beat - start
            observed++
            if (abs(elapsed - (elapsed / period).roundToInt() * period) < 0.10) aligned++
        }
        return observed < 3 || aligned * 4 >= observed * 3
    }

    fun hasDrumData() = stemLevels?.get(1)?.isNotEmpty() == true

    fun audibleDrums(start: Double, end: Double): Boolean {
        val curve = vocals ?: return false
        val energy = curve.energyDbfs["drums"] ?: return false
        if (start < 0 || end <= start || end > energy.size * curve.step) return false
        return (0..5).count { index ->
            val at = start + (end - start) * (index + 0.5) / 6
            val level = energy.getOrNull((at / curve.step).toInt()) ?: return@count false
            level + loudnessTrim >= -32 && level >= levelAt(at) - 17
        } >= 3
    }

    fun stemDropsAfter(at: Double, period: Double, end: Double): Boolean =
        !audibleDrums(at + period, end) && audibleDrums(at, at + period)

    fun coversLevels(start: Double, end: Double): Boolean {
        val envelope = rms ?: return false
        return start >= 0 && end <= duration && end <= envelope.values.size * envelope.step
    }

    fun coversDynamics(start: Double, end: Double): Boolean {
        val voice = vocals ?: return false
        return coversLevels(start, end) && end <= voice.vocalActivity.size * voice.step
    }

    private val spectrum = features.dsp?.spectrumDb?.takeIf { it.step > 0 && it.edgesHz.size >= 2 }
    private val powers = stemLevels?.map { levels -> DoubleArray(levels.size) { 10.0.pow(levels[it] / 10) } }
    private val rmsPower = rms?.let { curve ->
        DoubleArray(curve.values.size) { 10.0.pow((curve.values[it] + loudnessTrim) / 10) }
    }

    fun powerAt(at: Double): Double = rmsPower?.getOrNull((at / (rms?.step ?: 1.0)).toInt()) ?: 1.0

    fun hasRms() = rms != null
    fun bandLevel(at: Double, low: Int, high: Int): Double? {
        val spec = spectrum ?: return null
        val row = spec.values.getOrNull((at / spec.step).toInt()) ?: return null
        var peak = -120.0
        for (i in 0 until minOf(row.size, spec.edgesHz.lastIndex)) {
            if (spec.edgesHz[i] >= low && spec.edgesHz[i] < high) peak = maxOf(peak, row[i])
        }
        return peak + loudnessTrim
    }

    fun structureAt(at: Double) = sections.any { it.type in InstrumentalSections && abs(it.start - at) <= 0.20 }
    fun outroStart() = sections.lastOrNull { it.type == "outro" }?.start
    fun inOutro(at: Double) = sections.any { it.type == "outro" && at in it.start..it.end }
    fun cueAt(at: Double) = cues.filter { abs(it.at - at) <= 0.18 }.maxOfOrNull { it.confidence } ?: 0.0
    fun downbeatAt(at: Double) = downbeats.nearest(at)?.let { abs(it - at) <= 0.055 } == true
    fun nextDownbeat(at: Double, span: Double): Double? {
        val index = downbeats.binarySearch(at - 0.025)
        return downbeats.getOrNull(if (index < 0) -index - 1 else index)?.takeIf { it <= at + span }
    }

    // Signed distance to the measured grid. A local tempo alone has no phase.
    fun beatOffset(at: Double, period: Double): Double? {
        val point = beats.nearest(at)?.takeIf { abs(it - at) <= period * 0.65 }
            ?: downbeats.nearest(at)?.takeIf { abs(it - at) <= period * 4.1 } ?: return null
        return at - point - kotlin.math.round((at - point) / period) * period
    }

    private fun List<Double>.nearest(at: Double): Double? {
        val index = binarySearch(at)
        if (index >= 0) return get(index)
        val right = getOrNull(-index - 1)
        val left = getOrNull(-index - 2)
        return if (left != null && (right == null || at - left <= right - at)) left else right
    }

    fun weightedStemPower(
        at: Double, bedTime: Double, loopTime: Double, vocal: Double, drum: Double, bass: Double, melody: Double,
    ): Double {
        val curve = vocals ?: return 1.0
        val levels = powers ?: return 1.0
        val frame = (at / curve.step).toInt()
        fun power(stem: Int, index: Int = frame) =
            levels[stem].getOrNull(index) ?: 1e-12
        val voicePower = power(0)
        val shifted = (bedTime / curve.step).toInt()
        val drumPower = power(1)
        val bassPower = power(2)
        val melodyPower = power(3)
        val selectedDrums = power(1, (loopTime / curve.step).toInt())
        val mixed = voicePower * vocal * vocal + selectedDrums * drum * drum +
            power(2, shifted) * bass * bass + power(3, shifted) * melody * melody
        return mixed / (voicePower + drumPower + bassPower + melodyPower).coerceAtLeast(1e-12)
    }

    // A single attack followed by silence is not a sustained entrance.
    fun intermittentOpening(opening: Double, allowVoice: Boolean = false): Double? {
        val curve = rms ?: return null
        val first = (opening / curve.step).toInt()
        val last = minOf(((opening + 8) / curve.step).toInt(), curve.values.lastIndex)
        var quiet = 0
        var restart: Double? = null
        for (i in first..last) {
            if (curve.values[i] + loudnessTrim < -42) {
                quiet++
            } else {
                if (quiet * curve.step >= 0.3 && (i * curve.step - opening <= 4 || restart != null)) {
                    restart = i * curve.step
                }
                quiet = 0
            }
        }
        return restart?.takeIf { it - opening > 1 && (allowVoice || !audibleVocals(opening, it)) }
    }

    fun foregroundOpening(opening: Double): Double? {
        val curve = rms ?: return null
        val first = (opening / curve.step).toInt()
        val last = minOf(((opening + 15) / curve.step).toInt(), curve.values.lastIndex)
        val sustained = maxOf(2, (0.28 / curve.step).roundToInt())
        val signal = (first..last).firstOrNull { i ->
            (i until i + sustained).all { (curve.values.getOrNull(it) ?: -120.0) + loudnessTrim > -36 }
        } ?: return null
        val entrance = signal * curve.step
        return entrance.takeIf { entrance - opening in 1.25..14.9 }
    }

    // Ignore an isolated room noise after a long decay. A returning vocal
    // or strong accent still protects the coda from being trimmed.
    fun sustainedEnding(): Double? {
        val curve = rms ?: return null
        val first = (maxOf(0.0, duration - 38) / curve.step).toInt()
        val last = minOf((duration / curve.step).toInt(), curve.values.lastIndex)
        val width = maxOf(2, (0.28 / curve.step).roundToInt())
        for (i in last downTo first + width) {
            if (curve.values[i] + loudnessTrim <= -30) continue
            if ((i - width + 1..i).count { curve.values[it] + loudnessTrim > -30 } * 3 < width * 2) continue
            val end = (i + 1) * curve.step
            if (audibleVocals(end + 0.1, duration) ||
                (i + 1..last).any { curve.values[it] + loudnessTrim > -24 }) return null
            return end
        }
        return null
    }

    // Locate the first substantial rest before a detached final line.
    fun restBeforeFinalLine(release: Double): Double? {
        val curve = rms ?: return null
        val first = (maxOf(0.0, release - 5.0) / curve.step).toInt()
        val last = minOf((release / curve.step).toInt(), curve.values.lastIndex)
        var quiet = 0
        for (i in first..last) {
            quiet = if (curve.values[i] + loudnessTrim < -41) quiet + 1 else 0
            if (quiet * curve.step >= 0.28) return (i + 1 - quiet) * curve.step
        }
        return null
    }

    // Last musically strong release before a long low-level ambient coda.
    // Do not trim a returning accent or vocal, even after a long silence.
    fun ambientTail(): Double? {
        val curve = rms ?: return null
        val first = (maxOf(0.0, duration - 57) / curve.step).toInt()
        val last = minOf((duration / curve.step).toInt(), curve.values.lastIndex)
        val anchor = (last downTo first).firstOrNull { curve.values[it] + loudnessTrim > -24 } ?: return null
        val at = (anchor + 1) * curve.step
        if (duration - at < 2 || (finalVocal ?: 0.0) > at || audibleVocals(at + 0.2, duration)) return null
        if ((anchor + 1..last).count { curve.values[it] + loudnessTrim > -34 } * curve.step > 2.5) return null
        return at
    }

    fun foregroundEnding(): Double? {
        val curve = rms ?: return null
        val first = ((duration - 12).coerceAtLeast(0.0) / curve.step).toInt()
        val last = minOf((duration / curve.step).toInt(), curve.values.lastIndex)
        val signal = (last downTo first).firstOrNull { index ->
            curve.values[index] + loudnessTrim > -40 &&
                (maxOf(0, index - 2)..index).count { curve.values[it] + loudnessTrim > -40 } >= 2
        } ?: return null
        return (signal + 1) * curve.step
    }

    fun audibleVocals(start: Double, end: Double): Boolean {
        val curve = vocals ?: return true
        val first = (start.coerceAtLeast(0.0) / curve.step).toInt()
        val last = (end / curve.step).toInt().coerceAtMost(curve.vocalActivity.lastIndex)
        return (first..last).any { index ->
            curve.vocalActivity[index] && levelAt(index * curve.step) + loudnessTrim > -40 &&
                (curve.energyDbfs["vocals"]?.getOrNull(index) ?: 0.0) + loudnessTrim > -43
        }
    }

    fun audibleAccent(start: Double, end: Double): Boolean {
        val curve = rms ?: return true
        val first = (start.coerceAtLeast(0.0) / curve.step).toInt()
        val last = (end / curve.step).toInt().coerceAtMost(curve.values.lastIndex)
        return (first..last).any { curve.values[it] + loudnessTrim > -34 }
    }

    fun bedReleases(swap: Double, mixStart: Double): List<Double> {
        if (levelAt(swap + 0.25) <= -38) return emptyList()
        val bar = (localBeat(swap)?.times(4) ?: 2.0).coerceIn(1.4, 3.0)
        val last = minOf(audibleEnd() - 0.12, mixStart + 15.98)
        return listOf(bar, bar / 2, bar * 1.5, bar * 2, bar + 0.4, bar + 0.8, bar + 1.2)
            .map { minOf(swap + it, last) }.distinct()
            .filter { end -> end - swap >= 0.65 && coversDynamics(swap, end) && vocalIntersects(swap, end) == false }
    }

    fun audibleEnd(): Double {
        val curve = rms ?: return duration
        val last = minOf(curve.values.lastIndex, (duration / curve.step).toInt())
        val declaredTail = silence.lastOrNull { duration - it.end in -0.25..0.25 && duration - it.start <= 12.0 }
        val scanFrom = minOf(duration - 5, (declaredTail?.start ?: duration) - 1)
        val first = maxOf(0, (scanFrom / curve.step).toInt())
        val lastAudible = (last downTo first).firstOrNull { curve.values[it] > -44 } ?: return duration
        val end = (lastAudible + 1) * curve.step + 0.12
        return if (duration - end >= 0.35 && vocalIntersects(end, duration - 0.05) == false) end else duration
    }

    fun tailAnchors(end: Double): List<Double> {
        val window = maxOf(0.0, end - 7.0)..end - 0.22
        return (downbeats + sections.map { it.start } + cues.map { it.at } +
            beats.filter { it > end - 2.0 }).filter { it in window }.distinct().sortedDescending()
    }

    fun shortExit(): Point {
        val tail = silence.firstOrNull { it.end >= duration - 0.25 && it.start >= duration - 3.5 }
        val length = (duration - (tail?.start ?: duration) + 0.8).coerceIn(1.25, 3.5)
        return Point(duration - minOf(length, duration / 2))
    }

    fun exits(end: Double): List<Point> {
        if (duration < 6) return emptyList()
        val window = end - minOf(9.0, end / 2)..end - 3.0
        return candidates(window, exiting = true)
    }

    fun opening(): Point {
        val initialSilence = silence.firstOrNull { it.start <= 0.05 && it.end <= minOf(29.0, duration * 0.20) }
        val declared = initialSilence?.end ?: 0.0
        val limit = maxOf(0.8, declared + 0.4)
        val signal = rms?.let { curve ->
            val last = minOf(curve.values.lastIndex, (limit / curve.step).toInt())
            (0..last).firstOrNull { curve.values[it] > -55 }?.let { maxOf(0.0, it * curve.step - 0.025) }
        }
        val at = minOf(maxOf(declared, signal ?: 0.0), firstVocal ?: duration)
        return candidates(at..at, exiting = false).firstOrNull() ?: Point(at)
    }

    fun entries(opening: Point): List<Point> {
        var limit = minOf(30.0, opening.at + 0.8)
        val firstMain = sections.filter { it.type in setOf("verse", "chorus", "bridge", "solo", "outro", "end") }
            .minOfOrNull { it.start }
        if (firstMain != null) limit = minOf(limit, firstMain)
        if (vocals != null) {
            // Ignore single isolated activity frames from the separator.
            val last = (limit / vocals.step).toInt().coerceAtMost(vocals.vocalActivity.lastIndex - 1)
            val onset = (0..last).firstOrNull { vocals.vocalActivity[it] && vocals.vocalActivity[it + 1] }
            if (onset != null) limit = minOf(limit, onset * vocals.step)
        }
        return (candidates(opening.at..limit, exiting = false) + opening)
            .distinctBy { (it.at * 100).roundToInt() }
    }

    private fun candidates(
        window: ClosedFloatingPointRange<Double>,
        exiting: Boolean,
    ): List<Point> {
        val anchors = downbeats.filter { it in window }
        val sectionStarts = sections.map { it.start }
        val cueTimes = cues.map { it.at }
        val silences = silence.map { if (exiting) it.start else it.end }
        val marked = (anchors + cueTimes + sectionStarts + silences).filter { it in window }
        val times = marked.ifEmpty { beats.filter { it in window } }
        return times.map { at ->
            val nearest = anchors.minByOrNull { abs(it - at) }
            if (nearest != null && abs(nearest - at) <= 0.18) nearest else at
        }.distinctBy { (it * 100).roundToInt() }.map { at ->
            val downbeat = anchors.any { abs(it - at) <= 0.03 }
            val cue = cues.filter { abs(it.at - at) <= 0.22 }.maxOfOrNull { it.confidence } ?: 0.0
            val section = sections.firstOrNull { abs(it.start - at) <= 0.25 }
            val boundary = section?.type in InstrumentalSections || silences.any { abs(it - at) <= 0.18 }
            val phrase = boundary || (downbeat && cue >= 0.8)
            Point(
                at,
                bpmAt(at),
                downbeat,
                phrase,
            )
        }
    }

    fun vocalAt(seconds: Double): Boolean =
        vocals?.let { it.vocalActivity.getOrNull((seconds / it.step).toInt()) } == true

    fun silentAt(seconds: Double): Boolean =
        silence.any { seconds >= it.start && seconds < it.end } ||
            levelAt(seconds) < -52

    fun quietAt(seconds: Double): Boolean = silentAt(seconds) || levelAt(seconds) < -36

    fun levelAt(seconds: Double): Double =
        rms?.let { it.values.getOrNull((seconds / it.step).toInt()) } ?: 0.0

    fun instrumentalAt(seconds: Double): Boolean =
        sections.any { it.type in InstrumentalSections && seconds in it.start..it.end } && !vocalAt(seconds)

    fun clashesWith(other: Profile, at: Double? = null, entry: Double? = null): Boolean {
        val a = keyAt(at) ?: return false
        val b = other.keyAt(entry) ?: return false
        val difference = (b.tonic() - a.tonic() + 12) % 12
        return when {
            a.tonic() < 0 || b.tonic() < 0 -> false
            a.substringAfter(':') == b.substringAfter(':') -> difference !in listOf(0, 5, 7)
            a.endsWith(":major") && b.endsWith(":minor") -> difference != 9
            a.endsWith(":minor") && b.endsWith(":major") -> difference != 3
            else -> false
        }
    }

    private fun keyAt(at: Double?): String? {
        if (at == null) return key
        return features.key?.local?.firstOrNull { at >= it.start && at < it.end && it.confidence >= 0.78 }?.key ?: key
    }

    private fun bpmAt(seconds: Double): Double? =
        rhythm?.localTempo?.filter { it.at.isFinite() && abs(it.at - seconds) <= 6 && it.bpm in 45.0..240.0 }
            ?.minByOrNull { abs(it.at - seconds) }?.bpm ?: rhythm?.bpm?.takeIf { it in 45.0..240.0 }

    fun hint(point: Point): Track {
        return Track(
            0,
            key?.tonic() ?: -1,
            0,
            (point.at * 1000).roundToInt(),
        )
    }
}
