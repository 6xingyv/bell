// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.visible
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningState
import com.mocharealm.bell.domain.playback.RemotePlaybackController
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.create_listening_group
import com.mocharealm.bell.resources.default_listening_group_name
import com.mocharealm.bell.resources.join_listening_group
import com.mocharealm.bell.resources.leave_listening_group
import com.mocharealm.bell.resources.listen_together
import com.mocharealm.bell.resources.listening_group_name
import com.mocharealm.bell.resources.no_listening_groups
import com.mocharealm.bell.ui.screen.player.PlayerViewModel
import org.jetbrains.compose.resources.stringResource

@Composable
expect fun MusicOutputMenu(
    current: Item?,
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    modifier: Modifier = Modifier,
    centerHorizontally: Boolean = true,
    onGroups: (() -> Unit)?,
    remotePlayback: RemotePlaybackController? = null,
    anchorTint: Color? = null,
    anchorSize: Dp = 40.dp,
)

@Composable
internal fun ListeningAvatar(name: String?, imageUrl: String?, size: Dp = 24.dp) {
    Box(
        Modifier.size(size)
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                blendMode = BlendMode.SrcOver
            }
            .clip(CircleShape)
            .background(Color(0xFF666479)),
        contentAlignment = Alignment.Center,
    ) {
        MusicText(
            name?.take(1).orEmpty(),
            (size.value * .5f).toInt(),
            Color.White,
            FontWeight.SemiBold,
        )
        AsyncImage(imageUrl, name, Modifier.fillMaxSize(), contentScale = ContentScale.Crop)
    }
}

@Composable
fun ListeningGroupsSheet(
    state: ListeningState,
    userName: String?,
    currentUserId: String?,
    viewModel: PlayerViewModel,
    visible: Boolean = true,
    dismiss: () -> Unit,
) {
    val defaultName = stringResource(Res.string.default_listening_group_name, userName.orEmpty())
    var name by remember(currentUserId) { mutableStateOf(defaultName) }
    LaunchedEffect(visible) { if (visible) viewModel.loadListeningGroups() }
    val otherGroups = state.groups.filter { it.id != state.group?.id }
    val groupName = stringResource(Res.string.listening_group_name)
    val leave = stringResource(Res.string.leave_listening_group)
    val create = stringResource(Res.string.create_listening_group)
    val join = stringResource(Res.string.join_listening_group)
    val empty = stringResource(Res.string.no_listening_groups)
    MusicListSheet(stringResource(Res.string.listen_together), visible, dismiss) {
        val activeGroup = state.group
        if (activeGroup != null) {
            item(key = "group-name") {
                MusicText(
                    activeGroup.name,
                    13,
                    Color.Gray,
                    modifier = Modifier.padding(start = 20.dp, bottom = 8.dp),
                )
            }
            item(key = "group-members") {
                BellGroup {
                    activeGroup.participants.forEachIndexed { index, participant ->
                        val userId =
                            state.members.firstOrNull { it.name == participant }?.id
                                ?: userName?.takeIf { it == participant }?.let { currentUserId }
                                ?: state.entries.firstOrNull { it.userName == participant }?.userId
                        BellRow(
                            participant,
                            leading = {
                                ListeningAvatar(
                                    participant,
                                    viewModel.listeningAvatar(userId),
                                    28.dp,
                                )
                            },
                            showTopSeparator = index > 0,
                        )
                    }
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
            item(key = "leave-group") {
                BellGroup {
                    BellRow(
                        leave,
                        onClick = {
                            viewModel.leaveListeningGroup()
                            dismiss()
                        },
                        leading = {
                            MusicIcon("rectangle.portrait.and.arrow.right", MusicAccent, 24.dp)
                        },
                    )
                }
            }
        } else {
            item(key = "create-group") {
                BellGroup {
                    BellField(name, { name = it }, groupName)
                    BellRow(
                        create,
                        onClick = {
                            viewModel.createListeningGroup(name.trim())
                            dismiss()
                        },
                        leading = { MusicIcon("plus", MusicAccent, 24.dp) },
                        showTopSeparator = true,
                        enabled = name.isNotBlank() && state.connected && !state.busy,
                    )
                }
            }
            item { Spacer(Modifier.height(24.dp)) }
            item {
                MusicText(
                    join,
                    13,
                    Color.Gray,
                    modifier = Modifier.padding(start = 20.dp, bottom = 8.dp),
                )
            }
            item(key = "available-groups") {
                BellGroup {
                    if (otherGroups.isEmpty()) BellRow(empty)
                    otherGroups.forEachIndexed { index, group ->
                        BellRow(
                            group.name,
                            group.participants.joinToString("、"),
                            onClick = {
                                viewModel.joinListeningGroup(group.id)
                                dismiss()
                            },
                            leading = { MusicIcon("shareplay", MusicAccent, 24.dp) },
                            showTopSeparator = index > 0,
                            enabled = state.connected && !state.busy,
                        )
                    }
                }
            }
        }
    }
}
