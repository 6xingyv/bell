// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell

import com.mocharealm.bell.domain.model.ListeningGroup
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.playback.RemotePlayerTarget
import com.mocharealm.bell.domain.playback.RemoteSeek
import com.mocharealm.bell.ui.screen.player.PlayerAudioUiState
import com.mocharealm.bell.ui.screen.player.PlayerState
import com.mocharealm.bell.ui.screen.player.displaying
import com.mocharealm.bell.ui.utils.RemotePlaybackCursor
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class RemotePlaybackPresentationTest {
    @Test
    fun remotePlaybackDoesNotReplaceLocalSyncPlayConnection() {
        val group = ListeningGroup("group", participants = listOf("Account", "Account"))
        val listening = ListeningState(groups = listOf(group), connected = true)
        val local =
            PlayerState(
                null,
                emptyList(),
                -1,
                PlayerAudioUiState(),
                LyricDocument(),
                false,
                false,
                false,
                false,
                emptyList(),
                listening = listening,
            )

        assertEquals(
            listening,
            local.displaying(RemotePlayerTarget("remote", "Remote", null, true, false)).listening,
        )
    }

    @Test
    fun lyricClockDoesNotRewindOnRepeatedOrSlightlyOlderReports() {
        val clock = RemotePlaybackCursor()
        val start = clock.update(12_000, 1000, false, null, 1000)
        val frame = clock.update(12_000, 1000, false, null, 2350)
        val repeated = clock.update(12_000, 2500, false, null, 2500)
        val delayed = clock.update(11_800, 3000, false, null, 3000)

        assertTrue(start < frame)
        assertTrue(frame < repeated)
        assertTrue(repeated < delayed)
    }

    @Test
    fun localSeekTakesEffectBeforeJellyfinConfirmsIt() {
        val clock = RemotePlaybackCursor()
        clock.update(30_000, 1000, false, null, 1000)
        val seek = RemoteSeek("target", "track", 20_000, 1100)

        assertEquals(20_000L, clock.update(30_000, 1000, false, seek, 1100))
        assertTrue(clock.update(30_500, 1500, false, seek, 1500) in 20_300L..20_550L)
    }

    @Test
    fun lyricClockAccountsForSampleAgeAndCatchesUpWithoutSlowSlew() {
        val clock = RemotePlaybackCursor()
        assertEquals(12_500L, clock.update(12_000, 1000, false, null, 1500))
        assertEquals(14_800L, clock.update(14_500, 2500, false, null, 2800))
    }
}
