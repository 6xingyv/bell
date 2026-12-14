// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.playback.PlaybackLyricsController
import com.mocharealm.bell.domain.playback.PlaybackNavigationController
import com.mocharealm.bell.domain.playback.PlaybackQueueController
import com.mocharealm.bell.domain.playback.PlaybackQueueEditor
import com.mocharealm.bell.domain.playback.PlaybackRuntimeController
import com.mocharealm.bell.domain.playback.PlaybackSessionController
import com.mocharealm.bell.domain.playback.RemotePlaybackController
import com.mocharealm.bell.domain.playback.SyncPlayPlaybackCoordinator
import com.mocharealm.bell.domain.repository.ActiveSessionRepository
import com.mocharealm.bell.domain.repository.BellRepositories
import com.mocharealm.bell.domain.repository.ClientPreferencesRepository
import com.mocharealm.bell.ui.mvi.rememberFeatureViewModel
import com.mocharealm.bell.ui.screen.library.FavoriteViewModel
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import com.mocharealm.bell.ui.screen.player.PlaybackUiState
import com.mocharealm.bell.ui.screen.player.PlayerActions
import com.mocharealm.bell.ui.screen.player.PlayerAudioUiState
import com.mocharealm.bell.ui.screen.player.PlayerViewModel
import com.mocharealm.bell.ui.screen.player.SyncPlayGroupViewModel
import com.mocharealm.bell.ui.screen.player.displaying
import com.mocharealm.bell.ui.screen.settings.ClientPreferencesViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

internal data class BellAppPlaybackFeatures(
    val state: StateFlow<PlaybackUiState>,
    val player: PlayerViewModel,
    val nextQueueNotice: StateFlow<Int>,
)

@Composable
internal fun rememberPlaybackUiState(
    scope: CoroutineScope,
    playback: PlaybackSessionController,
    queue: PlaybackQueueController,
    runtime: PlaybackRuntimeController,
    syncPlay: SyncPlayPlaybackCoordinator,
): StateFlow<PlaybackUiState> = remember {
    val audioStatus =
        runtime.playback
            .map {
                PlayerAudioUiState(
                    it.paused, it.durationMs, it.buffering, it.revision, it.mix
                )
            }
            .distinctUntilChanged()
    combine(playback.state, queue.state, audioStatus, syncPlay.state) {
            sessionState,
            queueState,
            audio,
            listening ->
            PlaybackUiState(
                queue = queueState.items,
                queueKeys = queueState.keys,
                queueIndex = queueState.currentIndex,
                manualQueueCount = queueState.manualCount,
                history = sessionState.history,
                queueContext = queueState.stationSeed?.name,
                autoPlay = sessionState.autoPlay,
                autoMix = sessionState.autoMix,
                audio = audio,
                buffering = sessionState.buffering,
                lyrics = sessionState.lyrics,
                repeat = sessionState.repeat,
                repeatOne = sessionState.repeatOne,
                shuffle = sessionState.shuffle,
                listening = listening,
            )
        }
        .stateIn(scope, SharingStarted.Eagerly, PlaybackUiState())
}

