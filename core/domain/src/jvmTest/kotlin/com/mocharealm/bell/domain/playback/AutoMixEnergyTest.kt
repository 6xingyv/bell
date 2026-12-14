// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.repository.AnalysisCurve
import com.mocharealm.bell.domain.repository.AnalysisDsp
import com.mocharealm.bell.domain.repository.AnalysisFeatures
import com.mocharealm.bell.domain.repository.AnalysisLoopMatch
import com.mocharealm.bell.domain.repository.AnalysisRhythm
import com.mocharealm.bell.domain.repository.AnalysisSpectrum
import com.mocharealm.bell.domain.repository.AnalysisStems
import com.mocharealm.bell.domain.repository.TrackAnalysis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class AutoMixEnergyTest {
    private fun song(level: (Int) -> Double): Profile {
        val features = AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(200, level))),
            stems = AnalysisStems(0.1, List(200) { false }),
        )
        return Profile(TrackAnalysis(1, 20.0, features), 20.0)
    }

    private val music = song { -18.0 }

    private fun stems(voice: IntRange, gap: IntRange = IntRange.EMPTY, bass: Double = -50.0, stop: Int = 200, lastLine: IntRange = IntRange.EMPTY): Profile {
        val active = List(200) { it in voice || it in lastLine }
        val levels = List(200) { if (it in gap || it >= stop) -80.0 else -17.0 }
        val energy = mapOf(
            "vocals" to active.map { if (it) -18.0 else -90.0 },
            "bass" to List(200) { bass },
            "drums" to List(200) { -55.0 },
            "other" to levels,
        )
        return Profile(TrackAnalysis(1, 20.0, AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, levels)),
            stems = AnalysisStems(0.1, active, energy),
        )), 20.0)
    }

    @Test
    fun selectingTheSameRecordingUsesTheSameLoopEvidence() {
        val track = TrackAnalysis(1, 100.0, AnalysisFeatures(
            shortHooks = listOf(AnalysisLoopMatch(96.0, 11.0, 0.91)),
        ))
        val loop = AutoMixHints.forSingleRepeat(track, 100_000)
        assertEquals(96_000, loop.endMs)
        assertEquals(loop, AutoMixHints.select(track, track, 100_000, 100_000))
    }

    @Test
    fun weakOrMissingStemDataDoesNotHideAnRmsGap() {
        val track = TrackAnalysis(1, 20.0, AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(200) { if (it >= 170) -90.0 else -16.0 })),
        ))
        val a = Profile(track, 20.0)
        val plan = early(a, music, 18.0, 0.0, 19.0, AutoMixHints.Strategy.Beats)
        assertTrue(assertNotNull(mixEnergy(a, music, plan)).quietRun >= 0.9)
    }

    @Test
    fun identicalRenderingHasTheSameScoreForEveryStrategyAndPlaybackMode() {
        val other = song { -18.0 }
        val plan = early(music, other, 14.0, 0.0, 18.0, AutoMixHints.Strategy.Accompaniment)
        val pair = TransitionEvaluator(music, other)
        val loop = TransitionEvaluator(music, music)
        val score = assertNotNull(pair.evaluate(plan))
        for (label in AutoMixHints.Strategy.entries) {
            val renamed = plan.copy(strategy = label)
            assertEquals(score, pair.evaluate(renamed))
            assertEquals(score, loop.evaluate(renamed))
        }
    }

    @Test
    fun declaredTempoCorrectionCannotHideCompetingBeatGrids() {
        fun rhythm(shift: Double): Profile {
            val track = TrackAnalysis(1, 20.0, AnalysisFeatures(
                rhythm = AnalysisRhythm(bpm = 120.0, confidence = 0.99,
                    beats = List(40) { it * 0.5 + shift }),
                stems = AnalysisStems(0.1, List(200) { false }, mapOf("drums" to List(200) { -14.0 })),
            ))
            return Profile(track, track.duration)
        }
        val lead = rhythm(0.0)
        val plan = early(lead, lead, 14.0, 0.0, 18.0, AutoMixHints.Strategy.Accompaniment)
            .copy(accompanimentRatio = 1.0)
        val aligned = assertNotNull(TransitionEvaluator(lead, rhythm(0.0)).evaluate(plan))
        val delayed = assertNotNull(TransitionEvaluator(lead, rhythm(0.15)).evaluate(plan))
        assertTrue(aligned.rhythm > delayed.rhythm)
    }

    @Test
    fun simultaneousBassIsMeasuredEvenWithoutSeparatedStems() {
        fun profile(low: Double): Profile {
            val bands = AnalysisSpectrum(0.1, listOf(0.0, 250.0, 4000.0), List(200) { listOf(low, -16.0) })
            return Profile(TrackAnalysis(1, 20.0, AnalysisFeatures(dsp = AnalysisDsp(spectrumDb = bands))), 20.0)
        }
        val lead = profile(-15.0)
        val plan = early(lead, lead, 14.0, 0.0, 18.0, AutoMixHints.Strategy.Accompaniment)
        val competing = assertNotNull(TransitionEvaluator(lead, profile(-15.0)).evaluate(plan))
        val clear = assertNotNull(TransitionEvaluator(lead, profile(-65.0)).evaluate(plan))
        assertTrue(clear.spectrum > competing.spectrum)
    }

    @Test
    fun matchedLoopMovesTheFadePastTheQuietPickupAndBeforeTheVocal() {
        val track = TrackAnalysis(1, 100.0, AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 120.0, confidence = 0.95,
                beats = List(200) { it * 0.5 }),
            loopMatches = listOf(AnalysisLoopMatch(88.0, 12.0, 0.97)),
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) {
                if (it < 125) -34.0 else -14.0
            })),
            stems = AnalysisStems(0.1, List(1000) { it in 896..939 }),
        ))
        val plan = AutoMixHints.forSingleRepeat(track, 100_000)
        assertEquals(AutoMixHints.MixStyle.Matched, plan.mixStyle)
        assertEquals(500_000, plan.wire()[9])
        assertEquals(88_500, plan.outgoing.cueMs)
        assertEquals(12_500, plan.incoming.cueMs)
        assertEquals(89_500, plan.endMs)
    }

    @Test
    fun matchedLoopRejectsDriftingBeatsAndUnequalLevels() {
        val match = AnalysisLoopMatch(88.0, 12.0, 0.97)
        fun options(delta: Double, level: Double): List<AutoMixHints> {
            val track = TrackAnalysis(1, 100.0, AnalysisFeatures(
                rhythm = AnalysisRhythm(bpm = 120.0, confidence = 0.95,
                    beats = listOf(12.0, 12.5, 88.0, 88.5 + delta)),
                dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) { if (it < 200) level else -14.0 })),
                stems = AnalysisStems(0.1, List(1000) { false }),
            ))
            return matchedCrossfades(Profile(track, 100.0), match)
        }
        assertTrue(options(0.0, -14.0).isNotEmpty())
        assertTrue(options(0.08, -14.0).isEmpty())
        assertTrue(options(0.0, -25.0).isEmpty())
    }

    @Test
    fun repeatCanBridgeTrailingSilenceWithoutAMatchedHook() {
        val levels = List(200) { if (it >= 175) -90.0 else -18.0 }
        val energy = listOf("drums", "bass", "vocals", "other").associateWith { stem ->
            if (stem == "other") levels else List(200) { -90.0 }
        }
        val track = TrackAnalysis(1, 20.0, AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, levels)),
            stems = AnalysisStems(0.1, List(200) { false }, energy),
        ))
        val profile = Profile(track, 20.0)
        val plan = AutoMixHints.forSingleRepeat(track, 20_000)
        assertEquals(0, plan.incoming.cueMs)
        assertTrue(plan.outgoing.cueMs < 17_500)
        assertTrue(assertNotNull(mixEnergy(profile, profile, plan)).quietRun < 0.30)
    }

    @Test
    fun differentBedLengthsKeepTheSameVocalHandoff() {
        val a = stems(100..149)
        val b = stems(50..99)
        val scored = mutableListOf<AutoMixHints>()
        AutoMixPlanner.plan(a, b) { scored.add(it) }
        val variants = scored.filter { it.outgoing.cueMs == 10_140 && it.vocalWindow != null }
        assertTrue(variants.map { it.endMs }.distinct().size >= 3)
        for (plan in variants) {
            val window = assertNotNull(plan.vocalWindow)
            val length = plan.endMs - plan.outgoing.cueMs
            assertEquals(15_000.0, plan.outgoing.cueMs + length * window.start, 0.01)
            assertEquals(15_120.0, plan.outgoing.cueMs + length * window.end, 0.01)
        }
        assertTrue(scored.count { it.strategy == AutoMixHints.Strategy.ShortFade } >= 2)
    }

    @Test
    fun sameStrategyIsRankedByTheResultRegardlessOfOrder() {
        val a = song { if (it >= 170) -90.0 else -16.0 }
        val b = song { if (it < 10) -90.0 else -18.0 }
        val gap = early(a, b, 17.75, 0.0, 18.0, AutoMixHints.Strategy.Accompaniment)
        val better = early(a, b, 15.0, 0.0, 17.4, AutoMixHints.Strategy.Accompaniment)
        val choices = listOf(gap, better)
        val fallback = gap.copy(endMs = 0)
        assertEquals(better, rankTransitions(a, b, choices, fallback))
        assertEquals(better, rankTransitions(a, b, choices.reversed(), fallback))
    }

    @Test
    fun equivalentNativePlansAreScoredOnce() {
        val plan = early(music, music, 15.0, 0.0, 18.0, AutoMixHints.Strategy.Accompaniment)
        val first = plan.copy(accompanimentRatio = 1.00001)
        val duplicate = plan.copy(accompanimentRatio = 1.00002)
        val different = plan.copy(accompanimentRatio = 1.002)
        val scored = mutableListOf<AutoMixHints>()
        val choices = listOf(first, different, duplicate)
        val winner = rankTransitions(music, music, choices, plan.copy(endMs = 0)) { scored.add(it) }
        assertTrue(winner in scored)
        assertEquals(3, scored.size)
        assertTrue(different in scored && first in scored && duplicate !in scored)
    }

    @Test
    fun anInstrumentalOutroCanExitBeforeAnIsolatedLastLine() {
        val outro = stems(30..60, lastLine = 160..177)
        assertTrue(outro.vocalEditCost(14.0).isFinite())
        assertTrue(outro.vocalEditCost(16.1).isInfinite() && outro.vocalEditCost(5.0).isInfinite())
        val a = early(outro, music, 10.0, 0.0, 14.0, AutoMixHints.Strategy.Accompaniment)
        val b = early(outro, music, 15.0, 0.0, 16.5, AutoMixHints.Strategy.Beats)
        assertEquals(a, rankTransitions(outro, music, listOf(a, b), a.copy(endMs = 0)))
    }

    @Test
    fun aPauseOrFullVerseDoesNotQualifyAsAnOptionalCoda() {
        val fullBed = stems(30..60, lastLine = 160..177).vocalEditCost(12.0)
        assertTrue(stems(30..60, lastLine = 85..95).vocalEditCost(7.0) > fullBed)
        assertTrue(stems(30..60, lastLine = 130..190).vocalEditCost(12.0) > fullBed)
        assertTrue(stems(30..60, 61..159, lastLine = 160..177).vocalEditCost(12.0) > fullBed)
        val shorter = stems(30..60, lastLine = 120..137).vocalEditCost(9.0)
        val longer = stems(30..60, lastLine = 122..139).vocalEditCost(9.0)
        assertTrue(shorter > longer && shorter - longer < 0.2)
        val reprise = stems(0..10, lastLine = 110..199)
        val earlyExit = early(reprise, music, 4.0, 0.0, 8.0, AutoMixHints.Strategy.Accompaniment)
        val complete = early(reprise, music, 19.0, 0.0, 20.0, AutoMixHints.Strategy.TailRelease).copy(endMs = 0)
        assertEquals(complete, rankTransitions(reprise, music, listOf(earlyExit), complete))
    }

    @Test
    fun protectingAnIsolatedVocalIsMandatory() {
        val a = stems(185..185)
        val b = stems(2..2)
        val valid = early(a, b, 18.6, 0.0, 18.9, AutoMixHints.Strategy.TailRelease)
        val skipped = valid.copy(incoming = valid.incoming.copy(cueMs = 500))
        val clipped = early(a, b, 15.0, 0.0, 17.0, AutoMixHints.Strategy.Beats)
        assertEquals(valid, rankTransitions(a, b, listOf(skipped, clipped), valid))
    }

    @Test
    fun bassPartsTradePlacesWhenTheyOverlap() {
        val track = stems(IntRange.EMPTY, bass = -14.0)
        val plan = early(track, track, 15.0, 0.0, 19.0, AutoMixHints.Strategy.Accompaniment)
        val fallback = plan.copy(endMs = 0)
        assertEquals(AutoMixHints.MixStyle.BassSwap,
            rankTransitions(track, track, listOf(plan), fallback).mixStyle)
    }

    @Test
    fun detachedFinalSyllablePlaysOverTheNextBed() {
        val a = stems(180..184, 163..179, stop = 185)
        val b = stems(80..100)
        val candidates = closingLineBridge(a, b, 0.0)
        assertTrue(candidates.any { it.endMs > 18500 && it.outgoing.cueMs < 16300 &&
            assertNotNull(mixEnergy(a, b, it)).quietRun < 0.3 })
    }

    @Test
    fun theOldBedCanCoverARestAfterTheNewFirstWord() {
        val a = stems(30..60)
        val b = stems(0..4, 6..23)
        val plan = pickupBridge(a, b, 0.0).first()
        assertEquals(0, plan.incoming.cueMs)
        assertTrue(assertNotNull(mixEnergy(a, b, plan)).quietRun < 0.3)
    }

    @Test
    fun aVocalSwapAfterTheEndCannotWinEvenWithAHighScore() {
        val valid = early(music, music, 12.0, 0.0, 15.0, AutoMixHints.Strategy.Accompaniment)
        val invalid = valid.copy(vocalWindow = AutoMixHints.VocalWindow(0.8, 1.01))
        assertEquals(valid, rankTransitions(music, music, listOf(invalid), valid))
    }

    @Test
    fun silenceStraddlingAShortCutCountsOnBothSides() {
        val a = song { if (it >= 170) -90.0 else -16.0 }
        val b = song { if (it < 10) -90.0 else -18.0 }
        val plan = early(a, b, 17.75, 0.0, 18.0, AutoMixHints.Strategy.Beats)
        val energy = assertNotNull(mixEnergy(a, b, plan))
        assertTrue(energy.preMixQuiet > 0.65 && energy.postMixQuiet > 0.65)
        assertTrue(energy.quietRun > 1.65)
        val bridge = early(a, b, 15.0, 0.0, 17.4, AutoMixHints.Strategy.Accompaniment)
        assertEquals(bridge, rankTransitions(a, b, listOf(plan, bridge), plan))
    }

    @Test
    fun aLateGapDoesNotCountAsContinuousOverlap() {
        val b = song { if (it in 18..21) -100.0 else -18.0 }
        val plan = early(music, b, 10.0, 0.0, 14.0, AutoMixHints.Strategy.Accompaniment)
        val energy = assertNotNull(mixEnergy(music, b, plan))
        assertTrue(energy.audibleOverlap > energy.continuousOverlap + 0.25)
    }

    @Test
    fun aRelativeDropCanBeAudibleAboveTheSilenceThreshold() {
        val a = song { if (it in 100..109) -35.0 else -12.0 }
        val b = song { if (it < 10) -35.0 else -12.0 }
        val plan = early(a, b, 10.0, 0.0, 11.0, AutoMixHints.Strategy.TailRelease)
        val energy = assertNotNull(mixEnergy(a, b, plan))
        assertEquals(0.0, energy.quietRun)
        assertTrue(energy.relativeDip > 0.9)
    }

    @Test
    fun aQuietIsolatedNoiseDoesNotExtendTheMusicalEnding() {
        val a = song { if (it < 150) -15.0 else if (it == 180) -29.0 else -80.0 }
        assertEquals(15.0, a.sustainedEnding())
        val b = song { if (it < 150 || it == 180) -15.0 else -80.0 }
        assertEquals(null, b.sustainedEnding())
    }

    @Test
    fun aSecondAttackAfterSilenceIsDetected() {
        val b = song { if (it in 5..23) -70.0 else -17.0 }
        assertEquals(2.4, assertNotNull(b.intermittentOpening(0.0)), 0.01)
    }
}
