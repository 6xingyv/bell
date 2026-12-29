// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.data.playback

import com.mocharealm.bell.domain.playback.MixWindow
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.playback.AutoMixHints

/** Called under the platform player's transition lock. */
internal class NativePlaybackTransitions {
    data class Target(
        val id: Long,
        val key: Long,
        val durationMs: Long,
        val source: PlaybackSource,
        val plan: AutoMixHints? = null,
    )

    private var sequence = 0L
    private var activeMix: MixWindow? = null

    fun mixingAt(position: Long, duration: Long): MixWindow? {
        val active = activeMix
        val handoff = active?.handoffMs
        if (handoff != null) {
            if (handoff < 0) return active.copy(handoffMs = position).also { activeMix = it }
            if (position - handoff in 0L until MixWindow.SETTLE_MS) return active
            activeMix = null
        }
        val target = queued ?: return null
        val plan = target.plan ?: return null
        val end = plan.endMs.toLong().takeIf { it > 0 } ?: duration
        val start = (plan.outgoing.cueMs.toLong().takeIf { it >= 0 } ?: (end - 4000)).coerceAtLeast(0)
        if (end <= start || position !in start..end) {
            activeMix = null
            return null
        }
        if (active?.targetKey == target.key && active.handoffMs == null) return active
        return MixWindow(target.key, start, end).also { activeMix = it }
    }

    private val awaitingPresentation = mutableMapOf<Long, Target>()
    var queued: Target? = null
        private set

    fun newTarget(key: Long, durationMs: Long, source: PlaybackSource, plan: AutoMixHints? = null) =
        Target(++sequence, key, durationMs, source, plan)

    fun prepared(target: Target) {
        awaitingPresentation[target.id] = target
        queued = target
    }

    fun detachQueued(): Target? = queued.also { queued = null }

    /** Includes detached requests whose cancellation/presentation may still be in flight. */
    fun pendingIds(): List<Long> = awaitingPresentation.keys.toList()

    fun cancelled(id: Long) {
        awaitingPresentation.remove(id)
        if (queued?.id == id) queued = null
    }

    fun acceptPresented(id: Long): Target? {
        val target = awaitingPresentation.remove(id) ?: return null
        activeMix = activeMix?.takeIf { it.targetKey == target.key && target.plan != null }
            ?.copy(handoffMs = -1L)
        // Earlier transitions can no longer reach the output after this one.
        awaitingPresentation.keys.removeAll { it < id }
        if (queued?.id == id) queued = null
        return target
    }

    fun reset() {
        activeMix = null
        awaitingPresentation.clear()
        queued = null
    }
}
