// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.library

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.NamedItem
import com.mocharealm.bell.domain.model.PlaylistInfo
import com.mocharealm.bell.ui.LibraryDialog
import com.mocharealm.bell.ui.composables.MusicArtworkState

internal data class LibraryDialogState(
    val dialog: LibraryDialog?,
    val loading: Boolean,
    val songs: List<Item>,
    val playlists: List<Item>,
    val admin: Boolean,
    val error: MusicError?,
    val artwork: MusicArtworkState,
)

internal data class LibraryDialogActions(
    val dismiss: () -> Unit,
    val show: (LibraryDialog?) -> Unit,
    val delete: (Item) -> Unit,
    val enqueue: (List<Item>) -> Unit,
    val addToPlaylist: (Item, List<Item>) -> Unit,
    val createPlaylist: (String, List<Item>, ByteArray?) -> Unit,
    val renamePlaylist: (Item, String) -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
)

internal data class LibraryMenuState(
    val server: String?,
    val userId: String?,
    val playlistInfo: PlaylistInfo?,
    val pins: List<Item>,
    val downloading: Set<String>,
    val downloaded: Set<String>,
    val downloadedCollections: Set<String>,
    val albums: List<Item>,
    val artists: List<Item>,
    val offlineAlbums: List<Item>,
    val offlineArtists: List<Item>,
    val deleteAllowed: Boolean,
)

internal data class LibraryMenuActions(
    val download: (Item, List<Item>) -> Unit,
    val favorite: (Item) -> Unit,
    val pin: (Item) -> Unit,
    val showDialog: (LibraryDialog?) -> Unit,
    val station: (Item) -> Unit,
    val credits: (Item) -> Unit,
    val removeDownload: (Item) -> Unit,
    val suggestLess: (Item) -> Unit,
    val openAlbum: (Item, Boolean) -> Unit,
    val openArtist: (NamedItem, Boolean) -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
)
