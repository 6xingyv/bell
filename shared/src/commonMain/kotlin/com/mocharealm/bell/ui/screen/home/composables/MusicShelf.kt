// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home.composables

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.ui.composables.AlbumTile
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.MusicText

private val AlbumShelfArtworkSize = 156.dp

@Composable
internal fun MusicShelf(
    title: String,
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    items: List<Item>,
    seed: Item? = null,
    onOpen: (Item) -> Unit,
) {
    Spacer(Modifier.height(16.dp))
    if (seed == null) {
        MusicText(title, 24, weight = FontWeight.Bold, modifier = Modifier.padding(horizontal = 20.dp))
    } else {
        val secondary = if (LocalMusicDark.current) Color(0xFFC5C5C7) else Color(0xFF585861)
        Row(
            Modifier.fillMaxWidth().clickable { onOpen(seed) }.padding(horizontal = 20.dp, vertical = 6.dp),
            horizontalArrangement = Arrangement.spacedBy(11.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            MusicArtwork(
                artworkState, seed, Modifier.size(44.dp), loadArtwork, 7.dp,
                contentScale = ContentScale.Crop,
            )
            Column(Modifier.weight(1f)) {
                MusicText(title, 22, weight = FontWeight.Bold)
                Row(verticalAlignment = Alignment.CenterVertically) {
                    MusicText(seed.name, 14, secondary, modifier = Modifier.weight(1f, fill = false))
                    Spacer(Modifier.width(3.dp))
                    MusicIcon("chevron", secondary, 13.dp)
                }
            }
        }
    }
    Spacer(Modifier.height(4.dp))
    val list = rememberLazyListState()
    HomeAlbumRail(list, AlbumShelfArtworkSize) {
        items(items, key = { it.id }) { item ->
            AlbumTile(
                artworkState = artworkState,
                loadArtwork = loadArtwork,
                item = item,
                modifier = Modifier.width(AlbumShelfArtworkSize),
                onOpen = { onOpen(item) },
            )
        }
    }
}
