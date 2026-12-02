// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.screen.artist

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.Image
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import com.mocharealm.bell.domain.model.ArtworkImageType
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.artist_information
import com.mocharealm.bell.resources.favorite_artist
import com.mocharealm.bell.resources.play
import com.mocharealm.bell.resources.unfavorite
import com.mocharealm.bell.ui.composables.MusicArtworkPlaceholderIcon
import com.mocharealm.bell.ui.composables.MusicArtworkState
import com.mocharealm.bell.ui.composables.MusicIcon
import com.mocharealm.bell.ui.composables.MusicText
import com.mocharealm.bell.ui.composables.decodedArtworkPixels
import com.mocharealm.bell.ui.composables.dominantMusicColor
import com.mocharealm.bell.ui.composables.rememberArtworkSource
import kotlin.math.pow
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

private val DefaultArtistBackground = Color(0xFF303035)

@Composable
internal fun rememberArtistHeroImage(
    artist: Item,
    artwork: MusicArtworkState,
    width: Int,
    offline: Boolean,
    viewModel: ArtistViewModel,
): ArtistHeroImage {
    val backdrop =
        remember(artist.id, artist.backdropImageTags, artwork.sessionRevision, width, offline) {
            viewModel.loadArtistImage(artist, ArtworkImageType.Backdrop, width, offline)
        }
    var backdropFailed by remember(backdrop) { mutableStateOf(false) }
    val useBackdrop = backdrop != null && !backdropFailed
    val source =
        if (useBackdrop) backdrop
        else rememberArtworkSource(artwork, artist, width, offline, viewModel::loadArtwork).value
    val context = LocalPlatformContext.current
    val request =
        remember(context, source, width) {
            source?.let {
                ImageRequest.Builder(context)
                    .data(it)
                    .size(width)
                    .precision(Precision.INEXACT)
                    .build()
            }
        }
    var decoded by remember(request) { mutableStateOf<Image?>(null) }
    val background by
        produceState(DefaultArtistBackground, artist.id, artwork.sessionRevision, decoded) {
            val image = decoded
            value =
                if (image == null) DefaultArtistBackground
                else
                    withContext(Dispatchers.Default) {
                        runCatching {
                                val tint =
                                    lerp(
                                        dominantMusicColor(decodedArtworkPixels(image)),
                                        Color.Black,
                                        .24f,
                                    )
                                val luminance = tint.luminance()
                                if (luminance > .14f)
                                    lerp(tint, Color.Black, 1f - (.14f / luminance).pow(1f / 3f))
                                else tint
                            }
                            .getOrDefault(DefaultArtistBackground)
                    }
        }
    return ArtistHeroImage(
        request = request,
        loaded = decoded != null,
        background = background,
        onSuccess = { decoded = it },
        onError = { if (useBackdrop) backdropFailed = true },
    )
}

internal data class ArtistHeroImage(
    val request: ImageRequest?,
    val loaded: Boolean,
    val background: Color,
    val onSuccess: (Image) -> Unit,
    val onError: () -> Unit,
)

@Composable
internal fun ArtistHero(
    artist: Item,
    image: ArtistHeroImage,
    logo: String?,
    ratio: Float,
    canPlay: Boolean,
    onPlay: () -> Unit,
    onFavorite: () -> Unit,
    onInfo: () -> Unit,
) {
    Box(Modifier.fillMaxWidth().aspectRatio(ratio).clipToBounds()) {
        ArtistArtwork(image)
        Column(
            Modifier.align(Alignment.BottomCenter)
                .fillMaxWidth()
                .padding(start = 24.dp, end = 24.dp, bottom = if (ratio < 1f) 48.dp else 24.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            ArtistHeroTitle(artist.name, logo)
            Row(
                horizontalArrangement = Arrangement.spacedBy(24.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                ArtistSecondaryAction(
                    "info",
                    stringResource(Res.string.artist_information),
                    21.dp,
                    onInfo,
                )
                ArtistPlayAction(
                    stringResource(Res.string.play),
                    canPlay,
                    onPlay,
                )
                ArtistSecondaryAction(
                    if (artist.userData.favorite) "star.fill" else "star",
                    stringResource(
                        if (artist.userData.favorite) Res.string.unfavorite
                        else Res.string.favorite_artist
                    ),
                    24.dp,
                    onFavorite,
                )
            }
        }
    }
}

@Composable
internal fun BoxScope.ArtistArtwork(
    image: ArtistHeroImage,
    alignment: Alignment = Alignment.Center,
    showPlaceholderIcon: Boolean = true,
) {
    Box(Modifier.matchParentSize().background(image.background)) {
        if (showPlaceholderIcon && !image.loaded) {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                MusicArtworkPlaceholderIcon(
                    "music.microphone",
                    Color.White.copy(alpha = .28f),
                    116.dp,
                )
            }
        }
        image.request?.let { request ->
            AsyncImage(
                model = request,
                contentDescription = null,
                alignment = alignment,
                contentScale = ContentScale.Crop,
                modifier = Modifier.fillMaxSize(),
                onSuccess = { image.onSuccess(it.result.image) },
                onError = { image.onError() },
            )
        }
        Spacer(
            Modifier.matchParentSize()
                .background(
                    Brush.verticalGradient(
                        0f to Color.Black.copy(alpha = .42f),
                        .24f to Color.Transparent,
                        .48f to Color.Transparent,
                        .76f to image.background.copy(alpha = .64f),
                        1f to image.background,
                    )
                )
        )
    }
}

@Composable
private fun ArtistSecondaryAction(icon: String, label: String, iconSize: Dp, onClick: () -> Unit) {
    Box(
        Modifier.size(48.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = null,
                indication = null,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label },
        contentAlignment = Alignment.Center,
    ) {
        Spacer(
            Modifier.matchParentSize()
                .background(Color.White.copy(alpha = .08f), CircleShape)
                .border(1.dp, Color.White.copy(alpha = .05f), CircleShape)
        )
        MusicIcon(icon, Color.White, iconSize)
    }
}

@Composable
private fun ArtistPlayAction(label: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        Modifier.size(72.dp)
            .clip(CircleShape)
            .clickable(
                interactionSource = null,
                indication = null,
                enabled = enabled,
                role = Role.Button,
                onClick = onClick,
            )
            .semantics { contentDescription = label }
            .graphicsLayer {
                compositingStrategy = CompositingStrategy.Offscreen
                alpha = if (enabled) 1f else .55f
            }
            .background(Color.White, CircleShape),
        contentAlignment = Alignment.Center,
    ) {
        MusicIcon(
            "play.fill",
            Color.White,
            34.dp,
            modifier =
                Modifier.absoluteOffset(x = 2.dp).graphicsLayer { blendMode = BlendMode.DstOut },
        )
    }
}

@Composable
private fun ArtistHeroTitle(name: String, logo: String?) {
    var logoReady by remember(logo) { mutableStateOf(false) }
    Box(
        Modifier.widthIn(max = 360.dp).fillMaxWidth(.9f),
        contentAlignment = Alignment.Center,
    ) {
        if (logo != null) {
            AsyncImage(
                model = logo,
                contentDescription = if (logoReady) name else null,
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxWidth().heightIn(min = 64.dp, max = 76.dp),
                onSuccess = { logoReady = true },
                onError = { logoReady = false },
            )
        }
        if (!logoReady) {
            MusicText(
                name,
                34,
                Color.White,
                FontWeight.Bold,
                lines = 2,
                align = TextAlign.Center,
            )
        }
    }
}
