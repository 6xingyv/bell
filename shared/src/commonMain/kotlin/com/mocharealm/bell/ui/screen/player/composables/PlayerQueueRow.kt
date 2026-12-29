// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.player.composables

import androidx.compose.animation.core.copy
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ListeningEntry
import com.mocharealm.bell.ui.composables.ListeningAvatar
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.MusicText

@Composable
internal fun PlayerQueueRow(
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    track: Item,
    listeningActive: Boolean,
    loadListeningAvatar: (String?) -> String?,
    modifier: Modifier = Modifier,
    handle: Modifier? = null,
    entry: ListeningEntry? = null,
    contentInset: Dp = 0.dp,
    reorderGesture: Modifier = Modifier,
    play: () -> Unit,
) {
    Row(
        modifier.fillMaxWidth().height(56.dp).clickable(onClick = play)
            .padding(horizontal = contentInset).then(reorderGesture),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MusicArtwork(artworkState, track, Modifier.size(48.dp), loadArtwork, 4.dp)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            MusicText(track.name, 17, Color.White.copy(alpha = .85f))
            MusicText(track.artist, 13, Color.White.copy(alpha = .45f))
        }
        if (handle != null && listeningActive && entry?.userName != null) {
            Spacer(Modifier.width(8.dp))
            ListeningAvatar(entry.userName, loadListeningAvatar(entry.userId), 24.dp)
        }
        if (handle != null)
            Box(handle.width(32.dp).fillMaxHeight(), contentAlignment = Alignment.CenterEnd) {
                MusicIcon("grabber", Color.White.copy(alpha = .35f), 19.dp)
            }
    }
}
