// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.platform

import com.mocharealm.bell.domain.playback.AudioOutputInfo
import com.mocharealm.bell.domain.playback.OutputLayout
import com.mocharealm.bell.domain.playback.OutputPcm
import com.sun.jna.Memory
import com.sun.jna.Pointer

/** fa_output_info, fixed-width wire ABI in foundation_audio.h and output/wire.zig. */
internal inline fun desktopOutputInfo(read: (Pointer) -> Byte): AudioOutputInfo? =
    Memory(3840).use { bytes ->
        if (read(bytes).toInt() == 0) return null
        val flags = bytes.getInt(20)
        AudioOutputInfo(
            backend = bytes.getString(3552, "UTF-8"),
            device = bytes.getString(3584, "UTF-8").trim().takeIf { it.isNotEmpty() },
            callback = bytes.outputPcm(32),
            stream = bytes.outputPcm(80),
            systemMix = if (flags and 1 != 0) bytes.outputPcm(128) else null,
            endpoint = if (flags and 2 != 0) bytes.outputPcm(176) else null,
            presentationDelayNs = bytes.getLong(0).takeIf { it >= 0 },
        )
    }

internal fun Pointer.outputPcm(offset: Long) = OutputPcm(
    getInt(offset),
    getInt(offset + 4),
    when (getInt(offset + 8)) {
        1 -> "U8"
        2 -> "S16"
        3 -> "S24"
        4 -> "S32"
        5 -> "F32"
        else -> null
    },
)

internal fun OutputLayout.desktopId() = when (this) {
    OutputLayout.Automatic -> 0
    OutputLayout.Mono -> 1
    OutputLayout.Stereo -> 2
    OutputLayout.Surround51 -> 3
    OutputLayout.Surround71 -> 4
    OutputLayout.Surround514 -> 5
    OutputLayout.Surround714 -> 6
}
