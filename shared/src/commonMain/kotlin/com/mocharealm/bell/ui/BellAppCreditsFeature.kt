// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.ui.screen.credits.CreditsState
import com.mocharealm.bell.ui.screen.credits.CreditsViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import com.mocharealm.bell.ui.screen.player.PlaybackUiState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.stateIn

@Composable
internal fun rememberBellAppCreditsState(
    scope: CoroutineScope,
    credits: CreditsViewModel,
    playback: StateFlow<PlaybackUiState>,
    library: LibraryViewModel,
    sessions: ActiveSessionRepository,
    artworkSessionRevision: StateFlow<Long>,
): StateFlow<CreditsState> = remember {
    combine(credits.content, playback, artworkSessionRevision) {
            content,
            playbackState,
            sessionRevision ->
            CreditsState(
                content.item,
                content.document,
                content.loading,
                playbackState.current?.id,
                playbackState.audio.paused,
                artwork =
                    library.state.value.musicArtworkState(
                        sessionRevision,
                        sessions.current.value,
                    ),
            )
        }
        .distinctUntilChanged()
        .stateIn(
            scope,
            SharingStarted.Eagerly,
            CreditsState(
                credits.content.value.item,
                credits.content.value.document,
                credits.content.value.loading,
                playback.value.current?.id,
                playback.value.audio.paused,
                artwork =
                    library.state.value.musicArtworkState(
                        artworkSessionRevision.value,
                        sessions.current.value,
                    ),
            ),
        )
}
