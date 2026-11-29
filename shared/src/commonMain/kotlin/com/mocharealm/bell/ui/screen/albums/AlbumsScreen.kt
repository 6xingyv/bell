// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.albums

import androidx.compose.foundation.layout.columns
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.key
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.albums
import com.mocharealm.bell.ui.composables.AlbumTile
import com.mocharealm.bell.ui.composables.CoverListRow
import com.mocharealm.bell.ui.composables.DetailList
import com.mocharealm.bell.ui.composables.LocalMusicGridColumns
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.nav.rememberArtworkLink
import com.mocharealm.bell.ui.screen.library.LibraryActions
import com.mocharealm.bell.ui.screen.library.composables.LibraryCollection
import com.mocharealm.bell.ui.screen.library.composables.libraryCollectionGrid
import com.mocharealm.bell.ui.utils.LocalMusicOffline
import org.jetbrains.compose.resources.stringResource

@Composable
internal fun AlbumsScreen(
    artworkState: MusicArtworkState,
    actions: LibraryActions,
    albums: List<Item>,
    back: () -> Unit,
    collection: LibraryCollection,
) {
    val text_albums = stringResource(Res.string.albums)
    val sorted = collection.sorted(albums)
    val grid = collection.grid
    val columns = LocalMusicGridColumns.current
    val offline = LocalMusicOffline.current
    val loadArtwork = actions.loadArtwork

    DetailList(text_albums, back) {
        if (grid) {
            libraryCollectionGrid(sorted, columns) { item, modifier ->
                AlbumTile(
                    artworkState = artworkState,
                    loadArtwork = loadArtwork,
                    item = item,
                    modifier = modifier,
                    onOpen = { actions.openItem(item, offline) },
                )
            }
        } else {
            items(sorted, key = { it.id }) { item ->
                val link =
                    rememberArtworkLink(item.id) {
                        actions.openItem(item, offline)
                    }
                CoverListRow(
                    item.name,
                    item.artist,
                    {
                        MusicArtwork(
                            artworkState,
                            item,
                            Modifier.size(64.dp),
                            loadArtwork,
                            5.dp,
                            sharedKey = link.key,
                        )
                    },
                    link.open,
                )
            }
        }
    }
}
