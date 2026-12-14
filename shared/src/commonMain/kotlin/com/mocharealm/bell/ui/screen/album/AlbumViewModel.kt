// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.album

import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.LyricDocument
import com.mocharealm.bell.domain.model.NamedItem
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.mvi.FeatureViewModel
import kotlinx.coroutines.flow.StateFlow

data class AlbumState(
    val album: Item?,
    val albumSongs: List<Item>,
    val songs: List<Item>,
    val downloading: Set<String>,
    val downloaded: Set<String>,
    val downloadedCollections: Set<String>,
    val manualQueueCount: Int,
    val mayDelete: Boolean,
    val artistChoices: List<NamedItem>,
    val artwork: MusicArtworkState,
)

sealed interface AlbumIntent {
    data object Close : AlbumIntent

    data class Play(val items: List<Item>, val index: Int = 0, val positionMs: Long = 0) :
        AlbumIntent

    data class Download(val item: Item, val tracks: List<Item> = emptyList()) : AlbumIntent

    data class CancelDownload(val item: Item) : AlbumIntent

    data class RemoveDownload(val item: Item) : AlbumIntent

    data class OpenArtist(val choice: NamedItem, val offlineOnly: Boolean) : AlbumIntent

    data class PlayNext(val item: Item) : AlbumIntent

    data class PlayLast(val item: Item) : AlbumIntent

    data class Delete(val item: Item) : AlbumIntent
}

internal data class AlbumActions(
    val close: () -> Unit = {},
    val play: (List<Item>, Int, Long) -> Unit,
    val download: (Item, List<Item>) -> Unit,
    val cancelDownload: (Item) -> Unit,
    val removeDownload: (Item) -> Unit,
    val openArtist: (NamedItem, Boolean) -> Unit,
    val playNext: (Item) -> Unit,
    val playLast: (Item) -> Unit,
    val delete: (Item) -> Unit,
    val loadArtwork: (Item, Int, Boolean) -> String?,
    val loadArtworkPixels: suspend (String) -> ByteArray,
    val loadLyrics: suspend (Session, Item, Boolean) -> LyricDocument,
)

class AlbumViewModel
internal constructor(
    val state: StateFlow<AlbumState>,
    private val actions: AlbumActions,
) : FeatureViewModel<AlbumIntent>() {

    override fun accept(intent: AlbumIntent) {
        when (intent) {
            AlbumIntent.Close -> actions.close()
            is AlbumIntent.Play -> actions.play(intent.items, intent.index, intent.positionMs)
            is AlbumIntent.Download -> actions.download(intent.item, intent.tracks)
            is AlbumIntent.CancelDownload -> actions.cancelDownload(intent.item)
            is AlbumIntent.RemoveDownload -> actions.removeDownload(intent.item)
            is AlbumIntent.OpenArtist -> actions.openArtist(intent.choice, intent.offlineOnly)
            is AlbumIntent.PlayNext -> actions.playNext(intent.item)
            is AlbumIntent.PlayLast -> actions.playLast(intent.item)
            is AlbumIntent.Delete -> actions.delete(intent.item)
        }
    }

    fun loadArtwork(item: Item, width: Int, offlineOnly: Boolean): String? =
        actions.loadArtwork(item, width, offlineOnly)

    suspend fun loadArtworkPixels(url: String): ByteArray = actions.loadArtworkPixels(url)

    internal suspend fun loadLyrics(session: Session, item: Item, offlineOnly: Boolean): LyricDocument =
        actions.loadLyrics(session, item, offlineOnly)
}
