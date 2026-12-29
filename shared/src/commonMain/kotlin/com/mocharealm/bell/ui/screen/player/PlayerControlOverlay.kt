// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.Text
import androidx.compose.material3.TooltipAnchorPosition
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.IntState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.disabled
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_volume_unavailable
import com.mocharealm.bell.resources.retry_app_volume
import com.mocharealm.bell.resources.mute
import com.mocharealm.bell.resources.unmute
import com.mocharealm.bell.ui.composables.IconTouch
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.screen.player.composables.MusicPlayerTimeline
import com.mocharealm.bell.ui.screen.player.composables.MusicProgress
import com.mocharealm.bell.ui.screen.player.composables.PlayerBottomIcon
import com.mocharealm.bell.ui.screen.player.composables.TabletTimelineGlowOutset
import com.mocharealm.bell.ui.screen.player.composables.tabletTimelineGlowLayer
import com.mocharealm.bell.ui.utils.musicPlus
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun PlayerControlOverlay(
    panel: PlayerPanel,
    tabletLandscape: Boolean,
    hidden: Float,
    chromeAlpha: () -> Float,
    width: Dp,
    height: Dp,
    bottomInset: Dp,
    timelineTop: Dp,
    transportTop: Dp,
    tabletColumn: TabletPlayerColumn?,
    controlX: Dp,
    controlWidth: Dp,
    position: IntState,
    duration: Long,
    buffering: Boolean,
    paused: Boolean,
    seek: Float?,
    onSeekChange: (Float) -> Unit,
    onSeekFinished: () -> Unit,
    seekEnabled: Boolean,
    remoteStatus: String?,
    singing: Boolean,
    mixing: Boolean,
    trackKey: Long?,
    volume: Float?,
    onVolumeChange: (Float) -> Unit,
    onMuteToggle: (() -> Unit)?,
    volumeEnabled: Boolean,
    onVolumeRetry: (() -> Unit)?,
    dragModifier: Modifier,
    textPreviousTrack: String,
    textPlay: String,
    textPause: String,
    textNextTrack: String,
    textVolume: String,
    textLyrics: String,
    textPlaybackQueue: String,
    onPrevious: () -> Unit,
    onToggle: () -> Unit,
    onNext: () -> Unit,
    onRevealControls: () -> Unit,
    onSelectPanel: (PlayerPanel) -> Unit,
    outputMenu: @Composable (Modifier, Boolean) -> Unit,
) {
    if (hidden < .999f)
        Box(
            Modifier.offset(
                    x = controlX,
                    y =
                        timelineTop +
                            if (panel == PlayerPanel.Queue) 0.dp
                            else (height - timelineTop + 24.dp) * hidden,
                )
                .width(controlWidth)
                .height((tabletColumn?.bottom ?: height) - timelineTop)
                .then(dragModifier)
                .then(if (tabletColumn != null) Modifier.tabletTimelineGlowLayer() else Modifier)
                .musicPlus { (1f - hidden) * chromeAlpha() }
                .then(
                    if (tabletColumn != null) Modifier.padding(horizontal = TabletTimelineGlowOutset)
                    else Modifier
                )
        ) {
            MusicPlayerTimeline(
                position,
                duration,
                buffering,
                seek,
                onSeekChange,
                onSeekFinished,
                seekEnabled,
                remoteStatus,
                singing,
                mixing,
                trackKey,
                horizontalPadding = if (tabletColumn != null) 0.dp else 32.dp,
                reserveMixGlowSpace = tabletColumn != null,
            )
            Row(
                Modifier.offset(y = transportTop - timelineTop)
                    .fillMaxWidth()
                    .height(tabletColumn?.transportHeight ?: 64.dp)
                    .padding(horizontal = if (tabletColumn != null) 0.dp else 42.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                IconTouch(
                    "backward",
                    textPreviousTrack,
                    onPrevious,
                    Color.White,
                    40.dp,
                    64.dp,
                )
                IconTouch(
                    if (paused) "play" else "pause",
                    if (paused) textPlay else textPause,
                    onToggle,
                    Color.White,
                    48.dp,
                    72.dp,
                )
                IconTouch(
                    "forward",
                    textNextTrack,
                    onNext,
                    Color.White,
                    40.dp,
                    64.dp,
                )
            }
            if (volume != null)
                PlayerVolumeControls(
                    volume,
                    onVolumeChange,
                    onMuteToggle,
                    onRevealControls,
                    textVolume,
                    Modifier.offset(y = (tabletColumn?.volumeTop ?: height * .855f) - timelineTop),
                    enabled = volumeEnabled,
                    onRetry = onVolumeRetry,
                    horizontalPadding = if (tabletColumn != null) 0.dp else 32.dp,
                    rowHeight = if (tabletColumn != null) 32.dp else 24.dp,
                )
            if (!tabletLandscape)
                Row(
                    Modifier.offset(y = height * .9f - timelineTop)
                        .fillMaxWidth()
                        .height(44.dp)
                        .padding(horizontal = 60.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PlayerBottomIcon(
                        if (panel == PlayerPanel.Lyrics) "lyrics.fill" else "lyrics",
                        textLyrics,
                        panel == PlayerPanel.Lyrics,
                    ) {
                        onSelectPanel(PlayerPanel.Lyrics)
                    }
                    outputMenu(Modifier.size(40.dp), true)
                    PlayerBottomIcon(
                        "queue",
                        textPlaybackQueue,
                        panel == PlayerPanel.Queue,
                    ) {
                        onSelectPanel(PlayerPanel.Queue)
                    }
                }
        }
    if (tabletLandscape && hidden < .999f) {
        val rightActionsWidth = 40.dp * 2 + 12.dp
        Box(
            Modifier.offset(x = 32.dp, y = height - bottomInset - 56.dp).size(40.dp).musicPlus {
                (1f - hidden) * chromeAlpha()
            }
        ) {
            outputMenu(Modifier.size(40.dp), false)
        }
        Row(
            Modifier.offset(x = width - 32.dp - rightActionsWidth, y = height - bottomInset - 56.dp)
                .width(rightActionsWidth)
                .height(44.dp)
                .musicPlus { (1f - hidden) * chromeAlpha() },
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            PlayerBottomIcon(
                if (panel == PlayerPanel.Lyrics) "lyrics.fill" else "lyrics",
                textLyrics,
                panel == PlayerPanel.Lyrics,
            ) {
                onSelectPanel(PlayerPanel.Lyrics)
            }
            PlayerBottomIcon("queue", textPlaybackQueue, panel == PlayerPanel.Queue) {
                onSelectPanel(PlayerPanel.Queue)
            }
        }
    }
}


@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun PlayerVolumeControls(
    volume: Float,
    onVolumeChange: (Float) -> Unit,
    onMuteToggle: (() -> Unit)?,
    onRevealControls: () -> Unit,
    textVolume: String,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    onRetry: (() -> Unit)? = null,
    horizontalPadding: Dp = 32.dp,
    rowHeight: Dp = 24.dp,
) {
    val unavailable = if (enabled) null else stringResource(Res.string.app_volume_unavailable)
    Row(
        modifier.fillMaxWidth()
            .height(rowHeight)
            .padding(horizontal = horizontalPadding),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (unavailable != null && onRetry != null)
            TooltipBox(
                positionProvider = TooltipDefaults.rememberTooltipPositionProvider(TooltipAnchorPosition.Above),
                tooltip = { PlainTooltip { Text(unavailable) } },
                state = rememberTooltipState(),
            ) {
                IconTouch(
                    "speaker",
                    stringResource(Res.string.retry_app_volume),
                    onRetry,
                    Color.White.copy(alpha = .45f),
                    iconSize = 16.dp,
                    touchSize = 28.dp,
                )
            }
        else if (onMuteToggle == null || !enabled)
            MusicIcon("speaker", Color.White.copy(alpha = .45f), 14.dp)
        else
            IconTouch(
                if (volume == 0f) "speaker" else "volume",
                stringResource(if (volume == 0f) Res.string.unmute else Res.string.mute),
                onMuteToggle,
                Color.White.copy(alpha = .75f),
                iconSize = 16.dp,
                touchSize = 28.dp,
            )
        MusicProgress(
            if (enabled) volume else 0f,
            onVolumeChange,
            onRevealControls,
            Modifier.weight(1f).then(if (enabled) Modifier else Modifier.semantics { disabled() }),
            color = Color.White.copy(alpha = .6f),
            track = Color.White.copy(alpha = if (enabled) .2f else .12f),
            label = unavailable ?: textVolume,
            animateValueChanges = enabled,
            seekEnabled = enabled,
            keyboardEnabled = enabled && onMuteToggle != null,
        )
        MusicIcon("volume", Color.White.copy(alpha = .45f), 20.dp)
    }
}
