// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.repository.RemoteTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** Platform presentation only. Audio focus, wake locks and persistence still use local state. */
class SystemMediaPlaybackController(
    scope: CoroutineScope,
    private val local: PlaybackRuntimeController,
    private val remote: RemotePlaybackController,
) : PlaybackServiceController by local {
    override val localPlaybackServiceState get() = local.playbackServiceState

    override val playbackServiceState =
        combine(localPlaybackServiceState, remote.state.map(remote::systemMediaState)) { localState, remoteState ->
            remoteState ?: localState
        }.stateIn(scope, SharingStarted.Eagerly, localPlaybackServiceState.value)

    override fun performMediaCommand(
        expected: PlaybackServiceState,
        command: RemoteTransport,
        positionMs: Long?,
    ): Boolean {
        if (expected.remoteTarget != null)
            return remote.transportSystemMedia(expected, command, positionMs)
        // Selection can change before the presentation StateFlow has emitted.
        if (remote.systemMediaTargetId() != null) return false
        return local.performMediaCommand(expected, command, positionMs)
    }
}
