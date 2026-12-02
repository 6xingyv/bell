// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.add
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.visible
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.add_music
import com.mocharealm.bell.resources.add_song_count
import com.mocharealm.bell.resources.add_songs_to_queue
import com.mocharealm.bell.resources.add_to_playlist
import com.mocharealm.bell.resources.cancel
import com.mocharealm.bell.resources.create_station
import com.mocharealm.bell.resources.delete
import com.mocharealm.bell.resources.delete_from_library
import com.mocharealm.bell.resources.delete_item_confirmation
import com.mocharealm.bell.resources.delete_media_warning
import com.mocharealm.bell.resources.delete_playlist_warning
import com.mocharealm.bell.resources.download
import com.mocharealm.bell.resources.downloaded
import com.mocharealm.bell.resources.downloading
import com.mocharealm.bell.resources.edit_playlist
import com.mocharealm.bell.resources.favorites
import com.mocharealm.bell.resources.name
import com.mocharealm.bell.resources.new_playlist
import com.mocharealm.bell.resources.pin_album
import com.mocharealm.bell.resources.pin_playlist
import com.mocharealm.bell.resources.pin_song
import com.mocharealm.bell.resources.remove_download
import com.mocharealm.bell.resources.save
import com.mocharealm.bell.resources.search_library
import com.mocharealm.bell.resources.share
import com.mocharealm.bell.resources.share_artist
import com.mocharealm.bell.resources.share_lyrics
import com.mocharealm.bell.resources.show_credits
import com.mocharealm.bell.resources.suggest_less
import com.mocharealm.bell.resources.unfavorite
import com.mocharealm.bell.resources.unpin
import com.mocharealm.bell.ui.LibraryDialog
import com.mocharealm.bell.ui.screen.library.LibraryDialogActions
import com.mocharealm.bell.ui.screen.library.LibraryDialogState
import com.mocharealm.bell.ui.screen.library.LibraryMenuActions
import com.mocharealm.bell.ui.screen.library.LibraryMenuState
import com.mocharealm.bell.ui.utils.BellStrings
import org.jetbrains.compose.resources.pluralStringResource
import org.jetbrains.compose.resources.stringResource

internal fun songMenu(
    strings: BellStrings,
    state: LibraryMenuState,
    actions: LibraryMenuActions,
    item: Item,
    share: (String) -> Unit,
    onShareLyrics: (() -> Unit)? = null,
    leavePlayer: () -> Unit = {},
    offlineOnly: Boolean = false,
): List<MusicMenuAction> = buildList {
    add(
        MusicMenuAction(
            if (item.id in state.downloading) strings[Res.string.downloading]
            else if (item.id in state.downloaded) strings[Res.string.downloaded]
            else strings[Res.string.download],
            if (item.id in state.downloaded) "check" else "download",
            quick = true,
            enabled = item.id !in state.downloading,
        ) {
            actions.download(item, emptyList())
        }
    )
    add(
        MusicMenuAction(
            if (item.userData.favorite) strings[Res.string.unfavorite]
            else strings[Res.string.favorites],
            if (item.userData.favorite) "star.fill" else "star",
            quick = true,
        ) {
            actions.favorite(item)
        }
    )
    add(
        MusicMenuAction(strings[Res.string.share], "share", quick = true) {
            share("${state.server}/web/#/details?id=${item.id}")
        }
    )
    add(
        MusicMenuAction(
            if (state.pins.any { it.id == item.id }) strings[Res.string.unpin]
            else strings[Res.string.pin_song],
            "pin",
        ) {
            actions.pin(item)
        }
    )
    add(
        MusicMenuAction(strings[Res.string.add_to_playlist], "playlist") {
            actions.showDialog(LibraryDialog.AddToPlaylist(listOf(item)))
        }
    )
    add(
        MusicMenuAction(strings[Res.string.create_station], "radio", separatorBefore = true) {
            actions.station(item)
        }
    )
    val navigation = playerArtistMenu(strings, state, actions, item, leavePlayer, offlineOnly)
    add(navigation[1].copy(separatorBefore = true))
    add(navigation[0])
    add(
        MusicMenuAction(strings[Res.string.show_credits], "info.circle") {
            leavePlayer()
            actions.credits(item)
        }
    )
    add(
        MusicMenuAction(
            strings[Res.string.share_lyrics],
            "shareLyrics",
            enabled = onShareLyrics != null,
        ) {
            onShareLyrics?.invoke()
        }
    )
    if (item.id in state.downloaded)
        add(
            MusicMenuAction(
                strings[Res.string.remove_download],
                "xmark.circle",
                separatorBefore = true,
                enabled = item.id !in state.downloading,
            ) {
                actions.removeDownload(item)
            }
        )
    add(
        MusicMenuAction(
            strings[Res.string.delete_from_library],
            "trash",
            separatorBefore = item.id !in state.downloaded,
            destructive = true,
            enabled = item.canDelete ?: state.deleteAllowed,
        ) {
            actions.showDialog(LibraryDialog.Delete(item))
        }
    )
}

