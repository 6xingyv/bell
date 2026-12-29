// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.artist

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.ui.composables.MusicListInset
import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.albums
import com.mocharealm.bell.resources.artist_music_empty
import com.mocharealm.bell.resources.latest_album
import com.mocharealm.bell.resources.no_music
import com.mocharealm.bell.resources.popular_songs
import com.mocharealm.bell.ui.composables.AlbumTile
import com.mocharealm.bell.ui.composables.EmptyMusic
import com.mocharealm.bell.ui.composables.LocalMusicDark
import com.mocharealm.bell.ui.composables.LocalMusicTabletMode
import com.mocharealm.bell.ui.composables.bellUsesMeasuredDesktopViewport
import com.mocharealm.bell.ui.composables.usesDesktopMusicDetailColumns
import com.mocharealm.bell.ui.composables.MusicAccent
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.MusicMenuAction
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.composables.MusicTrackRow
import com.mocharealm.bell.ui.composables.artworkRequestWidth
import com.mocharealm.bell.ui.nav.MusicPage
import com.mocharealm.bell.ui.nav.rememberArtworkLink
import com.mocharealm.bell.ui.utils.LocalMusicOffline
import org.jetbrains.compose.resources.stringResource

@Composable
fun ArtistScreen(
    state: ArtistState,
    viewModel: ArtistViewModel,
    trackMenu: (Item) -> List<MusicMenuAction>,
) = ArtistScreen(state, viewModel, onBackgroundChanged = null, trackMenu = trackMenu)

