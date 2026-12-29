// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.remember
import com.mocharealm.bell.di.DeviceIdentity
import com.mocharealm.bell.domain.model.DeviceAppearance
import org.koin.core.context.GlobalContext

/** A local playback target backed by the platform, never a remote Bell session. */
internal data class LocalMusicOutput(
    val id: String,
    val label: String,
    val icon: String,
    val selected: Boolean,
    val volume: Float? = null,
    val adjustVolume: ((Float) -> Unit)? = null,
    val select: () -> Unit = {},
    val appearance: DeviceAppearance? = null,
)

internal data class MusicOutputPlatform(
    val routes: List<LocalMusicOutput>,
    val failed: Boolean = false,
    val onOpen: () -> Unit = {},
)

/** The host's physical appearance, not that of the currently selected audio endpoint. */
@Composable
internal fun rememberLocalDeviceAppearance(expanded: Boolean): DeviceAppearance? {
    if (!expanded) return null
    val identity = remember { GlobalContext.getOrNull()?.getOrNull<DeviceIdentity>() }
    return identity?.appearance?.collectAsState(initial = null)?.value?.takeUnless { it.type == DeviceAppearance.Type.Unknown }
}

@Composable
internal expect fun rememberMusicOutputPlatform(expanded: Boolean): MusicOutputPlatform
