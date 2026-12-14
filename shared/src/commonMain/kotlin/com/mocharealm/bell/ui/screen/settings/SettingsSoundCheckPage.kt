// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_album
import com.mocharealm.bell.resources.settings_album_normalization_description
import com.mocharealm.bell.resources.settings_automatic
import com.mocharealm.bell.resources.settings_decide_by_playback_queue
import com.mocharealm.bell.resources.settings_normalization_mode
import com.mocharealm.bell.resources.settings_sound_check_description
import com.mocharealm.bell.resources.settings_track
import com.mocharealm.bell.resources.settings_track_normalization_description
import com.mocharealm.bell.resources.sound_check
import com.mocharealm.bell.ui.nav.MusicPage
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun SoundCheckSettings(
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.sound_check)
    val description = stringResource(Res.string.settings_sound_check_description)
    val mode = stringResource(Res.string.settings_normalization_mode)
    val automatic = stringResource(Res.string.settings_automatic)
    val album = stringResource(Res.string.settings_album)
    val track = stringResource(Res.string.settings_track)
    val decideByQueue = stringResource(Res.string.settings_decide_by_playback_queue)
    val albumDescription = stringResource(Res.string.settings_album_normalization_description)
    val trackDescription = stringResource(Res.string.settings_track_normalization_description)

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "sound-check-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    SettingsGroup(groupColor) {
                        SettingsToggleRow(
                            title,
                            preferences["audio.soundCheck"] != "false",
                            foreground,
                            secondary,
                            showTopSeparator = false,
                        ) {
                            setPreference("audio.soundCheck", it.toString())
                        }
                    }
                    SettingsFooter(description)
                }
                if (preferences["audio.soundCheck"] != "false") {
                    Column {
                        SettingsSection(mode, secondary) {
                            SettingsGroup(groupColor) {
                                SettingsSelectionRow(
                                    multilineSubtitle = true,
                                    title = automatic,
                                    subtitle = decideByQueue,
                                    selected =
                                        (preferences["audio.soundCheckMode"] ?: "automatic") ==
                                            "automatic",
                                    showTopSeparator = false,
                                ) {
                                    setPreference("audio.soundCheckMode", "automatic")
                                }
                                SettingsDivider(dark)
                                SettingsSelectionRow(
                                    multilineSubtitle = true,
                                    title = album,
                                    subtitle = albumDescription,
                                    selected = preferences["audio.soundCheckMode"] == "album",
                                ) {
                                    setPreference("audio.soundCheckMode", "album")
                                }
                                SettingsDivider(dark)
                                SettingsSelectionRow(
                                    multilineSubtitle = true,
                                    title = track,
                                    subtitle = trackDescription,
                                    selected = preferences["audio.soundCheckMode"] == "track",
                                ) {
                                    setPreference("audio.soundCheckMode", "track")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
