// SPDX-License-Identifier: LicenseRef-Mocha-1.0
package com.mocharealm.bell.ui.composables

import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color
import coil3.Image
import com.mocharealm.bell.domain.model.Item
import com.mocharealm.bell.domain.model.ServerProtocol
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

internal data class ArtistArtworkKey(
    val protocol: ServerProtocol?,
    val server: String?,
    val account: String?,
    val sessionRevision: Long,
    val localArtworkRevision: Int,
    val itemId: String,
    val backdrop: Boolean,
    val imageVersion: String?,
    val offline: Boolean,
)

internal fun Item.artistImageVersion(backdrop: Boolean): String? =
    if (backdrop) imageTags["PlexArt"] ?: backdropImageTags.firstOrNull()
    else imageTags["PlexThumb"] ?: imageTags["SubsonicCoverArtId"] ?: imageTags["Primary"]

internal fun artistArtworkKey(
    artwork: MusicArtworkState,
    artist: Item,
    offline: Boolean,
    backdrop: Boolean = false,
): ArtistArtworkKey {
    val session = artwork.playerSession
    return ArtistArtworkKey(
        protocol = session?.protocol,
        server = session?.storageServer,
        account = session?.user?.id,
        sessionRevision = artwork.sessionRevision,
        localArtworkRevision = if (offline) artwork.mediaRevision else 0,
        itemId = artist.id,
        backdrop = backdrop,
        imageVersion = artist.artistImageVersion(backdrop),
        offline = offline,
    )
}

/** The cache owns only the raw representative color, not decoded images or page styling. */
internal class ArtistArtworkPaletteCache {
    private val colors = mutableStateMapOf<ArtistArtworkKey, Color>()
    private val order = ArrayDeque<ArtistArtworkKey>()
    private val extraction = Mutex()

    operator fun get(key: ArtistArtworkKey): Color? = colors[key]

    suspend fun record(key: ArtistArtworkKey, image: Image) {
        extraction.withLock {
            if (colors[key] != null) return
            val color = withContext(Dispatchers.Default) {
                try {
                    val pixels = decodedArtworkPixels(image)
                    dominantMusicColor(pixels).takeIf { pixels.any { argb -> argb ushr 24 >= 128 } }
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    null
                }
            } ?: return
            if (order.size >= 128) colors.remove(order.removeFirst())
            order.addLast(key)
            colors[key] = color
        }
    }
}

internal val LocalArtistArtworkPalettes = staticCompositionLocalOf<ArtistArtworkPaletteCache?> { null }

@Composable
internal fun rememberArtistArtworkPalette(key: ArtistArtworkKey, decoded: Image? = null): Color? {
    val shared = LocalArtistArtworkPalettes.current
    val cache = shared ?: remember { ArtistArtworkPaletteCache() }
    if (decoded != null) LaunchedEffect(cache, key, decoded) {
        cache.record(key, decoded)
    }
    return cache[key]
}
