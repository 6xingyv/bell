// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.playback.AudioOutputController
import com.mocharealm.bell.domain.playback.AudioOutputInfo
import com.mocharealm.bell.domain.playback.OutputLayout
import com.mocharealm.bell.domain.playback.OutputPcm
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_automatic
import com.mocharealm.bell.resources.settings_native_output
import com.mocharealm.bell.resources.settings_output
import com.mocharealm.bell.resources.settings_output_applying
import com.mocharealm.bell.resources.settings_output_backend
import com.mocharealm.bell.resources.settings_output_callback
import com.mocharealm.bell.resources.settings_output_device
import com.mocharealm.bell.resources.settings_output_endpoint
import com.mocharealm.bell.resources.settings_output_format
import com.mocharealm.bell.resources.settings_output_latency
import com.mocharealm.bell.resources.settings_output_layout
import com.mocharealm.bell.resources.settings_output_layout_hint
import com.mocharealm.bell.resources.settings_output_mix
import com.mocharealm.bell.resources.settings_output_mono
import com.mocharealm.bell.resources.settings_output_rejected
import com.mocharealm.bell.resources.settings_output_save_failed
import com.mocharealm.bell.resources.settings_output_stereo
import com.mocharealm.bell.resources.settings_output_stream
import com.mocharealm.bell.resources.settings_output_unavailable
import com.mocharealm.bell.ui.nav.MusicPage
import kotlinx.coroutines.delay
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun OutputLayout.label(): String = when (this) {
    OutputLayout.Automatic -> stringResource(Res.string.settings_automatic)
    OutputLayout.Mono -> stringResource(Res.string.settings_output_mono)
    OutputLayout.Stereo -> stringResource(Res.string.settings_output_stereo)
    else -> key
}

@Composable
private fun OutputPcm.description(showEncoding: Boolean = true): String {
    if (rateHz <= 0 || channels <= 0) return stringResource(Res.string.settings_output_unavailable)
    val pcm = stringResource(Res.string.settings_output_format, rateHz, channels)
    return if (!showEncoding || encoding == null) pcm else "$pcm · $encoding"
}

@Composable
internal fun OutputSettings(output: AudioOutputController, secondary: Color, groupColor: Color) {
    val title = stringResource(Res.string.settings_output)
    val selection by output.state.collectAsState()
    MusicPage(title, largeTitle = false, horizontalInset = 20.dp, alwaysShowTopBarTitle = true) {
        item(key = "audio-output-content") {
            var info by remember(output) { mutableStateOf<AudioOutputInfo?>(null) }
            // No monitoring in the player or audio callback. Refresh only while this item is
            // composed, on a live UI frame, and immediately after a route change.
            LaunchedEffect(output, selection) {
                info = null
                if (selection.applying) return@LaunchedEffect
                while (true) {
                    withFrameNanos { }
                    info = output.snapshot()
                    delay(2000)
                }
            }
            Column(verticalArrangement = Arrangement.spacedBy(24.dp)) {
                SettingsSection(stringResource(Res.string.settings_native_output), secondary) {
                    SettingsGroup(groupColor) {
                        val current = info
                        if (current == null) {
                            SettingsListRow(
                                title = stringResource(
                                    if (selection.applying) Res.string.settings_output_applying
                                    else Res.string.settings_output_unavailable
                                ),
                                showTopSeparator = false,
                            )
                        } else {
                            OutputDetails(current)
                        }
                    }
                }
                SettingsSection(stringResource(Res.string.settings_output_layout), secondary) {
                    SettingsGroup(groupColor) {
                        for (layout in OutputLayout.entries) {
                            val checked = selection.layout == layout
                            SettingsSelectionRow(
                                title = layout.label(),
                                selected = checked,
                                showTopSeparator = layout != OutputLayout.Automatic,
                                modifier = Modifier.semantics { selected = checked },
                            ) { output.select(layout) }
                        }
                    }
                    selection.rejected?.let {
                        SettingsFooter(stringResource(Res.string.settings_output_rejected, it.label()))
                    }
                    if (selection.saveFailed) {
                        SettingsFooter(stringResource(Res.string.settings_output_save_failed))
                    }
                    SettingsFooter(stringResource(Res.string.settings_output_layout_hint))
                }
            }
        }
    }
}

@Composable
private fun OutputDetails(info: AudioOutputInfo) {
    val unavailable = stringResource(Res.string.settings_output_unavailable)
    SettingsListRow(
        title = stringResource(Res.string.settings_output_backend),
        detail = info.backend.ifBlank { unavailable },
        showTopSeparator = false,
    )
    SettingsListRow(
        title = stringResource(Res.string.settings_output_device),
        subtitle = info.device ?: unavailable,
        multilineSubtitle = true,
    )
    SettingsListRow(
        title = stringResource(Res.string.settings_output_callback),
        subtitle = info.callback.description(),
        multilineSubtitle = true,
    )
    SettingsListRow(
        title = stringResource(Res.string.settings_output_stream),
        subtitle = info.stream.description(),
        multilineSubtitle = true,
    )
    SettingsListRow(
        title = stringResource(Res.string.settings_output_mix),
        subtitle = info.systemMix?.description() ?: unavailable,
        multilineSubtitle = true,
    )
    SettingsListRow(
        title = stringResource(Res.string.settings_output_endpoint),
        subtitle = info.endpoint?.description(showEncoding = false) ?: unavailable,
        multilineSubtitle = true,
    )
    SettingsListRow(
        title = stringResource(Res.string.settings_output_latency),
        detail = info.presentationDelayNs?.let { "${it / 1_000_000} ms" } ?: unavailable,
    )
}
