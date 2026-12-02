// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.artist

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.artist_biography
import com.mocharealm.bell.resources.artist_born_or_formed
import com.mocharealm.bell.resources.genre
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.screen.album.composables.musicOverviewText
import com.mocharealm.bell.ui.utils.LocalMusicPlayerPlus
import com.mocharealm.bell.ui.utils.formatLocalizedDate
import org.jetbrains.compose.resources.stringResource

private val ArtistDate = Regex("""^(\d{4})-(\d{2})-(\d{2})(?:T|$)""")

@Composable
internal fun ArtistInformationSheet(
    artist: Item,
    image: ArtistHeroImage,
    ratio: Float,
    visible: Boolean,
    dismiss: () -> Unit,
) {
    val list = rememberLazyListState()
    ArtistInformationModal(artist.name, image.background, list, visible, dismiss) { padding ->
        val genres = remember(artist.genres) { artist.genres.filter(String::isNotBlank) }
        val origin =
            artist.released?.let(ArtistDate::find)?.destructured?.let { (year, month, day) ->
                formatLocalizedDate(year.toInt(), month.toInt(), day.toInt())
            } ?: artist.year?.takeIf { it > 0 }?.toString()
        val biography =
            remember(artist.overview) {
                artist.overview?.takeIf(String::isNotBlank)?.let(::musicOverviewText)
            }
        CompositionLocalProvider(LocalMusicDark provides true, LocalMusicPlayerPlus provides true) {
            LazyColumn(
                Modifier.fillMaxSize(),
                state = list,
                contentPadding = PaddingValues(bottom = padding.calculateBottomPadding() + 28.dp),
            ) {
                item {
                    Box(Modifier.fillMaxWidth().aspectRatio(ratio).clipToBounds()) {
                        ArtistArtwork(
                            image,
                            alignment = Alignment.TopCenter,
                            showPlaceholderIcon = false,
                        )
                        MusicText(
                            artist.name,
                            34,
                            Color.White,
                            FontWeight.Bold,
                            modifier =
                                Modifier.align(Alignment.BottomStart)
                                    .padding(horizontal = 20.dp, vertical = 16.dp),
                            lines = 2,
                        )
                    }
                }
                if (origin != null || genres.isNotEmpty()) {
                    item {
                        Column(
                            Modifier.fillMaxWidth().padding(horizontal = 20.dp),
                            verticalArrangement = Arrangement.spacedBy(14.dp),
                        ) {
                            if (origin != null)
                                ArtistInformationField(
                                    stringResource(Res.string.artist_born_or_formed),
                                    origin,
                                )
                            if (genres.isNotEmpty())
                                ArtistInformationField(
                                    stringResource(Res.string.genre),
                                    genres.joinToString(" · "),
                                )
                        }
                    }
                }
                if (!biography.isNullOrBlank()) {
                    item {
                        Column(
                            Modifier.fillMaxWidth()
                                .padding(start = 20.dp, end = 20.dp, top = 36.dp),
                            verticalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            MusicText(
                                stringResource(Res.string.artist_biography),
                                21,
                                weight = FontWeight.SemiBold,
                            )
                            MusicText(
                                biography,
                                17,
                                Color.White.copy(alpha = .45f),
                                lines = Int.MAX_VALUE,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ArtistInformationField(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        MusicText(label, 15, Color.White.copy(alpha = .35f), FontWeight.Medium)
        MusicText(value, 16, Color.White, lines = Int.MAX_VALUE)
    }
}

@Composable
internal expect fun ArtistInformationModal(
    title: String,
    background: Color,
    list: LazyListState,
    visible: Boolean,
    dismiss: () -> Unit,
    content: @Composable (PaddingValues) -> Unit,
)
