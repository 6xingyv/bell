// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.playback.RemotePlaybackController
import com.mocharealm.bell.domain.playback.RemotePlaybackState
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.audio_output
import com.mocharealm.bell.resources.listen_together
import com.mocharealm.bell.resources.output_transfer_failed
import com.mocharealm.bell.resources.this_device
import org.jetbrains.compose.resources.stringResource

@Composable
actual fun MusicOutputMenu(
    current: Item?,
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    modifier: Modifier,
    centerHorizontally: Boolean,
    onGroups: (() -> Unit)?,
    remotePlayback: RemotePlaybackController?,
    anchorTint: Color?,
    anchorSize: Dp,
) {
    var expanded by remember { mutableStateOf(false) }
    val label = stringResource(Res.string.audio_output)
    val color = if (LocalMusicDark.current) Color.White else Color.Black
    IconTouch(
        "airplay",
        label,
        {
            expanded = true
            remotePlayback?.refresh()
        },
        anchorTint ?: color,
        if (anchorSize < 40.dp) 20.dp else 26.dp,
        anchorSize,
        modifier,
    )
    if (expanded) {
        val remote = remotePlayback?.state?.collectAsState()?.value ?: RemotePlaybackState()
        val targetVolume =
            remotePlayback
                ?.playerTarget
                ?.collectAsState()
                ?.value
                ?.takeIf { it.id == remote.targetId }
                ?.volume
        MusicListSheet(label, true, { expanded = false }) {
            item {
                BellGroup {
                    BellRow(
                        stringResource(Res.string.this_device),
                        onClick = { remotePlayback?.select(null) },
                        leading = { MusicIcon("speaker", color, 22.dp) },
                        trailing =
                            if (remote.targetId == null) {
                                { MusicIcon("checkmark", color, 20.dp) }
                            } else null,
                    )
                    remote.devices.forEach { device ->
                        BellRow(
                            device.label,
                            subtitle = device.item?.name,
                            onClick = { remotePlayback?.select(device.id) },
                            leading = { MusicIcon("airplay", color, 22.dp) },
                            trailing =
                                if (device.id == remote.targetId) {
                                    { MusicIcon("checkmark", color, 20.dp) }
                                } else null,
                            showTopSeparator = true,
                        )
                    }
                }
            }
            if (targetVolume != null) {
                item { RemoteOutputVolume(targetVolume, color, remotePlayback::setVolume) }
            }
            if (remote.failed) {
                item { MusicText(stringResource(Res.string.output_transfer_failed), 14, color) }
            }
            if (onGroups != null) {
                item {
                    BellRow(
                        stringResource(Res.string.listen_together),
                        onClick = {
                            expanded = false
                            onGroups()
                        },
                        leading = { MusicIcon("shareplay", color, 22.dp) },
                    )
                }
            }
        }
    }
}
