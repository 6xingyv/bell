// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.Crossfade
import androidx.compose.animation.ExperimentalAnimationApi
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.tween
import androidx.compose.animation.core.updateTransition
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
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
        BoxWithConstraints(
            Modifier.fillMaxSize()
                .then(transitionContent)
                .onGloballyPositioned { motion?.miniContentCoordinates = it }
                .clipToBounds(),
            contentAlignment = Alignment.CenterStart,
        ) {
            val width = maxWidth.takeIf { it < Dp.Infinity } ?: 560.dp
            val tabletAvailable = tabletMode && hasTrack
            var previous by remember {
                mutableStateOf(miniPlayerMode(width, tabletAvailable, null))
            }
            val mode = if (width > 0.dp || !tabletAvailable) miniPlayerMode(width, tabletAvailable, previous)
                else previous
            SideEffect { if (previous != mode) previous = mode }
            val layout = updateTransition(mode, label = "Mini player width")
            val wideProgress by layout.animateFloat(transitionSpec = { tween(220) }, label = "Mini player transport") {
                if (it == MiniPlayerMode.Phone) 0f else 1f
            }
            val accessoriesProgress by layout.animateFloat(transitionSpec = { tween(170) }, label = "Mini player accessories") {
                if (it == MiniPlayerMode.Full) 1f else 0f
            }

            // Use the measured glass interior, never the window or the animated child widths.
            // A large single resize can skip both thresholds; clamp decorative widths before
            // they can crush the title or push the essential Play button outside the dock.
            val tablet = minOf(wideProgress, ((width - 176.dp) / 120.dp).coerceIn(0f, 1f))
            val trail = minOf(12.dp, width / 9f)
            val lead = lerp(minOf(16.dp, width / 7f), 8.dp, tablet)
            val playWidth = lerp(36.dp, 34.dp, tablet).coerceAtMost((width - lead - trail).coerceAtLeast(0.dp))
            val mobileNextProgress = (1f - LocalMusicNavigationCompact.current).coerceIn(0f, 1f)
            val mobileMediaReserve = if (hasTrack) 76.dp else 40.dp
            val mobileNext = (36.dp * mobileNextProgress).coerceAtMost(
                (width - lead - trail - playWidth - mobileMediaReserve).coerceAtLeast(0.dp)
            )
            val nextWidth = lerp(mobileNext, 32.dp, tablet)
                .coerceAtMost((width - lead - trail - playWidth).coerceAtLeast(0.dp))
            val playX = lerp(
                (width - trail - playWidth - mobileNext).coerceAtLeast(0.dp),
                lead + 64.dp,
                tablet,
            ).coerceIn(0.dp, (width - playWidth - nextWidth).coerceAtLeast(0.dp))
            val nextX = playX + playWidth
            val accessoryCapacity = (width - 308.dp).coerceIn(0.dp, 96.dp)
            val accessoryWidth = minOf(96.dp * accessoriesProgress, accessoryCapacity)
            val accessoryVisible = (accessoryWidth / 96.dp).coerceIn(0f, 1f)
            val canUseAccessories = mode == MiniPlayerMode.Full && accessoryVisible > .96f
            val accessoryX = width - trail - accessoryWidth

            val portraitX = lerp(
                lead,
                lead + 168.dp,
                tablet,
            ).coerceAtMost((width - trail).coerceAtLeast(0.dp))
            val imageSide = if (hasTrack) minOf(
                30.dp, (width - lead - trail - playWidth - 22.dp).coerceAtLeast(0.dp)
            ) else if (remote) minOf(32.dp, (playX - lead).coerceAtLeast(0.dp)) else 0.dp
            val metadataStart = (portraitX + imageSide + minOf(8.dp, width / 15f)).coerceAtMost(width)
            val metadataEnd = lerp(
                (width - trail - playWidth - mobileNext).coerceAtLeast(0.dp),
                accessoryX.coerceAtLeast(0.dp),
                tablet,
            )
            val metadataWidth = (metadataEnd - metadataStart).coerceAtLeast(0.dp)
            val tabletButtonsEnabled = mode != MiniPlayerMode.Phone && tablet > .90f

            if (!hasTrack && remote && imageSide > 0.dp) {
                MusicIcon(
                    "shareplay", activeColor, 20.dp,
                    modifier = Modifier.offset(x = portraitX).size(imageSide),
                )
            }
            if (hasTrack) {
                // One artwork and one title instance throughout; their own track transitions,
                // marquee and drag gesture survive all three width modes.
                artworkTransition.Crossfade(
                    modifier = Modifier.offset(x = portraitX).size(imageSide),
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
            }
            MusicMiniMetadata(
                viewModel, state, color,
                Modifier.offset(x = metadataStart).width(metadataWidth).fillMaxHeight(),
            )

            if (tablet > 0f) {
                MiniAuxControl(
                    "shuffle", text_shuffle, { viewModel.accept(PlayerIntent.Shuffle) },
                    if (state.shuffle) activeColor else localControlColor, 18.dp,
                    enabled = !remote, interactive = tabletButtonsEnabled,
                    modifier = Modifier.offset(x = lead).alpha(tablet),
                )
                MiniAuxControl(
                    "backward", text_previous_track, { viewModel.accept(PlayerIntent.Previous) }, color, 19.dp,
                    interactive = tabletButtonsEnabled,
                    modifier = Modifier.offset(x = lead + 32.dp * tablet).alpha(tablet),
                )
                MiniAuxControl(
                    if (state.repeatOne) "repeatOne" else "repeat",
                    if (state.repeatOne) text_repeat_one else text_repeat_all,
                    { viewModel.accept(PlayerIntent.Repeat) }, if (state.repeat) activeColor else localControlColor, 18.dp,
                    enabled = !remote, interactive = tabletButtonsEnabled,
                    modifier = Modifier.offset(x = nextX + nextWidth).alpha(tablet),
                )
            }

            if (playWidth > 0.dp) {
                // Move the same transport controls from start to end. Briefly lift
                // and soften them while crossing the resting artwork/title row.
                val moving = (4f * tablet * (1f - tablet)).coerceIn(0f, 1f)
                val y = (-5).dp * moving
                val transportOpacity = 1f - .54f * moving
                IconTouch(
                    if (!hasTrack || state.audio.paused) "play" else "pause",
                    if (!hasTrack || state.audio.paused) text_play else text_pause,
                    {
                        viewModel.accept(
                            if (hasTrack) PlayerIntent.Toggle else PlayerIntent.Play(state.songs)
                        )
                    },
                    color, lerp(20.dp, 21.dp, tablet), playWidth,
                    modifier = Modifier.offset(x = playX, y = y).alpha(transportOpacity),
                )
                if (nextWidth > 0.dp) {
                    val visibility = (nextWidth / 32.dp).coerceIn(0f, 1f)
                    val nextOpacity = transportOpacity * visibility
                    val nextColor = if (hasTrack) color else color.copy(alpha = .45f)
                    val nextModifier = Modifier.offset(x = nextX, y = y).alpha(nextOpacity)
                    if (visibility > .55f) {
                        IconTouch(
                            "forward", text_next_track, { viewModel.accept(PlayerIntent.Next()) },
                            nextColor, lerp(25.dp, 20.dp, tablet), nextWidth, modifier = nextModifier,
                        )
                    } else {
                        Box(nextModifier.size(nextWidth), contentAlignment = Alignment.Center) {
                            MusicIcon("forward", nextColor, lerp(25.dp, 20.dp, tablet))
                        }
                    }
                }
            }

            if (accessoryWidth > 0.dp) {
                Box(
                    Modifier.offset(x = accessoryX)
                        .width(accessoryWidth)
                        .height(32.dp)
                        .clipToBounds()
                        .alpha(accessoryVisible),
                    contentAlignment = Alignment.CenterStart,
                ) {
                    Row(
                        Modifier.wrapContentWidth(Alignment.Start, unbounded = true).width(96.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        val item = state.current
                        if (canUseAccessories && item != null) {
                            MusicMenu(
                                trackMenu(item), Modifier.size(32.dp), MusicMenuStyle.Plain,
                                anchorLabel = text_more, anchorIconSize = 18.dp,
                            )
                        } else {
                            MiniAuxControl("ellipsis", text_more, {}, color, 18.dp, interactive = false)
                        }
                        MiniAuxControl(
                            "lyrics.fill", text_lyrics, { onPanel(PlayerPanel.Lyrics) }, color, 18.dp,
                            interactive = canUseAccessories,
                        )
                        MiniAuxControl(
                            "queue", text_queue, { onPanel(PlayerPanel.Queue) }, color, 18.dp,
                            interactive = canUseAccessories,
                        )
                    }
                }
            }
        }
    }
}

