// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.clickable
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.NamedItem
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.go_to_album
import com.mocharealm.bell.resources.go_to_artist
import com.mocharealm.bell.ui.screen.library.LibraryMenuActions
import com.mocharealm.bell.ui.screen.library.LibraryMenuState
import com.mocharealm.bell.ui.utils.BellStrings

/** Artist identities come from server relations; group names containing & are never split. */
internal fun artistChoices(
    item: Item,
    state: LibraryMenuState,
    albumArtists: Boolean,
    offline: Boolean = false,
): List<NamedItem> {
    val relations = if (albumArtists) item.albumArtists else item.artistItems
    val names = if (albumArtists) item.albumArtistNames else item.artists
    val known = if (offline) state.offlineArtists else state.artists
    return (relations.ifEmpty {
            names.map { name ->
                NamedItem(known.firstOrNull { it.name.equals(name, true) }?.id.orEmpty(), name)
            }
        })
        .filter { it.name.isNotBlank() }
        .distinctBy { it.id.ifBlank { it.name.lowercase() } }
}

internal fun artistChoiceMenu(
    choices: List<NamedItem>,
    offline: Boolean,
    loadArtwork: (Item, Int, Boolean) -> String?,
    onOpenArtist: (NamedItem, Boolean) -> Unit,
): List<MusicMenuAction> = choices.map { choice ->
    MusicMenuAction(
        choice.name,
        "music.microphone",
        hasAvatar = true,
        avatarUrl =
            choice.id
                .takeIf { it.isNotBlank() }
                ?.let { loadArtwork(Item(it, choice.name, "MusicArtist"), 96, offline) },
    ) {
        onOpenArtist(choice, offline)
    }
}

@Composable
internal fun AlbumArtistLink(
    choices: List<NamedItem>,
    offline: Boolean,
    loadArtwork: (Item, Int, Boolean) -> String?,
    onOpenArtist: (NamedItem, Boolean) -> Unit,
    modifier: Modifier = Modifier,
    content: @Composable () -> Unit,
) {
    if (choices.size > 1)
        MusicTextMenu(
            artistChoiceMenu(choices, offline, loadArtwork, onOpenArtist),
            modifier,
            content,
        )
    else
        androidx.compose.foundation.layout.Box(
            modifier.clickable(enabled = choices.isNotEmpty()) {
                choices.firstOrNull()?.let { onOpenArtist(it, offline) }
            }
        ) {
            content()
        }
}

internal fun playerArtistMenu(
    strings: BellStrings,
    state: LibraryMenuState,
    actions: LibraryMenuActions,
    item: Item,
    leave: () -> Unit,
    offlineOnly: Boolean = false,
): List<MusicMenuAction> {
    val choices = artistChoices(item, state, albumArtists = false, offline = offlineOnly)
    val selection =
        artistChoiceMenu(
            choices,
            offlineOnly,
            actions.loadArtwork,
        ) { choice, offline ->
            leave()
            actions.openArtist(choice, offline)
        }
    val albums = if (offlineOnly) state.offlineAlbums else state.albums
    val album =
        albums.firstOrNull { it.id == item.albumId }
            ?: item.albumId?.let {
                Item(
                    it,
                    item.album.orEmpty(),
                    "MusicAlbum",
                    albumArtist = item.albumArtist,
                    albumArtists = item.albumArtists,
                )
            }
    return listOf(
        MusicMenuAction(
            strings[Res.string.go_to_artist],
            "music.microphone",
            enabled = choices.isNotEmpty(),
            subtitle = item.artist.takeIf { it.isNotBlank() },
            children = if (choices.size > 1) selection else emptyList(),
        ) {
            choices.firstOrNull()?.let {
                leave()
                actions.openArtist(it, offlineOnly)
            }
        },
        MusicMenuAction(
            strings[Res.string.go_to_album],
            "albums",
            enabled = album != null,
            subtitle = item.album,
        ) {
            album?.let {
                leave()
                actions.openAlbum(it, offlineOnly)
            }
        },
    )
}
