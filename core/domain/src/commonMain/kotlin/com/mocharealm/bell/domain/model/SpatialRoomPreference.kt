// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

const val SPATIAL_ROOM_STRENGTH_KEY = "audio.spatialAudio.roomStrength"
val spatialRoomStrengthRange: IntRange = 0..100

fun Map<String, String>.spatialRoomStrengthPercent(): Int =
    get(SPATIAL_ROOM_STRENGTH_KEY)?.toIntOrNull()?.coerceIn(spatialRoomStrengthRange) ?: 0
