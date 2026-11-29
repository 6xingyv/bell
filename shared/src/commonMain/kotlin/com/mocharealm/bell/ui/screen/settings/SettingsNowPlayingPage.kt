// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_always
import com.mocharealm.bell.resources.settings_audio_reactive_background
import com.mocharealm.bell.resources.settings_audio_reactive_help
import com.mocharealm.bell.resources.settings_automatic
import com.mocharealm.bell.resources.settings_background
import com.mocharealm.bell.resources.settings_blur_effect
import com.mocharealm.bell.resources.settings_dynamic_background
import com.mocharealm.bell.resources.settings_karaoke_lyrics
import com.mocharealm.bell.resources.settings_lyrics
import com.mocharealm.bell.resources.settings_lyrics_style
import com.mocharealm.bell.resources.settings_now_playing
import com.mocharealm.bell.resources.settings_off
import com.mocharealm.bell.resources.settings_phonetics_preference
import com.mocharealm.bell.resources.settings_plus
import com.mocharealm.bell.resources.settings_plus_effect
import com.mocharealm.bell.resources.settings_translation_language
import com.mocharealm.bell.resources.settings_vibrant
import com.mocharealm.bell.ui.composables.isVibrantPlusSupported
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.Routes
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun NowPlayingSettings(
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.settings_now_playing)
    val plus = stringResource(Res.string.settings_plus_effect)
    val plusLabel = stringResource(Res.string.settings_plus)
    val vibrant = stringResource(Res.string.settings_vibrant)
    val lyrics = stringResource(Res.string.settings_lyrics)
    val style = stringResource(Res.string.settings_lyrics_style)
    val karaoke = stringResource(Res.string.settings_karaoke_lyrics)
    val blur = stringResource(Res.string.settings_blur_effect)
    val translationLanguage = stringResource(Res.string.settings_translation_language)
    val phonetics = stringResource(Res.string.settings_phonetics_preference)
    val automatic = stringResource(Res.string.settings_automatic)
    val always = stringResource(Res.string.settings_always)
    val off = stringResource(Res.string.settings_off)
    val background = stringResource(Res.string.settings_background)
    val dynamicBackground = stringResource(Res.string.settings_dynamic_background)
    val audioReactive = stringResource(Res.string.settings_audio_reactive_background)
    val audioReactiveHelp = stringResource(Res.string.settings_audio_reactive_help)

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "now-playing-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    SettingsChoiceRow(
                        title = plus,
                        value =
                            if (preferences["player.plusEffect"] == "vibrant") "vibrant"
                            else "plus",
                        options = listOf(plusLabel to "plus", vibrant to "vibrant"),
                        foreground = foreground,
                        secondary = secondary,
                        preferenceKey = "player.plusEffect",
                        enabled = isVibrantPlusSupported(),
                        showTopSeparator = false,
                    )
                }
                SettingsSection(lyrics, secondary) {
                    SettingsGroup(groupColor) {
                        val navigation = LocalSettingsNavigation.current
                        SettingsListRow(
                            title = style,
                            onClick = {
                                navigation.navigate(
                                    Routes.settingsPreference(navigation.route, "lyrics.style")
                                )
                            },
                            showDisclosure = true,
                            showTopSeparator = false,
                        )
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            karaoke,
                            preferences["lyrics.karaokeWhenAvailable"] != "false",
                            foreground,
                            secondary,
                        ) {
                            setPreference("lyrics.karaokeWhenAvailable", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            blur,
                            preferences["lyrics.blurEffect"] != "false",
                            foreground,
                            secondary,
                        ) {
                            setPreference("lyrics.blurEffect", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsLocaleChoiceRow(
                            title = translationLanguage,
                            value = preferences["lyrics.translationLanguage"] ?: "system",
                            displayLocaleTag = preferences["general.language"] ?: "system",
                            preferenceKey = "lyrics.translationLanguage",
                        )
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = phonetics,
                            value = preferences["lyrics.phonetics"] ?: "automatic",
                            options =
                                listOf(
                                    automatic to "automatic",
                                    off to "off",
                                    always to "always",
                                ),
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "lyrics.phonetics",
                        )
                    }
                }
                SettingsSection(background, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsToggleRow(
                            dynamicBackground,
                            preferences["player.dynamicBackground"] != "false",
                            foreground,
                            secondary,
                            showTopSeparator = false,
                        ) {
                            setPreference("player.dynamicBackground", it.toString())
                        }
                        SettingsDivider(dark)
                        SettingsToggleRow(
                            audioReactive,
                            preferences["player.audioReactiveBackground"] == "true",
                            foreground,
                            secondary,
                            enabled = preferences["player.dynamicBackground"] != "false",
                        ) {
                            setPreference("player.audioReactiveBackground", it.toString())
                        }
                    }
                    SettingsFooter(audioReactiveHelp)
                }
            }
        }
    }
}
