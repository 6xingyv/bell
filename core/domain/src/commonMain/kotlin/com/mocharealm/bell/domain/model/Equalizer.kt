// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

const val EQUALIZER_ENABLED = "audio.equalizer.enabled"
const val EQUALIZER_PROFILE = "audio.equalizer.profile"
private val presets =
    mapOf(
        "flat" to listOf(0, 0, 0, 0, 0),
        "classical" to listOf(4, 2, 0, 2, 4),
        "jazz" to listOf(4, 2, -2, 2, 5),
        "pop" to listOf(-1, 2, 4, 1, -2),
        "rock" to listOf(5, 3, -1, 3, 5),
    )

fun equalizerBands(profile: String): List<Int> =
    presets[profile]
        ?: profile
            .removePrefix("custom:")
            .split(',')
            .mapNotNull(String::toIntOrNull)
            .takeIf { it.size == 5 }
            ?.map { it.coerceIn(-12, 12) }
        ?: presets.getValue("flat")

data class Equalizer(val gainsDb: List<Int>) {
    init {
        require(gainsDb.size == 5 && gainsDb.all { it in -12..12 })
    }
}

fun readEqualizer(preferences: Map<String, String>): Equalizer? =
    if (preferences[EQUALIZER_ENABLED] == "true")
        Equalizer(equalizerBands(preferences[EQUALIZER_PROFILE] ?: "flat"))
    else null
