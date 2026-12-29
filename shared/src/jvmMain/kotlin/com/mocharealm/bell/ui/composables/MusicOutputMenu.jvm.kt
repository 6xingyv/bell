// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.this_device
import org.jetbrains.compose.resources.stringResource

@Composable
internal actual fun rememberMusicOutputPlatform(expanded: Boolean): MusicOutputPlatform {
    val volume = rememberDeviceVolume(
        interceptVolumeKeys = false,
        onVolumeKey = {},
        observe = expanded,
    )?.takeIf { it.available }
    // Bell follows the OS's default output on Desktop; this is not an enumerated OS route.
    return MusicOutputPlatform(
        listOf(
            LocalMusicOutput(
                id = "local",
                label = stringResource(Res.string.this_device),
                icon = "speaker",
                selected = true,
                appearance = rememberLocalDeviceAppearance(expanded),
                volume = volume?.current,
                adjustVolume = volume?.let { it::set },
            )
        )
    )
}
