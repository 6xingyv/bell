// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.playback.AutoMixHints.MixStyle
import com.mocharealm.bell.domain.playback.AutoMixHints.Strategy
import com.mocharealm.bell.domain.repository.AnalysisLoopMatch
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow

// A loop match identifies the start of a repeated phrase. Its preceding
// pickup may be completely different. Slide both sources together over
// the verified beats, leaving short splices available to the same ranker.
internal fun matchedCrossfades(track: Profile, match: AnalysisLoopMatch): List<AutoMixHints> {
    val outgoing = track.phraseBeats(match.outgoing)
    val incoming = track.phraseBeats(match.incoming)
    val last = minOf(outgoing.size, incoming.size) - 1
    if (last < 1) return emptyList()

    return buildList {
        for (start in 0 until last) {
            val a = outgoing[start]
            val b = incoming[start]
            if (b > 30 || abs((a - match.outgoing) - (b - match.incoming)) > 0.04) break
            for (beats in listOf(1, 2, 4)) {
                val stop = start + beats
                if (stop > last) break
                val end = outgoing[stop]
                val span = end - a
                if (span !in 0.30..4.0 || end >= track.duration || !track.coversDynamics(a, end) ||
                    !track.coversDynamics(b, b + span)) continue
                if ((start + 1..stop).any { abs((outgoing[it] - a) - (incoming[it] - b)) > 0.025 }) continue
                // These are instrumental passages. Render both original
                // stereo beds directly, avoiding separator residuals.
                if (track.audibleVocals(a, end) || track.audibleVocals(b, b + span)) continue
                if (levelMismatch(track, a, b, span) == null) continue
                val plan = early(track, track, a, b, end, Strategy.Phrase).copy(mixStyle = MixStyle.Matched)
                add(plan)
            }
        }
    }
}

// Compare short-term power on corresponding sections, in addition to
// whole-window level. An equally loud start and end can conceal a dip
// where the two faders meet.
internal fun levelMismatch(track: Profile, a: Double, b: Double, span: Double): Double? {
    val count = maxOf(8, (span / 0.025).toInt())
    var totalA = 0.0
    var totalB = 0.0
    var middleA = 0.0
    var middleB = 0.0
    for (i in 0 until count) {
        val position = (i + 0.5) / count
        val at = span * position
        val powerA = 10.0.pow(track.levelAt(a + at) / 10)
        val powerB = 10.0.pow(track.levelAt(b + at) / 10)
        val w = fadeWeight(position)
        val center = 4 * w * (1 - w)
        totalA += powerA
        totalB += powerB
        middleA += powerA * center
        middleB += powerB * center
    }
    if (minOf(totalA, totalB) / count < 0.00025 || minOf(middleA, middleB) <= 0) return null
    val whole = abs(10 * log10(totalA / totalB))
    val center = abs(10 * log10(middleA / middleB))
    return (whole * 0.6 + center * 0.4).takeIf { whole <= 2.0 && center <= 3.0 }
}
