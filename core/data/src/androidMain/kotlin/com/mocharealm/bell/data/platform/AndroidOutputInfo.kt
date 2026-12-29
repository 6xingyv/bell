// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import android.content.Context
import android.media.AudioManager
import com.mocharealm.bell.domain.playback.AudioOutputInfo
import com.mocharealm.bell.domain.playback.OutputLayout
import com.mocharealm.bell.domain.playback.OutputPcm
import com.mocharealm.foundation.audio.AudioEngine

internal fun OutputLayout.androidLayout() = when (this) {
    OutputLayout.Automatic -> AudioEngine.OutputLayout.Automatic
    OutputLayout.Mono -> AudioEngine.OutputLayout.Mono
    OutputLayout.Stereo -> AudioEngine.OutputLayout.Stereo
    OutputLayout.Surround51 -> AudioEngine.OutputLayout.Surround51
    OutputLayout.Surround71 -> AudioEngine.OutputLayout.Surround71
    OutputLayout.Surround514 -> AudioEngine.OutputLayout.Surround514
    OutputLayout.Surround714 -> AudioEngine.OutputLayout.Surround714
}

private fun AudioEngine.OutputPcm.pcm() = OutputPcm(
    sampleRate,
    channelCount,
    when (encoding) {
        AudioEngine.OutputEncoding.Unknown -> null
        AudioEngine.OutputEncoding.Unsigned8 -> "U8"
        AudioEngine.OutputEncoding.Signed16 -> "S16"
        AudioEngine.OutputEncoding.Signed24 -> "S24"
        AudioEngine.OutputEncoding.Signed32 -> "S32"
        AudioEngine.OutputEncoding.Float32 -> "F32"
    },
)

/** An attached or preferred device is not necessarily the one playing this stream. */
internal fun androidOutputInfo(context: Context): AudioOutputInfo? {
    val info = AudioEngine.outputInfo() ?: return null
    val id = AudioEngine.unspatializedAndroidRouteId()
    val name = if (id > 0) {
        try {
            context.getSystemService(AudioManager::class.java)
                ?.getDevices(AudioManager.GET_DEVICES_OUTPUTS)
                ?.singleOrNull { it.id == id }
                ?.productName?.toString()?.trim()?.takeIf { it.isNotEmpty() }
        } catch (_: SecurityException) {
            null
        }
    } else null
    if (id != AudioEngine.unspatializedAndroidRouteId() ||
        info.routeGeneration != AudioEngine.outputInfo()?.routeGeneration
    ) return null
    return AudioOutputInfo(
        info.backendName,
        name,
        info.callback.pcm(),
        info.backendStream.pcm(),
        info.systemMix?.pcm(),
        info.verifiedEndpoint?.pcm(),
        info.presentationDelayNs,
    )
}
