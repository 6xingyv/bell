// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.gestures.draggable
import androidx.compose.foundation.gestures.rememberDraggableState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.DeviceAppearance
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.playback.RemotePlaybackController
import com.mocharealm.bell.domain.playback.RemotePlaybackState
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.audio_output
import com.mocharealm.bell.resources.listen_together
import com.mocharealm.bell.resources.output_transfer_failed
import com.mocharealm.bell.ui.glass.BellMenuAnchor
import org.jetbrains.compose.resources.stringResource

private val OutputDeviceRowHeight = 48.dp
private val OutputDeviceRowSpacing = 8.dp
private val OutputDeviceListMaxHeight = 280.dp
private val OutputTrackHeaderHeight = 80.dp
private val OutputErrorHeight = 24.dp

@Composable
fun MusicOutputMenu(
    current: Item?,
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    modifier: Modifier = Modifier,
    centerHorizontally: Boolean = true,
    onGroups: (() -> Unit)?,
    remotePlayback: RemotePlaybackController? = null,
    anchorTint: Color? = null,
    anchorSize: Dp = 40.dp,
) {
    var expanded by remember { mutableStateOf(false) }
    val platform = rememberMusicOutputPlatform(expanded)
    val label = stringResource(Res.string.audio_output)
    val groupLabel = stringResource(Res.string.listen_together)
    val anchor = rememberBellMenuAnchor()
    Box(modifier) {
        Box(Modifier.fillMaxSize().bellMenuAnchor(anchor), contentAlignment = Alignment.Center) {
            IconTouch(
                "airplay",
                label,
                {
                    expanded = true
                    remotePlayback?.refresh()
                    platform.onOpen()
                },
                anchorTint ?: Color.White.copy(alpha = .5f),
                if (anchorSize < 40.dp) 20.dp else 26.dp,
                anchorSize,
            )
        }
        if (expanded) {
            val remote = remotePlayback?.state?.collectAsState()?.value ?: RemotePlaybackState()
            val target = remote.target
            val playerTarget =
                remotePlayback?.playerTarget?.collectAsState()?.value?.takeIf {
                    it.id == target?.id
                }
            val targetVolume = playerTarget?.volume
            val shownItem = if (target == null) current else playerTarget?.item ?: target.item
            val showError = platform.failed || remote.failed
            val rowCount = (platform.routes.size + remote.devices.size).coerceAtLeast(1)
            val listHeight =
                (OutputDeviceRowHeight * rowCount + OutputDeviceRowSpacing * (rowCount - 1))
                    .coerceAtMost(OutputDeviceListMaxHeight)
            OutputPopup(
                anchor, label, groupLabel, onGroups, centerHorizontally, OutputDeviceRowHeight,
                (if (shownItem != null) OutputTrackHeaderHeight else 0.dp) +
                    listHeight + (if (showError) OutputErrorHeight else 0.dp),
                onDismiss = { expanded = false },
            ) {
                Column(Modifier.fillMaxWidth()) {
                    if (shownItem != null)
                        Row(
                            Modifier.fillMaxWidth()
                                .height(OutputTrackHeaderHeight)
                                .padding(horizontal = 8.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MusicArtwork(
                                artworkState,
                                shownItem,
                                Modifier.size(60.dp),
                                loadArtwork,
                                8.dp,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                MusicText(
                                    shownItem.name,
                                    17,
                                    Color.White,
                                    FontWeight.SemiBold,
                                )
                                MusicText(
                                    shownItem.artist,
                                    15,
                                    Color.White.copy(alpha = .65f),
                                )
                            }
                        }
                    Column(
                        Modifier.fillMaxWidth()
                            .heightIn(max = OutputDeviceListMaxHeight)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(OutputDeviceRowSpacing),
                    ) {
                        platform.routes.forEach { route ->
                            val active = target == null && route.selected
                            key("route", route.id) {
                                OutputDeviceRow(
                                    label = route.label,
                                    icon = route.icon,
                                    active = active,
                                    appearance = route.appearance,
                                    volume = route.volume.takeIf { active },
                                    adjustVolume = route.adjustVolume,
                                ) {
                                    remotePlayback?.select(null)
                                    route.select()
                                }
                            }
                        }
                        remote.devices.forEach { device ->
                            val active = device.id == target?.id
                            key("session", device.id) {
                                OutputDeviceRow(
                                    label = device.label,
                                    icon = "airplay",
                                    appearance = device.appearance,
                                    active = active,
                                    volume = targetVolume.takeIf { active },
                                    adjustVolume = remotePlayback?.let { it::setVolume },
                                ) {
                                    remotePlayback?.select(device.id)
                                }
                            }
                        }
                    }
                    if (showError) {
                        Box(
                            Modifier.fillMaxWidth().height(OutputErrorHeight),
                            contentAlignment = Alignment.CenterStart,
                        ) {
                            MusicText(
                                stringResource(Res.string.output_transfer_failed),
                                12,
                                Color.White.copy(alpha = .6f),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
internal expect fun OutputPopup(
    anchor: BellMenuAnchor,
    label: String,
    groupLabel: String,
    onGroups: (() -> Unit)?,
    centerHorizontally: Boolean,
    rowHeight: Dp,
    headerHeight: Dp,
    onDismiss: () -> Unit,
    content: @Composable () -> Unit,
)

@Composable
private fun OutputDeviceRow(
    label: String,
    icon: String,
    active: Boolean,
    appearance: DeviceAppearance? = null,
    volume: Float? = null,
    adjustVolume: ((Float) -> Unit)? = null,
    choose: () -> Unit,
) {
    val foreground = if (active) Color.Black else Color.White
    val volumeModifier =
        if (volume != null && adjustVolume != null) {
            var width by remember { mutableIntStateOf(1) }
            var dragVolume by remember { mutableFloatStateOf(volume) }
            val change by rememberUpdatedState(adjustVolume)
            val drag = rememberDraggableState { delta ->
                dragVolume = (dragVolume + delta / width.coerceAtLeast(1)).coerceIn(0f, 1f)
                change(dragVolume)
            }
            Modifier.onSizeChanged { width = it.width }
                .draggable(drag, Orientation.Horizontal, onDragStarted = { dragVolume = volume })
                .semantics {
                    progressBarRangeInfo = ProgressBarRangeInfo(volume, 0f..1f)
                    setProgress {
                        adjustVolume(it.coerceIn(0f, 1f))
                        true
                    }
                }
        } else Modifier
    Box(
        Modifier.fillMaxWidth()
            .height(OutputDeviceRowHeight)
            .clip(musicShape(OutputDeviceRowHeight / 2))
            .semantics { selected = active }
            .background(
                Color.White.copy(
                    alpha =
                        when {
                            volume != null -> .4f
                            active -> 1f
                            else -> .12f
                        }
                )
            )
            .then(volumeModifier)
    ) {
        if (volume != null) {
            Box(
                Modifier.fillMaxHeight()
                    .fillMaxWidth(volume.coerceIn(0f, 1f))
                    .background(Color.White)
            )
        }
        Row(
            Modifier.fillMaxSize().clickable(onClick = choose).padding(horizontal = 16.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            DeviceAppearanceIcon(appearance, icon, foreground, 23.dp)
            Spacer(Modifier.width(10.dp))
            MusicText(label, 17, foreground, FontWeight.Medium, Modifier.weight(1f))
            if (active) MusicIcon("checkmark.circle.fill", foreground, 20.dp)
        }
    }
}