private enum class MiniPlayerMode { Phone, Tablet, Full }

private fun miniPlayerMode(width: Dp, tabletAvailable: Boolean, previous: MiniPlayerMode?): MiniPlayerMode {
    if (!tabletAvailable) return MiniPlayerMode.Phone
    // Eight-to-twelve dp of hysteresis keeps a resize near either threshold
    // from restarting a transition. The thresholds themselves never animate.
    val fullThreshold = if (previous == MiniPlayerMode.Full) 404.dp else 412.dp
    val tabletThreshold = if (previous != MiniPlayerMode.Phone) 304.dp else 316.dp
    return when {
        width >= fullThreshold -> MiniPlayerMode.Full
        width >= tabletThreshold -> MiniPlayerMode.Tablet
        else -> MiniPlayerMode.Phone
    }
}

/** Fading and clipped controls are drawings only; they cannot consume input or keep focus. */
@Composable
private fun MiniAuxControl(
    symbol: String,
    label: String,
    click: () -> Unit,
    color: Color,
    iconSize: Dp,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    interactive: Boolean,
) {
    if (interactive) {
        IconTouch(symbol, label, click, color, iconSize, 32.dp, modifier, enabled)
    } else {
        Box(modifier.size(32.dp), contentAlignment = Alignment.Center) {
            MusicIcon(symbol, color, iconSize)
        }
    }
}
