// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.artists

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.derivedStateOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.structuralEqualityPolicy
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.Layout
import androidx.compose.ui.semantics.hideFromAccessibility
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.MusicListInsetContent
import com.mocharealm.bell.ui.composables.MusicListInset
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.artists
import com.mocharealm.bell.resources.artists_empty_description
import com.mocharealm.bell.resources.no_artists
import com.mocharealm.bell.ui.composables.EmptyMusic
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.nav.LocalNativeMusicEntry
import com.mocharealm.bell.ui.nav.MusicAlphabetIndex
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.utils.LocalMusicOffline
import org.jetbrains.compose.resources.stringResource

@Composable
fun ArtistsScreen(viewModel: ArtistsViewModel) {
    val offline = LocalMusicOffline.current

    val text_artists = stringResource(Res.string.artists)
    val text_artists_empty_description = stringResource(Res.string.artists_empty_description)
    val text_no_artists = stringResource(Res.string.no_artists)

    val screenState by viewModel.state.collectAsState()
    val loadArtwork = remember(viewModel) { viewModel::loadArtwork }

    val artists =
        remember(screenState.artists, screenState.artistDescending) {
            screenState.artists
                .sortedBy { it.sortName ?: it.name.lowercase() }
                .let { if (screenState.artistDescending) it.reversed() else it }
        }
    val groups =
        remember(artists) {
            artists
                .groupBy { artist ->
                    (artist.sortName ?: artist.name.removePrefix("The "))
                        .trim()
                        .firstOrNull()
                        ?.takeIf { it.isLetter() }
                        ?.uppercase() ?: "#"
                }
                .toList()
        }
    val sections =
        remember(groups) {
            var index = 1
            groups.map { (letter, items) -> (letter to index).also { index += items.size + 1 } }
        }
    val list = LocalNativeMusicEntry.current?.list ?: rememberLazyListState()
    val pinnedSection = remember(list, sections) {
        derivedStateOf(structuralEqualityPolicy()) {
            // LazyListState excludes the rows already behind the top content padding.
            // Item offsets are relative to that padding: zero is the reading edge.
            val section = sections.indexOfLast { it.second <= list.firstVisibleItemIndex }
            val itemIndex = sections.getOrNull(section)?.second
            val stillAtOrBelowEdge = list.layoutInfo.visibleItemsInfo.any {
                it.index == itemIndex && it.offset >= 0
            }
            if (stillAtOrBelowEdge) -1 else section
        }
    }
    Box(Modifier.fillMaxSize()) {
        MusicPage(
            text_artists,
            horizontalInset = 0.dp,
            listState = list,
            listOverlay = { padding ->
                val index = pinnedSection.value
                val section = sections.getOrNull(index)
                if (section != null) {
                    PinnedArtistSection(
                        letter = section.first,
                        nextHeaderIndex = sections.getOrNull(index + 1)?.second,
                        topInset = padding.calculateTopPadding(),
                        list = list,
                    )
                }
            },
        ) {
            groups.forEachIndexed { index, (letter, artists) ->
                item(key = "section:$letter", contentType = "artist-section") {
                    val hidden = pinnedSection.value == index
                    ArtistSectionHeading(
                        letter,
                        if (hidden) Modifier.drawWithContent {}.semantics { hideFromAccessibility() }
                        else Modifier,
                    )
                }
                items(artists, key = { it.id }) { artist ->
                    Row(
                        Modifier.fillMaxWidth().height(56.dp)
                            .clickable { viewModel.accept(ArtistsIntent.OpenAlbum(artist, offline)) }
                            .padding(horizontal = MusicListInset),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        MusicArtwork(
                            screenState.artwork,
                            artist,
                            Modifier.size(48.dp).clip(CircleShape),
                            loadArtwork,
                            24.dp,
                        )
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f).fillMaxHeight()) {
                            Row(
                                Modifier.weight(1f),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                MusicText(artist.name, 17, modifier = Modifier.weight(1f))
                                MusicIcon("chevron", Color(0xFFC5C5C7), 19.dp)
                            }
                            Box(Modifier.fillMaxWidth().height(.5.dp).background(Color(0xFFE4E4E6)))
                        }
                    }
                }
            }
            if (artists.isEmpty() && !screenState.loading)
                item { MusicListInsetContent { EmptyMusic(text_no_artists, text_artists_empty_description) } }
        }
        MusicAlphabetIndex(sections)
    }
}

@Composable
private fun ArtistSectionHeading(letter: String, modifier: Modifier = Modifier) {
    Box(
        modifier.fillMaxWidth()
            .background(if (LocalMusicDark.current) Color.Black else Color.White)
            .padding(start = MusicListInset, end = MusicListInset, top = 24.dp, bottom = 8.dp),
    ) {
        MusicText(letter, 18, weight = FontWeight.SemiBold)
    }
}

@Composable
private fun PinnedArtistSection(
    letter: String,
    nextHeaderIndex: Int?,
    topInset: Dp,
    list: LazyListState,
) {
    // Keep the real list viewport (including under the progressive glass) unchanged.
    // Only the duplicated heading is clipped at the reading edge during push-off.
    Layout(
        content = { ArtistSectionHeading(letter) },
        modifier = Modifier.fillMaxWidth().padding(top = topInset).clipToBounds(),
    ) { measurables, constraints ->
        val heading = measurables.single().measure(constraints)
        layout(heading.width, heading.height) {
            val nextOffset = if (nextHeaderIndex == null) null else
                list.layoutInfo.visibleItemsInfo.firstOrNull { it.index == nextHeaderIndex }?.offset
            heading.placeRelative(0, nextOffset?.let { minOf(0, it - heading.height) } ?: 0)
        }
    }
}
