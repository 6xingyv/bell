// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.animation.*
import androidx.compose.animation.core.tween
import androidx.compose.foundation.*
import androidx.compose.foundation.gestures.*
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.*
import androidx.compose.ui.draw.*
import androidx.compose.ui.graphics.*
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.*
import androidx.compose.ui.text.style.*
import androidx.compose.ui.unit.*
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.resources.*
import com.mocharealm.bell.ui.BellState
import com.mocharealm.bell.ui.BellStore
import com.mocharealm.bell.ui.nav.DecodedPlayerArtwork
import com.mocharealm.bell.ui.nav.LocalPlayerArtworkRole
import com.mocharealm.bell.ui.nav.LocalPlayerMotion
import com.mocharealm.bell.ui.nav.PlayerArtworkRole
import com.mocharealm.bell.ui.nav.PlayerMotion
import com.mocharealm.bell.ui.nav.musicCorners
import com.mocharealm.bell.ui.nav.musicSharedArtwork
import com.mocharealm.bell.ui.nav.musicSharedContainer
import com.mocharealm.bell.ui.utils.LocalMusicOffline
import com.mocharealm.bell.ui.utils.formatBellString
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.jetbrains.compose.resources.stringResource

@Composable
fun MusicArtwork(
    model: BellStore,
    state: BellState,
    item: Item?,
    modifier: Modifier,
    radius: Dp = 9.dp,
    sharedKey: String? = null,
    shadowElevation: Dp = 0.dp,
    contentScale: ContentScale = ContentScale.Fit,
    showBorder: Boolean = true,
    resolutionHint: Int? = null,
) {
    val offline = LocalMusicOffline.current
    val text_artwork_description = stringResource(Res.string.artwork_description)

    if (sharedKey?.startsWith("container:") == true) {
        Box(modifier.then(musicSharedContainer(sharedKey, musicCorners(radius)))) {
            MusicArtwork(
                model,
                state,
                item,
                Modifier.fillMaxSize(),
                radius,
                sharedKey = "cover:$sharedKey",
                shadowElevation = shadowElevation,
                contentScale = contentScale,
            )
        }
        return
    }
    val dark = LocalMusicDark.current
    val motion = LocalPlayerMotion.current
    val role = LocalPlayerArtworkRole.current.takeIf { sharedKey?.startsWith("playing:") == true }
    val stablePlayerArtworkSize = role != null
    val playerArtwork =
        if (role != null && motion != null)
            Modifier.onGloballyPositioned { coordinates ->
                    if (role == PlayerArtworkRole.Mini && item?.id == state.current?.id) {
                        motion.updateThumbnailBounds(coordinates)
                        motion.miniRadius = radius
                    } else if (role == PlayerArtworkRole.Expanded) {
                        motion.albumArtBounds = coordinates.boundsInRoot()
                        motion.albumArtRadius = radius
                    }
                }
                .drawWithContent {
                    if (
                        if (role == PlayerArtworkRole.Mini) motion.progress == 0f
                        else motion.progress == 1f
                    )
                        drawContent()
                }
        else Modifier
    val artItem =
        when {
            item?.id?.startsWith("jellify-album:") == true ->
                remember(item, state.songs) {
                    state.songs.firstOrNull { it.album == item.name }
                }
            item?.id?.startsWith("jellify-mix:") == true ->
                remember(item, state.mixes) {
                    state.mixes
                        .firstOrNull { it.seed.id == item.id.removePrefix("jellify-mix:") }
                        ?.seed
                }
            else -> item
        }
    val ratioHint =
        artItem?.primaryImageAspectRatio
            ?: artItem?.albumId?.let { albumId ->
                remember(albumId, state.albums) {
                    state.albums.firstOrNull { it.id == albumId }?.primaryImageAspectRatio
                }
            }
    val artist = artItem?.type == "MusicArtist"
    val initialRatio = ratioHint?.takeIf { it.isFinite() && it > 0f }
    val session = state.session
    val artworkDescription =
        remember(item?.name, text_artwork_description) {
            item?.let { formatBellString(text_artwork_description, it.name) }
        }
    val wantsCrop = artist || contentScale == ContentScale.Crop
    val density = LocalDensity.current
    val shape = remember(radius) { musicShape(radius) }
    BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val displayedWidth =
            if (wantsCrop && initialRatio != null) maxOf(maxWidth, maxHeight * initialRatio)
            else maxWidth
        val requestedWidth = resolutionHint?.takeIf { it > 0 }
        val requestWidth =
            requestedWidth
                ?: if (stablePlayerArtworkSize) {
                    playerArtworkRequestWidth(motion, density)
                        ?: with(density) { artworkRequestWidth(displayedWidth.toPx()) }
                } else {
                    with(density) { artworkRequestWidth(displayedWidth.toPx()) }
                }
        val revision = state.mediaRevision
        var source by
            remember(model, session, artItem, requestWidth, offline) {
                mutableStateOf<String?>(null)
            }
        LaunchedEffect(model, session, artItem, requestWidth, offline, revision) {
            source =
                if (session == null || artItem == null) null
                else
                    withContext(Dispatchers.IO) {
                        model.artwork(session, artItem, requestWidth, offline)
                    }
        }
        var loaded by remember(source) { mutableStateOf(false) }
        var ratio by
            remember(artItem?.id, source, initialRatio) {
                mutableFloatStateOf(initialRatio ?: 1f)
            }
        val (artWidth, artHeight) =
            if (wantsCrop) maxWidth to maxHeight else fittedMusicArtwork(maxWidth, maxHeight, ratio)
        val imageContext = LocalPlatformContext.current
        val request =
            remember(
                imageContext,
                source,
                stablePlayerArtworkSize,
                requestedWidth,
                requestWidth,
            ) {
                if ((stablePlayerArtworkSize || requestedWidth != null) && source != null)
                    ImageRequest.Builder(imageContext)
                        .data(source)
                        .size(requestWidth)
                        .precision(Precision.INEXACT)
                        .build()
                else source
            }
        Box(
            Modifier.size(artWidth, artHeight)
                .then(playerArtwork)
                .then(musicSharedArtwork(sharedKey.takeIf { role == null }))
                .shadow(shadowElevation, shape, clip = false)
                .clip(shape)
                .background(if (dark) Color.White.copy(alpha = .12f) else Color(0xFFEEEEEF))
                .then(
                    if (showBorder)
                        Modifier.border(
                            .5.dp,
                            if (dark) Color.White.copy(alpha = .12f)
                            else Color.Black.copy(alpha = .05f),
                            shape,
                        )
                    else Modifier
                ),
            contentAlignment = Alignment.Center,
        ) {
            if (!loaded) {
                MusicIcon(
                    if (artist) "music.microphone" else "note",
                    if (dark) Color.White.copy(alpha = .55f) else Color(0xFFB6B6BA),
                    minOf(artWidth, artHeight) * .38f,
                )
            }
            AsyncImage(
                request,
                artworkDescription,
                Modifier.fillMaxSize(),
                contentScale = if (artist) ContentScale.Crop else contentScale,
                onSuccess = { result ->
                    loaded = true
                    val image = result.result.image
                    if (
                        motion != null &&
                            session != null &&
                            item != null &&
                            item.id == state.current?.id
                    ) {
                        val artwork = DecodedPlayerArtwork(session, item.id, image)
                        when (role) {
                            PlayerArtworkRole.Mini -> motion.miniArtwork = artwork
                            PlayerArtworkRole.Expanded -> motion.expandedArtwork = artwork
                            null -> Unit
                        }
                    }
                    if (!wantsCrop && initialRatio == null && image.width > 0 && image.height > 0)
                        ratio = image.width.toFloat() / image.height
                },
                onError = { loaded = false },
            )
        }
    }
}

