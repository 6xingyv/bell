// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.album

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.unit.TextUnit
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.error_connection
import com.mocharealm.bell.resources.no_lyrics
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.screen.player.composables.LyricsExcerpt
import com.mocharealm.bell.ui.screen.player.composables.LyricsShareSheet
import com.mocharealm.bell.ui.screen.player.composables.shareExcerpt
import com.mocharealm.bell.ui.screen.player.display
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.StringResource
import org.jetbrains.compose.resources.stringResource

internal class AlbumLyricsShareRequest(val item: Item)

@Composable
internal fun AlbumLyricsShare(
    item: Item,
    session: Session,
    offlineOnly: Boolean,
    artwork: MusicArtworkState,
    viewModel: AlbumViewModel,
    share: (String) -> Unit,
) {
    var visible by remember { mutableStateOf(true) }
    var excerpt by remember { mutableStateOf<LyricsExcerpt?>(null) }
    var message by remember { mutableStateOf<StringResource?>(null) }
    LaunchedEffect(visible) {
        if (!visible) return@LaunchedEffect
        try {
            val lyrics = viewModel.loadLyrics(session, item, offlineOnly)
            val available =
                withContext(Dispatchers.Default) { lyrics.display(item.durationMs).shareExcerpt(0) }
            excerpt = available
            if (available == null) message = Res.string.no_lyrics
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            message = Res.string.error_connection
        }
    }
    LyricsShareSheet(
        artworkState = artwork,
        loadArtwork = viewModel::loadArtwork,
        item = item,
        excerpt = excerpt,
        visible = visible,
        source = null,
        sourceFontSize = TextUnit.Unspecified,
        mesh = null,
        dismiss = { visible = false },
        share = share,
        emptyMessage = message?.let { stringResource(it) },
    )
}
