// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.playlists

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicError
import com.mocharealm.bell.domain.model.MusicErrorKind
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.model.musicRequire
import com.mocharealm.bell.domain.repository.PlaylistRepository
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import com.mocharealm.bell.ui.screen.library.LibraryDialogStateHolder
import com.mocharealm.bell.ui.screen.library.LibraryViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch

interface PlaylistDetailPort {
    val activeAlbum: Item?

    fun refresh(item: Item)

    fun updateAlbum(item: Item)

    fun close()
}

/** Owns playlist writes and the small consistency updates they require in library/detail state. */
class PlaylistEditingViewModel
internal constructor(
    private val repository: PlaylistRepository,
    private val activeSession: StateFlow<Session?>,
    private val library: LibraryViewModel,
    private val details: PlaylistDetailPort,
    private val dialogs: LibraryDialogStateHolder,
    private val mapError: (Exception) -> MusicError,
) : FeatureViewModel<Nothing>() {
    override fun accept(intent: Nothing) = when (intent) {}

    fun addToPlaylist(playlist: Item, items: List<Item>) = launchOperation {
        val session = requireNotNull(activeSession.value)
        repository.addToPlaylist(session, playlist.id, items.map { it.id })
        if (activeSession.value != session) return@launchOperation
        dialogs.show(null)
        if (details.activeAlbum?.id == playlist.id) details.refresh(playlist)
    }

    fun createPlaylist(name: String, items: List<Item>, cover: ByteArray?) = launchOperation {
        musicRequire(name.isNotBlank(), MusicErrorKind.PlaylistNameRequired)
        val session = requireNotNull(activeSession.value)
        val id = repository.createPlaylist(session, name.trim(), items.map { it.id })
        if (activeSession.value != session) return@launchOperation
        dialogs.show(null)
        try {
            if (cover != null) repository.setPlaylistCover(session, id, cover)
        } finally {
            if (activeSession.value == session) library.load(session)
        }
    }

    fun renamePlaylist(item: Item, name: String) = launchOperation {
        musicRequire(name.isNotBlank(), MusicErrorKind.PlaylistNameRequired)
        val session = requireNotNull(activeSession.value)
        repository.renamePlaylist(session, item, name.trim())
        if (activeSession.value != session) return@launchOperation
        dialogs.show(null)
        library.load(session)
        if (details.activeAlbum?.id == item.id) details.updateAlbum(item.copy(name = name.trim()))
    }

    fun delete(item: Item) = launchOperation {
        musicRequire(
            item.canDelete ?: library.state.value.policy.delete,
            MusicErrorKind.DeleteForbidden,
        )
        val session = requireNotNull(activeSession.value)
        repository.deleteItem(session, item.id)
        if (activeSession.value != session) return@launchOperation
        dialogs.show(null)
        details.close()
        library.removePinAwait(item.id)
        library.load(session)
    }

    private fun launchOperation(block: suspend () -> Unit) {
        scope.launch {
            try {
                block()
            } catch (error: CancellationException) {
                throw error
            } catch (error: Exception) {
                library.setError(mapError(error))
            }
        }
    }
}
