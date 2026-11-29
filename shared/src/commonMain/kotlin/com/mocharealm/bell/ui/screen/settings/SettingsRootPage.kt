// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.height
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.about_bell
import com.mocharealm.bell.resources.name
import com.mocharealm.bell.resources.settings
import com.mocharealm.bell.resources.settings_audio
import com.mocharealm.bell.resources.settings_data
import com.mocharealm.bell.resources.settings_feedback
import com.mocharealm.bell.resources.settings_general
import com.mocharealm.bell.resources.settings_now_playing
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.Routes
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SettingsRoot(
    name: String,
    server: String,
    avatarUrl: String?,
    avatarDescription: String,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    navigate: (String) -> Unit,
) {
    val title = stringResource(Res.string.settings)
    val audio = stringResource(Res.string.settings_audio)
    val data = stringResource(Res.string.settings_data)
    val general = stringResource(Res.string.settings_general)
    val nowPlaying = stringResource(Res.string.settings_now_playing)
    val about = stringResource(Res.string.about_bell)
    val feedback = stringResource(Res.string.settings_feedback)

    MusicPage(title, largeTitle = true, horizontalInset = 20.dp) {
        item(key = "settings-root-content") {
            Column(verticalArrangement = Arrangement.spacedBy(28.dp)) {
                SettingsProfileCard(
                    name,
                    server,
                    avatarUrl,
                    avatarDescription,
                    groupColor,
                    foreground,
                    secondary,
                    onClick = { navigate(Routes.SettingsAccount) },
                )
                SettingsGroup(groupColor) {
                    SettingsNavigationRow(
                        audio,
                        "speaker.wave.2.fill",
                        Color(0xFFFF2D55),
                        foreground,
                        secondary,
                        showTopSeparator = false,
                    ) {
                        navigate(Routes.SettingsAudio)
                    }
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        data,
                        "externaldrive.fill",
                        Color(0xFF007AFF),
                        foreground,
                        secondary,
                    ) {
                        navigate(Routes.SettingsData)
                    }
                }
                SettingsGroup(groupColor) {
                    SettingsNavigationRow(
                        general,
                        "gearshape.fill",
                        Color(0xFF8E8E93),
                        foreground,
                        secondary,
                        showTopSeparator = false,
                    ) {
                        navigate(Routes.SettingsGeneral)
                    }
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        nowPlaying,
                        "music.note.list",
                        Color(0xFF00B8D4),
                        foreground,
                        secondary,
                    ) {
                        navigate(Routes.SettingsNowPlaying)
                    }
                }
                SettingsGroup(groupColor) {
                    SettingsNavigationRow(
                        about,
                        "info.circle.fill",
                        Color(0xFF34C759),
                        foreground,
                        secondary,
                        showTopSeparator = false,
                    ) {
                        navigate(Routes.SettingsAbout)
                    }
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        feedback,
                        "exclamationmark.bubble.fill",
                        Color(0xFFAF52DE),
                        foreground,
                        secondary,
                    ) {
                        navigate(Routes.SettingsFeedback)
                    }
                }
            }
        }
        item(key = "settings-root-bottom-space") { Spacer(Modifier.height(16.dp)) }
    }
}
