// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.model

enum class AudioQuality(val bitrate: Int?) {
    Original(null),
    Low(96_000),
    Medium(160_000),
    High(256_000);

    companion object {
        fun parse(value: String?, fallback: AudioQuality): AudioQuality =
            entries.firstOrNull { it.name.equals(value, ignoreCase = true) } ?: fallback
    }
}

data class AudioDeliveryPolicy(
    val cellular: AudioQuality = AudioQuality.High,
    val wifi: AudioQuality = AudioQuality.Original,
    val download: AudioQuality = AudioQuality.Original,
    val cellularDownloads: Boolean = true,
)
