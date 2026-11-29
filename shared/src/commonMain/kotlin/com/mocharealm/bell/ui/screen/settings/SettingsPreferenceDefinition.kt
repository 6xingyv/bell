// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable
import androidx.compose.runtime.cache
import androidx.compose.runtime.key
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.home
import com.mocharealm.bell.resources.library
import com.mocharealm.bell.resources.settings_always
import com.mocharealm.bell.resources.settings_animated_art
import com.mocharealm.bell.resources.settings_artworks
import com.mocharealm.bell.resources.settings_automatic
import com.mocharealm.bell.resources.settings_cellular_streaming
import com.mocharealm.bell.resources.settings_crossfade
import com.mocharealm.bell.resources.settings_dark
import com.mocharealm.bell.resources.settings_downloads
import com.mocharealm.bell.resources.settings_first_screen
import com.mocharealm.bell.resources.settings_high_quality
import com.mocharealm.bell.resources.settings_language
import com.mocharealm.bell.resources.settings_light
import com.mocharealm.bell.resources.settings_low_quality
import com.mocharealm.bell.resources.settings_medium_quality
import com.mocharealm.bell.resources.settings_off
import com.mocharealm.bell.resources.settings_original_quality
import com.mocharealm.bell.resources.settings_phonetics_preference
import com.mocharealm.bell.resources.settings_plus
import com.mocharealm.bell.resources.settings_plus_effect
import com.mocharealm.bell.resources.settings_song_transitions
import com.mocharealm.bell.resources.settings_streaming_music
import com.mocharealm.bell.resources.settings_system
import com.mocharealm.bell.resources.settings_theme
import com.mocharealm.bell.resources.settings_translation_language
import com.mocharealm.bell.resources.settings_vibrant
import com.mocharealm.bell.resources.settings_wifi_only
import com.mocharealm.bell.resources.settings_wifi_streaming
import com.mocharealm.bell.ui.composables.isVibrantPlusSupported
import org.jetbrains.compose.resources.stringResource

internal data class SettingsPreferenceDefinition(
    val title: String,
    val defaultValue: String,
    val options: List<Pair<String, String>>,
)

@Composable
internal fun settingsPreferenceDefinition(key: String): SettingsPreferenceDefinition? {
    val off = stringResource(Res.string.settings_off)
    val high = stringResource(Res.string.settings_high_quality)
    val low = stringResource(Res.string.settings_low_quality)
    val medium = stringResource(Res.string.settings_medium_quality)
    val original = stringResource(Res.string.settings_original_quality)
    val home = stringResource(Res.string.home)
    val library = stringResource(Res.string.library)
    val system = stringResource(Res.string.settings_system)
    val light = stringResource(Res.string.settings_light)
    val dark = stringResource(Res.string.settings_dark)
    val automatic = stringResource(Res.string.settings_automatic)
    val always = stringResource(Res.string.settings_always)
    val wifiOnly = stringResource(Res.string.settings_wifi_only)
    val cache = listOf("256 MB", "512 MB", "1 GB", "2 GB")
    return when (key) {
        "audio.transitions" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_song_transitions),
                "off",
                listOf(off to "off", stringResource(Res.string.settings_crossfade) to "crossfade"),
            )
        "data.cellularQuality" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_cellular_streaming),
                "high",
                listOf(low to "low", medium to "medium", high to "high", original to "original"),
            )
        "data.wifiQuality" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_wifi_streaming),
                "original",
                listOf(low to "low", medium to "medium", high to "high", original to "original"),
            )
        "data.downloadQuality" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_downloads),
                "original",
                listOf(low to "low", medium to "medium", high to "high", original to "original"),
            )
        "data.artworkCache" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_artworks),
                "1 GB",
                cache.map { it to it },
            )
        "data.streamingCache" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_streaming_music),
                "3 GB",
                listOf("512 MB", "1 GB", "2 GB", "3 GB", "5 GB").map { it to it },
            )
        "general.firstScreen" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_first_screen),
                "library",
                listOf(library to "library", home to "home"),
            )
        "general.theme" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_theme),
                "system",
                listOf(system to "system", light to "light", dark to "dark"),
            )
        "general.language" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_language),
                "system",
                emptyList(),
            )
        "general.animatedArtWifi" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_animated_art),
                "true",
                listOf(wifiOnly to "true", always to "false"),
            )
        "player.plusEffect" ->
            if (!isVibrantPlusSupported()) null
            else
                SettingsPreferenceDefinition(
                    stringResource(Res.string.settings_plus_effect),
                    "plus",
                    listOf(
                        stringResource(Res.string.settings_plus) to "plus",
                        stringResource(Res.string.settings_vibrant) to "vibrant",
                    ),
                )
        "lyrics.translationLanguage" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_translation_language),
                "system",
                emptyList(),
            )
        "lyrics.phonetics" ->
            SettingsPreferenceDefinition(
                stringResource(Res.string.settings_phonetics_preference),
                "automatic",
                listOf(automatic to "automatic", off to "off", always to "always"),
            )
        else -> null
    }
}
