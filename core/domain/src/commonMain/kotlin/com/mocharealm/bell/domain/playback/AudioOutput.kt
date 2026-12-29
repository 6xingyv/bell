// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

/** These are requests for Bell's render bus, not a list of certified speaker configurations. */
enum class OutputLayout(val key: String) {
    Automatic("auto"),
    Mono("mono"),
    Stereo("stereo"),
    Surround51("5.1"),
    Surround71("7.1"),
    Surround514("5.1.4"),
    Surround714("7.1.4"),
}

/** Current software headphone route state, separate from the saved preference. */
enum class HeadphoneSpatialStatus {
    Unsupported, WaitingForOutput, Ineligible, Available, Armed, Active,
}

data class OutputPcm(val rateHz: Int, val channels: Int, val encoding: String?)

data class AudioOutputInfo(
    val backend: String,
    val device: String?,
    val callback: OutputPcm,
    val stream: OutputPcm,
    val systemMix: OutputPcm?,
    val endpoint: OutputPcm?,
    val presentationDelayNs: Long?,
)
