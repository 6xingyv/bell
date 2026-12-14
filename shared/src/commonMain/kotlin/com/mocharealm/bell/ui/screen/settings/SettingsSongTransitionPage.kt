// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.playback.CROSSFADE_SECONDS
import com.mocharealm.bell.domain.playback.CROSSFADE_SECONDS_RANGE
import com.mocharealm.bell.domain.playback.LAST_SONG_TRANSITION_STYLE
import com.mocharealm.bell.domain.playback.SONG_TRANSITION
import com.mocharealm.bell.domain.playback.SongTransition
import com.mocharealm.bell.domain.playback.crossfadeSeconds
import com.mocharealm.bell.domain.playback.songTransition
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.automix
import com.mocharealm.bell.resources.settings_automix_description
import com.mocharealm.bell.resources.settings_crossfade
import com.mocharealm.bell.resources.settings_crossfade_description
import com.mocharealm.bell.resources.settings_crossfade_duration
import com.mocharealm.bell.resources.settings_crossfade_seconds
import com.mocharealm.bell.resources.settings_off
import com.mocharealm.bell.resources.settings_song_transitions
import com.mocharealm.bell.resources.settings_song_transitions_description
import com.mocharealm.bell.resources.settings_transition_style
import com.mocharealm.bell.resources.settings_transition_style_footer
import com.mocharealm.bell.ui.composables.BellSlider
import com.mocharealm.bell.ui.nav.MusicPage
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun songTransitionLabel(style: SongTransition): String =
    stringResource(
        when (style) {
            SongTransition.Off -> Res.string.settings_off
            SongTransition.Crossfade -> Res.string.settings_crossfade
            SongTransition.AutoMix -> Res.string.automix
        },
    )

@Composable
internal fun SongTransitionSettings(
    autoMix: Boolean,
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    foreground: Color,
    secondary: Color,
    groupColor: Color,
    dark: Boolean,
) {
    val title = stringResource(Res.string.settings_song_transitions)
    val selected =
        preferences.songTransition() ?: if (autoMix) SongTransition.AutoMix else SongTransition.Off
    val enabled = selected != SongTransition.Off
    val lastStyle =
        if (preferences[LAST_SONG_TRANSITION_STYLE] == SongTransition.AutoMix.preference)
            SongTransition.AutoMix
        else SongTransition.Crossfade

    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "song-transition-settings") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                Column {
                    SettingsGroup(groupColor) {
                        SettingsToggleRow(
                            title,
                            enabled,
                            foreground,
                            secondary,
                            showTopSeparator = false,
                        ) { checked ->
                            if (checked) {
                                setPreference(SONG_TRANSITION, lastStyle.preference)
                            } else if (enabled) {
                                setPreference(LAST_SONG_TRANSITION_STYLE, selected.preference)
                                setPreference(SONG_TRANSITION, SongTransition.Off.preference)
                            }
                        }
                    }
                    SettingsFooter(stringResource(Res.string.settings_song_transitions_description))
                }
                if (enabled) {
                    SettingsSection(stringResource(Res.string.settings_transition_style), secondary) {
                        SettingsGroup(groupColor) {
                            SettingsSelectionRow(
                                multilineSubtitle = true,
                                title = songTransitionLabel(SongTransition.Crossfade),
                                subtitle =
                                    stringResource(Res.string.settings_crossfade_description),
                                selected = selected == SongTransition.Crossfade,
                                showTopSeparator = false,
                            ) {
                                setPreference(SONG_TRANSITION, SongTransition.Crossfade.preference)
                            }
                            SettingsDivider(dark)
                            SettingsSelectionRow(
                                multilineSubtitle = true,
                                title = songTransitionLabel(SongTransition.AutoMix),
                                subtitle =
                                    stringResource(Res.string.settings_automix_description),
                                selected = selected == SongTransition.AutoMix,
                            ) {
                                setPreference(SONG_TRANSITION, SongTransition.AutoMix.preference)
                            }
                        }
                        SettingsFooter(
                            stringResource(Res.string.settings_transition_style_footer),
                            learnMoreUrl = "https://github.com/6xingyv/bell-music-analysis",
                        )
                    }
                }
                if (selected == SongTransition.Crossfade) {
                    val savedSeconds = preferences.crossfadeSeconds()
                    var seconds by remember(savedSeconds) { mutableIntStateOf(savedSeconds) }
                    SettingsGroup(groupColor) {
                        SettingsListRow(
                            title = stringResource(Res.string.settings_crossfade_duration),
                            detail =
                                pluralStringResource(Res.plurals.settings_crossfade_seconds, seconds, seconds),
                            showTopSeparator = false,
                        )
                        Box(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 8.dp)) {
                            BellSlider(
                                value = seconds.toFloat(),
                                change = { seconds = it.roundToInt().coerceIn(CROSSFADE_SECONDS_RANGE) },
                                range =
                                    CROSSFADE_SECONDS_RANGE.first.toFloat()..
                                        CROSSFADE_SECONDS_RANGE.last.toFloat(),
                                finished = {
                                    if (seconds != savedSeconds)
                                        setPreference(CROSSFADE_SECONDS, seconds.toString())
                                },
                            )
                        }
                    }
                }
            }
        }
    }
}
