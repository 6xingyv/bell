// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.EQUALIZER_ENABLED
import com.mocharealm.bell.domain.model.EQUALIZER_PROFILE
import com.mocharealm.bell.domain.model.equalizerBands
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_eq_classical
import com.mocharealm.bell.resources.settings_eq_custom
import com.mocharealm.bell.resources.settings_eq_flat
import com.mocharealm.bell.resources.settings_eq_gain
import com.mocharealm.bell.resources.settings_eq_jazz
import com.mocharealm.bell.resources.settings_eq_pop
import com.mocharealm.bell.resources.settings_eq_preset
import com.mocharealm.bell.resources.settings_eq_rock
import com.mocharealm.bell.resources.settings_equalizer
import com.mocharealm.bell.ui.composables.BellSlider
import com.mocharealm.bell.ui.nav.MusicPage
import kotlin.math.roundToInt
import org.jetbrains.compose.resources.stringResource

private val bandLabels = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

@Composable
internal fun EqualizerSettings(
    preferences: Map<String, String>,
    setPreference: (String, String) -> Unit,
    groupColor: Color,
) {
    val title = stringResource(Res.string.settings_equalizer)
    val presetTitle = stringResource(Res.string.settings_eq_preset)
    val customTitle = stringResource(Res.string.settings_eq_custom)
    val titles =
        mapOf(
            "flat" to stringResource(Res.string.settings_eq_flat),
            "classical" to stringResource(Res.string.settings_eq_classical),
            "jazz" to stringResource(Res.string.settings_eq_jazz),
            "pop" to stringResource(Res.string.settings_eq_pop),
            "rock" to stringResource(Res.string.settings_eq_rock),
        )
    val enabled = preferences[EQUALIZER_ENABLED] == "true"
    val profile = preferences[EQUALIZER_PROFILE] ?: "flat"
    var bands by remember(profile) { mutableStateOf(equalizerBands(profile)) }
    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "equalizer-settings") {
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsGroup(groupColor) {
                    SettingsListRow(
                        title = title,
                        showTopSeparator = false,
                        trailing = {
                            SettingsNativeSwitch(
                                enabled,
                                { setPreference(EQUALIZER_ENABLED, it.toString()) },
                            )
                        },
                    )
                }
                if (enabled) {
                    SettingsGroup(groupColor) {
                        SettingsListRow(
                            title = presetTitle,
                            showTopSeparator = false,
                            trailing = {
                                val options =
                                    if (profile in titles) titles else titles + (profile to customTitle)
                                SettingsPopupSelector(profile, options) { selected ->
                                    if (selected != profile) setPreference(EQUALIZER_PROFILE, selected)
                                }
                            },
                        )
                        bandLabels.forEachIndexed { index, label ->
                            val gain = bands[index]
                            Column {
                                SettingsListRow(
                                    title = label,
                                    detail =
                                        stringResource(Res.string.settings_eq_gain, gain.toString()),
                                )
                                Column(Modifier.padding(horizontal = 16.dp)) {
                                    BellSlider(
                                        value = gain.toFloat(),
                                        change = { value ->
                                            bands = bands.mapIndexed { i, previous ->
                                                if (i == index) value.roundToInt().coerceIn(-12, 12)
                                                else previous
                                            }
                                        },
                                        range = -12f..12f,
                                        finished = {
                                            setPreference(
                                                EQUALIZER_PROFILE,
                                                "custom:" + bands.joinToString(","),
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}
