// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.SPATIAL_ROOM_STRENGTH_KEY
import com.mocharealm.bell.domain.playback.roomTailStrength
import com.mocharealm.bell.domain.playback.spatialAudioSettings
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest
import kotlin.test.Test
import kotlin.test.assertEquals

class SpatialAudioPreferencesTest {
    @Test
    fun roomStrengthDefaultsToDryAndIgnoresUnrelatedSwitches() = runTest {
        val key = SPATIAL_ROOM_STRENGTH_KEY
        val changes = flowOf(
            emptyMap(),
            mapOf(key to "NaN"),
            mapOf(key to "-8"),
            mapOf(key to "40"),
            mapOf(key to "40", "audio.spatialAudio.enabled" to "true"),
            mapOf(key to "260"),
            mapOf(key to "0"),
        ).roomTailStrength().toList()

        assertEquals(listOf(0f, 0.4f, 1f, 0f), changes)
    }

    @Test
    fun gatesSavedTrackingPreferenceAndIgnoresUnrelatedUpdates() = runTest {
        val enabled = "audio.spatialAudio.enabled"
        val tracking = "audio.spatialAudio.headTracking"
        val changes = flowOf(
            emptyMap(),
            mapOf(tracking to "true"),
            mapOf(enabled to "true"),
            mapOf(enabled to "true", tracking to "true"),
            mapOf(enabled to "true", tracking to "true", "audio.soundCheck" to "false"),
            mapOf(enabled to "false", tracking to "true"),
            mapOf(enabled to "true", tracking to "true"),
        ).spatialAudioSettings().toList()

        assertEquals(
            listOf(false to false, true to false, true to true, false to false, true to true),
            changes,
        )
    }
}
