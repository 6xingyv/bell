// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.data.playback.NativePlaybackTransitions
import com.mocharealm.bell.domain.model.PlaybackSource
import com.mocharealm.bell.domain.playback.AutoMixHints
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

class NativePlaybackTransitionsTest {
    @Test
    fun mixProgressSurvivesMediaClockResetAtHandoff() {
        val transitions = NativePlaybackTransitions()
        val plan = AutoMixHints(
            AutoMixHints.Track(12000, 0, 500, 90000),
            AutoMixHints.Track(12000, 0, 500, 3000),
            endMs = 97600,
        )
        val target = transitions.newTarget(7, 180000, PlaybackSource("file:///b", "b"), plan)
        transitions.prepared(target)
        assertNull(transitions.mixingAt(89999, 100000))
        val before = checkNotNull(transitions.mixingAt(90000, 100000))
        assertEquals(0f, before.progress(90000))
        assertEquals(.38f, before.progress(93800))
        transitions.acceptPresented(target.id)
        val after = checkNotNull(transitions.mixingAt(10600, 180000))
        assertEquals(before.progress(97600), after.progress(10600))
        assertEquals(1f, after.progress(13000))
        assertNull(transitions.mixingAt(13000, 180000))
    }

    @Test
    fun duplicateQueueKeysOnlyAdvanceWhenTheirOwnPreparationIsPresented() {
        val transitions = NativePlaybackTransitions()
        val source = PlaybackSource("file:///track", "track")
        val first = transitions.newTarget(7, 100_000, source)
        transitions.prepared(first)
        assertEquals(first, transitions.acceptPresented(first.id))

        val repeat = transitions.newTarget(7, 100_000, source)
        transitions.prepared(repeat)
        assertNull(transitions.acceptPresented(first.id))
        assertEquals(repeat, transitions.queued)
        assertEquals(repeat, transitions.acceptPresented(repeat.id))
    }

    @Test
    fun cancellingAnAlreadyCommittedSourceKeepsItsIdentityUntilPresentation() {
        val transitions = NativePlaybackTransitions()
        val committed = transitions.newTarget(8, 100_000, PlaybackSource("file:///first", "first"))
        transitions.prepared(committed)
        assertEquals(committed, transitions.detachQueued())
        // The native cancellation was refused because the source was committed.
        val successor = transitions.newTarget(9, 120_000, PlaybackSource("file:///second", "second"))
        transitions.prepared(successor)
        assertEquals(committed, transitions.acceptPresented(committed.id))
        assertEquals(successor, transitions.queued)

        transitions.cancelled(successor.id)
        assertNull(transitions.acceptPresented(successor.id))
        assertNull(transitions.queued)
    }
}