internal fun artistDetailMenu(
    strings: BellStrings,
    state: LibraryMenuState,
    actions: LibraryMenuActions,
    artist: Item,
    share: (String) -> Unit,
): List<MusicMenuAction> =
    listOf(
        MusicMenuAction(strings[Res.string.create_station], "radio") { actions.station(artist) },
        MusicMenuAction(strings[Res.string.share_artist], "share") {
            share("${state.server}/web/#/details?id=${artist.id}")
        },
        MusicMenuAction(strings[Res.string.suggest_less], "dislike") { actions.suggestLess(artist) },
    )

internal fun collectionMenu(
    strings: BellStrings,
    state: LibraryMenuState,
    actions: LibraryMenuActions,
    item: Item,
    tracks: List<Item>,
    share: (String) -> Unit,
): List<MusicMenuAction> {
    val real = !item.id.startsWith("jellify-")
    val playlist = item.type == "Playlist"
    return buildList {
        add(
            MusicMenuAction(
                if (item.id in state.downloading) strings[Res.string.downloading]
                else if (item.id in state.downloadedCollections) strings[Res.string.downloaded]
                else strings[Res.string.download],
                "download",
                quick = true,
                enabled = tracks.isNotEmpty() && item.id !in state.downloading,
            ) {
                actions.download(item, tracks)
            }
        )
        add(
            MusicMenuAction(
                if (item.userData.favorite) strings[Res.string.unfavorite]
                else strings[Res.string.favorites],
                if (item.userData.favorite) "star.fill" else "star",
                quick = true,
                enabled = real,
            ) {
                actions.favorite(item)
            }
        )
        add(
            MusicMenuAction(strings[Res.string.share], "share", quick = true, enabled = real) {
                share("${state.server}/web/#/details?id=${item.id}")
            }
        )
        add(
            MusicMenuAction(
                if (state.pins.any { it.id == item.id }) strings[Res.string.unpin]
                else if (playlist) strings[Res.string.pin_playlist]
                else strings[Res.string.pin_album],
                "pin",
                enabled = real && item.type in listOf("Playlist", "MusicAlbum"),
            ) {
                actions.pin(item)
            }
        )
        if (playlist) {
            add(
                MusicMenuAction(
                    strings[Res.string.edit_playlist],
                    "edit",
                    enabled =
                        state.playlistInfo?.canEdit == true ||
                            state.playlistInfo?.owner == state.userId,
                ) {
                    actions.showDialog(LibraryDialog.EditPlaylist(item))
                }
            )
            add(
                MusicMenuAction(
                    strings[Res.string.add_music],
                    "plus",
                    enabled =
                        state.playlistInfo?.canEdit == true ||
                            state.playlistInfo?.owner == state.userId,
                ) {
                    actions.showDialog(LibraryDialog.AddMusic(item))
                }
            )
        }
        add(
            MusicMenuAction(
                strings[Res.string.add_to_playlist],
                "playlist",
                enabled = tracks.isNotEmpty(),
            ) {
                actions.showDialog(LibraryDialog.AddToPlaylist(tracks))
            }
        )
        add(
            MusicMenuAction(
                strings[Res.string.suggest_less],
                "dislike",
                separatorBefore = true,
                enabled = real,
            ) {
                actions.suggestLess(item)
            }
        )
        if (item.type == "MusicAlbum" && item.id in state.downloadedCollections)
            add(
                MusicMenuAction(
                    strings[Res.string.remove_download],
                    "xmark.circle",
                    separatorBefore = true,
                    enabled =
                        item.id !in state.downloading && tracks.none { it.id in state.downloading },
                ) {
                    actions.removeDownload(item)
                }
            )
        add(
            MusicMenuAction(
                strings[Res.string.delete_from_library],
                "trash",
                separatorBefore =
                    !(item.type == "MusicAlbum" && item.id in state.downloadedCollections),
                destructive = true,
                enabled = real && (item.canDelete ?: state.deleteAllowed),
            ) {
                actions.showDialog(LibraryDialog.Delete(item))
            }
        )
    }
}

