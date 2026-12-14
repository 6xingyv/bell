// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

const val SONG_TRANSITION = "audio.transitions"
const val LAST_SONG_TRANSITION_STYLE = "audio.lastTransitionStyle"
const val CROSSFADE_SECONDS = "audio.crossfadeSeconds"
const val DEFAULT_TRANSITION_SECONDS = 4
val CROSSFADE_SECONDS_RANGE = 1..12

enum class SongTransition(val preference: String) {
    Off("off"),
    Crossfade("crossfade"),
    AutoMix("automix");

    fun durationMs(crossfadeSeconds: Int): Int =
        when (this) {
            Off -> 0
            Crossfade -> crossfadeSeconds.coerceIn(CROSSFADE_SECONDS_RANGE) * 1000
            AutoMix -> DEFAULT_TRANSITION_SECONDS * 1000
        }
}

fun Map<String, String>.songTransition(): SongTransition? =
    SongTransition.entries.firstOrNull { it.preference == this[SONG_TRANSITION] }

fun Map<String, String>.crossfadeSeconds(): Int =
    this[CROSSFADE_SECONDS]?.toIntOrNull()?.coerceIn(CROSSFADE_SECONDS_RANGE)
        ?: DEFAULT_TRANSITION_SECONDS