@Composable
internal fun rememberBellAppPlaybackFeatures(
    scope: CoroutineScope,
    state: StateFlow<PlaybackUiState>,
    sessions: ActiveSessionRepository,
    repositories: BellRepositories,
    preferences: ClientPreferencesRepository,
    library: LibraryViewModel,
    playback: PlaybackSessionController,
    queue: PlaybackQueueController,
    runtime: PlaybackRuntimeController,
    navigation: PlaybackNavigationController,
    lyrics: PlaybackLyricsController,
    syncPlay: SyncPlayPlaybackCoordinator,
    remotePlayback: RemotePlaybackController,
    favorite: FavoriteViewModel,
    clientPreferences: ClientPreferencesViewModel,
    artworkSessionRevision: StateFlow<Long>,
    loadArtwork: (Item, Int, Boolean) -> String?,
): BellAppPlaybackFeatures {
    fun ensureLyricsForCurrent() {
        val current = playback.state.value
        if (
            current.lyrics.legacy.isNotEmpty() ||
                current.lyrics.tracks.any { it.lines.isNotEmpty() } ||
                lyrics.isLoading()
        )
            return
        val session = sessions.current.value ?: return
        val currentQueue = queue.state.value
        val item = currentQueue.items.getOrNull(currentQueue.currentIndex) ?: return
        lyrics.fetch(session, item, playback.revision)
    }
    fun miniSwipeIndex(forward: Boolean): Int? {
        val current = state.value
        if (!forward) return (current.queueIndex - 1).takeIf { it in current.queue.indices }
        return PlaybackQueueEditor.nextIndex(
                current.queueIndex,
                current.queue.size,
                current.repeat,
                current.repeatOne,
                automatic = false,
            )
            ?.takeIf { it != current.queueIndex }
    }
    val playerState = remember {
        combine(
                library.state,
                state,
                artworkSessionRevision,
                preferences.values,
                remotePlayback.playerTarget,
            ) { catalog, playbackState, sessionRevision, clientPreferences, remote ->
                playbackState
                    .playerUiState(
                        catalog.songs,
                        sessions.current.value,
                        library.state.value.musicArtworkState(
                            sessionRevision,
                            sessions.current.value,
                            playbackState.current?.id,
                        ),
                    )
                    .copy(clientPreferences = clientPreferences)
                    .displaying(remote)
            }
            .distinctUntilChanged()
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                state.value
                    .playerUiState(
                        library.state.value.songs,
                        sessions.current.value,
                        library.state.value.musicArtworkState(
                            artworkSessionRevision.value,
                            sessions.current.value,
                            state.value.current?.id,
                        ),
                    )
                    .copy(clientPreferences = preferences.values.value),
            )
    }
    val actions = remember {
        PlayerActions(
            clearHistory = {
                playback.clearHistory()
                runtime.persistPlaybackNow()
            },
            clearQueue = queue::clearQueue,
            ensureLyrics = ::ensureLyricsForCurrent,
            moveQueue = queue::moveQueue,
            playHistory = queue::playHistory,
            toggleAutoPlay = playback::toggleAutoPlayCommand,
            toggleAutoMix = playback::toggleAutoMixCommand,
            play = { items, index, position -> playback.play(items, index, position) },
            toggle = runtime::togglePlayback,
            seek = runtime::seekPlayback,
            next = navigation::next,
            previous = navigation::previous,
            shuffle = queue::shuffle,
            repeat = queue::repeat,
            remove = queue::removeQueueItem,
            enqueue = { queue.enqueue(listOf(it)) },
            playNext = { queue.enqueue(listOf(it), next = true) },
            singing = runtime.singing,
            readVisualSpectrum = runtime::readVisualSpectrum,
            loadArtwork = loadArtwork,
            loadArtworkPixels = { repositories.artwork.load(it) },
            listeningAvatar = { userId ->
                val session = sessions.current.value
                if (session != null && userId != null)
                    repositories.account.avatar(
                        session.copy(user = session.user.copy(id = userId)),
                        null,
                    )
                else null
            },
            miniSwipeIndex = ::miniSwipeIndex,
            favorite = favorite::favorite,
            setClientPreference = clientPreferences::set,
            resetLyricsStyle = clientPreferences::resetLyricsStyle,
        )
    }
    val player =
        rememberFeatureViewModel(sessions) {
            PlayerViewModel(
                playerState,
                actions,
                runtime.playback,
                SyncPlayGroupViewModel(
                    syncPlay,
                    queue,
                    playback,
                    runtime,
                    library::reportError,
                    remotePlayback::prepareForSyncPlay,
                ),
                remotePlayback = remotePlayback,
                remoteLyrics = { item ->
                    sessions.current.value?.let { lyrics.load(it, item) } ?: LyricDocument()
                },
            )
        }
    return BellAppPlaybackFeatures(state, player, queue.nextNotice)
}