@Composable
internal fun MusicLibraryDialog(state: LibraryDialogState, actions: LibraryDialogActions) {
    val text_add_music = stringResource(Res.string.add_music)
    val text_add_to_playlist = stringResource(Res.string.add_to_playlist)
    val text_cancel = stringResource(Res.string.cancel)
    val text_delete = stringResource(Res.string.delete)
    val text_edit_playlist = stringResource(Res.string.edit_playlist)
    val text_delete_playlist_warning = stringResource(Res.string.delete_playlist_warning)
    val text_delete_media_warning = stringResource(Res.string.delete_media_warning)
    val text_name = stringResource(Res.string.name)
    val text_new_playlist = stringResource(Res.string.new_playlist)
    val text_save = stringResource(Res.string.save)
    val text_search_library = stringResource(Res.string.search_library)

    val dismiss = actions.dismiss
    val activeDelete = state.dialog as? LibraryDialog.Delete
    var retainedDelete by remember { mutableStateOf<Item?>(null) }
    SideEffect { if (activeDelete != null) retainedDelete = activeDelete.item }
    val deleteItem = activeDelete?.item ?: retainedDelete
    if (deleteItem != null)
        MusicDeleteAlert(
            visible = activeDelete != null,
            title = stringResource(Res.string.delete_item_confirmation, deleteItem.name),
            message =
                if (deleteItem.type == "Playlist") text_delete_playlist_warning
                else text_delete_media_warning,
            cancelLabel = text_cancel,
            deleteLabel = text_delete,
            enabled = !state.loading,
            dismiss = dismiss,
            confirm = {
                if (activeDelete != null && !state.loading) actions.delete(activeDelete.item)
            },
        )
    val dialog = state.dialog ?: return
    when (dialog) {
        LibraryDialog.AddToQueue -> {
            val title = stringResource(Res.string.add_songs_to_queue)
            val search = stringResource(Res.string.search_library)
            var query by remember { mutableStateOf("") }
            var selected by remember { mutableStateOf(setOf<String>()) }
            val songs =
                state.songs.filter {
                    query.isBlank() ||
                        it.name.contains(query, true) ||
                        it.artist.contains(query, true)
                }
            MusicActionSheet(title, dismiss, expanded = true) {
                BellField(query, { query = it }, search)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 400.dp)) {
                    items(songs, key = { it.id }) { song ->
                        Row(
                            Modifier.fillMaxWidth().height(56.dp).clickable {
                                selected =
                                    if (song.id in selected) selected - song.id
                                    else selected + song.id
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MusicArtwork(
                                state.artwork,
                                song,
                                Modifier.size(44.dp),
                                actions.loadArtwork,
                                5.dp,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                MusicText(song.name, 17)
                                MusicText(song.artist, 13, Color.Gray)
                            }
                            MusicIcon(
                                if (song.id in selected) "check" else "plus",
                                MusicAccent,
                                20.dp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
                BellButton(
                    pluralStringResource(Res.plurals.add_song_count, selected.size, selected.size),
                    {
                        actions.enqueue(state.songs.filter { it.id in selected })
                        dismiss()
                    },
                    Modifier.fillMaxWidth(),
                    selected.isNotEmpty(),
                )
            }
        }
        is LibraryDialog.AddToPlaylist ->
            MusicActionSheet(text_add_to_playlist, dismiss, expanded = true) {
                BellButton(
                    text_new_playlist,
                    { actions.show(LibraryDialog.CreatePlaylist(dialog.items)) },
                    Modifier.fillMaxWidth(),
                    !state.loading,
                )
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 440.dp)) {
                    items(state.playlists, key = { it.id }) { list ->
                        BellRow(
                            list.name,
                            onClick = {
                                if (!state.loading) actions.addToPlaylist(list, dialog.items)
                            },
                            leading = {
                                MusicArtwork(
                                    state.artwork,
                                    list,
                                    Modifier.size(44.dp),
                                    actions.loadArtwork,
                                    5.dp,
                                )
                            },
                        )
                    }
                }
            }
        is LibraryDialog.CreatePlaylist ->
            key(dialog) {
                NewPlaylistSheet(state.loading, state.admin, state.error, dismiss) { name, cover ->
                    actions.createPlaylist(name, dialog.items, cover)
                }
            }
        is LibraryDialog.EditPlaylist -> {
            var name by remember(dialog) { mutableStateOf(dialog.item.name) }
            MusicActionSheet(text_edit_playlist, dismiss) {
                BellField(name, { name = it }, text_name)
                Spacer(Modifier.height(20.dp))
                BellButton(
                    text_save,
                    { actions.renamePlaylist(dialog.item, name) },
                    Modifier.fillMaxWidth(),
                    name.isNotBlank() && !state.loading,
                )
            }
        }
        is LibraryDialog.AddMusic -> {
            var query by remember(dialog) { mutableStateOf("") }
            var selected by remember(dialog) { mutableStateOf(setOf<String>()) }
            val tracks =
                state.songs.filter {
                    query.isBlank() ||
                        it.name.contains(query, true) ||
                        it.artist.contains(query, true)
                }
            MusicActionSheet(text_add_music, dismiss, expanded = true) {
                BellField(query, { query = it }, text_search_library)
                LazyColumn(Modifier.fillMaxWidth().heightIn(max = 360.dp)) {
                    items(tracks, key = { it.id }) { track ->
                        Row(
                            Modifier.fillMaxWidth().height(56.dp).clickable {
                                selected =
                                    if (track.id in selected) selected - track.id
                                    else selected + track.id
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MusicArtwork(
                                state.artwork,
                                track,
                                Modifier.size(44.dp),
                                actions.loadArtwork,
                                5.dp,
                            )
                            Spacer(Modifier.width(10.dp))
                            Column(Modifier.weight(1f)) {
                                MusicText(track.name, 16)
                                MusicText(track.artist, 13, Color.Gray)
                            }
                            MusicIcon(
                                if (track.id in selected) "check" else "plus",
                                MusicAccent,
                                22.dp,
                            )
                        }
                    }
                }
                Spacer(Modifier.height(12.dp))
                BellButton(
                    pluralStringResource(
                        Res.plurals.add_song_count,
                        selected.size,
                        selected.size,
                    ),
                    {
                        actions.addToPlaylist(
                            dialog.playlist,
                            state.songs.filter { it.id in selected },
                        )
                    },
                    Modifier.fillMaxWidth(),
                    selected.isNotEmpty() && !state.loading,
                )
            }
        }
        is LibraryDialog.Delete -> Unit
    }
}
