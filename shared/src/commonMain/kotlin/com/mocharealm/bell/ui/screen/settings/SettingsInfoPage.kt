// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.settings_addresses
import com.mocharealm.bell.resources.settings_change_avatar
import com.mocharealm.bell.resources.settings_change_avatar_hint
import com.mocharealm.bell.resources.settings_change_password
import com.mocharealm.bell.resources.settings_decoder
import com.mocharealm.bell.resources.settings_devices
import com.mocharealm.bell.resources.settings_devices_hint
import com.mocharealm.bell.resources.settings_equalizer
import com.mocharealm.bell.resources.settings_ffmpeg
import com.mocharealm.bell.resources.settings_native_output
import com.mocharealm.bell.resources.settings_off
import com.mocharealm.bell.resources.settings_on
import com.mocharealm.bell.resources.settings_output
import com.mocharealm.bell.resources.settings_password_server_hint
import com.mocharealm.bell.resources.settings_quick_connect
import com.mocharealm.bell.resources.settings_quick_connect_hint
import com.mocharealm.bell.resources.settings_server
import com.mocharealm.bell.resources.settings_spatial_audio
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.nav.MusicPage
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun settingsInfoTitle(id: String): String =
    when (id) {
        "quick-connect" -> stringResource(Res.string.settings_quick_connect)
        "devices" -> stringResource(Res.string.settings_devices)
        "change-avatar" -> stringResource(Res.string.settings_change_avatar)
        "change-password" -> stringResource(Res.string.settings_change_password)
        "server-name" -> stringResource(Res.string.settings_server)
        "server-address" -> stringResource(Res.string.settings_addresses)
        "equalizer" -> stringResource(Res.string.settings_equalizer)
        "decoder" -> stringResource(Res.string.settings_decoder)
        "spatial-audio" -> stringResource(Res.string.settings_spatial_audio)
        "output" -> stringResource(Res.string.settings_output)
        else -> ""
    }

@Composable
internal fun SettingsInfoSettings(
    id: String,
    serverName: String,
    server: String,
) {
    val title = settingsInfoTitle(id)
    val description =
        when (id) {
            "quick-connect" -> stringResource(Res.string.settings_quick_connect_hint)
            "devices" -> stringResource(Res.string.settings_devices_hint)
            "change-avatar" -> stringResource(Res.string.settings_change_avatar_hint)
            "change-password" -> stringResource(Res.string.settings_password_server_hint)
            "server-name" -> serverName
            "server-address" -> server
            "equalizer" -> stringResource(Res.string.settings_off)
            "decoder" -> stringResource(Res.string.settings_ffmpeg)
            "spatial-audio" -> stringResource(Res.string.settings_on)
            "output" -> stringResource(Res.string.settings_native_output)
            else -> ""
        }
    MusicPage(
        title,
        largeTitle = false,
        horizontalInset = 20.dp,
        alwaysShowTopBarTitle = true,
    ) {
        item(key = "settings-info-$id") {
            SettingsGroup(if (LocalMusicDark.current) Color(0xFF1C1C1E) else Color.White) {
                Box(Modifier.fillMaxWidth().padding(16.dp)) {
                    MusicText(
                        description,
                        17,
                        if (LocalMusicDark.current) Color.White else Color.Black,
                        lines = 6,
                    )
                }
            }
        }
    }
}
