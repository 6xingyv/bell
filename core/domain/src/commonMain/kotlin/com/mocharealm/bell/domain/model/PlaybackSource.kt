// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

data class PlaybackSource(
    val url: String,
    val cacheKey: String,
    val seekUrl: ((positionMs: Long) -> String)? = null,
)
