// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

interface PlaybackVolume {
    fun read(): Float

    fun set(value: Float)
}
