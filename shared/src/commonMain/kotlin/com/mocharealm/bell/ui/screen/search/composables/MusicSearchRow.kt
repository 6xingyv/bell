// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.search.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.add_to_queue
import com.mocharealm.bell.resources.albums
import com.mocharealm.bell.resources.artists
import com.mocharealm.bell.resources.favorites
import com.mocharealm.bell.resources.genre
import com.mocharealm.bell.resources.music
import com.mocharealm.bell.resources.open
import com.mocharealm.bell.resources.playlists
import com.mocharealm.bell.resources.songs
import com.mocharealm.bell.resources.unfavorite
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.composables.MusicDownloadMarker
import com.mocharealm.bell.ui.composables.MusicMenu
import com.mocharealm.bell.ui.composables.MusicMenuAction
import com.mocharealm.bell.ui.composables.MusicMenuStyle
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.nav.rememberArtworkLink
import org.jetbrains.compose.resources.stringResource

internal val LocalSearchResultMenu =
    staticCompositionLocalOf<@Composable (Item) -> List<MusicMenuAction>> {
        { emptyList() }
    }

@Composable
internal fun MusicSearchRow(
    artworkState: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    item: Item,
    downloaded: Boolean,
    onOpen: () -> Unit,
    onFavorite: () -> Unit,
    onEnqueue: () -> Unit,
    contentInset: Dp = 0.dp,
) {
    val text_add_to_queue = stringResource(Res.string.add_to_queue)
    val text_albums = stringResource(Res.string.albums)
    val text_artists = stringResource(Res.string.artists)
    val text_favorites = stringResource(Res.string.favorites)
    val text_genre = stringResource(Res.string.genre)
    val text_music = stringResource(Res.string.music)
    val text_open = stringResource(Res.string.open)
    val text_playlists = stringResource(Res.string.playlists)
    val text_songs = stringResource(Res.string.songs)
    val text_unfavorite = stringResource(Res.string.unfavorite)

    val link = rememberArtworkLink(item.id, open = onOpen)
    val label =
        when (item.type) {
            "Audio" -> text_songs
            "MusicAlbum" -> text_albums
            "Playlist" -> text_playlists
            "MusicArtist" -> text_artists
            "MusicGenre" -> text_genre
            else -> text_music
        }
    Row(
        Modifier.fillMaxWidth().height(72.dp).clickable(onClick = link.open)
            .padding(horizontal = contentInset),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        MusicArtwork(
            artworkState,
            item,
            Modifier.size(56.dp),
            loadArtwork,
            if (item.type == "MusicArtist") 28.dp else 5.dp,
            sharedKey = link.key,
        )
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f)) {
            MusicText(item.name, 17)
            MusicText(
                listOf(label, item.artist).filter { it.isNotBlank() }.joinToString(" · "),
                13,
                Color.Gray,
            )
        }
        if (item.type == "Audio") MusicDownloadMarker(item, downloaded, Color.Gray)
        MusicMenu(
            modifier = Modifier.size(40.dp),
            style = MusicMenuStyle.Plain,
            expandedActions = {
                LocalSearchResultMenu.current(item).ifEmpty {
                    buildList {
                        add(MusicMenuAction(text_open, "play", action = onOpen))
                        add(
                            MusicMenuAction(
                                if (item.userData.favorite) text_unfavorite else text_favorites,
                                if (item.userData.favorite) "star.fill" else "star",
                                action = onFavorite,
                            )
                        )
                        if (item.type == "Audio")
                            add(MusicMenuAction(text_add_to_queue, "queue", action = onEnqueue))
                    }
                }
            },
        )
    }
    Box(
        Modifier.padding(start = contentInset + 68.dp, end = contentInset)
            .fillMaxWidth()
            .height(.5.dp)
            .background(Color.Black.copy(alpha = .1f))
    )
}
