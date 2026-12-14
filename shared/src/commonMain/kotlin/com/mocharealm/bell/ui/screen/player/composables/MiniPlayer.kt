// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.lyrics
import com.mocharealm.bell.resources.more
import com.mocharealm.bell.resources.next_track
import com.mocharealm.bell.resources.pause
import com.mocharealm.bell.resources.play
import com.mocharealm.bell.resources.playback_queue
import com.mocharealm.bell.resources.previous_track
import com.mocharealm.bell.resources.repeat_all
import com.mocharealm.bell.resources.repeat_one
import com.mocharealm.bell.resources.shuffle
import com.mocharealm.bell.ui.composables.IconTouch
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.LocalMusicNavigationCompact
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicGlass
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.MusicMenu
import com.mocharealm.bell.ui.composables.MusicMenuAction
import com.mocharealm.bell.ui.composables.MusicMenuStyle
import com.mocharealm.bell.ui.nav.LocalPlayerMotion
import com.mocharealm.bell.ui.screen.player.PlayerIntent
import com.mocharealm.bell.ui.screen.player.PlayerPanel
import com.mocharealm.bell.ui.screen.player.PlayerState
import com.mocharealm.bell.ui.screen.player.PlayerViewModel
import org.jetbrains.compose.resources.stringResource

internal val MiniPlayerHeight = 48.dp
internal val MiniPlayerNavigationGap = 8.dp

@OptIn(ExperimentalAnimationApi::class)
@Composable
internal fun MusicMiniPlayer(
    state: PlayerState,
    viewModel: PlayerViewModel,
    trackMenu: (Item) -> List<MusicMenuAction>,
    modifier: Modifier = Modifier,
    transitionContent: Modifier = Modifier,
    tabletMode: Boolean = false,
    onPanel: (PlayerPanel) -> Unit = {},
    open: () -> Unit,
) {
    val remote = state.remote != null
    val hasTrack = state.current != null
    val text_next_track = stringResource(Res.string.next_track)
    val text_previous_track = stringResource(Res.string.previous_track)
    val text_pause = stringResource(Res.string.pause)
    val text_play = stringResource(Res.string.play)
    val text_shuffle = stringResource(Res.string.shuffle)
    val text_repeat_all = stringResource(Res.string.repeat_all)
    val text_repeat_one = stringResource(Res.string.repeat_one)
    val text_lyrics = stringResource(Res.string.lyrics)
    val text_queue = stringResource(Res.string.playback_queue)
    val text_more = stringResource(Res.string.more)

    val dark = LocalMusicDark.current
    val color = if (dark) Color.White else Color.Black
    val activeColor = MusicAccent
    val localControlColor = if (remote) color.copy(alpha = .45f) else color
    val motion = LocalPlayerMotion.current
    val artworkTransition = updateTransition(state.current, label = "Mini player artwork")
    val reportVisualBounds = remember(motion) { motion?.let { it::updateMiniGlassVisualBounds } }
    MusicGlass(
        modifier.fillMaxWidth().height(MiniPlayerHeight).onSizeChanged {
            motion?.miniGlassSize = it
        },
        24.dp,
        open,
        reportVisualBounds,
        drawGlass = motion?.miniGlassVisible != false,
    ) {
        Row(
            Modifier.fillMaxSize()
                .then(transitionContent)
                .onGloballyPositioned { motion?.miniContentCoordinates = it }
                .padding(start = if (tabletMode) 8.dp else 16.dp, end = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (tabletMode && hasTrack) {
                IconTouch(
                    "shuffle",
                    text_shuffle,
                    { viewModel.accept(PlayerIntent.Shuffle) },
                    if (state.shuffle) activeColor else localControlColor,
                    18.dp,
                    32.dp,
                    enabled = !remote,
                )
                IconTouch(
                    "backward",
                    text_previous_track,
                    { viewModel.accept(PlayerIntent.Previous) },
                    color,
                    19.dp,
                    32.dp,
                )
                IconTouch(
                    if (state.audio.paused) "play" else "pause",
                    if (state.audio.paused) text_play else text_pause,
                    { viewModel.accept(PlayerIntent.Toggle) },
                    color,
                    21.dp,
                    34.dp,
                )
                IconTouch(
                    "forward",
                    text_next_track,
                    { viewModel.accept(PlayerIntent.Next()) },
                    color,
                    20.dp,
                    32.dp,
                )
                IconTouch(
                    if (state.repeatOne) "repeatOne" else "repeat",
                    if (state.repeatOne) text_repeat_one else text_repeat_all,
                    { viewModel.accept(PlayerIntent.Repeat) },
                    if (state.repeat) activeColor else localControlColor,
                    18.dp,
                    32.dp,
                    enabled = !remote,
                )
                Spacer(Modifier.width(6.dp))
            }
            if (!hasTrack && remote)
                MusicIcon("shareplay", activeColor, 20.dp, modifier = Modifier.size(32.dp))
            if (hasTrack)
                artworkTransition.Crossfade(
                    modifier = Modifier.size(30.dp),
                    animationSpec = tween(100),
                    contentKey = { it?.id },
                ) { coverItem ->
                    MusicArtwork(
                        state.artwork,
                        coverItem,
                        Modifier.fillMaxSize(),
                        viewModel::loadArtwork,
                        5.dp,
                        sharedKey = coverItem?.let { "playing:${it.id}" },
                    )
                }
            Spacer(Modifier.width(8.dp))
            MusicMiniMetadata(
                viewModel,
                state,
                color,
                Modifier.weight(1f).fillMaxHeight(),
            )
            if (tabletMode && hasTrack) {
                state.current?.let { item ->
                    MusicMenu(
                        trackMenu(item),
                        Modifier.size(32.dp),
                        MusicMenuStyle.Plain,
                        anchorLabel = text_more,
                        anchorIconSize = 18.dp,
                    )
                }
                IconTouch(
                    "lyrics.fill",
                    text_lyrics,
                    { onPanel(PlayerPanel.Lyrics) },
                    color,
                    18.dp,
                    32.dp,
                )
                IconTouch(
                    "queue",
                    text_queue,
                    { onPanel(PlayerPanel.Queue) },
                    color,
                    18.dp,
                    32.dp,
                )
            } else {
                IconTouch(
                    if (state.current == null || state.audio.paused) "play" else "pause",
                    if (state.audio.paused) text_play else text_pause,
                    {
                        viewModel.accept(
                            if (state.current == null) PlayerIntent.Play(state.songs)
                            else PlayerIntent.Toggle
                        )
                    },
                    color,
                    20.dp,
                    36.dp,
                )
                IconTouch(
                    "forward",
                    text_next_track,
                    { viewModel.accept(PlayerIntent.Next()) },
                    if (state.current == null) color.copy(alpha = .45f) else color,
                    25.dp,
                    36.dp,
                    modifier =
                        Modifier.width(36.dp * (1f - LocalMusicNavigationCompact.current))
                            .alpha(1f - LocalMusicNavigationCompact.current),
                )
            }
        }
    }
}
