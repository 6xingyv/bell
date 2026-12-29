// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.search

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.items
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.MusicListInsetContent
import com.mocharealm.bell.ui.composables.MusicListInset
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.browse_music
import com.mocharealm.bell.resources.clear
import com.mocharealm.bell.resources.genres_empty_description
import com.mocharealm.bell.resources.recent_searches
import com.mocharealm.bell.resources.search
import com.mocharealm.bell.resources.search_history_empty
import com.mocharealm.bell.resources.search_placeholder
import com.mocharealm.bell.ui.composables.BellField
import com.mocharealm.bell.ui.composables.BellGroup
import com.mocharealm.bell.ui.composables.EmptyMusic
import com.mocharealm.bell.ui.composables.LocalMusicGridColumns
import com.mocharealm.bell.ui.composables.LocalMusicNativeSearch
import com.mocharealm.bell.ui.composables.LocalMusicSearchFocusChange
import com.mocharealm.bell.ui.composables.LocalMusicSearchFocused
import com.mocharealm.bell.ui.composables.LocalMusicSearchQuery
import com.mocharealm.bell.ui.composables.LocalMusicTabletMode
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicSearchFieldGroup
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.composables.musicShape
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.screen.search.composables.MusicSearchRow
import com.mocharealm.bell.ui.screen.search.composables.toMusicArtworkState
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private val GenreTileColors = listOf(
    Color(0xFFD72A6B), Color(0xFF4979D8), Color(0xFFA78A0B), Color(0xFF7041B5), Color(0xFFE45638),
)

private fun genreArtworkFilter(color: Color): ColorFilter {
    val shadow = lerp(Color.Black, color, .26f)
    val highlight = lerp(color, Color.White, .51f)
    val rangeR = highlight.red - shadow.red
    val rangeG = highlight.green - shadow.green
    val rangeB = highlight.blue - shadow.blue
    // Map only monochrome luminance to the tile's tint, leaving the source alpha intact.
    return ColorFilter.colorMatrix(ColorMatrix(floatArrayOf(
        .2126f * rangeR, .7152f * rangeR, .0722f * rangeR, 0f, shadow.red * 255f,
        .2126f * rangeG, .7152f * rangeG, .0722f * rangeG, 0f, shadow.green * 255f,
        .2126f * rangeB, .7152f * rangeB, .0722f * rangeB, 0f, shadow.blue * 255f,
        0f, 0f, 0f, 1f, 0f,
    )))
}

