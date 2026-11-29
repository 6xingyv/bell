// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.ui.screen.library.FavoriteDetailPort
import com.mocharealm.bell.ui.screen.playlists.PlaylistDetailPort

/** Routes detail edits to the active route owner without making the app shell own detail state. */
internal class DetailRouteDispatcher : FavoriteDetailPort, PlaylistDetailPort {
    var onOpen: ((Item, Boolean) -> Unit)? = null
    var currentAlbum: (() -> Item?)? = null
    var onInvalidate: (() -> Unit)? = null
    var onUpdateTracks: ((String, Boolean) -> Unit)? = null
    var onUpdateAlbum: ((Item) -> Unit)? = null
    var onRefresh: ((Item) -> Unit)? = null
    var onClose: (() -> Unit)? = null

    override val activeAlbum: Item?
        get() = currentAlbum?.invoke()

    fun open(item: Item, offline: Boolean) {
        onOpen?.invoke(item, offline)
    }

    override fun invalidateCache() {
        onInvalidate?.invoke()
    }

    override fun updateTracks(id: String, favorite: Boolean) {
        onUpdateTracks?.invoke(id, favorite)
    }

    override fun updateAlbum(album: Item) {
        onUpdateAlbum?.invoke(album)
    }

    override fun refresh(item: Item) {
        onRefresh?.invoke(item)
    }

    override fun close() {
        onClose?.invoke()
    }
}