private fun artworkRequestWidth(pixels: Float): Int =
    when {
        !pixels.isFinite() -> 600
        pixels <= 128 -> 128
        pixels <= 256 -> 256
        pixels <= 384 -> 384
        pixels <= 600 -> 600
        pixels <= 900 -> 900
        pixels <= 1200 -> 1200
        else -> 1600
    }

private fun playerArtworkRequestWidth(motion: PlayerMotion?, density: Density): Int? {
    val bounds = motion?.screenBounds ?: return null
    if (bounds.width <= 0f || bounds.height <= 0f || density.density <= 0f) return null

    val widthDp = bounds.width / density.density
    val heightDp = bounds.height / density.density
    val tabletLandscape = widthDp >= 600f && widthDp > heightDp
    val maximumWidthDp = if (tabletLandscape) widthDp * .42f - 48f else widthDp - 48f
    val targetSideDp = minOf(maximumWidthDp.coerceAtLeast(1f), heightDp * .405f)
    return artworkRequestWidth(targetSideDp * density.density)
}

internal fun fittedMusicArtwork(width: Dp, height: Dp, aspectRatio: Float): Pair<Dp, Dp> {
    val ratio = aspectRatio.takeIf { it.isFinite() && it > 0f } ?: 1f
    val fittedWidth = minOf(width, height * ratio)
    return fittedWidth to fittedWidth / ratio
}