@Composable
internal fun ArtistScreen(
    state: ArtistState,
    viewModel: ArtistViewModel,
    onBackgroundChanged: ((Color) -> Unit)?,
    trackMenu: (Item) -> List<MusicMenuAction>,
) {
    val offline = LocalMusicOffline.current
    val text_albums = stringResource(Res.string.albums)
    val text_latest_album = stringResource(Res.string.latest_album)
    val text_no_music = stringResource(Res.string.no_music)
    val text_popular_songs = stringResource(Res.string.popular_songs)
    val text_artist_music_empty = stringResource(Res.string.artist_music_empty)

    val artist = state.artist ?: return
    val tracks = state.songs
    val albums = state.albums
    val loadArtwork = viewModel::loadArtwork
    val platformTablet = LocalMusicTabletMode.current
    var showInfo by remember(artist.id) { mutableStateOf(false) }
    CompositionLocalProvider(LocalMusicDark provides true) {
        BoxWithConstraints(Modifier.fillMaxSize()) {
            val tabletMode =
                if (bellUsesMeasuredDesktopViewport) usesDesktopMusicDetailColumns(maxWidth)
                else platformTablet
            val width = with(LocalDensity.current) { artworkRequestWidth(maxWidth.toPx()) }
            val image = rememberArtistHeroImage(artist, state.artwork, width, offline, viewModel)
            if (onBackgroundChanged != null) SideEffect { onBackgroundChanged(image.background) }
            val logo =
                remember(
                    artist.id,
                    artist.imageTags["Logo"],
                    state.artwork.sessionRevision,
                    offline,
                ) {
                    viewModel.loadArtistImage(artist, ArtworkImageType.Logo, 720, offline)
                }
            ArtistInformationSheet(
                artist = artist,
                image = image,
                ratio = if (tabletMode) 16f / 9f else .96f,
                visible = showInfo,
                dismiss = { showInfo = false },
            )
            MusicPage(
                artist.name,
                largeTitle = false,
                horizontalInset = 0.dp,
                underHeader = true,
                backgroundColor = image.background,
            ) {
                item(key = "artist-hero") {
                    ArtistHero(
                        artist = artist,
                        image = image,
                        logo = logo,
                        ratio = if (tabletMode) 16f / 9f else 3f / 4f,
                        canPlay = tracks.isNotEmpty(),
                        onPlay = { viewModel.accept(ArtistIntent.Play(tracks)) },
                        onFavorite = { viewModel.accept(ArtistIntent.Favorite(artist)) },
                        onInfo = { showInfo = true },
                    )
                }
                if (tracks.isNotEmpty())
                    item(key = "artist-top-songs") {
                        MusicText(
                            text_popular_songs,
                            24,
                            weight = FontWeight.Bold,
                            modifier = Modifier.padding(start = 20.dp, end = 20.dp, top = 12.dp),
                        )
                        Spacer(Modifier.height(12.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(tracks.take(30).chunked(if (tabletMode) 3 else 5)) { page ->
                                Column(
                                    if (tabletMode) Modifier.width(325.dp)
                                    else Modifier.fillParentMaxWidth()
                                ) {
                                    page.forEach { track ->
                                        val index = tracks.indexOfFirst { it.id == track.id }
                                        MusicTrackRow(
                                            artworkState = state.artwork,
                                            loadArtwork = loadArtwork,
                                            item = track,
                                            index = index,
                                            tracks = tracks,
                                            downloaded = track.id in state.downloaded,
                                            onPlay = {
                                                viewModel.accept(ArtistIntent.Play(tracks, index))
                                            },
                                            menuActions = trackMenu(track),
                                            subtitle =
                                                listOfNotNull(track.album, track.year?.toString())
                                                    .joinToString(" · "),
                                        )
                                    }
                                }
                            }
                        }
                    }
                albums.firstOrNull()?.let { latest ->
                    item(key = "artist-latest") {
                        val link =
                            rememberArtworkLink(latest.id) {
                                viewModel.accept(ArtistIntent.OpenAlbum(latest, offline))
                            }
                        Row(
                            Modifier.fillMaxWidth()
                                .padding(vertical = 28.dp)
                                .clickable(onClick = link.open)
                                .padding(horizontal = MusicListInset),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            MusicArtwork(
                                state.artwork,
                                latest,
                                Modifier.size(96.dp),
                                loadArtwork,
                                7.dp,
                                sharedKey = link.key,
                            )
                            Spacer(Modifier.width(12.dp))
                            Column(Modifier.weight(1f)) {
                                MusicText(
                                    latest.released?.take(10)
                                        ?: latest.year?.toString()
                                        ?: text_latest_album,
                                    12,
                                    Color.White.copy(alpha = .72f),
                                    FontWeight.SemiBold,
                                )
                                Spacer(Modifier.height(5.dp))
                                MusicText(latest.name, 18, lines = 2)
                                Spacer(Modifier.height(8.dp))
                                Box(
                                    Modifier.size(32.dp)
                                        .clip(CircleShape)
                                        .background(Color.White.copy(alpha = .12f))
                                        .clickable {
                                            viewModel.accept(ArtistIntent.Favorite(latest))
                                        },
                                    contentAlignment = Alignment.Center,
                                ) {
                                    MusicIcon(
                                        if (latest.userData.favorite) "star.fill" else "star",
                                        MusicAccent,
                                        19.dp,
                                    )
                                }
                            }
                        }
                    }
                }
                if (albums.isNotEmpty())
                    item(key = "artist-albums") {
                        Spacer(Modifier.height(24.dp))
                        MusicText(
                            text_albums,
                            24,
                            weight = FontWeight.Bold,
                            modifier = Modifier.padding(horizontal = 20.dp),
                        )
                        Spacer(Modifier.height(4.dp))
                        LazyRow(
                            contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            items(albums, key = { it.id }) { album ->
                                AlbumTile(
                                    artworkState = state.artwork,
                                    loadArtwork = loadArtwork,
                                    item = album,
                                    modifier = Modifier.width(156.dp),
                                    onOpen = {
                                        viewModel.accept(ArtistIntent.OpenAlbum(album, offline))
                                    },
                                )
                            }
                        }
                    }
                if (tracks.isEmpty() && albums.isEmpty() && !state.loading)
                    item { EmptyMusic(text_no_music, text_artist_music_empty) }
            }
        }
    }
}
