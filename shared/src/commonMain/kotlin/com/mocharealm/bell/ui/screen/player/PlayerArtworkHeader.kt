// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.LayerOutsets
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.ui.composables.ListeningAvatar
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicMenu
import com.mocharealm.bell.ui.composables.MusicMenuAction
import com.mocharealm.bell.ui.composables.MusicMenuStyle
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.screen.player.composables.MusicPlayerMetadata
import com.mocharealm.bell.ui.screen.player.composables.PlayerRoundIcon
import com.mocharealm.bell.ui.screen.player.composables.QueueCurrentHeaderKey
import com.mocharealm.bell.ui.screen.player.composables.queueHistoryHeaderOffset
import com.mocharealm.bell.ui.utils.musicBackground

@Composable
internal fun PlayerArtworkHeader(
    state: PlayerState,
    item: Item,
    viewModel: PlayerViewModel,
    panel: PlayerPanel,
    tabletLandscape: Boolean,
    queueList: LazyListState,
    coverTop: Dp,
    lyricsBottom: Dp,
    coverX: Dp,
    coverSide: Dp,
    pausedCoverScale: Float,
    compact: Float,
    titleX: Dp,
    titleY: Dp,
    metadataHeight: Dp,
    width: Dp,
    leftPaneWidth: Dp,
    chromeAlpha: () -> Float,
    dragModifier: Modifier,
    favoriteSongsText: String,
    menu: List<MusicMenuAction>,
    artistMenu: (Item, () -> Unit) -> List<MusicMenuAction>,
    dismiss: () -> Unit,
    selectPanel: (PlayerPanel) -> Unit,
    revealControls: () -> Unit,
) {
    val followsQueueScroll = panel == PlayerPanel.Queue && !tabletLandscape
    val headerInfo =
        if (followsQueueScroll)
            queueList.layoutInfo.visibleItemsInfo.firstOrNull { it.key == QueueCurrentHeaderKey }
        else null
    val density = androidx.compose.ui.platform.LocalDensity.current
    val headerOffset =
        if (followsQueueScroll)
            with(density) {
                (headerInfo?.offset ?: if (queueList.layoutInfo.totalItemsCount == 0) 0 else -10000)
                    .toDp()
            }
        else 0.dp

    Box(
        Modifier.fillMaxSize().drawWithContent {
            if (followsQueueScroll)
                clipRect(
                    top =
                        (coverTop +
                                with(density) {
                                    (queueHistoryHeaderOffset(
                                            queueList,
                                            state.history.size,
                                            40.dp.toPx(),
                                        ) + 40.dp.toPx())
                                        .toDp()
                                })
                            .toPx(),
                    bottom = lyricsBottom.toPx(),
                ) {
                    this@drawWithContent.drawContent()
                }
            else drawContent()
        }
    ) {
        Box(Modifier.fillMaxSize().offset(y = headerOffset)) {
            MusicArtwork(
                state.artwork,
                item,
                Modifier.offset(x = coverX, y = coverTop)
                    .size(coverSide)
                    .graphicsLayer {
                        val scale = 1f - (1f - pausedCoverScale) * (1f - compact)
                        scaleX = scale
                        scaleY = scale
                    }
                    .then(
                        if (panel == PlayerPanel.Cover) dragModifier
                        else Modifier.clickable { selectPanel(PlayerPanel.Cover) }
                    ),
                viewModel::loadArtwork,
                9.dp,
                sharedKey = "playing:${item.id}",
                shadowElevation = 24.dp * (1f - compact),
            )
            Row(
                Modifier.offset(
                        x = titleX,
                        y = titleY - (metadataHeight - 52.dp) / 2 + 2.dp * compact,
                    )
                    .width(if (tabletLandscape) leftPaneWidth - 64.dp else width - titleX - 32.dp)
                    .height(metadataHeight)
                    .graphicsLayer {
                        alpha = chromeAlpha()
                        outsets = LayerOutsets(8.dp, 4.dp, 8.dp, 4.dp)
                    },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.Center) {
                    state.listening.entries
                        .getOrNull(state.queueIndex)
                        ?.takeIf { state.listening.active && it.userName != null }
                        ?.let { entry ->
                            Row(
                                Modifier.clip(CircleShape)
                                    .musicBackground(Color.White.copy(alpha = .12f))
                                    .padding(4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                ListeningAvatar(
                                    entry.userName,
                                    viewModel.listeningAvatar(entry.userId),
                                    16.dp,
                                )
                                Spacer(Modifier.width(5.dp))
                                MusicText(
                                    entry.userName.orEmpty(),
                                    11,
                                    Color.White,
                                    modifier = Modifier.padding(end = 5.dp),
                                )
                            }
                        }
                    MusicPlayerMetadata(
                        item.name,
                        item.artist,
                        Modifier.fillMaxWidth(),
                        artistMenu(item, dismiss),
                        expanded = 1f - compact,
                    )
                }
                Spacer(Modifier.width(8.dp))
                PlayerRoundIcon(
                    if (item.userData.favorite) "star.fill" else "star",
                    favoriteSongsText,
                    {
                        viewModel.favorite(item)
                        revealControls()
                    },
                    active = item.userData.favorite,
                )
                Spacer(Modifier.width(16.dp - 8.dp * compact))
                MusicMenu(menu, Modifier.size(32.dp), MusicMenuStyle.Player)
            }
        }
    }
}
