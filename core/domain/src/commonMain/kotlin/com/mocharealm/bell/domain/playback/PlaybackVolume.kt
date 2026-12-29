// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.emptyFlow

interface PlaybackVolume {
    val changes: Flow<Float> get() = emptyFlow()

    fun read(): Float

    fun set(value: Float)
}
