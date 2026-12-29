// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import androidx.compose.runtime.Composable

internal actual val supportsSpatialAudioPreferences: Boolean =
    System.getProperty("os.name", "").let {
        it.startsWith("Windows", ignoreCase = true) || it.startsWith("Mac", ignoreCase = true)
    }

internal actual val supportsSpatialHeadTrackingPreferences: Boolean = false

@Composable
internal actual fun rememberSpatialAudioPermissionRequest(): () -> Unit = {}
