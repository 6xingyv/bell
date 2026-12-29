// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.domain.playback

import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.repository.RemotePlaybackCommand
import com.mocharealm.bell.domain.repository.RemotePlaybackDevice
import com.mocharealm.bell.domain.repository.SyncPlayRepository
import com.mocharealm.bell.domain.time.monotonicMillis
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow

/** One instance and child scope per signed-in session and connected WS/grant lifetime.
 * Uses exactly the same owner-checked Challenge/Accept protocol and server-time estimator as Android. */
class DirectOverlapEndpoint(scope: CoroutineScope, private val session: Session, api: SyncPlayRepository,
    private val audio: () -> AudioSnapshot, private val queue: () -> PlaybackQueueState,
    handoffId: () -> String?, private val blocked: () -> Boolean, foreground: Boolean) {
    private val owner = RemotePlaybackAccountScope(session)
    private val routes = MutableStateFlow(RemotePlaybackState(preferLocal = true, accountScope = owner))
    private var revoked = false
    private val visible = MutableStateFlow(foreground)
    private val blockedState = MutableStateFlow(blocked())
    private val audioEdges = MutableStateFlow(audio())
    private val queueState = MutableStateFlow(queue())
    private val relay = RemoteOverlapRelay(scope, MutableStateFlow<Session?>(session), api, routes, { false },
        audioEdges, queueState, handoffId, blockedState, visible, audio, queue, { !revoked && !blocked() })
    val observations get() = relay.subscribed

    /** Only wake the actor when playback activity changes. Relay reads the certified
     * presentation sample and queue on demand, including after a suspended server-clock lookup. */
    fun audioChanged() {
        if (revoked) return
        val next = audio()
        val old = audioEdges.value
        if (old.paused != next.paused || old.ended != next.ended || old.failed != next.failed ||
            old.buffering != next.buffering || (old.presentedOverlap == null) != (next.presentedOverlap == null))
            audioEdges.value = next
    }

    fun queueChanged() {
        if (revoked) return
        val next = queue()
        if (queueState.value !== next) queueState.value = next
        audioChanged()
    }

    fun revoke() {
        revoked = true
        blockedState.value = true
        visible.value = false
    }

    fun route(devices: List<RemotePlaybackDevice>, selected: String?, seek: RemoteSeek?, foreground: Boolean) {
        if (revoked) return
        visible.value = foreground
        blockedState.value = blocked()
        audioChanged()
        val previous = routes.value
        // AppleRemotePlayback supplies the actual validated route; never guess an observed device.
        if (previous.devices === devices && previous.selectedId == selected && previous.seek == seek) return
        routes.value = RemotePlaybackState(devices = devices, selectedId = selected, preferLocal = true,
            accountScope = owner, seek = seek)
    }

    fun incoming(command: RemotePlaybackCommand.Overlap) {
        if (!revoked && !blocked()) relay.receive(session, command)
    }

    fun current(): RemoteOverlapVisualSample? {
        if (revoked || blocked() || !visible.value) return null
        val point = relay.subscribed.value ?: return null
        val state = routes.value
        val device = state.target ?: return null
        val now = monotonicMillis()
        return point.takeIf { it.accountScope === owner && device.playback?.paused == false &&
            !state.hasFreshSeek(device.id, now) && it.matches(device.id, device.item?.id, device.playingEntryId, now) &&
            device.queue.any { entry -> entry.entryId == it.sample.incoming.entryId &&
                entry.id.normalizedPlaybackItemId() == it.sample.incoming.id.normalizedPlaybackItemId() } }
    }
}
