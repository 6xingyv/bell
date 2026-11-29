// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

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

private const val ENABLED = "audio.equalizer.enabled"
private const val PROFILE = "audio.equalizer.profile"
private val presets =
    mapOf(
        "flat" to listOf(0, 0, 0, 0, 0),
        "classical" to listOf(4, 2, 0, 2, 4),
        "jazz" to listOf(4, 2, -2, 2, 5),
        "pop" to listOf(-1, 2, 4, 1, -2),
        "rock" to listOf(5, 3, -1, 3, 5),
    )
private val bandLabels = listOf("60 Hz", "230 Hz", "910 Hz", "3.6 kHz", "14 kHz")

private fun equalizerBands(profile: String): List<Int> =
    presets[profile]
        ?: profile
            .removePrefix("custom:")
            .split(',')
            .mapNotNull(String::toIntOrNull)
            .takeIf { it.size == bandLabels.size }
            ?.map { it.coerceIn(-12, 12) }
        ?: presets.getValue("flat")

internal fun equalizerSettings(preferences: Map<String, String>): Int {
    if (preferences[ENABLED] != "true") return 0
    val bands = equalizerBands(preferences[PROFILE] ?: "flat")
    return bands.foldIndexed(1 shl 25) { index, packed, gain ->
        packed or ((gain + 12) shl (index * 5))
    }
}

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
    val enabled = preferences[ENABLED] == "true"
    val profile = preferences[PROFILE] ?: "flat"
    var bands by remember(profile) { mutableStateOf(equalizerBands(profile)) }
    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "equalizer-settings") {
            SettingsGroup(groupColor) {
                SettingsListRow(
                    title = title,
                    showTopSeparator = false,
                    trailing = {
                        SettingsNativeSwitch(enabled, { setPreference(ENABLED, it.toString()) })
                    },
                )
                if (enabled) {
                    SettingsListRow(
                        title = presetTitle,
                        trailing = {
                            val options =
                                if (profile in titles) titles else titles + (profile to customTitle)
                            SettingsPopupSelector(profile, options) { selected ->
                                if (selected != profile) setPreference(PROFILE, selected)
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
                                        setPreference(PROFILE, "custom:" + bands.joinToString(","))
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
