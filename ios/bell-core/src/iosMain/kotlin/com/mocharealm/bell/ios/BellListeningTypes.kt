// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ios

class BellListeningGroup internal constructor(val id: String, val name: String, val participants: List<String>)

class BellListeningState internal constructor(
    val supported: Boolean = false,
    val connected: Boolean = false,
    val busy: Boolean = false,
    val group: BellListeningGroup? = null,
    val groups: List<BellListeningGroup> = emptyList(),
    val repeatMode: String = "RepeatNone",
    val shuffle: Boolean = false,
    val confirmationEpoch: Long = 0L,
    val hasConfirmedQueue: Boolean = false,
)

/** Main-actor instruction from the authenticated remote/group controller. */
class BellNativePlaybackIntent internal constructor(
    val id: Long,
    val identityRevision: Long,
    val generation: Long,
    val command: String,
    val positionMs: Long,
    val load: BellPlaybackLoad?,
    val shouldPlay: Boolean,
)
