// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.playback

import com.mocharealm.bell.domain.model.Equalizer

internal fun Equalizer?.toFoundationSettings(): Int =
    this?.gainsDb?.foldIndexed(1 shl 25) { index, packed, gain ->
        packed or ((gain + 12) shl (index * 5))
    } ?: 0
