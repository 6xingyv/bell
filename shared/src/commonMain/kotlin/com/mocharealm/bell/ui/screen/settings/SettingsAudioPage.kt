// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.playback.AudioOutputController
import com.mocharealm.bell.domain.playback.SongTransition
import com.mocharealm.bell.domain.playback.songTransition
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_audio
import com.mocharealm.bell.resources.settings_audio_engine
import com.mocharealm.bell.resources.settings_automatic
import com.mocharealm.bell.resources.settings_decoder
import com.mocharealm.bell.resources.settings_equalizer
import com.mocharealm.bell.resources.settings_ffmpeg
import com.mocharealm.bell.resources.settings_off
import com.mocharealm.bell.resources.settings_on
import com.mocharealm.bell.resources.settings_output
import com.mocharealm.bell.resources.settings_song_transitions
import com.mocharealm.bell.resources.settings_spatial_audio
import com.mocharealm.bell.resources.sound_check
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.Routes
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AudioSettings(
    autoMix: Boolean,
    outputController: AudioOutputController,
    preferences: Map<String, String>,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
    navigate: (String) -> Unit,
) {
    val selection by outputController.state.collectAsState()
    val title = stringResource(Res.string.settings_audio)
    val equalizer = stringResource(Res.string.settings_equalizer)
    val soundCheck = stringResource(Res.string.sound_check)
    val transitions = stringResource(Res.string.settings_song_transitions)
    val engine = stringResource(Res.string.settings_audio_engine)
    val off = stringResource(Res.string.settings_off)
    val decoder = stringResource(Res.string.settings_decoder)
    val spatial = stringResource(Res.string.settings_spatial_audio)
    val output = stringResource(Res.string.settings_output)
    val on = stringResource(Res.string.settings_on)

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "audio-settings-content") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    SettingsValueRow(
                        equalizer,
                        if (preferences["audio.equalizer.enabled"] == "true") on else off,
                        foreground,
                        secondary,
                        disclosure = true,
                        showTopSeparator = false,
                        onClick = {
                            navigate(Routes.settingsInfo(Routes.SettingsAudio, "equalizer"))
                        },
                    )
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        soundCheck,
                        null,
                        foreground,
                        foreground,
                        secondary,
                        value =
                            if (preferences["audio.soundCheck"] == "false") off
                            else stringResource(Res.string.settings_automatic),
                    ) {
                        navigate(Routes.SettingsSoundCheck)
                    }
                    SettingsDivider(dark)
                    SettingsNavigationRow(
                        title = transitions,
                        symbol = null,
                        tileColor = foreground,
                        foreground = foreground,
                        secondary = secondary,
                        value = songTransitionLabel(
                            preferences.songTransition() ?: if (autoMix) SongTransition.AutoMix
                            else SongTransition.Off,
                        ),
                    ) {
                        navigate(Routes.SettingsSongTransitions)
                    }
                }
                SettingsSection(engine, secondary) {
                    SettingsGroup(groupColor) {
                        SettingsValueRow(
                            decoder,
                            stringResource(Res.string.settings_ffmpeg),
                            foreground,
                            secondary,
                            disclosure = true,
                            enabled = false,
                            showTopSeparator = false,
                            onClick = {
                                navigate(Routes.settingsInfo(Routes.SettingsAudio, "decoder"))
                            },
                        )
                        SettingsDivider(dark)
                        SettingsValueRow(
                            spatial,
                            if (supportsSpatialAudioPreferences && preferences[SpatialAudioEnabledKey] == "true") on
                            else off,
                            foreground,
                            secondary,
                            disclosure = true,
                            onClick = { navigate(Routes.SettingsSpatialAudio) },
                        )
                        SettingsDivider(dark)
                        SettingsValueRow(
                            output,
                            selection.layout.label(),
                            foreground,
                            secondary,
                            disclosure = true,
                            onClick = {
                                navigate(Routes.settingsInfo(Routes.SettingsAudio, "output"))
                            },
                        )
                    }
                }
            }
        }
    }
}
