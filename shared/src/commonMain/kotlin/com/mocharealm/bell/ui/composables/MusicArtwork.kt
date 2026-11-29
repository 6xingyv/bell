// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.State
import androidx.compose.runtime.cache
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.scale
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.copy
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.scale
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.text.style.lerp
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.coerceAtLeast
import androidx.compose.ui.unit.coerceIn
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.lerp
import coil3.compose.AsyncImage
import coil3.compose.LocalPlatformContext
import coil3.request.ImageRequest
import coil3.size.Precision
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.MusicMix
import com.mocharealm.bell.domain.model.Session
import com.mocharealm.bell.domain.playback.AudioSnapshot
import com.mocharealm.bell.resources.Res
import com.mocharealm.bell.resources.artwork_description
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

data class MusicArtworkState(
    val sessionAvailable: Boolean,
    val currentId: String? = null,
    val playerSession: Session? = null,
    val songs: List<Item> = emptyList(),
    val mixes: List<MusicMix> = emptyList(),
    val albums: List<Item> = emptyList(),
    val mediaRevision: Int = 0,
    val sessionRevision: Long = 0,
)

@Composable
internal fun MusicArtwork(
    artworkState: MusicArtworkState,
    item: Item?,
    modifier: Modifier,
    loadArtwork: (Item, Int, Boolean) -> String?,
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
                artworkState,
                item,
                Modifier.fillMaxSize(),
                loadArtwork,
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
                    if (role == PlayerArtworkRole.Mini && item?.id == artworkState.currentId) {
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
                remember(item, artworkState.songs) {
                    artworkState.songs.firstOrNull { it.album == item.name }
                }
            item?.id?.startsWith("jellify-mix:") == true ->
                remember(item, artworkState.mixes) {
                    artworkState.mixes
                        .firstOrNull { it.seed.id == item.id.removePrefix("jellify-mix:") }
                        ?.seed
                }
            else -> item
        }
    val ratioHint =
        artItem?.primaryImageAspectRatio
            ?: artItem?.albumId?.let { albumId ->
                remember(albumId, artworkState.albums) {
                    artworkState.albums.firstOrNull { it.id == albumId }?.primaryImageAspectRatio
                }
            }
    val artist = artItem?.type == "MusicArtist"
    val initialRatio = ratioHint?.takeIf { it.isFinite() && it > 0f }
    val session = artworkState.playerSession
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
        val revision = artworkState.mediaRevision
        var source by
            remember(
                loadArtwork,
                session,
                artworkState.sessionAvailable,
                artworkState.sessionRevision,
                artItem,
                requestWidth,
                offline,
            ) {
                mutableStateOf<String?>(null)
            }
        LaunchedEffect(
            loadArtwork,
            session,
            artworkState.sessionAvailable,
            artworkState.sessionRevision,
            artItem,
            requestWidth,
            offline,
            revision,
        ) {
            source =
                if (!artworkState.sessionAvailable || artItem == null) null
                else
                    withContext(Dispatchers.IO) {
                        loadArtwork(artItem, requestWidth, offline)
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
                            item.id == artworkState.currentId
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
    artworkState: MusicArtworkState,
    item: Item,
    offline: Boolean,
    loadArtwork: (Item, Int, Boolean) -> String?,
    loadArtworkPixels: suspend (String) -> ByteArray,
): State<Color> {
    val artItem =
        when {
            item.id.startsWith("jellify-album:") ->
                artworkState.songs.firstOrNull { it.album == item.name }
            item.id.startsWith("jellify-mix:") ->
                artworkState.mixes
                    .firstOrNull { it.seed.id == item.id.removePrefix("jellify-mix:") }
                    ?.seed
            else -> item
        }
    val url =
        if (artworkState.sessionAvailable) artItem?.let { loadArtwork(it, 64, offline) } else null
    val cache = LocalMusicArtworkColors.current
    return produceState(cache[url] ?: Color(0xFF48484A), url) {
        value =
            cache[url]
                ?: try {
                    if (url == null) Color(0xFF48484A)
                    else
                        withContext(Dispatchers.IO) {
                                dominantMusicColor(artworkPixels(loadArtworkPixels(url)))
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
internal fun AmbientArtwork(
    artworkState: MusicArtworkState,
    item: Item,
    offline: Boolean,
    loadArtwork: (Item, Int, Boolean) -> String?,
    loadArtworkPixels: suspend (String) -> ByteArray,
    player: Boolean = false,
    audio: AudioSnapshot = AudioSnapshot(),
    audioReactive: Boolean = true,
    readSpectrumPower: (FloatArray) -> Boolean = {
        it.fill(0f)
        false
    },
    modifier: Modifier = Modifier,
) {
    if (player) {
        MusicMeshBackground(
            item.id,
            loadArtwork(item, 600, offline),
            audio,
            audioReactive,
            readSpectrumPower,
            loadArtworkPixels,
            modifier,
        )
        return
    }
    val base by
        rememberMusicArtworkColor(
            artworkState,
            item,
            offline,
            loadArtwork,
            loadArtworkPixels,
        )
    val top by animateColorAsState(base, tween(650))
    val bottom by animateColorAsState(lerp(base, Color.Black, .2f), tween(650))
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
    itemId: String,
    source: String?,
    audio: AudioSnapshot,
    audioReactive: Boolean,
    readSpectrumPower: (FloatArray) -> Boolean,
    loadArtworkPixels: suspend (String) -> ByteArray,
    modifier: Modifier,
)
