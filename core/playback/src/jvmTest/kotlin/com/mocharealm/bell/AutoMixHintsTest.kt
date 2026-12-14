// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.playback.AutoMixHints
import com.mocharealm.bell.domain.repository.AnalysisCue
import com.mocharealm.bell.domain.repository.AnalysisCues
import com.mocharealm.bell.domain.repository.AnalysisCurve
import com.mocharealm.bell.domain.repository.AnalysisDsp
import com.mocharealm.bell.domain.repository.AnalysisFeatures
import com.mocharealm.bell.domain.repository.AnalysisInterval
import com.mocharealm.bell.domain.repository.AnalysisKey
import com.mocharealm.bell.domain.repository.AnalysisLoopMatch
import com.mocharealm.bell.domain.repository.AnalysisRhythm
import com.mocharealm.bell.domain.repository.AnalysisSegment
import com.mocharealm.bell.domain.repository.AnalysisStems
import com.mocharealm.bell.domain.repository.AnalysisStructure
import com.mocharealm.bell.domain.repository.KeyEstimate
import com.mocharealm.bell.domain.repository.TrackAnalysis
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class AutoMixHintsTest {
    @Test
    fun favorsTheOutroBoundaryOverACloserFirstBeat() {
        val outgoing = analysis(
            AnalysisFeatures(
                rhythm = rhythm(93.0, 96.0),
                cues = AnalysisCues(listOf(AnalysisCue(96.0, 0.95))),
                structure = AnalysisStructure(listOf(AnalysisSegment(93.0, 100.0, "outro"))),
                stems = AnalysisStems(0.1, List(1000) { false }),
            ),
        )
        val incoming = analysis(
            AnalysisFeatures(
                rhythm = rhythm(0.0, 2.0, 4.0),
                stems = AnalysisStems(0.1, List(1000) { it >= 80 }),
            ),
        )
        val hints = assertNotNull(AutoMixHints.select(outgoing, incoming))
        assertEquals(93000, hints.outgoing.cueMs)
        assertEquals(0, hints.incoming.cueMs)
    }

    @Test
    fun keepsNativeTempoAndShortensOverlapWhenBothTracksHaveVocals() {
        val outgoing = analysis(
            AnalysisFeatures(
                rhythm = rhythm(92.0, 94.0, 96.0, 98.0),
                cues = AnalysisCues(listOf(AnalysisCue(96.0, 0.95))),
                structure = AnalysisStructure(listOf(AnalysisSegment(96.0, 100.0, "outro"))),
                dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) { -18.0 })),
                stems = AnalysisStems(0.1, List(1000) { it >= 910 }),
            ),
        )
        val incoming = analysis(
            AnalysisFeatures(
                rhythm = rhythm(0.0, 2.0, 4.0),
                dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) { -18.0 })),
                stems = AnalysisStems(0.1, List(1000) { true }),
            ),
        )
        val hints = assertNotNull(AutoMixHints.select(outgoing, incoming))
        assertEquals(98_750, hints.outgoing.cueMs)
        assertEquals(0, hints.incoming.cueMs)
        assertEquals(0, hints.outgoing.tempoHundredths)
        assertEquals(0, hints.incoming.tempoHundredths)
    }

    @Test
    fun ignoresBriefEndMarkersAndKeepsAnAudibleIntro() {
        val outgoing = analysis(
            AnalysisFeatures(
                rhythm = rhythm(96.0),
                structure = AnalysisStructure(listOf(AnalysisSegment(96.0, 96.5, "outro"))),
            ),
        )
        val incoming = analysis(
            AnalysisFeatures(
                rhythm = rhythm(1.5, 3.5),
                cues = AnalysisCues(listOf(AnalysisCue(1.5, 0.98))),
                structure = AnalysisStructure(listOf(AnalysisSegment(1.5, 8.0, "intro"))),
            ),
        )
        val hints = assertNotNull(AutoMixHints.select(outgoing, incoming))
        assertEquals(98_750, hints.outgoing.cueMs)
        assertEquals(0, hints.incoming.cueMs)
    }

    @Test
    fun entersOnTheDownbeatAfterSilenceAndKeepsTheFirstSungPhrase() {
        val incoming = analysis(
            AnalysisFeatures(
                rhythm = rhythm(3.2, 5.2, 7.2),
                cues = AnalysisCues(listOf(AnalysisCue(7.2, 0.99))),
                structure = AnalysisStructure(listOf(AnalysisSegment(3.2, 9.0, "intro"))),
                dsp = AnalysisDsp(silence = listOf(AnalysisInterval(0.0, 3.2))),
                stems = AnalysisStems(0.1, List(1000) { it >= 64 }),
            ),
        )
        val hints = assertNotNull(AutoMixHints.select(null, incoming))
        assertEquals(3200, hints.incoming.cueMs)
        assertEquals(-1, hints.outgoing.cueMs)
    }

    @Test
    fun doesNotCountFilePaddingAsPartOfAnAlbumTransition() {
        val lead = analysis(AnalysisFeatures(
            dsp = AnalysisDsp(
                rmsDbfs = AnalysisCurve(0.1, List(1000) { if (it < 970) -20.0 else -110.0 }),
                silence = listOf(AnalysisInterval(97.0, 100.0)),
            ),
            stems = AnalysisStems(0.1, List(1000) { false }),
        ))
        val next = analysis(AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) { if (it < 2) -120.0 else -17.0 })),
            stems = AnalysisStems(0.1, List(1000) { it >= 3 }),
        ))
        val plan = assertNotNull(AutoMixHints.select(lead, next))
        assertEquals(175, plan.incoming.cueMs)
        assertEquals(97_120, plan.endMs)
        assertTrue(plan.outgoing.cueMs in 96_650..96_999)
    }

    @Test
    fun keepsQuietMusicalPickupAtTheStartOfTheIncomingFile() {
        val next = analysis(AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) { if (it < 5) -47.0 else -16.0 })),
        ))
        assertEquals(0, assertNotNull(AutoMixHints.select(null, next)).incoming.cueMs)
    }

    @Test
    fun entersAfterALongVerifiedSilentLeader() {
        val next = analysis(AnalysisFeatures(
            dsp = AnalysisDsp(silence = listOf(AnalysisInterval(0.0, 10.5))),
        ))
        assertEquals(10_500, assertNotNull(AutoMixHints.select(null, next)).incoming.cueMs)
    }

    @Test
    fun holdsTheOutgoingForegroundUntilASoftIntroBecomesAudible() {
        val lead = analysis(AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) { if (it < 976) -25.0 else -65.0 })),
            stems = AnalysisStems(0.1, List(1000) { false }),
        ))
        val next = analysis(AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) { if (it < 53) -49.0 else -18.0 })),
            stems = AnalysisStems(0.1, List(1000) { it >= 80 }),
        ))
        val plan = assertNotNull(AutoMixHints.select(lead, next))
        assertEquals(AutoMixHints.Strategy.QuietIntro, plan.strategy)
        assertEquals(0, plan.incoming.cueMs)
        assertTrue(plan.endMs - plan.outgoing.cueMs in 5_500..6_000)
        assertEquals(400_000, plan.wire()[9])
    }

    @Test
    fun ignoresAnalysisWhenPlaybackHasADifferentDuration() {
        val original = analysis(AnalysisFeatures(rhythm = rhythm(3.2, 5.2)))
        assertNull(AutoMixHints.select(null, original, incomingDurationMs = 120_000))
    }

    @Test
    fun repeatOneUsesTheSameTempoAndRestartsAtTheFirstSample() {
        val original = analysis(
            AnalysisFeatures(
                rhythm = rhythm(94.0, 96.0, 98.0),
                dsp = AnalysisDsp(silence = listOf(AnalysisInterval(0.0, 3.2))),
            ),
        )
        val repeat = AutoMixHints.forSingleRepeat(original, 100_000)
        assertEquals(0, repeat.incoming.cueMs)
        assertEquals(repeat.outgoing.tempoHundredths, repeat.incoming.tempoHundredths)
        assertEquals(0, AutoMixHints.forSingleRepeat(null, 100_000).incoming.cueMs)
    }

    @Test
    fun repeatOneLayersTheFullOpeningOverTheOutroAndSkipsTheCoda() {
        val original = TrackAnalysis(1, 228.1733, AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 125.0, confidence = 0.98, downbeats = listOf(
                0.58, 2.48, 4.4, 6.32, 8.24, 15.94, 204.08, 205.92, 207.86, 209.78, 211.68,
            )),
            structure = AnalysisStructure(listOf(AnalysisSegment(204.08, 224.07, "outro"))),
            dsp = AnalysisDsp(silence = listOf(AnalysisInterval(0.0, 0.5))),
            stems = AnalysisStems(0.1, List(2282) { it in 85..99 || it in 2041..2042 || it in 2218..2240 }),
        ))
        val hints = AutoMixHints.forSingleRepeat(original, 228_173)
        assertEquals(AutoMixHints.Strategy.Accompaniment, hints.strategy)
        assertEquals(205_340, hints.outgoing.cueMs)
        assertEquals(0, hints.incoming.cueMs)
        assertEquals(209_780, hints.endMs)
        assertEquals(0, hints.outgoing.tempoHundredths)
    }

    @Test
    fun unbreakableLayersTheUnmeteredIntroAsTheOutroDecays() {
        val outro = listOf(367.4, 369.96, 372.52, 375.06, 377.62, 380.18, 382.74)
        val original = TrackAnalysis(1, 386.3733, AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 93.75, confidence = 0.99,
                downbeats = listOf(15.66, 17.62, 20.18) + outro,
                beats = listOf(15.66, 16.32, 16.96, 17.62) + outro),
            structure = AnalysisStructure(listOf(AnalysisSegment(0.4, 17.61, "intro"), AnalysisSegment(357.2, 377.61, "outro"))),
            dsp = AnalysisDsp(
                rmsDbfs = AnalysisCurve(0.1, List(3864) {
                    when (it) {
                        in 0..3 -> -120.0
                        in 4..140 -> -33.7
                        in 3725..3749 -> -21.3
                        in 3750..3775 -> -25.3
                        in 3776..3800 -> -29.7
                        in 3801..3863 -> -39.0
                        else -> -12.0
                    }
                }),
                silence = listOf(AnalysisInterval(0.0, 0.4)),
            ),
            stems = AnalysisStems(0.1, List(3864) { it in 149..158 }),
        ))
        val hints = AutoMixHints.forSingleRepeat(original, 386_373)
        assertEquals(AutoMixHints.Strategy.Accompaniment, hints.strategy)
        assertEquals(372_520, hints.outgoing.cueMs)
        assertEquals(0, hints.incoming.cueMs)
        assertEquals(377_620, hints.endMs)
    }

    @Test
    fun unbreakablePrefersTheMatchingRiffOnTheNextCleanDownbeat() {
        val original = TrackAnalysis(1, 386.3733, AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 93.75, confidence = 0.99,
                downbeats = listOf(15.66, 17.62, 20.18, 341.88, 346.98, 372.52)),
            loopMatches = listOf(AnalysisLoopMatch(341.88, 17.62, 0.9613), AnalysisLoopMatch(344.42, 20.18, 0.9568),
                AnalysisLoopMatch(346.98, 17.62, 0.951), AnalysisLoopMatch(372.52, 17.62, 0.9515)),
            stems = AnalysisStems(0.1, List(3864) { it in 3412..3417 || it in 3485..3489 }),
        ))
        val hints = AutoMixHints.forSingleRepeat(original, 386_373)
        assertEquals(AutoMixHints.Strategy.Phrase, hints.strategy)
        assertEquals(346_905, hints.outgoing.cueMs)
        assertEquals(17_545, hints.incoming.cueMs)
        assertEquals(346_980, hints.endMs)
    }

    @Test
    fun tearsUsesTheShortHookAfterTheLastLine() {
        val original = TrackAnalysis(1, 160.184, AnalysisFeatures(
            loopMatches = listOf(AnalysisLoopMatch(140.48, 23.66, 0.9716)),
            shortHooks = listOf(AnalysisLoopMatch(154.72, 13.06, 0.8771)),
        ))
        val hints = AutoMixHints.forSingleRepeat(original, 160_184)
        assertEquals(AutoMixHints.Strategy.Phrase, hints.strategy)
        assertEquals(154_630, hints.outgoing.cueMs)
        assertEquals(154_720, hints.endMs)
        assertEquals(12_970, hints.incoming.cueMs)
    }

    @Test
    fun steadyDifferentTemposUseAnOverlappingBarAndTimeStretchOnlyTheAccompaniment() {
        val outgoing = analysis(AnalysisFeatures(
            rhythm = rhythm(78.0, 80.0, 82.0),
            structure = AnalysisStructure(listOf(AnalysisSegment(78.0, 100.0, "outro"))),
            stems = AnalysisStems(0.1, List(1000) { false }),
        ))
        val incoming = analysis(AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 113.0, confidence = 0.95, downbeats = listOf(0.0, 2.12, 4.24)),
            stems = AnalysisStems(0.1, List(1000) { it >= 100 }),
        ))
        val hints = assertNotNull(AutoMixHints.select(outgoing, incoming))
        assertEquals(AutoMixHints.Strategy.Accompaniment, hints.strategy)
        assertEquals(80_000, hints.endMs)
        assertEquals(10_600, hints.wire()[9])
        assertEquals(0, hints.outgoing.tempoHundredths)
        assertEquals(0, hints.incoming.tempoHundredths)
    }

    @Test
    fun differentSongsCanLayerFifteenSecondsOfIntroBeforeTheVocalHandoff() {
        val lead = analysis(AnalysisFeatures(stems = AnalysisStems(0.1, List(1000) { it in 860..959 })))
        val next = analysis(AnalysisFeatures(stems = AnalysisStems(0.1, List(1000) { it in 150..379 })))
        val result = assertNotNull(AutoMixHints.select(lead, next))
        val vocal = assertNotNull(result.vocalWindow)
        assertEquals(AutoMixHints.Strategy.Accompaniment, result.strategy)
        assertEquals(0, result.incoming.cueMs)
        assertEquals(81_140, result.outgoing.cueMs)
        assertEquals(96_320, result.endMs)
        assertEquals(96_000.0, result.outgoing.cueMs + vocal.start * (result.endMs - result.outgoing.cueMs), 0.01)
        assertEquals(96_120.0, result.outgoing.cueMs + vocal.end * (result.endMs - result.outgoing.cueMs), 0.01)
        assertTrue(result.wire()[2] < 0)
    }

    @Test
    fun outgoingAccompanimentContinuesUnderTheIncomingVocal() {
        val lead = analysis(AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) { -18.0 })),
            stems = AnalysisStems(0.1, List(1000) { it in 860..959 }),
        ))
        val next = analysis(AnalysisFeatures(
            stems = AnalysisStems(0.1, List(1000) { it in 50..379 }),
        ))

        val plan = assertNotNull(AutoMixHints.select(lead, next))
        val vocal = assertNotNull(plan.vocalWindow)
        val vocalHandoff = plan.outgoing.cueMs + vocal.end * (plan.endMs - plan.outgoing.cueMs)
        assertEquals(91_140, plan.outgoing.cueMs)
        assertEquals(96_120.0, vocalHandoff, 0.01)
        assertEquals(98_140, plan.endMs)
    }

    @Test
    fun aLongInstrumentalOutroHandsOffAfterTheFinalLineWhenTheLiveIntroClashes() {
        val lead = TrackAnalysis(1, 190.0285, AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 125.0, confidence = 0.90,
                downbeats = listOf(174.36, 176.2, 178.02, 185.38, 187.24),
                beats = listOf(173.9, 174.36, 175.28, 176.2, 187.24)),
            key = AnalysisKey(KeyEstimate("C#:major", 0.59)),
            structure = AnalysisStructure(listOf(AnalysisSegment(173.89, 189.11, "outro"))),
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1901) { if (it >= 1741) -22.0 else -11.0 })),
            stems = AnalysisStems(0.1, List(1901) { it in 1710..1740 }),
        ))
        val next = TrackAnalysis(1, 276.08, AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 120.0, confidence = 0.97, downbeats = listOf(0.02, 1.52, 3.4, 3.88)),
            key = AnalysisKey(KeyEstimate("C:major", 0.89)),
            structure = AnalysisStructure(listOf(AnalysisSegment(0.0, 19.48, "intro"))),
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(2761) { -21.0 })),
            stems = AnalysisStems(0.1, List(2761) { it == 0 || it in 192..199 }),
        ))

        val plan = assertNotNull(AutoMixHints.select(lead, next))
        assertEquals(AutoMixHints.Strategy.Beats, plan.strategy)
        assertEquals(174_340, plan.outgoing.cueMs)
        assertEquals(175_280, plan.endMs)
        assertEquals(0, plan.incoming.cueMs)
    }

    @Test
    fun bridgesHalfAndDoubleTimeUsingTheSameMusicalLength() {
        val lead = analysis(AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 60.0, confidence = 0.95, downbeats = listOf(94.0, 98.0)),
            structure = AnalysisStructure(listOf(AnalysisSegment(94.0, 100.0, "outro"))),
            stems = drums { it < 982 },
        ))
        val next = analysis(AnalysisFeatures(rhythm = rhythm(0.0, 2.0, 4.0), stems = drums { true }))

        val plan = assertNotNull(AutoMixHints.select(lead, next))
        assertEquals(AutoMixHints.Strategy.HalfTime, plan.strategy)
        assertEquals(AutoMixHints.MixStyle.BassSwap, plan.mixStyle)
        assertEquals(94_000, plan.outgoing.cueMs)
        assertEquals(98_000, plan.endMs)
        assertEquals(1.0, plan.accompanimentRatio)
    }

    @Test
    fun usesAnAnchoredDrumLoopWhenTheOutgoingDrumsEndBeforeTheNewPhrase() {
        val lead = analysis(AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 120.0, confidence = 0.95,
                downbeats = listOf(94.0, 96.0), beats = listOf(94.0, 94.5, 95.0, 95.5, 96.0)),
            structure = AnalysisStructure(listOf(AnalysisSegment(94.0, 100.0, "outro"))),
            key = AnalysisKey(KeyEstimate("C#:major", 0.9)),
            stems = drums { it in 940..944 },
        ))
        val next = analysis(AnalysisFeatures(
            rhythm = rhythm(0.0, 2.0, 4.0),
            key = AnalysisKey(KeyEstimate("C:major", 0.9)),
            stems = drums { true },
        ))

        val plan = assertNotNull(AutoMixHints.select(lead, next))
        assertEquals(AutoMixHints.Strategy.DrumLoop, plan.strategy)
        assertEquals(500, plan.drumLoopMs)
        assertEquals(500, plan.wire()[6])
        assertEquals(310_000, plan.wire()[9])
    }

    @Test
    fun longIntroCueLeavesACompletePickupBeforeTheVocal() {
        val lead = analysis(AnalysisFeatures(stems = AnalysisStems(0.1, List(1000) { it in 880..959 })))
        val next = analysis(AnalysisFeatures(
            rhythm = rhythm(0.0, 2.0, 4.0, 6.0, 8.0, 10.0, 12.0, 14.0, 16.0, 18.0, 20.0),
            structure = AnalysisStructure(listOf(AnalysisSegment(0.0, 19.5, "intro"))),
            stems = AnalysisStems(0.1, List(1000) { it in 193..299 },
                energyDbfs = mapOf("drums" to List(1000) { if (it >= 120) -16.0 else -60.0 })),
        ))

        val plan = assertNotNull(AutoMixHints.select(lead, next))
        assertEquals(12_000, plan.incoming.cueMs)
        val vocal = assertNotNull(plan.vocalWindow)
        val switchAtMs = plan.outgoing.cueMs + (plan.endMs - plan.outgoing.cueMs) * vocal.end
        assertEquals(96_120.0, switchAtMs, 0.01)
    }

    @Test
    fun sustainedQuietOpeningAndDecayingEndingCanOverlapWithoutABeatGrid() {
        val lead = analysis(AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) {
                if (it < 960) -17.0 else -17.0 - (it - 960) * 0.6
            })),
            stems = AnalysisStems(0.1, List(1000) { it in 750..829 }),
        ))
        val next = analysis(AnalysisFeatures(
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) {
                if (it < 35) -33.0 + it * 0.45 else -17.0
            })),
            stems = AnalysisStems(0.1, List(1000) { it in 70..379 }),
        ))

        val plan = assertNotNull(AutoMixHints.select(lead, next))
        assertEquals(AutoMixHints.Strategy.Accompaniment, plan.strategy)
        assertTrue(100_000 - plan.outgoing.cueMs >= 3_200)
        assertNull(plan.vocalWindow)
    }

    @Test
    fun aCleanInstrumentalEndingCanOverlapAnotherSongWithoutAnOutroLabel() {
        val lead = analysis(AnalysisFeatures(rhythm = rhythm(94.0, 96.0, 98.0),
            stems = AnalysisStems(0.1, List(1000) { false })))
        val next = analysis(AnalysisFeatures(rhythm = rhythm(0.0, 2.0, 4.0),
            stems = AnalysisStems(0.1, List(1000) { it >= 100 })))
        val result = assertNotNull(AutoMixHints.select(lead, next))
        assertEquals(AutoMixHints.Strategy.Accompaniment, result.strategy)
        assertEquals(94_000, result.outgoing.cueMs)
        assertEquals(98_000, result.endMs)
    }

    @Test
    fun repeatOneBringsInTheSungPickupBeforeItsDownbeat() {
        val original = analysis(AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 120.0, confidence = 0.95, downbeats = listOf(0.0, 2.0, 4.0, 16.0),
                beats = listOf(92.0, 92.5, 93.0, 93.5, 94.0, 94.5, 95.0, 95.5, 96.0, 96.5, 97.0)),
            structure = AnalysisStructure(listOf(AnalysisSegment(16.0, 34.0, "verse"), AnalysisSegment(91.0, 100.0, "outro"))),
            dsp = AnalysisDsp(rmsDbfs = AnalysisCurve(0.1, List(1000) { if (it in 945..970) -26.0 else -12.0 })),
            stems = AnalysisStems(0.1, List(1000) { it in 157..183 || it in 970..989 }),
        ))
        val hints = AutoMixHints.forSingleRepeat(original, 100_000)
        assertEquals(AutoMixHints.Strategy.Phrase, hints.strategy)
        assertEquals(95_500, hints.endMs)
        assertEquals(15_650, hints.incoming.cueMs)
        assertEquals(95_150, hints.outgoing.cueMs)
    }

    @Test
    fun repeatOneCanHandOffOnTheNextBeatAfterTheLastAccent() {
        val original = analysis(AnalysisFeatures(
            rhythm = AnalysisRhythm(bpm = 120.0, confidence = 0.95, downbeats = listOf(0.6, 2.6), beats = listOf(96.0, 96.5)),
            dsp = AnalysisDsp(
                rmsDbfs = AnalysisCurve(0.1, List(1000) { if (it >= 969) -28.0 else -12.0 }),
                silence = listOf(AnalysisInterval(0.0, 0.5)),
            ),
            stems = AnalysisStems(0.1, List(1000) { false }),
        ))
        val hints = AutoMixHints.forSingleRepeat(original, 100_000)
        assertEquals(AutoMixHints.Strategy.Beats, hints.strategy)
        assertEquals(96_900, hints.outgoing.cueMs)
        assertEquals(500, hints.incoming.cueMs)
        assertEquals(97_000, hints.endMs)
    }

    private fun analysis(features: AnalysisFeatures) = TrackAnalysis(1, 100.0, features)

    private fun rhythm(vararg downbeats: Double) =
        AnalysisRhythm(bpm = 120.0, confidence = 0.95, downbeats = downbeats.toList())

    private fun drums(active: (Int) -> Boolean) =
        AnalysisStems(0.1, List(1000) { false },
            energyDbfs = mapOf("drums" to List(1000) { if (active(it)) -14.0 else -58.0 }))
}