@Composable
internal fun SearchScreen(viewModel: SearchViewModel) {
    val text_clear = stringResource(Res.string.clear)
    val text_genres_empty_description = stringResource(Res.string.genres_empty_description)
    val text_browse_music = stringResource(Res.string.browse_music)
    val text_search_history_empty = stringResource(Res.string.search_history_empty)
    val text_recent_searches = stringResource(Res.string.recent_searches)
    val text_search = stringResource(Res.string.search)
    val text_search_placeholder = stringResource(Res.string.search_placeholder)
    val gridColumns = LocalMusicGridColumns.current
    val browseColumns = if (gridColumns >= 4) gridColumns - 1 else gridColumns
    val screenState by viewModel.state.collectAsState()
    val artworkState = screenState.toMusicArtworkState()
    val loadArtwork = remember(viewModel) { viewModel::loadArtwork }

    var localQuery by remember { mutableStateOf("") }
    val tabletMode = LocalMusicTabletMode.current
    val query = if (tabletMode) LocalMusicSearchQuery.current else localQuery
    val nativeSearch = LocalMusicNativeSearch.current
    val onSearchFocusChanged = LocalMusicSearchFocusChange.current
    LaunchedEffect(viewModel) { viewModel.accept(SearchIntent.RefreshHome) }
    val focused = LocalMusicSearchFocused.current
    val genreRows = remember(screenState.genres, browseColumns) {
        screenState.genres.chunked(browseColumns)
    }
    val genreArtwork = if (!focused && query.isBlank()) {
        key(screenState.sessionRevision) {
            val genres = screenState.genres
            val albums = screenState.library.albums
            val songs = screenState.library.songs
            produceState<Map<String, Item>?>(null, genres, albums, songs) {
                value = withContext(Dispatchers.Default) {
                    val missing = genres.mapTo(hashSetOf()) { it.name.lowercase() }
                    val matches = mutableMapOf<String, Item>()
                    for (item in albums.asSequence() + songs.asSequence()) {
                        ensureActive()
                        if (missing.isEmpty()) break
                        for (genre in item.genres) {
                            val name = genre.lowercase()
                            if (missing.remove(name)) matches[name] = item
                        }
                    }
                    matches
                }
            }.value
        }
    } else null
    MusicPage(text_search, largeTitle = !focused && !tabletMode, horizontalInset = 0.dp) {
        if (!nativeSearch && !tabletMode)
            item(key = "search-field") {
                MusicListInsetContent {
                    MusicSearchFieldGroup {
                        BellGroup {
                            BellField(
                                query,
                                {
                                    localQuery = it
                                    viewModel.accept(SearchIntent.Search(it))
                                },
                                text_search_placeholder,
                                onFocusChanged = onSearchFocusChanged,
                                onDone = { viewModel.accept(SearchIntent.Search(query)) },
                            )
                        }
                    }
                }
                Spacer(Modifier.height(16.dp))
            }
        if (focused && query.isBlank()) {
            item {
                Row(
                    Modifier.fillMaxWidth().height(52.dp).padding(horizontal = MusicListInset),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    MusicText(
                        text_recent_searches,
                        20,
                        weight = FontWeight.Bold,
                        modifier = Modifier.weight(1f),
                    )
                    MusicText(
                        text_clear,
                        16,
                        MusicAccent,
                        modifier =
                            Modifier.clickable {
                                viewModel.accept(SearchIntent.ClearSearchHistory)
                            },
                    )
                }
            }
            items(screenState.searchHistory, key = { it.id }) { item ->
                MusicSearchRow(
                    artworkState = artworkState,
                    loadArtwork = loadArtwork,
                    item = item,
                    downloaded = item.id in screenState.library.downloaded,
                    onOpen = {
                        viewModel.accept(SearchIntent.OpenItem(item, rememberSearch = true))
                    },
                    onFavorite = { viewModel.accept(SearchIntent.Favorite(item)) },
                    onEnqueue = { viewModel.accept(SearchIntent.Enqueue(item)) },
                    contentInset = MusicListInset,
                )
            }
            if (screenState.searchHistory.isEmpty())
                item { MusicListInsetContent { EmptyMusic(text_recent_searches, text_search_history_empty) } }
        } else if (query.isBlank()) {
            items(genreRows, key = { it.first().id }, contentType = { "genre-grid-row" }) { row ->
                Row(
                    Modifier.fillMaxWidth().padding(start = MusicListInset, end = MusicListInset, bottom = 12.dp),
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    row.forEach { genre ->
                        val color =
                            GenreTileColors[(genre.name.hashCode() and Int.MAX_VALUE) % GenreTileColors.size]
                        val art = genreArtwork?.let { it[genre.name.lowercase()] ?: genre }
                        val tintArtwork = remember(color) { genreArtworkFilter(color) }
                        Box(
                            Modifier.weight(1f)
                                .aspectRatio(1.38f)
                                .clip(musicShape(14.dp))
                                .background(color)
                                .clickable { viewModel.accept(SearchIntent.OpenItem(genre)) }
                        ) {
                            MusicArtwork(
                                artworkState = artworkState,
                                item = art,
                                modifier = Modifier.fillMaxSize(),
                                loadArtwork = loadArtwork,
                                radius = 14.dp,
                                contentScale = ContentScale.Crop,
                                showBorder = false,
                                imageColorFilter = tintArtwork,
                            )
                            Box(
                                Modifier.fillMaxSize()
                                    .background(
                                        Brush.verticalGradient(
                                            listOf(
                                                Color.Transparent,
                                                Color.Black.copy(alpha = .52f),
                                            )
                                        )
                                    )
                            )
                            MusicText(
                                genre.name,
                                20,
                                Color.White,
                                FontWeight.Bold,
                                Modifier.align(Alignment.BottomStart).padding(12.dp),
                                lines = 2,
                            )
                        }
                    }
                    repeat(browseColumns - row.size) { Spacer(Modifier.weight(1f)) }
                }
            }
            if (screenState.genres.isEmpty())
                item { MusicListInsetContent { EmptyMusic(text_browse_music, text_genres_empty_description) } }
        }
        if (!nativeSearch && query.isNotBlank())
            items(screenState.results, key = { it.id }) { item ->
                MusicSearchRow(
                    artworkState = artworkState,
                    loadArtwork = loadArtwork,
                    item = item,
                    downloaded = item.id in screenState.library.downloaded,
                    onOpen = {
                        viewModel.accept(SearchIntent.OpenItem(item, rememberSearch = true))
                    },
                    onFavorite = { viewModel.accept(SearchIntent.Favorite(item)) },
                    onEnqueue = { viewModel.accept(SearchIntent.Enqueue(item)) },
                    contentInset = MusicListInset,
                )
            }
    }
}
