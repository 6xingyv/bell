// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.repository.TrackAnalysis
import kotlin.math.roundToInt

data class AutoMixHints(
    val outgoing: Track,
    val incoming: Track,
    val endMs: Int = 0,
    val strategy: Strategy = Strategy.ShortFade,
    val accompanimentRatio: Double? = null,
    val vocalWindow: VocalWindow? = null,
    val mixStyle: MixStyle = MixStyle.Blend,
    val drumLoopMs: Int = 0,
) {
    data class Track(val tempoHundredths: Int, val pitchClass: Int, val beatMs: Int, val cueMs: Int)

    enum class Strategy { Accompaniment, Beats, Phrase, Percussion, DrumLoop, HalfTime, QuietIntro, TailRelease, ShortFade }
    enum class MixStyle(val wireCode: Int) { Blend(0), BassSwap(1), Percussion(2), DrumLoop(3), QuietIntro(4), Matched(5) }
    data class VocalWindow(val start: Double, val end: Double)

    fun wire() =
        intArrayOf(
            outgoing.tempoHundredths, outgoing.pitchClass,
            vocalWindow?.let { -1 - (it.start * 10000).roundToInt() } ?: outgoing.beatMs, outgoing.cueMs,
            incoming.tempoHundredths, incoming.pitchClass,
            vocalWindow?.let { (it.end * 10000).roundToInt() } ?: drumLoopMs.takeIf { it > 0 } ?: incoming.beatMs,
            incoming.cueMs,
            endMs,
            mixStyle.wireCode * 100000 + (accompanimentRatio?.times(10000)?.roundToInt() ?: 0),
        )

    companion object {
        fun select(
            outgoing: TrackAnalysis?,
            incoming: TrackAnalysis?,
            outgoingDurationMs: Long = 0,
            incomingDurationMs: Long = 0,
        ): AutoMixHints? =
            AutoMixPlanner.select(outgoing, incoming, outgoingDurationMs, incomingDurationMs)

        fun forSingleRepeat(analysis: TrackAnalysis?, durationMs: Long): AutoMixHints =
            AutoMixPlanner.forSingleRepeat(analysis, durationMs)
    }
}
