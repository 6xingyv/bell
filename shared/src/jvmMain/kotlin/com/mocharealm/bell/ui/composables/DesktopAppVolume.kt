// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.runtime.staticCompositionLocalOf
import java.util.prefs.Preferences

private const val VolumeKey = "desktop.audio.volume"
private const val UnmutedVolumeKey = "desktop.audio.unmutedVolume"

/** The desktop player's final output gain, not the OS mixer or its session volume. */
class DesktopAppVolume(
    private val setOutputGain: (Float) -> Boolean,
    private val preferences: Preferences = Preferences.userRoot().node("com/mocharealm/jellify"),
) : DeviceVolume {
    private var value by mutableFloatStateOf(readLevel(VolumeKey))
    private var unmuted = readLevel(UnmutedVolumeKey).takeIf { it > 0f } ?: 1f

    override var available by mutableStateOf(setOutputGain(value))
        private set

    override val current: Float get() = value

    override val muteAction: () -> Unit = { set(if (value > 0f) 0f else unmuted) }
    override val retryUnavailable: () -> Unit = ::retryIfUnavailable

    internal fun retryIfUnavailable() {
        if (!available) available = setOutputGain(value)
    }

    override fun set(value: Float) {
        if (!available || !value.isFinite()) return
        val gain = value.coerceIn(0f, 1f)
        if (gain == this.value) return
        if (!setOutputGain(gain)) {
            available = false
            return
        }
        this.value = gain
        if (gain > 0f) unmuted = gain
        preferences.putFloat(VolumeKey, gain)
        preferences.putFloat(UnmutedVolumeKey, unmuted)
    }

    // The Desktop control only manages Bell volume. It must never open an OS mixer.
    override fun outputSettings() = Unit

    private fun readLevel(key: String): Float =
        preferences.getFloat(key, 1f).takeIf { it.isFinite() }?.coerceIn(0f, 1f) ?: 1f
}

internal val LocalDesktopAppVolume = staticCompositionLocalOf<DesktopAppVolume?> { null }

@Composable
fun DesktopAppVolumeProvider(volume: DesktopAppVolume, content: @Composable () -> Unit) {
    CompositionLocalProvider(LocalDesktopAppVolume provides volume, content = content)
}
