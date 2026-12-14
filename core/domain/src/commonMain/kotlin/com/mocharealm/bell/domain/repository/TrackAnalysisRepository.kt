// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.repository

import com.mocharealm.bell.domain.model.Session
import kotlinx.serialization.Serializable

@Serializable
data class TrackAnalysis(val schemaVersion: Int, val duration: Double, val features: AnalysisFeatures)

@Serializable
data class AnalysisFeatures(
    val rhythm: AnalysisRhythm? = null,
    val key: AnalysisKey? = null,
    val cues: AnalysisCues? = null,
    val structure: AnalysisStructure? = null,
    val stems: AnalysisStems? = null,
    val dsp: AnalysisDsp? = null,
    val loopMatches: List<AnalysisLoopMatch> = emptyList(),
    val shortHooks: List<AnalysisLoopMatch> = emptyList(),
)

@Serializable
data class AnalysisLoopMatch(val outgoing: Double, val incoming: Double, val score: Double)

@Serializable
data class AnalysisRhythm(
    val bpm: Double? = null,
    val confidence: Double? = null,
    val downbeats: List<Double> = emptyList(),
    val localTempo: List<LocalTempo> = emptyList(),
    val beats: List<Double> = emptyList(),
)

@Serializable
data class LocalTempo(val at: Double, val bpm: Double)

@Serializable
data class AnalysisKey(val global: KeyEstimate? = null, val local: List<LocalKey> = emptyList())

@Serializable
data class KeyEstimate(val key: String, val confidence: Double)

@Serializable
data class LocalKey(val start: Double, val end: Double, val key: String, val confidence: Double)

@Serializable
data class AnalysisCues(val points: List<AnalysisCue> = emptyList())

@Serializable
data class AnalysisCue(val at: Double, val confidence: Double)

@Serializable
data class AnalysisStructure(val segments: List<AnalysisSegment> = emptyList())

@Serializable
data class AnalysisSegment(val start: Double, val end: Double, val type: String)

@Serializable
data class AnalysisStems(
    val step: Double,
    val vocalActivity: List<Boolean> = emptyList(),
    val energyDbfs: Map<String, List<Double>> = emptyMap(),
)

@Serializable
data class AnalysisDsp(
    val rmsDbfs: AnalysisCurve? = null,
    val silence: List<AnalysisInterval> = emptyList(),
    val integratedLufs: Double? = null,
    val spectrumDb: AnalysisSpectrum? = null,
)

@Serializable
data class AnalysisSpectrum(
    val step: Double,
    val edgesHz: List<Double>,
    val values: List<List<Double>>,
)

@Serializable
data class AnalysisCurve(val step: Double, val values: List<Double>)

@Serializable
data class AnalysisInterval(val start: Double, val end: Double)

fun interface TrackAnalysisRepository {
    suspend fun trackAnalysis(session: Session, itemId: String): TrackAnalysis?
}