expect fun musicShape(radius: Dp): Shape

@Composable
internal fun rememberMusicArtworkColor(
    model: BellStore,
    state: BellState,
    item: Item,
): State<Color> {
    val offline = LocalMusicOffline.current
    val artItem =
        when {
            item.id.startsWith("jellify-album:") ->
                state.songs.firstOrNull { it.album == item.name }
            item.id.startsWith("jellify-mix:") ->
                state.mixes.firstOrNull { it.seed.id == item.id.removePrefix("jellify-mix:") }?.seed
            else -> item
        }
    val url = state.session?.let { s -> artItem?.let { model.artwork(it, 64, offline) } }
    val cache = LocalMusicArtworkColors.current
    return produceState(cache[url] ?: Color(0xFF48484A), url) {
        value =
            cache[url]
                ?: try {
                    if (url == null) Color(0xFF48484A)
                    else
                        withContext(Dispatchers.IO) {
                                dominantMusicColor(
                                    artworkPixels(model.repository.artworkBytes(url))
                                )
                            }
                            .also { cache[url] = it }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    Color(0xFF48484A)
                }
    }
}

@Composable
fun AmbientArtwork(
    model: BellStore,
    state: BellState,
    item: Item,
    player: Boolean = false,
    audioReactive: Boolean = true,
    modifier: Modifier = Modifier,
) {
    if (player) {
        MusicMeshBackground(model, state, item, audioReactive, modifier)
        return
    }
    val base by rememberMusicArtworkColor(model, state, item)
    val top by animateColorAsState(if (player) lerp(base, Color.White, .18f) else base, tween(650))
    val bottom by
        animateColorAsState(
            if (player) lerp(base, Color.Black, .77f) else lerp(base, Color.Black, .2f),
            tween(650),
        )
    Box(modifier.fillMaxSize().background(Brush.verticalGradient(listOf(top, bottom))))
}

private fun dominantMusicColor(pixels: IntArray): Color {
    if (pixels.isEmpty()) return Color(0xFF48484A)
    data class Bucket(
        var weight: Float = 0f,
        var r: Float = 0f,
        var g: Float = 0f,
        var b: Float = 0f,
    )
    val buckets = mutableMapOf<Int, Bucket>()
    var neutralWeight = 0f
    var neutralLuminance = 0f
    var chromaticWeight = 0f
    pixels.forEach { argb ->
        val alpha = (argb ushr 24 and 255) / 255f
        if (alpha < .5f) return@forEach
        val r = (argb ushr 16 and 255) / 255f
        val g = (argb ushr 8 and 255) / 255f
        val b = (argb and 255) / 255f
        val hi = maxOf(r, g, b)
        val lo = minOf(r, g, b)
        val saturation = (hi - lo) / hi.coerceAtLeast(.001f)
        val luminance = .2126f * r + .7152f * g + .0722f * b
        if (saturation <= .12f || hi < .12f) {
            neutralWeight += alpha
            neutralLuminance += luminance * alpha
        } else chromaticWeight += alpha
        if (hi in 0.12f..0.95f && saturation > .12f) {
            val w = .4f + saturation
            val key = ((r * 7).toInt() shl 6) or ((g * 7).toInt() shl 3) or (b * 7).toInt()
            val bucket = buckets.getOrPut(key) { Bucket() }
            bucket.weight += w
            bucket.r += r * w
            bucket.g += g * w
            bucket.b += b * w
        }
    }
    if (neutralWeight > 0f && (chromaticWeight < neutralWeight * .15f || buckets.isEmpty())) {
        val gray = (neutralLuminance / neutralWeight).coerceIn(.18f, .5f)
        return Color(gray, gray, gray)
    }
    val selected = buckets.values.maxByOrNull { it.weight } ?: return Color(0xFF48484A)
    val r = selected.r / selected.weight
    val g = selected.g / selected.weight
    val b = selected.b / selected.weight
    val hi = maxOf(r, g, b)
    val scale = hi.coerceIn(.3f, .8f) / hi.coerceAtLeast(.001f)
    return Color(
        (r * scale).coerceIn(0f, 1f),
        (g * scale).coerceIn(0f, 1f),
        (b * scale).coerceIn(0f, 1f),
    )
}

@Composable
internal expect fun MusicMeshBackground(
    model: BellStore,
    state: BellState,
    item: Item,
    audioReactive: Boolean,
    modifier: Modifier,
)
