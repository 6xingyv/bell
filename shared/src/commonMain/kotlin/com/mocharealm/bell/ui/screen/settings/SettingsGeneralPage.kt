// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.home
import com.mocharealm.bell.resources.library
import com.mocharealm.bell.resources.settings_always
import com.mocharealm.bell.resources.settings_animated_art
import com.mocharealm.bell.resources.settings_animated_art_help
import com.mocharealm.bell.resources.settings_dark
import com.mocharealm.bell.resources.settings_first_screen
import com.mocharealm.bell.resources.settings_general
import com.mocharealm.bell.resources.settings_language
import com.mocharealm.bell.resources.settings_light
import com.mocharealm.bell.resources.settings_system
import com.mocharealm.bell.resources.settings_theme
import com.mocharealm.bell.resources.settings_wifi_only
import com.mocharealm.bell.ui.nav.MusicPage
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun GeneralSettings(
    preferences: Map<String, String>,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.settings_general)
    val firstScreen = stringResource(Res.string.settings_first_screen)
    val theme = stringResource(Res.string.settings_theme)
    val language = stringResource(Res.string.settings_language)
    val animatedArt = stringResource(Res.string.settings_animated_art)
    val animatedArtHelp = stringResource(Res.string.settings_animated_art_help)
    val home = stringResource(Res.string.home)
    val library = stringResource(Res.string.library)
    val system = stringResource(Res.string.settings_system)
    val light = stringResource(Res.string.settings_light)
    val darkLabel = stringResource(Res.string.settings_dark)
    val always = stringResource(Res.string.settings_always)
    val wifiOnly = stringResource(Res.string.settings_wifi_only)

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "general-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    SettingsChoiceRow(
                        title = firstScreen,
                        value = preferences["general.firstScreen"] ?: "library",
                        options = listOf(library to "library", home to "home"),
                        foreground = foreground,
                        secondary = secondary,
                        preferenceKey = "general.firstScreen",
                        showTopSeparator = false,
                    )
                }
                SettingsGroup(groupColor) {
                    SettingsDivider(dark)
                    SettingsChoiceRow(
                        title = theme,
                        value = preferences["general.theme"] ?: "system",
                        options = listOf(system to "system", light to "light", darkLabel to "dark"),
                        foreground = foreground,
                        secondary = secondary,
                        preferenceKey = "general.theme",
                        showTopSeparator = false,
                    )
                    SettingsDivider(dark)
                    SettingsLocaleChoiceRow(
                        title = language,
                        value = preferences["general.language"] ?: "system",
                        displayLocaleTag = preferences["general.language"] ?: "system",
                        preferenceKey = "general.language",
                    )
                }
                Column {
                    SettingsGroup(groupColor) {
                        SettingsDivider(dark)
                        SettingsChoiceRow(
                            title = animatedArt,
                            value = preferences["general.animatedArtWifi"] ?: "true",
                            options = listOf(wifiOnly to "true", always to "false"),
                            foreground = foreground,
                            secondary = secondary,
                            preferenceKey = "general.animatedArtWifi",
                            enabled = false,
                            showTopSeparator = false,
                        )
                    }
                    SettingsFooter(animatedArtHelp)
                }
            }
        }
    }
}
