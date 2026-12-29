// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.settings

import android.Manifest
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.ui.platform.LocalContext

internal actual val supportsSpatialAudioPreferences: Boolean = true
internal actual val supportsSpatialHeadTrackingPreferences: Boolean = true

/** A2DP is also used by speakers; the platform side needs the Bluetooth device class. */
@Composable
internal actual fun rememberSpatialAudioPermissionRequest(): () -> Unit {
    val context = LocalContext.current
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    return request@{
        val permission = Manifest.permission.BLUETOOTH_CONNECT
        if (context.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED) return@request
        val manager = context.getSystemService(AudioManager::class.java) ?: return@request
        val media = AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_MEDIA).build()
        val a2dp = runCatching {
            manager.getAudioDevicesForAttributes(media).singleOrNull()?.type == AudioDeviceInfo.TYPE_BLUETOOTH_A2DP
        }.getOrDefault(false)
        if (a2dp) launcher.launch(permission)
    }
}
