// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.home.composables

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.absolutePadding
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.key
import androidx.compose.runtime.remember
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.app_name
import com.mocharealm.bell.resources.create_station
import com.mocharealm.bell.resources.home_artist_similar
import com.mocharealm.bell.resources.home_works_featuring_artist
import com.mocharealm.bell.ui.composables.ArtistArtworkKey
import com.mocharealm.bell.ui.composables.MusicArtwork
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.composables.artistArtworkKey
import com.mocharealm.bell.ui.composables.musicShape
import com.mocharealm.bell.ui.composables.rememberArtistArtworkPalette
import com.mocharealm.bell.ui.composables.rememberMusicArtworkGradientStops
import com.mocharealm.bell.ui.screen.home.HomeArtistDiscovery
import com.mocharealm.bell.ui.utils.LocalMusicOffline
import com.mocharealm.bell.ui.utils.LocalMusicPlayerPlus
import org.jetbrains.compose.resources.stringResource

internal val HomeRecommendationCardWidth = 240.dp
internal val HomeRecommendationCardHeight = 320.dp
internal val HomeRecommendationArtworkHeight = 240.dp
internal val HomeRecommendationArtworkTopInset = 10.dp
internal val HomeRecommendationCardRadius = 9.dp
private val HomeRecommendationTextInset = 16.dp

@Composable
internal fun BoxScope.HomeRecommendationCaption(label: String, title: String, byline: String? = null) {
    CompositionLocalProvider(LocalMusicPlayerPlus provides false) {
        Column(
            Modifier.align(Alignment.BottomStart)
                .padding(HomeRecommendationTextInset)
                .graphicsLayer { blendMode = BlendMode.Plus }
        ) {
            MusicText(label, 13, Color.White.copy(alpha = .4f))
            Spacer(Modifier.height(4.dp))
            MusicText(title, 18, Color.White, FontWeight.SemiBold, lines = 2)
            if (byline != null) {
                Spacer(Modifier.height(4.dp))
                MusicText(byline, 14, Color.White.copy(alpha = .5f))
            }
        }
    }
}

@Composable
internal fun HomeArtistDiscoveryCard(
    cluster: HomeArtistDiscovery,
    artwork: MusicArtworkState,
    loadArtwork: (Item, Int, Boolean) -> String?,
    onStartStation: () -> Unit,
) {
    // Only the largest portrait supplies color, shared with ArtistHero for the same image.
    val paletteKey = artistArtworkKey(artwork, cluster.artist, LocalMusicOffline.current)
    val base = rememberArtistArtworkPalette(paletteKey) ?: MaterialTheme.colorScheme.secondaryContainer
    val stops = rememberMusicArtworkGradientStops(base, reverse = true)
    val backdrop = remember(stops) { Brush.verticalGradient(stops) }
    val textShade = remember(stops.last()) { artistCardTextShade(stops.last()) }
    val shape = remember { musicShape(HomeRecommendationCardRadius) }
    Box(
        Modifier.padding(top = HomeRecommendationArtworkTopInset).size(HomeRecommendationCardWidth, HomeRecommendationCardHeight)
            .clip(shape)
            .background(backdrop)
            .clickable(
                role = Role.Button,
                onClickLabel = stringResource(Res.string.create_station),
                onClick = onStartStation,
            )
    ) {
        // Circle bounds measured on the 386 × 515 px card reference, excluding its shadow.
        key(paletteKey) {
            ArtistPortrait(artwork, cluster.artist, 27, 17, 230, loadArtwork, paletteKey)
        }
        ArtistPortrait(artwork, cluster.companions[0], 229, 184, 128, loadArtwork)
        ArtistPortrait(artwork, cluster.companions[1], 120, 254, 114, loadArtwork)

        MusicText(
            stringResource(Res.string.app_name), 13, Color.White, FontWeight.SemiBold,
            Modifier.align(AbsoluteAlignment.TopRight).absolutePadding(top = 8.dp, right = 11.dp),
        )
        if (textShade.alpha > 0f) {
            Box(
                Modifier.align(Alignment.BottomCenter).fillMaxWidth().height(83.dp).background(
                    Brush.verticalGradient(0f to Color.Transparent, 0.50f to textShade, 1f to textShade)
                )
            )
        }

        HomeRecommendationCaption(
            label = stringResource(Res.string.home_works_featuring_artist, cluster.artist.name),
            title = stringResource(Res.string.home_artist_similar, cluster.artist.name),
        )
    }
}

@Composable
private fun BoxScope.ArtistPortrait(
    artwork: MusicArtworkState,
    item: Item,
    left: Int,
    top: Int,
    diameter: Int,
    loadArtwork: (Item, Int, Boolean) -> String?,
    paletteKey: ArtistArtworkKey? = null,
) {
    MusicArtwork(
        artwork, item,
        Modifier.align(AbsoluteAlignment.TopLeft)
            .absoluteOffset(
                x = HomeRecommendationCardWidth * (left / 386f),
                y = HomeRecommendationCardHeight * (top / 515f),
            )
            .size(HomeRecommendationCardWidth * (diameter / 386f))
            .clip(CircleShape),
        loadArtwork, 0.dp,
        contentScale = ContentScale.Crop,
        showBorder = false,
        artistPaletteKey = paletteKey,
    )
}

// Only the lettering area is shaded, and only enough for legible white copy.
private fun artistCardTextShade(background: Color): Color {
    if (background.luminance() <= .12f) return Color.Transparent
    var low = 0f
    var high = 1f
    repeat(8) {
        val midpoint = (low + high) / 2f
        if (Color.Black.copy(alpha = midpoint).compositeOver(background).luminance() > .12f) {
            low = midpoint
        } else {
            high = midpoint
        }
    }
    return Color.Black.copy(alpha = high)
}
